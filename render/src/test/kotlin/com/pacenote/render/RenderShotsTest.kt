package com.pacenote.render

import com.pacenote.core.game.Conditions
import com.pacenote.core.game.DriverInput
import com.pacenote.core.game.Phase
import com.pacenote.core.game.StageRun
import com.pacenote.core.game.Stages
import com.pacenote.core.game.TimeOfDay
import com.pacenote.core.game.Weather
import com.pacenote.core.track.HazardType
import com.pacenote.core.track.Scenery
import com.pacenote.core.track.Track
import com.pacenote.render.gl.LwjglGl
import com.pacenote.render.gl.OffscreenContext
import com.pacenote.render.support.Bot
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import com.pacenote.core.game.Garage
import org.junit.Test
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs

/**
 * Renders the driver's view with the real renderer on a real GLES 3 context and saves PNGs to
 * `render/build/shots/` for a person to look at. Each shot drives a real [StageRun] to a point
 * on a stage with a scripted driver, lets the camera and dust settle over a few frames, and
 * takes one frame at 1280x720. Also checks the per-frame budget: draw calls and triangles.
 *
 * `-Pshots=fork,night` renders only the shots whose names contain one of those words.
 */
class RenderShotsTest {

    private class Session(val run: StageRun, val name: String) {
        val bot = Bot(run)
        val frame = FrameState()
        /** The door only comes open in a real run after a heavy hit; shots can just say it is. */
        var doorOpen = false
        fun capture() {
            frame.capture(run)
            if (doorOpen) frame.doorOpen = true
        }
    }

    private val seed = 1L

    private fun open(stage: Int, conditions: Conditions? = null, name: String, car: Int = 0): Session {
        val st = Stages.all[stage]
        val run = StageRun(st, seed, conditions ?: st.conditions, Garage.cars[car])
        renderer.setRun(run)
        return Session(run, name)
    }

    private fun wanted(name: String): Boolean = only.isEmpty() || only.any { name.contains(it) }

    /** Drives on to [s] metres along the stage, rendering small frames over the last second so the camera has settled. */
    private fun driveTo(session: Session, s: Float) {
        val run = session.run
        if (run.phase == Phase.COUNTDOWN) run.startNow()
        run.addTime(10_000f)
        var guard = 120 * 600
        var sinceFrame = 0
        while (run.carS < s && run.phase == Phase.RUNNING && guard-- > 0) {
            run.step(session.bot.drive())
            run.events.clear()
            if (s - run.carS < 22f && ++sinceFrame >= 4) {
                sinceFrame = 0
                warm(session, 4 * StageRun.TICK)
            }
        }
        assertTrue("${session.name}: the bot did not reach $s (at ${run.carS}, ${run.phase})", run.carS >= s - 1f)
    }

    private fun warm(session: Session, dt: Float) {
        renderer.onResize(96, 54)
        session.capture()
        renderer.draw(session.frame, dt)
    }

    /** Lets the sky and light finish easing to the run's current weather without moving the car. */
    private fun settle(session: Session) {
        repeat(60) { warm(session, 0.1f) }
    }

    /** Steps the run with fixed inputs for a while, rendering small frames as it goes. */
    private fun hold(session: Session, seconds: Float, steer: Float = 0f, throttle: Boolean = false, brake: Boolean = false, handbrake: Boolean = false) {
        val input = DriverInput(steer, throttle, brake, handbrake)
        var ticks = (seconds / StageRun.TICK).toInt()
        var n = 0
        while (ticks-- > 0) {
            session.run.step(input)
            session.run.events.clear()
            if (++n % 4 == 0) warm(session, 4 * StageRun.TICK)
        }
    }

