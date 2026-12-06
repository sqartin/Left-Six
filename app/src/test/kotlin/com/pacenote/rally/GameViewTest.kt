package com.pacenote.rally

import android.os.SystemClock
import android.view.KeyEvent
import org.junit.Assert.assertFalse
import android.view.MotionEvent
import com.pacenote.core.game.Callout
import com.pacenote.core.game.Phase
import com.pacenote.core.session.Session
import com.pacenote.rally.game.GameView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GameViewTest {

    private val context = RuntimeEnvironment.getApplication()
    private val frame = 1f / 60f

    private fun splitGame(stage: Int = 0, width: Int = 2400, height: Int = 1080): GameView {
        val session = Session.both { 7L }
        session.selectStage(stage)
        session.start()
        return GameView(context).also {
            it.session = session
            Screens.size(it, width, height)
        }
    }

    private fun GameView.run(seconds: Float) = repeat((seconds / frame).toInt()) { advance(frame) }

    private fun GameView.touch(action: Int, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now, action, x, y, 0)
        dispatchTouchEvent(event)
        event.recycle()
    }

    /** The gas pad is the right-hand column of the driver's part of the screen. */
    private fun GameView.holdGas() {
        val driverRight = if (session!!.navigates) width * 0.58f else width.toFloat()
        touch(MotionEvent.ACTION_DOWN, driverRight - 80f, height - 100f)
    }

    @Test
    fun `holding the gas pad drives the car off the line`() {
        val view = splitGame()
        view.holdGas()

        view.run(5f)

        val run = view.session!!.run!!
        assertEquals(Phase.RUNNING, run.phase)
        assertTrue("car should be moving, speed was ${run.speed}", run.speed > 10f)
    }

    @Test
    fun `lifting off the gas lets the car slow down`() {
        val view = splitGame()
        view.holdGas()
        view.run(5f)
        val fast = view.session!!.run!!.speed

        view.touch(MotionEvent.ACTION_UP, 0f, 0f)
        view.run(1.5f)

        assertTrue(view.session!!.run!!.speed < fast)
    }

    @Test
    fun `a tap on the navigator's row puts the call on the driver's screen`() {
        val view = splitGame()
        view.run(3.2f)
        val pad = view.navigator.pad

        view.touch(MotionEvent.ACTION_DOWN, pad.leftOf(com.pacenote.core.input.NavigatorPad.Action.RIGHT) + 20f, pad.top + 20f)
        view.run(0.1f)

        assertEquals(Callout.RIGHT, view.session!!.run!!.callout)
    }

    @Test
    fun `a tap on the navigator's side never steers the car`() {
        val view = splitGame()
        view.run(3.2f)
        val pad = view.navigator.pad

        view.touch(MotionEvent.ACTION_DOWN, pad.leftOf(com.pacenote.core.input.NavigatorPad.Action.LEFT) + 20f, pad.top - 300f)
        view.run(0.5f)

        assertEquals(0f, view.session!!.run!!.speed, 0f)
        assertNull(view.session!!.run!!.callout)
    }

    @Test
    fun `the pause button asks for a pause instead of pressing a pedal`() {
        val view = splitGame()
        var asked = 0
        view.onPauseRequested = { asked++ }
        view.run(3.2f)

        view.touch(MotionEvent.ACTION_DOWN, view.hud.pauseRect.centerX(), view.hud.pauseRect.centerY())
        view.run(1f)

        assertEquals(1, asked)
        assertEquals(0f, view.session!!.run!!.speed, 0f)
    }

    @Test
    fun `sliding a thumb on the left steers, and letting go centres the wheel`() {
        val view = splitGame()
        view.run(4f)
        view.touch(MotionEvent.ACTION_DOWN, 300f, 800f)
        view.touch(MotionEvent.ACTION_MOVE, 300f + view.hud.pad.steerRange, 800f)
        assertEquals(1f, view.hud.pad.input.steer, 0.001f)

        view.touch(MotionEvent.ACTION_UP, 300f, 800f)
        assertEquals(0f, view.hud.pad.input.steer, 0f)
    }

    @Test
    fun `the handbrake pad pulls the handbrake`() {
        val view = splitGame()
        view.onKeyDown(KeyEvent.KEYCODE_SPACE, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SPACE))
        assertTrue(view.hud.pad.input.handbrake)
        view.onKeyUp(KeyEvent.KEYCODE_SPACE, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SPACE))
        assertFalse(view.hud.pad.input.handbrake)
    }

    @Test
    fun `the navigator's wiper button turns the wipers on for the driver`() {
        val view = splitGame()
        view.run(4f)
        assertFalse(view.session!!.run!!.wipers)

        view.onKeyDown(KeyEvent.KEYCODE_1, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_1))
        view.run(0.2f)

        assertTrue(view.session!!.run!!.wipers)
    }

    @Test
    fun `the camera button asks for the other camera and does not steer`() {
        val view = splitGame()
        var asked = 0
        view.onCameraRequested = { asked++ }
        view.touch(MotionEvent.ACTION_DOWN, view.hud.cameraRect.centerX(), view.hud.cameraRect.centerY())
        assertEquals(1, asked)
        assertEquals(0f, view.hud.pad.input.steer, 0f)
    }

    @Test
    fun `renders every stage in split screen`() {
        for (stage in 0..2) {
            val view = splitGame(stage)
            Screens.save(view, "split-stage${stage + 1}-countdown")
            view.holdGas()
            view.run(9f)
            view.session!!.callout(Callout.LEFT)
            view.session!!.flare()
            view.run(0.4f)
            val shot = Screens.save(view, "split-stage${stage + 1}-running")
            assertNotEquals("the navigator's half should not be blank", shot.getPixel(1500, 300), shot.getPixel(2300, 1000))
        }
    }

    @Test
    fun `renders on a small 16 by 9 phone`() {
        val view = splitGame(stage = 2, width = 1280, height = 720)
        view.holdGas()
        view.run(7f)
        view.session!!.callout(Callout.BRAKE)
        view.run(0.3f)
        Screens.save(view, "split-small-phone")
    }

    @Test
    fun `mud on the glass and an open door show on the driver's side`() {
        val view = splitGame(stage = 2)
        view.run(4f)
        val run = view.session!!.run as com.pacenote.core.game.StageRun
        run.mess(mud = 0.8f, door = true)
        view.run(0.3f)
        assertTrue(run.mud > 0.5f)
        assertTrue(run.doorOpen)
        Screens.save(view, "both-seats-mud-and-door")
    }
}
