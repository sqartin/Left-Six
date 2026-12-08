package com.pacenote.render

import com.pacenote.core.game.Conditions
import com.pacenote.core.game.DriverInput
import com.pacenote.core.game.Garage
import com.pacenote.core.game.Phase
import com.pacenote.core.game.StageRun
import com.pacenote.core.game.Stages
import com.pacenote.core.game.TimeOfDay
import com.pacenote.core.game.Weather
import com.pacenote.core.nav.AiNavigator
import com.pacenote.core.nav.PaceNotes
import com.pacenote.core.nav.Personality
import com.pacenote.core.sim.EventType
import com.pacenote.core.track.Edge
import com.pacenote.core.track.HazardType
import com.pacenote.core.track.NoteKind
import com.pacenote.core.track.Side
import com.pacenote.core.track.Surface
import com.pacenote.core.track.Track
import com.pacenote.render.gl.LwjglGl
import com.pacenote.render.gl.OffscreenContext
import com.pacenote.render.support.Bot
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.lwjgl.opengles.GLES30.GL_RGBA
import org.lwjgl.opengles.GLES30.GL_UNSIGNED_BYTE
import org.lwjgl.opengles.GLES30.glFinish
import org.lwjgl.opengles.GLES30.glPixelStorei
import org.lwjgl.opengles.GLES30.glReadPixels
import org.lwjgl.opengles.GLES30.GL_PACK_ALIGNMENT
import org.lwjgl.system.MemoryUtil
import java.io.File
import java.nio.channels.Channels
import kotlin.math.PI
import kotlin.math.atan2

/**
 * Footage for the store's promo reel (`store/reels/`): real stages driven by the scripted [Bot]
 * with the computer navigator ([AiNavigator]) in the other seat, rendered frame after frame at
 * 30 fps with the real renderer and piped into ffmpeg, one video per camera.
 *
 * Slow (software GL), so it only runs when asked:
 * `gradle :render:test --tests '*ReelTest*' -Preel=<dir>` (and `-Preel.only=split,night` for
 * some clips). Per clip it writes, into `<dir>/clips/`:
 *  - `<clip>_<camera>.mp4`, the footage;
 *  - `<clip>.csv`, the car frame by frame (speed, revs, gear, pedals, surface, events, the
 *    navigator's calls), for the captions and for the engine sound;
 *  - `<clip>.replay`, the stage, conditions, car and every tick's input from the start of the
 *    stage, so the app's navigator tablet can be drawn for exactly the same run (the app module's
 *    `ReelTabletTest`).
 */
class ReelTest {

    private class Cam(val mode: CameraMode, val width: Int, val height: Int)

    private class Clip(
        val name: String,
        val stage: Int,
        val conditions: Conditions? = null,
        val car: Int = 0,
        val paint: Int = 0x1f6fd0,
        /** Where on the stage the warm-up second starts; the clip starts a second later. */
        val at: (Track) -> Float,
        val seconds: Float,
        val cams: List<Cam>,
        /** Lets a clip take over the pedals and the wheel: seconds into the clip, the run, the bot's input. */
        val script: ((Float, StageRun, DriverInput) -> Unit)? = null,
        /** Seconds put on the clock at the start, so the bot never runs out of time on the way to a clip. Zero where the clock itself is filmed. */
        val extra: Float = EXTRA_TIME,
    )

    private fun firstNote(t: Track, kind: NoteKind, after: Float = 0f) = t.notes.first { it.kind == kind && it.s > after }.s
    private fun firstSurface(t: Track, surface: Surface): Float {
        var s = 0f
        while (s < t.length) { if (t.surfaceAt(s) == surface) return s; s += Track.STEP }
        return -1f
    }

    private val tall = listOf(Cam(CameraMode.CHASE, W, H))
    private val split = listOf(Cam(CameraMode.COCKPIT, W, H / 2), Cam(CameraMode.PASSENGER, W, H / 2))

