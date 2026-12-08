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
import com.pacenote.core.track.NoteKind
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

    @Test
    fun reel() {
        assumeTrue("only with -Preel=<dir>", enabled)
        val out = File(dir, "clips").apply { mkdirs() }
        for (clip in clips) {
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
        replay.appendLine("stage ${clip.stage} seed $SEED time ${cond.time.name} weather ${cond.weather.name} car ${clip.car} extra $EXTRA_TIME")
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
        run.addTime(EXTRA_TIME)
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
        /** Seconds put on the clock at the start, so the bot never runs out of time on the way to a clip. */
        const val EXTRA_TIME = 600f
        private val dir: String? = System.getProperty("reel.dir")?.takeIf { it.isNotBlank() }
        private val enabled = dir != null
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
