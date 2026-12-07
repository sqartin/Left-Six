package com.pacenote.rally

import android.os.SystemClock
import android.view.KeyEvent
import org.junit.Assert.assertFalse
import android.view.MotionEvent
import com.pacenote.core.game.Callout
import com.pacenote.core.game.Hold
import com.pacenote.core.game.StageRun
import com.pacenote.core.input.DriverPad
import com.pacenote.core.input.NavigatorPad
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

    /** Sends one multi-touch event: [action] for pointer [index] of [points] (id to x, y). */
    private fun GameView.multi(action: Int, index: Int, vararg points: Triple<Int, Float, Float>) {
        val now = SystemClock.uptimeMillis()
        val props = Array(points.size) { MotionEvent.PointerProperties().apply { id = points[it].first; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val coords = Array(points.size) { MotionEvent.PointerCoords().apply { x = points[it].second; y = points[it].third; pressure = 1f; size = 1f } }
        val masked = if (action == MotionEvent.ACTION_MOVE) action else action or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        val event = MotionEvent.obtain(now, now, masked, points.size, props, coords, 0, 0, 1f, 1f, 0, 0, 0, 0)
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
        view.hud.steering = DriverPad.Steering.SLIDE
        view.run(4f)
        view.touch(MotionEvent.ACTION_DOWN, 300f, 800f)
        view.touch(MotionEvent.ACTION_MOVE, 300f + view.hud.pad.steerRange, 800f)
        assertEquals(1f, view.hud.pad.input.steer, 0.001f)

        view.touch(MotionEvent.ACTION_UP, 300f, 800f)
        assertEquals(0f, view.hud.pad.input.steer, 0f)
    }

    @Test
    fun `the steering buttons wind the wheel on while held, with the gas held too, and centre it when let go`() {
        val view = splitGame()
        assertEquals("buttons by default", DriverPad.Steering.BUTTONS, view.hud.steering)
        view.run(3.5f)
        val gas = Triple(0, view.driverArea.right - 80f, view.height - 100f)
        val right = Triple(1, view.hud.steerRight.centerX(), view.hud.steerRight.centerY())
        view.multi(MotionEvent.ACTION_DOWN, 0, gas)
        view.run(2f)
        view.multi(MotionEvent.ACTION_POINTER_DOWN, 1, gas, right)
        assertEquals("pressing does not jump the wheel", 0f, view.hud.pad.input.steer, 0.05f)

        view.run(0.25f)
        val part = view.hud.pad.input.steer
        assertTrue("a quarter second at Normal is about two thirds of the lock, was $part", part in 0.5f..0.75f)
        assertTrue(view.hud.pad.input.throttle)
        Screens.save(view, "driver-steer-right-held")
        view.run(0.5f)
        assertEquals(1f, view.hud.pad.input.steer, 0f)
        assertTrue("the car's own wheel follows", view.session!!.run!!.steer > 0.2f)

        // Lift the steering thumb only: the gas stays, the wheel comes back.
        view.multi(MotionEvent.ACTION_POINTER_UP, 1, gas, right)
        assertTrue(view.hud.pad.input.throttle)
        view.run(0.5f)
        assertEquals(0f, view.hud.pad.input.steer, 0f)
    }

    @Test
    fun `Left and Right turn the car opposite ways, and both together keep it straight`() {
        fun yawAfter(vararg buttons: Boolean): Float {
            val view = splitGame()
            view.run(3.5f)
            val points = ArrayList<Triple<Int, Float, Float>>()
            points += Triple(0, view.driverArea.right - 80f, view.height - 100f)
            view.multi(MotionEvent.ACTION_DOWN, 0, *points.toTypedArray())
            view.run(2f)
            for ((i, isRight) in buttons.withIndex()) {
                val rect = if (isRight) view.hud.steerRight else view.hud.steerLeft
                points += Triple(i + 1, rect.centerX(), rect.centerY())
                view.multi(MotionEvent.ACTION_POINTER_DOWN, points.lastIndex, *points.toTypedArray())
            }
            view.run(0.6f)
            if (buttons.size == 2) assertEquals(0f, view.hud.pad.input.steer, 0f)
            return view.session!!.run!!.yawRate
        }
        val left = yawAfter(false)
        val right = yawAfter(true)
        val both = yawAfter(false, true)
        assertTrue("left $left and right $right should turn opposite ways", left * right < 0f)
        assertTrue("both held $both should be straighter", kotlin.math.abs(both) < kotlin.math.abs(right) * 0.3f)
    }

    @Test
    fun `a quick tap on a steering button is a small correction`() {
        val view = splitGame()
        view.run(3.5f)
        val left = view.hud.steerLeft
        view.touch(MotionEvent.ACTION_DOWN, left.centerX(), left.centerY())
        view.touch(MotionEvent.ACTION_UP, left.centerX(), left.centerY())
        var most = 0f
        repeat(30) {
            view.advance(frame)
            most = minOf(most, view.hud.pad.input.steer)
        }
        assertTrue("a tap gave $most", most < -0.1f && most > -0.35f)
        assertEquals(0f, view.hud.pad.input.steer, 0f)
    }

    @Test
    fun `the sensitivity sets how fast the buttons wind and how long the slide is`() {
        val gentle = splitGame().also { it.hud.sensitivity = DriverPad.Sensitivity.VERY_GENTLE }
        val quick = splitGame().also { it.hud.sensitivity = DriverPad.Sensitivity.VERY_QUICK }
        for (v in listOf(gentle, quick)) {
            v.run(3.5f)
            v.touch(MotionEvent.ACTION_DOWN, v.hud.steerRight.centerX(), v.hud.steerRight.centerY())
            v.run(0.2f)
        }
        assertEquals(1.2f * 0.2f, gentle.hud.pad.input.steer, 0.03f)
        assertEquals(4.6f * 0.2f, quick.hud.pad.input.steer, 0.03f)

        assertEquals(gentle.driverArea.width() * 0.25f, gentle.hud.pad.steerRange, 1f)
        assertEquals(quick.driverArea.width() * 0.08f, quick.hud.pad.steerRange, 1f)
    }

    @Test
    fun `the steering buttons on a phone of its own leave the road clear`() {
        val session = Session.solo(com.pacenote.core.nav.Personality.entries[0]) { 7L }
        session.selectStage(0)
        session.start()
        val view = GameView(context).also {
            it.session = session
            Screens.size(it, 2400, 1080)
        }
        view.run(3.5f)
        Screens.save(view, "driver-buttons")
        val l = view.hud.steerLeft
        val r = view.hud.steerRight
        // Thumb sized: at least 7 mm on a 2400 x 1080 phone (about 400 dpi, so 110 px).
        assertTrue(l.width() > 110f && l.height() > 110f)
        assertTrue("side by side", r.left > l.right)
        assertTrue("bottom left", l.left < 100f && l.bottom > 1000f)
        assertTrue("the buttons take under 22% of the width, ${r.right}", r.right < 2400f * 0.22f)

        val gas = Triple(0, view.width - 80f, view.height - 100f)
        val leftThumb = Triple(1, l.centerX(), l.centerY())
        view.multi(MotionEvent.ACTION_DOWN, 0, gas)
        view.multi(MotionEvent.ACTION_POINTER_DOWN, 1, gas, leftThumb)
        view.run(0.3f)
        Screens.save(view, "driver-buttons-left-held")
        assertTrue(view.hud.pad.input.steer < -0.3f)
    }

    @Test
    fun `the handbrake pad pulls the handbrake`() {
        val view = splitGame()
        view.onKeyDown(KeyEvent.KEYCODE_SPACE, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SPACE))
        assertTrue(view.hud.pad.input.handbrake)
        view.onKeyUp(KeyEvent.KEYCODE_SPACE, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SPACE))
        assertFalse(view.hud.pad.input.handbrake)
    }

    private fun GameView.key(code: Int, down: Boolean) {
        val event = KeyEvent(if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP, code)
        if (down) onKeyDown(code, event) else onKeyUp(code, event)
    }

    private val GameView.real get() = session!!.run as StageRun

    @Test
    fun `the wiper key runs the wipers while it is held`() {
        val view = splitGame()
        view.run(4f)
        assertFalse(view.real.wipers)

        view.key(KeyEvent.KEYCODE_1, true)
        view.run(2f)
        assertTrue(view.real.wipers)
        assertTrue(view.real.isHeld(Hold.WIPERS))

        view.key(KeyEvent.KEYCODE_1, false)
        assertFalse(view.real.isHeld(Hold.WIPERS))
        view.run(StageRun.WIPER_STROKE + 0.1f)
        assertFalse("parked once the sweep is done", view.real.wipers)
    }

    @Test
    fun `the grip and door keys hold while down`() {
        val view = splitGame()
        view.run(4f)
        view.real.mess(door = true)

        view.key(KeyEvent.KEYCODE_G, true)
        view.run(0.1f)
        assertTrue(view.real.tabletHeld)
        view.key(KeyEvent.KEYCODE_2, true)
        view.run(0.4f)
        assertFalse("the door hand is off the tablet", view.real.tabletHeld)
        assertTrue(view.real.doorOpen)
        view.run(0.5f)
        assertFalse(view.real.doorOpen)
        view.key(KeyEvent.KEYCODE_2, false)
        view.run(0.1f)
        assertTrue(view.real.tabletHeld)
        view.key(KeyEvent.KEYCODE_G, false)
        assertFalse(view.real.isHeld(Hold.TABLET))
    }

    /** A second finger going down or up while [first] stays where it is. */
    private fun GameView.secondFinger(action: Int, first: Pair<Float, Float>, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0 }, MotionEvent.PointerProperties().apply { id = 1 })
        val coords = arrayOf(
            MotionEvent.PointerCoords().apply { this.x = first.first; this.y = first.second; pressure = 1f; size = 1f },
            MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = 1f; size = 1f },
        )
        val event = MotionEvent.obtain(now, now, action or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, props, coords, 0, 0, 1f, 1f, 0, 0, 0, 0)
        dispatchTouchEvent(event)
        event.recycle()
    }

    @Test
    fun `a thumb on the grip holds the tablet while another finger calls`() {
        val view = splitGame()
        view.run(3.2f)
        val grip = view.navigator.gripRect
        val thumb = grip.centerX() to grip.centerY()
        val pad = view.navigator.pad
        val callX = pad.leftOf(NavigatorPad.Action.LEFT) + 20f

        view.touch(MotionEvent.ACTION_DOWN, thumb.first, thumb.second)
        view.run(0.1f)
        assertTrue(view.real.tabletHeld)
        assertTrue(view.navigator.isShownHeld(Hold.TABLET))

        view.secondFinger(MotionEvent.ACTION_POINTER_DOWN, thumb, callX, pad.top + 20f)
        view.run(0.1f)
        assertEquals(Callout.LEFT, view.real.callout)
        view.secondFinger(MotionEvent.ACTION_POINTER_UP, thumb, callX, pad.top + 20f)
        view.run(0.1f)
        assertTrue("lifting the other finger leaves the grip held", view.real.tabletHeld)
        Screens.save(view, "navigator-grip-held")

        view.touch(MotionEvent.ACTION_UP, thumb.first, thumb.second)
        view.run(0.05f)
        assertFalse(view.real.isHeld(Hold.TABLET))
        assertFalse(view.navigator.isShownHeld(Hold.TABLET))
    }

    @Test
    fun `the wiper and door switches are held with a finger, and the door shows its pull`() {
        val view = splitGame()
        view.run(3.5f)
        view.real.mess(mud = 0.8f, door = true)
        val wipers = view.navigator.rectOf(Hold.WIPERS)
        val door = view.navigator.rectOf(Hold.DOOR)

        view.touch(MotionEvent.ACTION_DOWN, wipers.centerX(), wipers.centerY())
        view.run(0.3f)
        assertTrue(view.real.wipers)
        view.touch(MotionEvent.ACTION_UP, wipers.centerX(), wipers.centerY())
        view.run(StageRun.WIPER_STROKE + 0.1f)
        assertFalse(view.real.wipers)

        view.touch(MotionEvent.ACTION_DOWN, door.centerX(), door.centerY())
        view.run(0.4f)
        assertTrue(view.real.doorOpen)
        assertTrue("pull ${view.real.doorPull}", view.real.doorPull in 0.3f..0.7f)
        Screens.save(view, "navigator-pulling-door")
        // Let go early and the pull is lost.
        view.touch(MotionEvent.ACTION_UP, door.centerX(), door.centerY())
        view.run(0.05f)
        assertEquals(0f, view.real.doorPull, 0f)
        assertTrue(view.real.doorOpen)

        view.touch(MotionEvent.ACTION_DOWN, door.centerX(), door.centerY())
        view.run(StageRun.DOOR_HOLD_SECONDS + 0.1f)
        assertFalse(view.real.doorOpen)
        view.touch(MotionEvent.ACTION_CANCEL, door.centerX(), door.centerY())
        view.run(0.05f)
        for (h in Hold.entries) assertFalse(view.real.isHeld(h))
    }

    @Test
    fun `a pause or a new session lets go of everything`() {
        val view = splitGame()
        view.run(3.5f)
        val grip = view.navigator.gripRect
        view.touch(MotionEvent.ACTION_DOWN, grip.centerX(), grip.centerY())
        view.key(KeyEvent.KEYCODE_1, true)
        view.run(0.1f)
        assertTrue(view.real.isHeld(Hold.TABLET) && view.real.isHeld(Hold.WIPERS))

        view.session!!.setPaused(true)
        view.run(0.1f)
        assertFalse(view.real.isHeld(Hold.TABLET))
        assertFalse(view.real.isHeld(Hold.WIPERS))
        view.session!!.setPaused(false)
        view.run(0.1f)
        assertTrue("still pressed when play resumes, so held again", view.real.isHeld(Hold.TABLET))

        val old = view.real
        view.session = Session.both { 9L }.also { it.start() }
        assertFalse(old.isHeld(Hold.TABLET))
        assertFalse(old.isHeld(Hold.WIPERS))
        view.run(0.1f)
        assertFalse(view.real.isHeld(Hold.TABLET))
    }

    @Test
    fun `a loose tablet on a rough road jitters, slides and is warned about`() {
        val view = splitGame(stage = 0)
        view.holdGas()
        view.run(4f)
        val run = view.real
        var ticks = 0
        while (run.tabletSlide < 0.45f && !run.tabletDown && ticks++ < 60 * 60) view.advance(frame)
        assertTrue("slid ${run.tabletSlide}", run.tabletSlide >= 0.45f)
        assertFalse(run.tabletHeld)
        Screens.save(view, "navigator-tablet-sliding")
    }

    @Test
    fun `the minimal driver's readouts leave out the full speed readout and progress`() {
        val full = splitGame().also { it.hud.minimal = false }
        val minimal = splitGame().also { it.hud.minimal = true }
        for (v in listOf(full, minimal)) {
            v.holdGas()
            v.run(6f)
        }
        val a = Screens.save(full, "driver-hud-full")
        val b = Screens.save(minimal, "driver-hud-minimal")
        // The speed readout sits in the middle of the driver's half, low down.
        val cx = (full.driverArea.centerX()).toInt()
        val y0 = (full.driverArea.bottom - full.driverArea.height() * 0.2f).toInt()
        var differ = 0
        for (x in cx - 60..cx + 60 step 4) for (y in y0..(full.driverArea.bottom - 10).toInt() step 4) if (a.getPixel(x, y) != b.getPixel(x, y)) differ++
        assertTrue("only $differ pixels differ where the speed is shown", differ > 20)
        // The clock and the pedals stay.
        assertEquals(a.getPixel(30, 30), b.getPixel(30, 30))
    }

    @Test
    fun `the driver has the one camera, no camera button, and C is not a key of the game`() {
        val view = splitGame()
        view.run(3.2f)
        assertFalse(view.onKeyDown(KeyEvent.KEYCODE_C, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_C)))
        // Next to pause, where the camera button was, a tap is just steering.
        val pause = view.hud.pauseRect
        view.touch(MotionEvent.ACTION_DOWN, pause.left - pause.width(), pause.centerY())
        view.run(0.1f)
        assertFalse(view.session!!.run!!.paused)
    }

    // --- the navigator's own phone: the passenger seat ------------------------------------------

    /** A driving host and a navigating client joined in memory; the view shows the client's phone. */
    private inner class TwoPhones(stage: Int = 0) {
        private val ends = com.pacenote.core.net.LocalLink.pair()
        val driver = Session.host(ends.first, "Ada") { 11L }
        val navigator = Session.client(ends.second, "Bo")
        val view = GameView(context)
        /** The driving phone's own screen, if a test wants it; it then steps the driver. */
        var driverView: GameView? = null
            set(value) {
                field = value
                value?.session = driver
                if (value != null) Screens.size(value, 2400, 1080)
            }

        init {
            repeat(6) { both() }
            driver.selectStage(stage)
            navigator.setReady(true)
            repeat(6) { both() }
            driver.start()
            // The navigator's phone hears of the start on its own first frame, through the view.
            repeat(3) { driver.update(frame, com.pacenote.core.game.DriverInput()) }
            view.session = navigator
            Screens.size(view, 2400, 1080)
        }

        val real get() = driver.run as StageRun

        private fun both() {
            driver.update(frame, com.pacenote.core.game.DriverInput())
            navigator.update(frame, com.pacenote.core.game.DriverInput())
        }

        /** Both phones for [seconds], the driver on the gas if [gas]. */
        fun run(seconds: Float, gas: Boolean = false) = repeat((seconds / frame).toInt()) {
            val own = driverView
            if (own != null) own.advance(frame) else driver.update(frame, com.pacenote.core.game.DriverInput(throttle = gas && real.phase == Phase.RUNNING))
            view.advance(frame)
        }
    }

    @Test
    fun `on the navigator's own phone the tablet is held low over the view from the passenger seat`() {
        val phones = TwoPhones()
        val view = phones.view
        assertTrue(view.driverArea.isEmpty)
        assertEquals("the 3D view fills the screen", 2400f, view.worldArea.width(), 0f)
        phones.run(4f, gas = true)
        assertEquals(Phase.RUNNING, phones.real.phase)

        // Every call and the flare has its own button, down the right-hand side.
        val rect = android.graphics.RectF()
        for (action in NavigatorPad.Action.entries) {
            view.navigator.rectOf(action, rect)
            assertTrue("$action is not on the right", rect.left > 2400f * 0.8f)
            assertEquals(action, view.navigator.actionAt(rect.centerX(), rect.centerY()))
        }
        // The cabin switches go down the left.
        for (h in listOf(Hold.WIPERS, Hold.DOOR)) assertTrue("$h is not on the left", view.navigator.rectOf(h).right < 2400f * 0.2f)

        // A thumb on the grip (the tablet's left edge) while another finger calls.
        val grip = view.navigator.gripRect
        val thumb = grip.centerX() to grip.centerY()
        view.navigator.rectOf(NavigatorPad.Action.CAUTION, rect)
        view.touch(MotionEvent.ACTION_DOWN, thumb.first, thumb.second)
        view.secondFinger(MotionEvent.ACTION_POINTER_DOWN, thumb, rect.centerX(), rect.centerY())
        phones.run(0.3f, gas = true)
        assertEquals(Callout.CAUTION, phones.real.callout)
        assertTrue(phones.real.tabletHeld)
        Screens.save(view, "navigator-seat")
        // Over a 3D view the cabin is left clear: only the glass, the tablet and the switches are drawn.
        view.worldBehind = true
        val overlay = Screens.save(view, "navigator-seat-overlay")
        assertEquals("the view through the windscreen is covered", 0, android.graphics.Color.alpha(overlay.getPixel(1200, 150)))
        view.worldBehind = false
        view.secondFinger(MotionEvent.ACTION_POINTER_UP, thumb, rect.centerX(), rect.centerY())
        view.touch(MotionEvent.ACTION_UP, thumb.first, thumb.second)

        // Mud on the glass and the door open: held switches work from the column.
        phones.real.mess(mud = 0.8f, door = true)
        phones.run(0.3f, gas = true)
        Screens.save(view, "navigator-seat-mud-and-door")
        val wipers = view.navigator.rectOf(Hold.WIPERS)
        view.touch(MotionEvent.ACTION_DOWN, wipers.centerX(), wipers.centerY())
        phones.run(0.3f)
        assertTrue(phones.real.wipers)
        Screens.save(view, "navigator-seat-wiping")
        view.touch(MotionEvent.ACTION_UP, wipers.centerX(), wipers.centerY())

        // Thrown to the floor: a tap on where the tablet was picks it up.
        phones.real.mess(tablet = true)
        phones.run(0.3f)
        assertTrue(phones.navigator.run!!.tabletDown)
        Screens.save(view, "navigator-seat-tablet-down")
    }

    @Test
    fun `while the navigator's phone builds the stage, the driver's countdown waits for it`() {
        val phones = TwoPhones()
        var building = true
        phones.view.holdForWorld = { building }
        phones.driverView = GameView(context)
        phones.run(4f)
        assertEquals(Phase.COUNTDOWN, phones.real.phase)
        assertTrue(phones.driver.waitingForPeerWorld)
        assertTrue(phones.driverView!!.hud.waitingForPeer)
        assertTrue(phones.view.navigator.loading)
        Screens.save(phones.view, "navigator-seat-building")
        Screens.save(phones.driverView!!, "driver-waiting-for-navigator")

        building = false
        phones.run(0.5f)
        assertFalse(phones.view.navigator.loading)
        Screens.save(phones.view, "navigator-seat-countdown")
        phones.run(4f)
        assertEquals(Phase.RUNNING, phones.real.phase)
        assertFalse(phones.driver.waitingForPeerWorld)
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