    private val clips = listOf(
        // The hook: thrown sideways into a left-hander with the handbrake, and wide onto the grass.
        Clip(
            "slide", 0, paint = 0x1f6fd0, at = { it.checkpoints[0].s + 40f }, seconds = 3f, cams = tall,
            script = { t, _, input ->
                if (t in 0.6f..1.15f) { input.steer = -1f; input.throttle = false; input.brake = false; input.handbrake = true }
                else if (t in 1.15f..1.45f) { input.steer = -1f; input.throttle = true; input.handbrake = false }
            },
        ),
        // The idea: the two seats at the same moment. A rock, then a square left; hairpins at night; a jump.
        Clip("split_farm", 0, at = { 420f }, seconds = 8f, cams = split),
        Clip("split_night", 1, Conditions(TimeOfDay.NIGHT, Weather.CLEAR), car = 1, paint = 0xe3b21c, at = { 30f }, seconds = 7f, cams = split),
        Clip("split_jump", 4, car = 0, paint = 0xc8362b, at = { firstNote(it, NoteKind.JUMP) - 170f }, seconds = 6f, cams = split),
        // Variety, from behind.
        Clip("night", 1, Conditions(TimeOfDay.NIGHT, Weather.CLEAR), car = 1, paint = 0xe3b21c, at = { 140f }, seconds = 3f, cams = tall),
        Clip("snow", 6, car = 1, paint = 0xc8362b, at = { firstSurface(it, Surface.ICE) - 40f }, seconds = 3f, cams = tall),
        Clip("rain", 2, Conditions(TimeOfDay.DAY, Weather.RAIN), at = { 640f }, seconds = 4f, cams = tall),
        Clip("coast", 7, car = 2, paint = 0xe3b21c, at = { 230f }, seconds = 3.5f, cams = tall),
        Clip("gorge", 5, car = 1, paint = 0x1f6fd0, at = { t -> t.notes.first { it.kind == NoteKind.HAIRPIN }.s - 70f }, seconds = 3.5f, cams = tall),
        // Over the line on Hollow Farm, inside the gold time.
        Clip("finish", 0, paint = 0x1f6fd0, at = { it.finishS - 95f }, seconds = 3.5f, cams = tall),
    )


    // ---------------------------------------------------------------------------------------
    // The Turkish series (`store/reels/make_reels_tr.py`, seven more videos): `-Preel.set=tr`.

    private val tallCockpit = listOf(Cam(CameraMode.COCKPIT, W, H))
    private val chaseAndCockpit = listOf(Cam(CameraMode.CHASE, W, H), Cam(CameraMode.COCKPIT, W, H))

    /** Steers at a point [lat] metres across the road, the way the bot does. */
    private fun aim(run: StageRun, input: DriverInput, lat: Float) {
        val ahead = 6f + run.speed * 0.45f
        val tx = run.track.worldX(run.carS + ahead, lat)
        val ty = run.track.worldY(run.carS + ahead, lat)
        var off = run.heading - atan2(ty - run.carY, tx - run.carX)
        while (off > PI) off -= (2 * PI).toFloat()
        while (off < -PI) off += (2 * PI).toFloat()
        input.steer = (off * 2.6f).coerceIn(-1f, 1f)
    }

    private fun turn(t: Track, after: Float, side: Side? = null, grades: IntRange = 1..6) =
        t.notes.first { (it.kind == NoteKind.TURN || it.kind == NoteKind.HAIRPIN) && it.s > after && (side == null || it.side == side) && it.grade in grades }

    /** The square left on Hollow Farm that every car in "which car" is filmed through. */
    private fun farmCorner(t: Track) = turn(t, 520f, Side.LEFT, 1..2)

    /** A left the driver takes to the right: no cliff on the outside, so the car meets the scenery. */
    private fun wrongWay(t: Track, after: Float) = t.notes.first {
        it.kind == NoteKind.TURN && it.s > after && it.side == Side.LEFT && it.grade in 2..4 &&
            t.edgeAt(it.s + 10f, Side.RIGHT) != Edge.CLIFF && t.edgeAt(it.s + 30f, Side.RIGHT) != Edge.CLIFF
    }

    private var wrongSince = -1f