    private fun shoot(session: Session, name: String, mode: CameraMode = CameraMode.CHASE, headTurn: Float = 0f) {
        val full = session.name + "_" + name
        renderer.cameraMode = mode
        renderer.headTurn = headTurn
        if (mode != CameraMode.CHASE) repeat(3) { warm(session, 1f / 60f) }
        renderer.onResize(WIDTH, HEIGHT)
        session.capture()
        gl.drawCalls = 0
        renderer.draw(session.frame, 1f / 60f)
        assertEquals("GL error in $full", Gl.NO_ERROR, gl.getError())
        val img = context.savePng(File(dir, "$full.png"))
        sheet += full to img
        val run = session.run
        println(
            "SHOT %-28s s=%6.0f lat=%5.1f v=%4.1f  draws=%2d tris=%6d (land %5d) shadow=%2d/%6d post=%d  %s/%s sight=%.0f".format(
                full, run.carS, run.carLat, run.speed, gl.drawCalls, renderer.lastTriangles, renderer.lastTerrainTriangles,
                renderer.lastShadowDrawCalls, renderer.lastShadowTriangles, renderer.lastPostDrawCalls, run.time, run.weather, run.sight,
            ),
        )
        assertEquals(gl.drawCalls, renderer.lastDrawCalls)
        // The scene's own budget, as before; the shadow map and the post passes are counted on their own.
        val sceneDraws = gl.drawCalls - renderer.lastShadowDrawCalls - renderer.lastPostDrawCalls
        maxDraws = maxOf(maxDraws, sceneDraws)
        maxTris = maxOf(maxTris, renderer.lastTriangles - renderer.lastShadowTriangles)
        maxShadowDraws = maxOf(maxShadowDraws, renderer.lastShadowDrawCalls)
        maxShadowTris = maxOf(maxShadowTris, renderer.lastShadowTriangles)
        renderer.cameraMode = CameraMode.CHASE
        renderer.headTurn = 0f
        // Not a flat image: something was drawn.
        var lo = 255; var hi = 0
        for (y in 0 until HEIGHT step 16) for (x in 0 until WIDTH step 16) {
            val g = (img.getRGB(x, y) shr 8) and 255
            lo = minOf(lo, g); hi = maxOf(hi, g)
        }
        assertTrue("$full is blank", hi - lo > 8)
    }

    private fun firstScenery(track: Track, scenery: Scenery, from: Float = 0f): Float {
        var s = from
        while (s < track.length) { if (track.sceneryAt(s) == scenery) return s; s += Track.STEP }
        return -1f
    }

    @Test
    fun hollowFarm() {
        if (!wanted("farm")) return
        val s = open(0, name = "farm")
        val track = s.run.track
        warm(s, 0.016f)
        shoot(s, "01_start")
        driveTo(s, 236f); shoot(s, "02_right_ahead")
        driveTo(s, 300f); shoot(s, "03_in_right")
        val rock = track.hazards.first { it.type == HazardType.ROCK }
        driveTo(s, rock.s - 28f); shoot(s, "04_rock")
        val sheep = track.animals[0]
        driveTo(s, sheep.s - 26f); shoot(s, "05_sheep")
        val village = firstScenery(track, Scenery.VILLAGE)
        driveTo(s, village + 30f); shoot(s, "06_village")
        driveTo(s, village + 90f); shoot(s, "07_village_hood", CameraMode.HOOD)
        driveTo(s, track.checkpoints[0].s - 30f); shoot(s, "08_checkpoint")
        // Throw it sideways into the left-hander after the village, door flapping.
        driveTo(s, track.checkpoints[0].s + 80f)
        s.doorOpen = true
        hold(s, 0.5f, steer = 0f, throttle = true)
        hold(s, 0.55f, steer = -1f, throttle = false, handbrake = true)
        hold(s, 0.25f, steer = -1f, throttle = true)
        println("drift angle " + s.run.driftAngle + " slip " + s.run.slip)
        shoot(s, "09_drift_door")
        s.doorOpen = false
        val cow = track.animals[1]
        driveTo(s, cow.s - 30f); shoot(s, "10_cow")
        driveTo(s, track.finishS - 45f); shoot(s, "11_finish")
    }

