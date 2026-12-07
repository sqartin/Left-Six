package com.pacenote.rally

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import com.pacenote.core.game.Phase
import com.pacenote.core.game.SplitBoard
import com.pacenote.core.game.StageRun
import com.pacenote.core.nav.Personality
import com.pacenote.core.session.Session
import com.pacenote.core.sim.EventType
import com.pacenote.core.sim.GameEvent
import com.pacenote.rally.game.GameView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The moments of a stage on the driver's screen: the start, the splits, a hit, the finish. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RaceMomentsTest {

    private val context = RuntimeEnvironment.getApplication()
    private val frame = 1f / 60f
    private val memory = context.getSharedPreferences("race_memory", Context.MODE_PRIVATE)

    private fun solo(stage: Int = 0): GameView {
        val session = Session.solo(Personality.entries[0]) { 7L }
        session.selectStage(stage)
        session.start()
        return GameView(context).also {
            it.session = session
            Screens.size(it, 2400, 1080)
        }
    }

    private fun GameView.run(seconds: Float) = repeat((seconds / frame).toInt()) { advance(frame) }

    private val GameView.real get() = session!!.run as StageRun

    /** Saves the HUD over a plain road-grey frame, closer to how it sits over the 3D view. */
    private fun saveOverRoad(view: GameView, name: String) {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(0xFF5B6670.toInt())
        view.draw(canvas)
        val dir = File(System.getProperty("screens.dir") ?: "build/screens").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Draws a frame and throws it away, so the next saved frame shows only the time since. */
    private fun flush(view: GameView) {
        view.draw(Canvas(Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)))
    }

    @Test
    fun `the first stage on a device says what the pads do, once`() {
        memory.edit().clear().commit()
        val view = solo()
        view.run(1.2f)
        assertTrue(view.hud.firstRun)
        saveOverRoad(view, "moment-countdown")
        view.run(2.5f)
        assertEquals(Phase.RUNNING, view.real.phase)
        saveOverRoad(view, "moment-go")
        assertTrue("remembered", memory.getBoolean("hints_seen", false))
        val again = solo()
        again.run(0.1f)
        assertFalse(again.hud.firstRun)
    }

    @Test
    fun `a checkpoint shows the gap to the best run and a faster finish becomes the best`() {
        val key = "splits_0_${Session.solo(Personality.entries[0]) { 7L }.let { it.selectStage(0); it.start(); it.run!!.car.name }}"
        memory.edit().clear().putBoolean("hints_seen", true).putString(key, "500.0;300.0,400.0,450.0").commit()
        val view = solo()
        view.run(3.5f)
        val run = view.real
        assertEquals(Phase.RUNNING, run.phase)
        flush(view)

        run.placeAt(run.track.checkpoints[0].s - 3f, 0f, 15f)
        view.run(0.5f)
        val split = view.hud.splitShown
        assertNotNull(split)
        assertTrue("well up on a 300 s split: $split", split!!.startsWith("-"))
        saveOverRoad(view, "moment-split")

        run.placeAt(run.track.finishS - 3f, 0f, 15f)
        view.run(0.5f)
        assertEquals(Phase.ENDED, run.phase)
        assertNotNull(view.hud.finishShown)
        saveOverRoad(view, "moment-finish")
        val stored = SplitBoard.decode(memory.getString(key, null))
        assertTrue("new best stored: ${stored.total}", stored.total!! < 500f)
        assertEquals(run.checkpointsPassed, stored.splits.size)

        // A retry is a new run: the banner goes.
        view.session!!.retry()
        view.run(0.1f)
        assertNull(view.hud.finishShown)
    }

    @Test
    fun `a hard hit flashes the screen and damage cracks the glass`() {
        memory.edit().clear().putBoolean("hints_seen", true).commit()
        val view = solo()
        view.run(4f)
        val hurt = StageRun::class.java.getDeclaredField("hurt").apply { isAccessible = true }
        hurt.setFloat(view.real, 62f)
        flush(view)
        view.hud.onEvent(GameEvent(EventType.IMPACT, value = 0.9f))
        view.run(frame * 2)
        saveOverRoad(view, "moment-impact")
        flush(view)
        view.run(1.5f)
        saveOverRoad(view, "moment-cracked")
    }
}