    private val trClips: List<Clip> = listOf(
        // 2, friends: both seats on Switchback Pass at dusk; the co-driver calls a left and the driver goes right.
        Clip(
            "ark", 1, car = 0, paint = 0xc8362b, at = { wrongWay(it, 500f).s - 190f }, seconds = 11f,
            cams = split + tall,
            script = { t, run, input ->
                val n = wrongWay(run.track, 500f)
                if (run.carS > n.s - 6f && wrongSince < 0f) wrongSince = t
                if (wrongSince >= 0f && t - wrongSince < 1.3f) { input.steer = 0.55f; input.throttle = true; input.brake = false }
            },
        ),
        // 3, fails. The rock the notes warned about.
        Clip(
            "k_rock", 0, paint = 0x1f6fd0, at = { t -> t.hazards.first { it.type == HazardType.ROCK && it.s > 430f }.s - 120f }, seconds = 5.5f, cams = tall,
            script = { _, run, input ->
                val rock = run.track.hazards.first { it.type == HazardType.ROCK && it.s > 430f }
                if (run.carS < rock.s + 2f && !run.isHazardHit(rock.id)) { aim(run, input, rock.lat); input.throttle = true; input.brake = false }
            },
        ),
        // No brakes into the square left.
        Clip(
            "k_brake", 0, paint = 0xe3b21c, car = 1, at = { farmCorner(it).s - 150f }, seconds = 6f, cams = tall,
            script = { _, run, input ->
                val n = farmCorner(run.track)
                if (run.carS < n.s + 14f) { input.throttle = true; input.brake = false; if (run.carS > n.s - 30f) input.steer = 0f }
            },
        ),
        // The handbrake on sheet ice.
        Clip(
            "k_ice", 6, car = 1, paint = 0x1f6fd0, at = { firstSurface(it, Surface.ICE) + 20f }, seconds = 6f, cams = tall,
            script = { t, _, input ->
                if (t in 1.0f..1.7f) { input.steer = -1f; input.throttle = false; input.brake = false; input.handbrake = true }
                else if (t in 1.7f..2.6f) { input.steer = -1f; input.throttle = true; input.brake = false }
            },
        ),
        // Flat out at a hairpin in the gorge.
        Clip(
            "k_gorge", 5, car = 2, paint = 0xe3b21c, at = { t -> t.notes.first { it.kind == NoteKind.HAIRPIN }.s - 130f }, seconds = 6f, cams = tall,
            script = { _, run, input ->
                val n = run.track.notes.first { it.kind == NoteKind.HAIRPIN }
                if (run.carS < n.s + 12f && run.carS > n.s - 110f) { input.throttle = true; input.brake = false }
            },
        ),
        // Flat out into the ford in the wood.
        Clip(
            "k_water", 2, car = 0, paint = 0xc8362b, at = { firstNote(it, NoteKind.WATER) - 120f }, seconds = 5.5f, cams = tall,
            script = { _, run, input ->
                val w = firstNote(run.track, NoteKind.WATER)
                if (run.carS < w + 20f) { input.throttle = true; input.brake = false }
            },
        ),

        // 4, night: fog and headlamps in the wood, from behind and from the driver's seat; the tablet glowing in the dark.
        Clip("g_wood", 2, Conditions(TimeOfDay.NIGHT, Weather.FOG), car = 0, paint = 0xe9e4d8, at = { 260f }, seconds = 8f, cams = chaseAndCockpit),
        Clip("g_seat", 2, Conditions(TimeOfDay.NIGHT, Weather.FOG), car = 0, paint = 0xe9e4d8, at = { 900f }, seconds = 8f,
            cams = listOf(Cam(CameraMode.PASSENGER, W, H / 2), Cam(CameraMode.COCKPIT, W, H))),
        Clip("g_pass", 1, Conditions(TimeOfDay.NIGHT, Weather.FOG), car = 1, paint = 0xe3b21c, at = { 420f }, seconds = 7f, cams = tall),
        Clip("g_snow", 6, Conditions(TimeOfDay.NIGHT, Weather.SNOW), car = 2, paint = 0xc8362b, at = { firstSurface(it, Surface.ICE) - 60f }, seconds = 6f, cams = tall),

        // 5, the right-hand seat: one long take through the fog of Drowned Wood, tall, for the tablet to be
        // laid over; a log, a ford, a rock and a corner are called in it. And what the driver sees meanwhile.
        Clip("pov", 2, car = 0, paint = 0x1f6fd0, at = { 1290f }, seconds = 14f,
            cams = listOf(Cam(CameraMode.PASSENGER, W, H), Cam(CameraMode.COCKPIT, W, H / 2))),

        // 6, the cars: the same square left on Hollow Farm in each. The Stoat on the handbrake, the Ox in the snow.
        Clip("car_kestrel", 0, car = 0, paint = 0xe9e4d8, at = { farmCorner(it).s - 110f }, seconds = 6.5f, cams = tall),
        Clip(
            "car_stoat", 0, car = 1, paint = 0xc8362b, at = { farmCorner(it).s - 110f }, seconds = 6.5f, cams = tall,
            script = { _, run, input ->
                val n = farmCorner(run.track)
                val d = run.carS - n.s
                if (d in -9f..3f) { input.steer = -1f; input.throttle = false; input.brake = false; input.handbrake = true }
                else if (d in 3f..9f) { input.steer = -0.8f; input.throttle = true; input.brake = false }
            },
        ),
        Clip("car_ox", 0, Conditions(TimeOfDay.DAY, Weather.SNOW), car = 2, paint = 0xe3b21c, at = { farmCorner(it).s - 95f }, seconds = 6.5f, cams = tall),

        // 7, the challenge: the two "very hard" stages and the ice.
        Clip("m_gorge", 5, car = 0, paint = 0x1f6fd0, at = { t -> t.notes.first { it.kind == NoteKind.HAIRPIN }.s - 190f }, seconds = 9f, cams = chaseAndCockpit),
        Clip("m_frost", 6, car = 0, paint = 0x1f6fd0, at = { firstSurface(it, Surface.ICE) + 60f }, seconds = 7f, cams = chaseAndCockpit),
        Clip("m_haul", 8, car = 0, paint = 0x1f6fd0, at = { 2600f }, seconds = 7f, cams = chaseAndCockpit),
        Clip("m_gorge2", 5, car = 0, paint = 0x1f6fd0, at = { 1500f }, seconds = 6f, cams = tall),

        // 8, how to play: both phones as they are held, the driver's and the navigator's, on Hollow Farm.
        Clip("how", 0, car = 0, paint = 0x1f6fd0, at = { 420f }, seconds = 8f, extra = 0f,
            // 20:9, and no wider than the offscreen context.
            cams = listOf(Cam(CameraMode.COCKPIT, W, 486), Cam(CameraMode.PASSENGER, W, 486))),
    )