    @Test
    fun cockpit() {
        if (!wanted("cab")) return
        val s = open(0, name = "cab")
        warm(s, 0.016f)
        shoot(s, "01_start_chase")
        shoot(s, "02_start", CameraMode.COCKPIT)
        shoot(s, "03_start_hood", CameraMode.HOOD)
        driveTo(s, 290f); shoot(s, "04_in_right", CameraMode.COCKPIT)
        shoot(s, "05_in_right_chase")
        s.doorOpen = true
        hold(s, 0.6f, steer = -0.5f, throttle = true)
        shoot(s, "06_door_open", CameraMode.COCKPIT)
        shoot(s, "07_door_open_chase")
        s.doorOpen = false
        // The two front seats: the driver looking across at the navigator, and the navigator's own view.
        driveTo(s, 420f)
        shoot(s, "08_look_across", CameraMode.COCKPIT, headTurn = 0.75f)
        shoot(s, "09_glance_right", CameraMode.COCKPIT, headTurn = 0.3f)
        shoot(s, "10_passenger", CameraMode.PASSENGER)
        shoot(s, "11_passenger_look_left", CameraMode.PASSENGER, headTurn = -0.6f)
    }

    /**
     * The five later stages, each at its own default light and weather, at the places that make
     * it what it is: from the driver's seat and from behind.
     */
    @Test
    fun newStages() {
        fun firstNote(track: Track, kind: com.pacenote.core.track.NoteKind, after: Float = 0f) = track.notes.first { it.kind == kind && it.s > after }.s
        fun firstSurface(track: Track, surface: com.pacenote.core.track.Surface): Float {
            var s = 0f
            while (s < track.length) { if (track.surfaceAt(s) == surface) return s; s += Track.STEP }
            return -1f
        }
        val plans: List<Pair<String, (Track) -> List<Triple<String, Float, CameraMode>>>> = listOf(
            "moor" to { t ->
                val jump = firstNote(t, com.pacenote.core.track.NoteKind.JUMP)
                val ladder = firstNote(t, com.pacenote.core.track.NoteKind.JUMP, 1300f)
                listOf(
                    Triple("01_open", 250f, CameraMode.COCKPIT), Triple("02_jump", jump - 22f, CameraMode.CHASE),
                    Triple("03_ladder", ladder + 60f, CameraMode.COCKPIT), Triple("04_farm", firstScenery(t, Scenery.FARM) + 60f, CameraMode.CHASE),
                )
            },
            "gorge" to { t ->
                val pin = t.notes.first { it.kind == com.pacenote.core.track.NoteKind.HAIRPIN }.s
                listOf(
                    Triple("01_ledge", 150f, CameraMode.COCKPIT), Triple("02_steps", pin - 30f, CameraMode.CHASE),
                    Triple("03_narrow", 720f, CameraMode.COCKPIT), Triple("04_floor", 1830f, CameraMode.CHASE),
                )
            },
            "frost" to { t ->
                val lake = firstSurface(t, com.pacenote.core.track.Surface.ICE)
                listOf(
                    Triple("01_pines", 300f, CameraMode.COCKPIT), Triple("02_glass_bend", lake + 10f, CameraMode.CHASE),
                    Triple("03_lake", 1220f, CameraMode.COCKPIT), Triple("04_lake_chase", 1260f, CameraMode.CHASE),
                )
            },
            "coast" to { t ->
                val creek = firstNote(t, com.pacenote.core.track.NoteKind.WATER)
                listOf(
                    Triple("01_harbour", 120f, CameraMode.COCKPIT), Triple("02_clifftop", 700f, CameraMode.CHASE),
                    Triple("03_quarry", 1420f, CameraMode.COCKPIT), Triple("04_creek", creek - 24f, CameraMode.CHASE),
                )
            },
            "haul" to { t ->
                listOf(
                    Triple("01_moor_dusk", 420f, CameraMode.COCKPIT), Triple("02_woods", 1700f, CameraMode.CHASE),
                    Triple("03_village", 2700f, CameraMode.COCKPIT), Triple("04_rocks", 3480f, CameraMode.CHASE),
                    Triple("05_rain", 4700f, CameraMode.COCKPIT),
                )
            },
        )
        for ((i, plan) in plans.withIndex()) {
            val (tag, where) = plan
            val name = "new${i + 4}_$tag"
            if (!wanted(name) && !wanted("newstages")) continue
            val s = open(i + 4, name = name, car = i % Garage.cars.size)
            for ((label, at, mode) in where(s.run.track)) {
                driveTo(s, at)
                if (s.run.weather != s.run.stage.conditions.weather) settle(s)
                shoot(s, label, mode)
            }
        }
    }

