package com.pacenote.rally

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import com.pacenote.core.game.Conditions
import com.pacenote.core.game.DriverInput
import com.pacenote.core.game.Garage
import com.pacenote.core.game.StageRun
import com.pacenote.core.game.Stages
import com.pacenote.core.game.TimeOfDay
import com.pacenote.core.game.Weather
import com.pacenote.core.nav.AiNavigator
import com.pacenote.core.nav.Personality
import com.pacenote.rally.game.DriverHud
import com.pacenote.rally.game.NavigatorRenderer
import com.pacenote.rally.game.Type
import com.pacenote.rally.game.Words
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs

/**
 * The navigator's tablet for the store's promo reel (`store/reels/`). The render module's
 * `ReelTest` drives a stage with a bot and writes each tick's input to `<clip>.replay`; this
 * replays the same run (the simulation is deterministic) with the same computer navigator and
 * draws the real passenger-seat tablet over a transparent background, frame by frame at 30 fps,
 * into `<clip>_tablet/0000.png`, ready to be laid over that clip's passenger-seat footage.
 *
 * Only runs when asked: `gradle :app:testDebugUnitTest --tests '*ReelTabletTest*' -Preel=<dir>`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReelTabletTest {

    private val dir = System.getProperty("reel.dir")?.takeIf { it.isNotBlank() }

    @Test
    fun tablets() {
        assumeTrue("only with -Preel=<dir>", dir != null)
        val clips = File(dir!!, "clips")
        val replays = clips.listFiles { f -> f.name.endsWith(".replay") }.orEmpty().sortedBy { it.name }
        for (file in replays) {
            val name = file.name.removeSuffix(".replay")
            // Only the clips filmed from the passenger seat get a tablet.
            if (!File(clips, "${name}_passenger.mp4").isFile) continue
            // Already drawn for this very run: nothing to do.
            val done = File(clips, "${name}_tablet/0000.png")
            if (done.isFile && done.lastModified() > file.lastModified()) continue
            replay(file, File(clips, "$name.csv"), File(clips, "${name}_tablet"))
        }
    }

    private fun replay(file: File, csv: File, out: File) {
        val lines = file.readLines()
        val head = lines[0].split(' ')
        fun arg(key: String) = head[head.indexOf(key) + 1]
        val run = StageRun(
            Stages.all[arg("stage").toInt()], arg("seed").toLong(),
            Conditions(TimeOfDay.valueOf(arg("time")), Weather.valueOf(arg("weather"))), Garage.cars[arg("car").toInt()],
        )
        val navigator = AiNavigator(Personality.MARTA)
        run.startNow()
        run.addTime(arg("extra").toFloat())
        val clipLine = lines.first { it.startsWith("clip ") }.split(' ')
        val clipTick = clipLine[1].toInt()
        val perFrame = clipLine[2].toInt()
        val expected = csv.readLines().drop(1).filter { !it.startsWith("#") }.map { it.split(',')[2].toFloat() }

        val context = RuntimeEnvironment.getApplication()
        val nav = NavigatorRenderer(Type(context), Words(context))
        nav.seat = true
        nav.worldBehind = true
        // Footage filmed for a whole phone held sideways ("view 1080x486" in the replay) gets the
        // whole screen, uncropped; the square-ish half of a split screen gets the middle of it.
        val view = head.indexOf("view").takeIf { it >= 0 }?.let { head[it + 1].split('x').map { n -> n.toInt() } }
        val whole = view != null && view[0].toFloat() / view[1] > 1.5f
        val height = if (whole) PHONE_HEIGHT else HEIGHT
        val area = RectF(0f, 0f, WIDE.toFloat(), height.toFloat())
        nav.layout(area)
        val bitmap = Bitmap.createBitmap(WIDE, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        out.mkdirs()
        out.listFiles()?.forEach { it.delete() }
        // A whole phone also gets the other phone: the driver's clock, pedals and steering buttons,
        // to lay over the footage from the driver's seat (`<clip>_hud/`).
        val hud = if (whole) DriverHud(Type(context), Words(context)).also { it.layout(area); it.newRun() } else null
        val hudOut = File(out.parentFile, out.name.removeSuffix("_tablet") + "_hud")
        val hudBitmap = if (whole) Bitmap.createBitmap(WIDE, height, Bitmap.Config.ARGB_8888) else null
        val hudCanvas = hudBitmap?.let { Canvas(it) }
        if (whole) { hudOut.mkdirs(); hudOut.listFiles()?.forEach { it.delete() } }

        val input = DriverInput()
        var frame = 0
        var worst = 0f
        for (line in lines) {
            if (line.startsWith("stage ") || line.startsWith("clip ")) continue
            val p = line.split(' ')
            val tick = p[0].toInt()
            input.steer = p[1].toFloat()
            input.throttle = p[2][0] == '1'; input.brake = p[2][1] == '1'; input.handbrake = p[2][2] == '1'
            run.step(input)
            navigator.update(run, StageRun.TICK)
            if (hud != null) for (e in run.events) hud.onEvent(e)
            run.events.clear()
            if (hud != null && tick >= clipTick - 60 * perFrame && (tick - clipTick + 1) % perFrame == 0) {
                hudBitmap!!.eraseColor(0)
                hud.draw(hudCanvas!!, area, run, 1f / 30f, showPause = true)
                if (tick >= clipTick) {
                    val small = Bitmap.createScaledBitmap(hudBitmap, view!![0], view[1], true)
                    File(hudOut, "%04d.png".format(frame)).outputStream().use { small.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
            }
            if (tick >= clipTick && (tick - clipTick + 1) % perFrame == 0) {
                // Before the clip the tablet is drawn too (unsaved), so its own motion has settled.
                bitmap.eraseColor(0)
                nav.draw(canvas, area, run, 1f / 30f, showPause = false)
                if (frame < expected.size) worst = maxOf(worst, abs(expected[frame] - run.carS))
                val crop = if (whole) Bitmap.createScaledBitmap(bitmap, view!![0], view[1], true) else Bitmap.createBitmap(bitmap, (WIDE - CROP) / 2, 0, CROP, HEIGHT)
                File(out, "%04d.png".format(frame)).outputStream().use { crop.compress(Bitmap.CompressFormat.PNG, 100, it) }
                frame++
            } else if (tick >= clipTick - 60 * perFrame && (tick + 1) % perFrame == 0) {
                nav.draw(canvas, area, run, 1f / 30f, showPause = false)
            }
        }
        println("REEL tablet ${out.name}: $frame frames, worst drift from the footage ${"%.3f".format(worst)} m")
        assertTrue("the replay drifted from the footage by $worst m", worst < 0.5f)
    }

    private companion object {
        /** The layout is drawn as on a wide phone; the middle [CROP] pixels, the tablet, are kept. */
        const val WIDE = 2400
        const val HEIGHT = 960
        const val CROP = 1080
        /** A 20:9 phone, for the clips that show the whole screen. */
        const val PHONE_HEIGHT = 1080
    }
}