    /**
     * Drives a stage without filming it and prints every call the co-driver makes, with the time
     * and the distance, for choosing where a clip should start: `-Preel.scout=2` (or `2:NIGHT:FOG`).
     */
    @Test
    fun scout() {
        assumeTrue("only with -Preel=<dir> -Preel.scout=<stage>", enabled && scout.isNotEmpty())
        val p = scout.split(':')
        val stage = Stages.all[p[0].toInt()]
        val cond = if (p.size >= 3) Conditions(TimeOfDay.valueOf(p[1]), Weather.valueOf(p[2])) else stage.conditions
        val run = StageRun(stage, SEED, cond, Garage.cars[0])
        val bot = Bot(run)
        val navigator = AiNavigator(Personality.MARTA)
        run.startNow(); run.addTime(EXTRA_TIME)
        val out = StringBuilder()
        var guard = 120 * 900
        while (run.phase == Phase.RUNNING && guard-- > 0) {
            run.step(bot.drive()); navigator.update(run, StageRun.TICK)
            for (e in run.events) {
                if (e.type == EventType.PACE) out.appendLine("%.1f s  %.0f m  %s".format(run.elapsed, run.carS, PaceNotes.call(run.track, e.arg, e.value, run.speed, run.surface.grip)))
                else if (e.type != EventType.CABIN && e.type != EventType.CALLOUT) out.appendLine("%.1f s  %.0f m  [%s]".format(run.elapsed, run.carS, e.type.name))
            }
            run.events.clear()
        }
        File(dir, "scout-${scout.replace(':', '-')}.txt").writeText(out.toString())
    }