    /** The three views on every stage, and the cab in every light and weather. */
    @Test
    fun views() {
        for (stage in 0 until Stages.all.size) {
            val tag = "view${stage}"
            if (!wanted(tag)) continue
            val s = open(stage, name = tag)
            driveTo(s, 330f)
            shoot(s, "chase")
            shoot(s, "hood", CameraMode.HOOD)
            shoot(s, "cockpit", CameraMode.COCKPIT)
            shoot(s, "passenger", CameraMode.PASSENGER)
        }
        for ((tag, cond) in listOf(
            "cabnight" to Conditions(TimeOfDay.NIGHT, Weather.CLEAR),
            "cabfog" to Conditions(TimeOfDay.DAY, Weather.FOG),
            "cabrain" to Conditions(TimeOfDay.DAY, Weather.RAIN),
            "cabdusk" to Conditions(TimeOfDay.DUSK, Weather.CLEAR),
        )) {
            if (!wanted(tag)) continue
            val s = open(0, cond, tag)
            driveTo(s, 836f); shoot(s, "village", CameraMode.COCKPIT)
            shoot(s, "village_passenger", CameraMode.PASSENGER)
        }
    }

    /** Each car of the garage: standing, steering hard, sliding, and from its own driver's seat. */
    @Test
    fun garage() {
        val paint = intArrayOf(0x1f6fd0, 0xc8362b, 0xe3b21c)
        try {
            for (car in Garage.cars.indices) {
                val tag = "car${car}_${Garage.cars[car].name.lowercase()}"
                if (!wanted(tag)) continue
                renderer.carColor = paint[car]
                val s = open(0, name = tag, car = car)
                warm(s, 0.016f)
                shoot(s, "rest")
                driveTo(s, 280f)
                hold(s, 0.35f, steer = 1f, throttle = true)
                shoot(s, "steer")
                hold(s, 0.5f, steer = 1f, throttle = true, handbrake = true)
                shoot(s, "drift")
                shoot(s, "cockpit", CameraMode.COCKPIT)
            }
        } finally {
            renderer.carColor = 0x1f6fd0
        }
    }

    /** Without the model file everything still draws, from the models built in code. */
    @Test
    fun withoutAssets() {
        if (!wanted("plain")) return
        val plain = WorldRenderer(gl)
        plain.onSurfaceCreated()
        plain.onResize(WIDTH, HEIGHT)
        val keep = renderer
        renderer = plain
        try {
            val s = open(0, name = "plain")
            driveTo(s, 836f)
            shoot(s, "village")
            shoot(s, "cockpit", CameraMode.COCKPIT)
            shoot(s, "passenger", CameraMode.PASSENGER)
        } finally {
            renderer = keep
            plain.setRun(null)
        }
    }

    @Test
    fun hollowFarmConditions() {
        val village = 800f
        for ((tag, cond) in listOf(
            "night" to Conditions(TimeOfDay.NIGHT, Weather.CLEAR),
            "fog" to Conditions(TimeOfDay.DAY, Weather.FOG),
            "rain" to Conditions(TimeOfDay.DAY, Weather.RAIN),
            "snow" to Conditions(TimeOfDay.DAY, Weather.SNOW),
            "dusk" to Conditions(TimeOfDay.DUSK, Weather.CLEAR),
        )) {
            if (!wanted(tag)) continue
            val s = open(0, cond, tag)
            driveTo(s, 240f); shoot(s, "01_right_ahead")
            driveTo(s, 420f); shoot(s, "02_rock")
            driveTo(s, village + 40f); shoot(s, "03_village")
            if (tag == "night" || tag == "rain") { driveTo(s, village + 100f); shoot(s, "04_hood", CameraMode.HOOD) }
        }
    }

    @Test
    fun switchbackPass() {
        if (!wanted("pass")) return
        val s = open(1, name = "pass")
        val track = s.run.track
        warm(s, 0.016f)
        shoot(s, "01_start")
        driveTo(s, 120f); shoot(s, "02_wall_and_cliff")
        driveTo(s, 176f); shoot(s, "03_hairpin_right_ahead")
        driveTo(s, 206f); shoot(s, "04_in_hairpin")
        driveTo(s, 300f); shoot(s, "05_hood", CameraMode.HOOD)
        driveTo(s, 338f); shoot(s, "06_hairpin_left_ahead")
        driveTo(s, track.checkpoints[0].s - 30f); shoot(s, "07_checkpoint")
        val deer = track.animals[0]
        driveTo(s, deer.s - 22f); shoot(s, "08_deer")
        driveTo(s, deer.s + 150f); shoot(s, "09_descent")
        driveTo(s, track.finishS - 40f); shoot(s, "10_finish")
    }

    @Test
    fun switchbackNight() {
        if (!wanted("passnight")) return
        val s = open(1, Conditions(TimeOfDay.NIGHT, Weather.CLEAR), "passnight")
        driveTo(s, 120f); shoot(s, "01_wall_and_cliff")
        driveTo(s, 178f); shoot(s, "02_hairpin_ahead")
    }

    @Test
    fun drownedWood() {
        if (!wanted("wood")) return
        val s = open(2, name = "wood")
        val track = s.run.track
        warm(s, 0.016f)
        shoot(s, "01_start")
        val hz = track.hazards
        val rock = hz.first { it.type == HazardType.ROCK }
        driveTo(s, rock.s - 22f); shoot(s, "02_rock")
        val log = hz.first { it.type == HazardType.LOG }
        driveTo(s, log.s - 24f); shoot(s, "03_log")
        val water = hz.first { it.type == HazardType.WATER }
        driveTo(s, water.startS - 16f); shoot(s, "04_water")
        driveTo(s, water.s); shoot(s, "05_in_water")
        val fork = track.forks[0]
        driveTo(s, fork.start - 22f); shoot(s, "06_fork")
        val block = hz.first { it.type == HazardType.ROADBLOCK }
        driveTo(s, block.s - 34f); shoot(s, "07_roadblock")
        val gate = hz.first { it.type == HazardType.BARRIER }
        driveTo(s, gate.s - 45f)
        assertTrue(s.run.flare())
        hold(s, 0.2f, throttle = true)
        driveTo(s, gate.s - 30f); shoot(s, "08_gate_flare")
        driveTo(s, gate.s - 18f); shoot(s, "09_gate")
        // Further on the weather turns to rain and the gravel to mud.
        val wet = track.startS + (track.finishS - track.startS) * 0.62f
        driveTo(s, wet); settle(s); shoot(s, "10_rain")
        val nextLog = hz.first { it.type == HazardType.LOG && it.s > wet + 40f }
        driveTo(s, nextLog.s - 40f)
        assertTrue(s.run.flare())
        driveTo(s, nextLog.s - 24f); shoot(s, "11_rain_log_flare")
        shoot(s, "12_rain_hood", CameraMode.HOOD)
    }

    @Test
    fun knockedHazards() {
        if (!wanted("knock")) return
        val s = open(2, Conditions(TimeOfDay.DAY, Weather.CLEAR), "knock")
        val hz = s.run.track.hazards
        s.run.startNow()
        s.run.addTime(1000f)
        val rock = hz.first { it.type == HazardType.ROCK }
        s.run.placeAt(rock.s - 14f, rock.lat, 9f)
        hold(s, 0.5f, throttle = true)
        shoot(s, "01_rock_before")
        hold(s, 1.9f, throttle = true)
        assertTrue("rock was not hit", s.run.isHazardHit(rock.id))
        shoot(s, "02_rock_hit")
        val gate = hz.first { it.type == HazardType.BARRIER }
        s.run.placeAt(gate.s - 12f, gate.lat, 10f)
        hold(s, 1.6f, throttle = true)
        assertTrue("gate was not hit", s.run.isHazardHit(gate.id))
        hold(s, 0.5f, brake = true)
        shoot(s, "03_gate_hit")
        val log = hz.first { it.type == HazardType.LOG }
        s.run.placeAt(log.s - 12f, log.lat, 10f)
        hold(s, 1.6f, throttle = true)
        hold(s, 0.5f, brake = true)
        shoot(s, "04_log_hit")
    }