    @Test
    fun reel() {
        assumeTrue("only with -Preel=<dir>", enabled && scout.isEmpty())
        val out = File(dir, "clips").apply { mkdirs() }
        println(Stages.all.joinToString("\n") { "REEL stage ${it.index} ${it.name}: ${"%.0f".format(StageRun(it, SEED).track.let { t -> t.finishS - t.startS })} m, gold ${it.goldTime}, ${it.difficulty}" })
        for (clip in if (set == "tr") trClips else clips) {
            if (only.isNotEmpty() && only.none { clip.name.contains(it) }) continue
            val started = System.nanoTime()
            shoot(clip, out)
            println("REEL %-12s %.0f s".format(clip.name, (System.nanoTime() - started) / 1e9))
        }
    }

    private fun shoot(clip: Clip, out: File) {
        val stage = Stages.all[clip.stage]
        val cond = clip.conditions ?: stage.conditions
        val run = StageRun(stage, SEED, cond, Garage.cars[clip.car])
        val bot = Bot(run)
        val navigator = AiNavigator(Personality.MARTA)
        val renderers = clip.cams.map { cam ->
            WorldRenderer(gl).also {
                it.assets = { name -> File(modelsDir, name).takeIf { f -> f.isFile }?.inputStream() }
                it.onSurfaceCreated()
                it.carColor = clip.paint
                it.cameraMode = cam.mode
                it.setRun(run)
            }
        }
        val replay = StringBuilder()
        replay.appendLine("stage ${clip.stage} seed $SEED time ${cond.time.name} weather ${cond.weather.name} car ${clip.car} extra ${clip.extra}" +
            (clip.cams.firstOrNull { it.mode == CameraMode.PASSENGER }?.let { " view ${it.width}x${it.height}" } ?: ""))
        val frames = FrameState()
        var tick = 0

        val pending = ArrayList<String>()
        val calls = ArrayList<String>()
        fun step(input: DriverInput) {
            run.step(input)
            navigator.update(run, StageRun.TICK)
            replay.append(tick).append(' ').append("%.5f".format(input.steer)).append(' ')
                .append(if (input.throttle) 1 else 0).append(if (input.brake) 1 else 0).append(if (input.handbrake) 1 else 0).append('\n')
            tick++
            for (e in run.events) {
                if (e.type == EventType.PACE) {
                    calls += PaceNotes.call(run.track, e.arg, e.value, run.speed, run.surface.grip).replace(',', ';') +
                        "|" + noteTag(run.track, e.arg)
                } else pending += "${e.type.name}:${e.arg}:${"%.2f".format(e.value)}"
            }
            run.events.clear()
        }

        run.startNow()
        run.addTime(clip.extra)
        val target = clip.at(run.track)
        var guard = 120 * 900
        while (run.carS < target && run.phase == Phase.RUNNING && guard-- > 0) step(bot.drive())
        assertTrue("${clip.name}: did not reach $target (at ${run.carS}, ${run.phase})", run.carS >= target - 1f)

        val dt = 1f / FPS
        val ticks = (dt / StageRun.TICK + 0.5f).toInt()
        // A second of warm-up at a small size: the cameras settle, the dust and spray build up.
        repeat(FPS) {
            repeat(ticks) { step(bot.drive()) }
            frames.capture(run)
            for (r in renderers) { r.onResize(160, 90); r.draw(frames, dt) }
        }
        pending.clear(); calls.clear()
        replay.appendLine("clip $tick $ticks")

        val pipes = clip.cams.map { cam ->
            ProcessBuilder(
                "ffmpeg", "-y", "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "rgba", "-s", "${cam.width}x${cam.height}",
                "-r", "$FPS", "-i", "-", "-vf", "vflip", "-c:v", "libx264", "-preset", "medium", "-crf", "14", "-pix_fmt", "yuv420p",
                File(out, "${clip.name}_${cam.mode.name.lowercase()}.mp4").path,
            ).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.INHERIT).start()
        }
        val channels = pipes.map { Channels.newChannel(it.outputStream) }
        val csv = StringBuilder("frame,t,s,lat,speed,kmh,gear,rpm,throttle,brake,handbrake,slip,drift,surface,water,rain,door,airborne,elapsed,phase,events,call\n")
        val total = (clip.seconds * FPS).toInt()
        val buf = MemoryUtil.memAlloc(W * H * 4)
        try {
            for (f in 0 until total) {
                val t = f * dt
                var input = DriverInput()
                repeat(ticks) {
                    val bi = bot.drive()
                    input = DriverInput(bi.steer, bi.throttle, bi.brake, bi.handbrake)
                    clip.script?.invoke(t, run, input)
                    step(input)
                }
                frames.capture(run)
                for ((i, cam) in clip.cams.withIndex()) {
                    val r = renderers[i]
                    r.onResize(cam.width, cam.height)
                    r.draw(frames, dt)
                    assertEquals("GL error in ${clip.name}", Gl.NO_ERROR, gl.getError())
                    glFinish()
                    buf.clear()
                    glPixelStorei(GL_PACK_ALIGNMENT, 1)
                    glReadPixels(0, 0, cam.width, cam.height, GL_RGBA, GL_UNSIGNED_BYTE, buf)
                    buf.limit(cam.width * cam.height * 4)
                    while (buf.hasRemaining()) channels[i].write(buf)
                }
                csv.append(f).append(',').append("%.4f".format(t)).append(',')
                    .append("%.2f,%.2f,%.3f,%d,%d,%.4f,%d,%d,%d,%.3f,%.3f,%s,%d,%.3f,%d,%d,%.3f,%s,".format(
                        run.carS, run.carLat, run.speed, com.pacenote.core.game.Readout.kmh(run.speed), run.gear, run.rpm,
                        if (input.throttle) 1 else 0, if (input.brake) 1 else 0, if (run.handbrake) 1 else 0,
                        run.slip, run.driftAngle, run.surface.name, if (run.inWater) 1 else 0, run.rain,
                        if (run.doorOpen) 1 else 0, if (run.airborne) 1 else 0, run.elapsed, run.phase.name,
                    ))
                    .append(pending.joinToString(" ")).append(',').append(calls.joinToString(" / ")).append('\n')
                pending.clear(); calls.clear()
            }
        } finally {
            MemoryUtil.memFree(buf)
            for (p in pipes) p.outputStream.close()
            for (p in pipes) assertEquals("ffmpeg failed for ${clip.name}", 0, p.waitFor())
            for (r in renderers) r.setRun(null)
        }
        val result = run.result
        csv.append("# stage ${stage.name}; result ${result?.outcome} total ${result?.totalTime} medal ${result?.medal}; elapsed ${run.elapsed}; gold ${stage.goldTime}\n")
        File(out, "${clip.name}.csv").writeText(csv.toString())
        File(out, "${clip.name}.replay").writeText(replay.toString())
    }

    /** A short machine tag for a note: kind, side and grade, for the captions. */
    private fun noteTag(track: Track, index: Int): String {
        val n = track.notes[index]
        return "${n.kind.name}:${n.side.name}:${n.grade}"
    }

    companion object {
        const val W = 1080
        const val H = 1920
        const val FPS = 30
        const val SEED = 1L
        const val EXTRA_TIME = 600f
        private val dir: String? = System.getProperty("reel.dir")?.takeIf { it.isNotBlank() }
        private val enabled = dir != null
        /** Which list of clips: the first reel's, or `tr` for the Turkish series. */
        private val set = System.getProperty("reel.set", "")
        private val scout = System.getProperty("reel.scout", "")
        private val only = System.getProperty("reel.only", "").split(',').map { it.trim() }.filter { it.isNotEmpty() }
        private val modelsDir = File(System.getProperty("models.dir", "../app/src/main/assets/models"))
        private lateinit var context: OffscreenContext
        private lateinit var gl: LwjglGl

        @BeforeClass
        @JvmStatic
        fun setUp() {
            if (!enabled) return
            context = OffscreenContext(W, H)
            println("GL: " + context.description)
            gl = LwjglGl()
        }

        @AfterClass
        @JvmStatic
        fun tearDown() {
            if (enabled) context.close()
        }
    }
}