    @Test
    fun wildCard() {
        if (!wanted("wild")) return
        val s = open(3, name = "wild")
        val track = s.run.track
        warm(s, 0.016f)
        shoot(s, "01_start")
        driveTo(s, 400f); shoot(s, "02")
        driveTo(s, 900f); shoot(s, "03")
        driveTo(s, 1500f); shoot(s, "04_hood", CameraMode.HOOD)
        driveTo(s, track.finishS - 300f); shoot(s, "05")
    }

    @Test
    fun animalHit() {
        if (!wanted("animal")) return
        val s = open(0, name = "animal")
        val run = s.run
        run.startNow()
        run.addTime(1000f)
        val sheep = run.track.animals[0]
        run.placeAt(sheep.s - 60f, 0f, 14f)
        var guard = 2000
        while (run.animalId < 0 && guard-- > 0) hold(s, 0.05f, throttle = true)
        // Let it walk into the road, then aim straight at it.
        guard = 1200
        while (!run.animalHit && run.carS < sheep.s + 5f && guard-- > 0) {
            // Aim at the animal while it is on the road; otherwise hold the middle and wait for it.
            val target = run.animalLat.coerceIn(-2.5f, 2.5f)
            var off = run.heading - run.track.headingAt(run.carS)
            while (off > Math.PI) off -= (2 * Math.PI).toFloat()
            while (off < -Math.PI) off += (2 * Math.PI).toFloat()
            val input = DriverInput(((target - run.carLat) * 0.22f + off * 2.2f).coerceIn(-1f, 1f), throttle = run.speed < 17f)
            run.step(input); run.events.clear()
            if (guard % 4 == 0) warm(s, 4 * StageRun.TICK)
            if (abs(run.carS - (sheep.s - 16f)) < 0.08f) shoot(s, "01_crossing")
        }
        hold(s, 0.35f)
        shoot(s, "02_hit")
    }

    /** Every hour and weather from both seats, on the high tier: the look of the grade, sky and light. */
    @Test
    fun lookByHourAndWeather() {
        for ((tag, cond) in listOf(
            "gfxday" to Conditions(TimeOfDay.DAY, Weather.CLEAR),
            "gfxdusk" to Conditions(TimeOfDay.DUSK, Weather.CLEAR),
            "gfxnight" to Conditions(TimeOfDay.NIGHT, Weather.CLEAR),
            "gfxrain" to Conditions(TimeOfDay.DAY, Weather.RAIN),
            "gfxfog" to Conditions(TimeOfDay.DAY, Weather.FOG),
            "gfxsnow" to Conditions(TimeOfDay.DAY, Weather.SNOW),
        )) {
            if (!wanted(tag)) continue
            val s = open(0, cond, tag)
            driveTo(s, 290f)
            shoot(s, "cockpit", CameraMode.COCKPIT)
            shoot(s, "passenger", CameraMode.PASSENGER)
            shoot(s, "chase")
        }
    }

    /** The sun's shadow map: the car's shadow darkens the road beside it, and only there. */
    @Test
    fun carCastsShadow() {
        if (!wanted("shadow")) return
        val s = open(0, Conditions(TimeOfDay.DAY, Weather.CLEAR), "shadow")
        s.run.startNow()
        s.run.placeAt(200f, 0f, 0f)
        repeat(30) { warm(s, 0.1f) }
        try {
            renderer.sunShadows = false
            shoot(s, "off")
            val off = context.readPixels()
            renderer.sunShadows = true
            shoot(s, "on")
            val on = context.readPixels()
            assertTrue("the high tier draws a shadow map", renderer.lastShadowed)
            // Around the car (the middle of the lower half of a chase shot): darker with the map.
            var darker = 0; var lighter = 0
            for (y in HEIGHT / 2 until HEIGHT * 9 / 10 step 2) for (x in WIDTH * 3 / 10 until WIDTH * 7 / 10 step 2) {
                val a = luma(off.getRGB(x, y)); val b = luma(on.getRGB(x, y))
                if (b < a - 18) darker++
                if (b > a + 18) lighter++
            }
            println("SHADOW pixels darker=$darker lighter=$lighter")
            assertTrue("no shadow beside the car ($darker darker pixels)", darker > 1500)
            // A few lighter ones: with the map on, the soft contact patch under the car is drawn tighter.
            assertTrue("the shadow map brightened things ($lighter)", lighter < darker / 3)
        } finally {
            renderer.sunShadows = null
        }
    }

    /** The same frame with and without the post pass (bloom, FXAA, vignette), and on the low tier. */
    @Test
    fun postProcessOnOff() {
        if (!wanted("post")) return
        val s = open(0, Conditions(TimeOfDay.DUSK, Weather.CLEAR), "post")
        driveTo(s, 290f)
        try {
            renderer.postProcess = false
            shoot(s, "off", CameraMode.COCKPIT)
            assertTrue(!renderer.lastPostProcessed)
            val off = context.readPixels()
            renderer.postProcess = true
            shoot(s, "on", CameraMode.COCKPIT)
            assertTrue(renderer.lastPostProcessed)
            val on = context.readPixels()
            var differ = 0
            for (y in 0 until HEIGHT step 4) for (x in 0 until WIDTH step 4) if (abs(luma(on.getRGB(x, y)) - luma(off.getRGB(x, y))) > 6) differ++
            println("POST pixels that differ: $differ")
            assertTrue("post pass changed nothing", differ > 500)
            renderer.postProcess = null
            for ((tag, q) in listOf("tier_low" to 0.6f, "tier_medium" to 0.85f, "tier_high" to 1f)) {
                renderer.quality = q
                shoot(s, tag, CameraMode.COCKPIT)
                println("TIER %-12s %s shadow=%b post=%b draws=%d (shadow %d, post %d) tris=%d (shadow %d)".format(
                    tag, renderer.tier, renderer.lastShadowed, renderer.lastPostProcessed, renderer.lastDrawCalls,
                    renderer.lastShadowDrawCalls, renderer.lastPostDrawCalls, renderer.lastTriangles, renderer.lastShadowTriangles,
                ))
            }
        } finally {
            renderer.postProcess = null
            renderer.quality = 1f
        }
    }

    /** The menu's showcase: the parked car at golden hour, from the headlamp close-up out to the orbit. */
    @Test
    fun showcase() {
        if (!wanted("showcase")) return
        val shots = listOf(
            Triple("showcase_farm", 0, Conditions(TimeOfDay.DUSK, Weather.CLEAR)),
            Triple("showcase_pass", 1, Conditions(TimeOfDay.DUSK, Weather.CLEAR)),
            Triple("showcase_wood_rain", 2, Conditions(TimeOfDay.DAY, Weather.RAIN)),
        )
        try {
            for ((tag, stage, cond) in shots) {
                if (!wanted(tag) && !wanted("showcase")) continue
                val scene = renderer.prepareShowcase(Stages.all[stage], Garage.cars[stage % Garage.cars.size], intArrayOf(0xc8362b, 0x1f6fd0, 0xe3b21c)[stage], cond.time, cond.weather)
                renderer.showcase(scene)
                assertTrue(renderer.showingShowcase)
                // Let the light settle, then take the intro's start, its middle, and the orbit.
                renderer.onResize(96, 54)
                repeat(40) { renderer.drawShowcase(0.1f) }
                for ((name, t) in listOf("1_intro" to 0.2f, "2_mid" to 2.4f, "3_wide" to 5f, "4_orbit" to 14f)) {
                    if (tag != "showcase_farm" && name != "3_wide" && name != "4_orbit") continue
                    renderer.showcaseTime = t
                    renderer.onResize(96, 54)
                    repeat(4) { renderer.drawShowcase(0f) }
                    renderer.onResize(WIDTH, HEIGHT)
                    gl.drawCalls = 0
                    renderer.drawShowcase(1f / 60f)
                    assertEquals("GL error in $tag", Gl.NO_ERROR, gl.getError())
                    assertEquals(gl.drawCalls, renderer.lastDrawCalls)
                    val img = context.savePng(File(dir, "${tag}_$name.png"))
                    sheet += "${tag}_$name" to img
                    println("SHOT %-28s draws=%2d tris=%6d shadow=%2d/%6d post=%d".format(
                        "${tag}_$name", gl.drawCalls, renderer.lastTriangles, renderer.lastShadowDrawCalls, renderer.lastShadowTriangles, renderer.lastPostDrawCalls,
                    ))
                    var lo = 255; var hi = 0
                    for (y in 0 until HEIGHT step 16) for (x in 0 until WIDTH step 16) {
                        val g = luma(img.getRGB(x, y)); lo = minOf(lo, g); hi = maxOf(hi, g)
                    }
                    assertTrue("$tag $name is blank", hi - lo > 20)
                }
            }
            // Setting a run ends it.
            renderer.setRun(null)
            assertTrue(!renderer.showingShowcase)
        } finally {
            renderer.cameraMode = CameraMode.CHASE
            renderer.carColor = 0x1f6fd0
        }
    }

    private fun luma(rgb: Int): Int = (((rgb shr 16) and 255) * 3 + ((rgb shr 8) and 255) * 6 + (rgb and 255)) / 10

    @Test
    fun lowQualityStaysWithinBudget() {
        if (!wanted("quality")) return
        renderer.quality = 0.5f
        try {
            val s = open(0, name = "quality")
            driveTo(s, 300f); shoot(s, "half")
        } finally {
            renderer.quality = 1f
        }
    }

    companion object {
        const val WIDTH = 1280
        const val HEIGHT = 720
        private lateinit var context: OffscreenContext
        private lateinit var gl: LwjglGl
        private lateinit var renderer: WorldRenderer
        private val dir = File(System.getProperty("shots.dir", "build/shots"))
        private val modelsDir = File(System.getProperty("models.dir", "../app/src/main/assets/models"))
        private val only = System.getProperty("shots.only", "").split(',').map { it.trim() }.filter { it.isNotEmpty() }
        private val sheet = ArrayList<Pair<String, BufferedImage>>()
        private var maxDraws = 0
        private var maxTris = 0
        private var maxShadowDraws = 0
        private var maxShadowTris = 0

        @BeforeClass
        @JvmStatic
        fun setUp() {
            context = OffscreenContext(WIDTH, HEIGHT)
            println("GL: " + context.description)
            gl = LwjglGl()
            renderer = WorldRenderer(gl)
            renderer.assets = { name -> File(modelsDir, name).takeIf { it.isFile }?.inputStream() }
            renderer.onSurfaceCreated()
            renderer.onResize(WIDTH, HEIGHT)
            assertEquals(Gl.NO_ERROR, gl.getError())
        }

        @AfterClass
        @JvmStatic
        fun tearDown() {
            println("BUDGET worst frame: scene draws=$maxDraws tris=$maxTris; shadow map draws=$maxShadowDraws tris=$maxShadowTris")
            // Contact sheets: six shots to a page, for a quick look over everything.
            val sorted = sheet.sortedBy { it.first }
            val perPage = 6
            for (page in 0 until (sorted.size + perPage - 1) / perPage) {
                val out = BufferedImage(WIDTH, HEIGHT * 3 / 4 + 0, BufferedImage.TYPE_INT_RGB)
                val g = out.createGraphics()
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                val w = WIDTH / 3; val h = w * HEIGHT / WIDTH
                for (k in 0 until perPage) {
                    val item = sorted.getOrNull(page * perPage + k) ?: break
                    val x = (k % 3) * w; val y = (k / 3) * (h + 24)
                    g.drawImage(item.second, x, y + 24, w, h, null)
                    g.drawString(item.first, x + 6, y + 16)
                }
                g.dispose()
                ImageIO.write(out, "png", File(dir, "sheet_%02d.png".format(page)))
            }
            assertTrue("too many draw calls: $maxDraws", maxDraws < 40)
            assertTrue("too many triangles: $maxTris", maxTris < 150_000)
            assertTrue("too many shadow draw calls: $maxShadowDraws", maxShadowDraws < 30)
            assertTrue("too many shadow triangles: $maxShadowTris", maxShadowTris < 100_000)
            renderer.setRun(null)
            context.close()
        }
    }
}
