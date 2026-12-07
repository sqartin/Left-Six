package com.pacenote.rally

import com.pacenote.core.game.RunView
import com.pacenote.rally.game.WorldLayer
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import com.pacenote.core.game.Callout
import com.pacenote.core.game.Outcome
import com.pacenote.core.game.Phase
import com.pacenote.core.game.StageRun
import com.pacenote.core.game.TimeOfDay
import com.pacenote.core.game.Weather
import com.pacenote.core.input.DriverPad
import com.pacenote.core.nav.Personality
import com.pacenote.core.session.Session
import com.pacenote.core.sim.EventType
import com.pacenote.rally.ui.GameScreen
import com.pacenote.rally.ui.GarageScreen
import com.pacenote.rally.ui.LobbyScreen
import com.pacenote.rally.ui.MenuScreen
import com.pacenote.rally.ui.OnlineScreen
import com.pacenote.rally.ui.SettingsScreen
import com.pacenote.rally.ui.SoloScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import kotlin.math.abs

/** Walks the app the way players would, on a 2400 x 1080 phone held sideways. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w800dp-h360dp-land-xxhdpi")
class AppFlowTest {

    private lateinit var activity: MainActivity
    private val frame = 1f / 60f
    private var server: TestBroker? = null
    private val opened = ArrayList<MainActivity>()

    @Before
    fun open() {
        // The app's frame loop re-arms itself forever; the tests step it by hand instead.
        ShadowChoreographer.setPaused(true)
        // No GL surface and no audio device here: the flat screens are what these tests cover.
        MainActivity.worldFactory = null
        MainActivity.soundFactory = null
        activity = launch()
    }

    @After
    fun close() {
        opened.forEach { it.showMenu() }
        server?.stop()
        MainActivity.roomOptions = com.pacenote.online.MqttOptions()
        MainActivity.networkCheck = null
    }

    private fun launch(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get().also { opened += it; settle(it) }

    private fun settle(a: MainActivity = activity) {
        shadowOf(Looper.getMainLooper()).idle()
        // With the frame loop held, nothing lays out a newly shown screen unless asked.
        Screens.size(a.root, 2400, 1080)
    }

    private fun frames(seconds: Float, a: MainActivity = activity) = repeat((seconds / frame).toInt()) { a.step(frame) }

    private fun all(view: View, into: ArrayList<View> = ArrayList()): List<View> {
        if (view.visibility != View.VISIBLE) return into
        into += view
        if (view is ViewGroup) for (i in 0 until view.childCount) all(view.getChildAt(i), into)
        return into
    }

    private fun find(label: String, a: MainActivity = activity): TextView? =
        all(a.root).filterIsInstance<TextView>().firstOrNull { it.text.toString() == label && it !is EditText }

    private fun says(label: String, a: MainActivity = activity) = all(a.root).filterIsInstance<TextView>().any { it.text.toString().contains(label) }

    private fun tap(label: String, a: MainActivity = activity) {
        val words = find(label, a) ?: throw AssertionError("nothing on screen says \"$label\"")
        // A label inside a larger touch target (the menu's entries) is pressed through that target.
        var view: View = words
        while (!view.hasOnClickListeners()) view = view.parent as? View ?: break
        assertTrue("\"$label\" is not a button", view.hasOnClickListeners() && view.isEnabled)
        view.performClick()
        settle(a)
    }

    /** Presses the arrow on the setup row called [row]. */
    private fun arrow(row: String, forward: Boolean = true, a: MainActivity = activity) {
        val name = find(row, a) ?: throw AssertionError("no row called $row")
        val line = name.parent as ViewGroup
        val button = line.getChildAt(if (forward) 3 else 2)
        assertEquals("the arrows of $row are hidden", View.VISIBLE, button.visibility)
        button.performClick()
        a.step(frame)
        settle(a)
    }

    private fun field(hint: Int, a: MainActivity = activity): EditText =
        all(a.root).filterIsInstance<EditText>().first { it.hint.toString() == a.getString(hint) }

    private fun snap(name: String, a: MainActivity = activity) {
        settle(a)
        Screens.save(a.root, name)
    }

    private fun game(a: MainActivity = activity) = (a.screen as GameScreen).game

    private fun key(code: Int, down: Boolean, a: MainActivity = activity) {
        val event = KeyEvent(if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP, code)
        if (down) game(a).onKeyDown(code, event) else game(a).onKeyUp(code, event)
    }

    // --- the menu ---------------------------------------------------------------------------------

    @Test
    fun `every menu entry leads somewhere and back brings the menu again`() {
        snap("menu")
        val places = listOf(
            R.string.menu_online to OnlineScreen::class.java,
            R.string.menu_solo to SoloScreen::class.java,
            R.string.menu_garage to GarageScreen::class.java,
            R.string.menu_settings to SettingsScreen::class.java,
        )
        for ((label, screen) in places) {
            tap(activity.getString(label))
            assertTrue("${activity.getString(label)} opened ${activity.screen}", screen.isInstance(activity.screen))
            tap(activity.getString(R.string.lobby_back))
            assertTrue(activity.screen is MenuScreen)
        }
    }

    @Test
    fun `drive now on the menu goes straight into a stage`() {
        tap(activity.getString(R.string.menu_play))
        assertTrue(activity.screen is GameScreen)
    }

    @Test
    fun `the menu's timing board shows the stage, the best time on it, its medal and the car`() {
        val stage = com.pacenote.core.game.Stages.all[1]
        activity.prefs.stage = stage.index
        activity.prefs.car = 2
        activity.prefs.paint = 1
        activity.showMenu()
        settle()
        assertTrue("the stage is not named", says(stage.name))
        assertTrue("an empty board does not say so", says(activity.getString(R.string.best_none)))
        assertTrue("the car is not named", says(com.pacenote.core.game.Garage.car(2).name))
        assertTrue("Drive now does not say where it goes", says(activity.getString(R.string.menu_play_about, stage.name)))

        activity.bestTimes.submit(stage.index, stage.goldTime - 1f)
        activity.showMenu()
        snap("menu-best")
        assertTrue(says(com.pacenote.core.game.Readout.stageTime(stage.goldTime - 1f)))
        assertTrue(says(activity.getString(R.string.medal_gold)))
        assertTrue(says(activity.getString(R.string.menu_best)))

        // The board is a way to change the stage too.
        val board = all(activity.root).first { it.contentDescription == activity.getString(R.string.menu_stage_card, stage.name) }
        board.performClick()
        settle()
        assertTrue(activity.screen is SoloScreen)
    }

    @Test
    fun `a mock of the menu over a frame of the 3D showcase`() {
        // The renderer's own still of the showcase, when it has been made (render's shot tests).
        val shot = java.io.File("../render/build/shots/showcase_farm_4_orbit.png")
        org.junit.Assume.assumeTrue(shot.exists())
        activity.prefs.stage = 0
        activity.prefs.paint = 1
        activity.bestTimes.submit(0, com.pacenote.core.game.Stages.all[0].silverTime - 2f)
        activity.showMenu()
        val menu = activity.root.getChildAt(0) as ViewGroup
        menu.removeViewAt(0)
        menu.addView(android.widget.ImageView(activity).apply {
            scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            setImageBitmap(android.graphics.BitmapFactory.decodeFile(shot.path))
        }, 0, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        snap("menu-showcase")
    }

    // --- solo -------------------------------------------------------------------------------------

    @Test
    fun `play goes straight into a stage with a computer navigator who reads the road`() {
        tap(activity.getString(R.string.menu_play))

        val session = activity.session!!
        assertEquals(Session.Mode.SOLO, session.mode)
        assertTrue(activity.screen is GameScreen)
        key(KeyEvent.KEYCODE_W, true)
        var read = 0
        repeat(60 * 14) {
            activity.step(frame)
            read += session.events.count { it.type == EventType.PACE }
        }
        val run = session.run!!
        assertEquals(Phase.RUNNING, run.phase)
        assertTrue("the car should be moving, it does ${run.speed} m/s", run.speed > 8f)
        assertTrue("the navigator read nothing in ten seconds of driving", read > 0)
        snap("solo-driving")
    }

    /** A 3D layer that is as slow as the test wants: not ready until [built] is set. */
    private class SlowWorld(context: android.content.Context) : WorldLayer {
        override val view = View(context)
        override var passenger = false
        var built = false
        var shown = 0
        override fun show(run: RunView, dt: Float) { shown++ }
        override fun ready(run: RunView) = built
        override fun onEvent(event: com.pacenote.core.sim.GameEvent) = Unit
        override fun pause() = Unit
        override fun resume() = Unit
    }

    @Test
    fun `a tap on a text field puts the cursor in it`() {
        tap(activity.getString(R.string.menu_online))
        for (hint in listOf(R.string.field_name, R.string.field_code)) {
            val f = field(hint)
            assertTrue("${activity.getString(hint)} cannot take focus from a touch", f.isFocusableInTouchMode)
            val down = android.os.SystemClock.uptimeMillis()
            f.dispatchTouchEvent(android.view.MotionEvent.obtain(down, down, android.view.MotionEvent.ACTION_DOWN, 20f, 20f, 0))
            f.dispatchTouchEvent(android.view.MotionEvent.obtain(down, down + 50, android.view.MotionEvent.ACTION_UP, 20f, 20f, 0))
            settle()
            assertTrue("a tap did not focus ${activity.getString(hint)}", f.isFocused)
        }
    }

    @Test
    fun `the stage waits for its 3D world before the countdown runs`() {
        activity.showMenu()
        var world: SlowWorld? = null
        MainActivity.worldFactory = { SlowWorld(it).also { w -> world = w } }
        tap(activity.getString(R.string.menu_play))
        val run = activity.session!!.run!!
        val countdown = run.countdown

        frames(6f)

        val w = world ?: throw AssertionError("the game made no 3D layer")
        assertTrue("the layer was never asked to build the stage", w.shown > 0)
        assertEquals(Phase.COUNTDOWN, run.phase)
        assertEquals("the countdown ran with nothing on screen", countdown, run.countdown, 0f)
        assertTrue(game().hud.loading)
        snap("loading-stage")

        w.built = true
        frames(6f)
        assertFalse(game().hud.loading)
        assertEquals(Phase.RUNNING, run.phase)
        assertTrue(run.elapsed > 0f)
    }

    @Test
    fun `the solo screen sets the stage, the light, the weather, the car and the navigator`() {
        tap(activity.getString(R.string.menu_solo))
        snap("solo")
        val before = activity.session!!.setup

        arrow(activity.getString(R.string.setup_stage))
        arrow(activity.getString(R.string.setup_time))
        arrow(activity.getString(R.string.setup_weather))
        arrow(activity.getString(R.string.setup_car))
        arrow(activity.getString(R.string.setup_navigator))

        val after = activity.session!!.setup
        assertEquals(1, after.stage)
        assertNotEquals(before.time, after.time)
        assertNotEquals(before.weather, after.weather)
        assertEquals(1, after.car)
        assertEquals(Personality.DEDE, activity.prefs.personality)
        assertEquals(Personality.DEDE, activity.session!!.personality)

        tap(activity.getString(R.string.lobby_start))
        activity.step(frame)
        assertTrue(activity.screen is GameScreen)
        assertEquals(1, activity.session!!.run!!.stage.index)
        assertEquals(1, activity.prefs.stage)
    }

    @Test
    fun `pause stops the clock, restart starts over and leaving returns to the solo screen`() {
        tap(activity.getString(R.string.menu_play))
        key(KeyEvent.KEYCODE_W, true)
        frames(6f)
        val pausePanel = activity.findViewById<View>(R.id.pause_panel)
        assertEquals(View.GONE, pausePanel.visibility)

        key(KeyEvent.KEYCODE_P, true)
        frames(0.1f)
        assertEquals(View.VISIBLE, pausePanel.visibility)
        val held = activity.session!!.run!!.elapsed
        frames(1f)
        assertEquals(held, activity.session!!.run!!.elapsed, 0f)
        snap("paused")

        activity.findViewById<View>(R.id.pause_resume).performClick()
        frames(0.5f)
        assertEquals(View.GONE, pausePanel.visibility)
        assertTrue(activity.session!!.run!!.elapsed > held)

        key(KeyEvent.KEYCODE_P, true)
        frames(0.1f)
        activity.findViewById<View>(R.id.pause_restart).performClick()
        frames(0.1f)
        assertEquals(Phase.COUNTDOWN, activity.session!!.run!!.phase)

        key(KeyEvent.KEYCODE_P, true)
        frames(0.1f)
        activity.findViewById<View>(R.id.pause_leave).performClick()
        settle()
        assertTrue(activity.screen is SoloScreen)
    }

    @Test
    fun `finishing a stage shows the time and keeps it as the best`() {
        tap(activity.getString(R.string.menu_play))
        val run = activity.session!!.run as StageRun
        run.startNow()
        run.placeAt(run.track.length - 60f, 0f, 30f)
        key(KeyEvent.KEYCODE_W, true)
        frames(6f)

        assertEquals(Outcome.FINISHED, run.result?.outcome)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.summary_panel).visibility)
        assertNotNull(activity.bestTimes.of(run.stage.index))
        snap("summary")

        activity.findViewById<View>(R.id.summary_next).performClick()
        frames(0.1f)
        assertEquals(1, activity.session!!.run!!.stage.index)
        assertEquals(Phase.COUNTDOWN, activity.session!!.run!!.phase)
    }

    // --- garage and settings ------------------------------------------------------------------------

    @Test
    fun `the garage changes the car and the paint that the next stage uses`() {
        tap(activity.getString(R.string.menu_garage))
        snap("garage")
        arrow(activity.getString(R.string.setup_car))
        all(activity.root).first { it.contentDescription == activity.getString(R.string.garage_paint_n, 3) }.performClick()
        assertEquals(1, activity.prefs.car)
        assertEquals(2, activity.prefs.paint)

        tap(activity.getString(R.string.lobby_back))
        tap(activity.getString(R.string.menu_play))
        assertEquals(1, activity.session!!.setup.car)
    }

    @Test
    fun `every setting changes what it says it changes`() {
        tap(activity.getString(R.string.menu_settings))
        snap("settings")
        val p = activity.prefs
        val was = listOf(p.engineLevel, p.effectsLevel, p.voice, p.haptics, p.reducedGraphics, p.minimalHud, p.steering, p.sensitivity)

        for (row in listOf(R.string.set_engine, R.string.set_effects, R.string.set_voice, R.string.set_haptics, R.string.set_graphics, R.string.set_hud, R.string.set_steering, R.string.set_sensitivity)) {
            arrow(activity.getString(row))
        }

        val now = listOf(p.engineLevel, p.effectsLevel, p.voice, p.haptics, p.reducedGraphics, p.minimalHud, p.steering, p.sensitivity)
        for (i in was.indices) assertNotEquals("setting $i did not change", was[i], now[i])
        assertFalse(activity.feedback!!.enabled)
    }

    @Test
    fun `the driver's readouts follow the setting`() {
        assertTrue("minimal by default", activity.prefs.minimalHud)
        tap(activity.getString(R.string.menu_settings))
        arrow(activity.getString(R.string.set_hud))
        assertTrue(says(activity.getString(R.string.hud_full)))
        tap(activity.getString(R.string.lobby_back))
        tap(activity.getString(R.string.menu_play))

        assertFalse(activity.prefs.minimalHud)
        assertFalse(game().hud.minimal)
    }

    @Test
    fun `steering and its sensitivity are set in Settings and reach the stage`() {
        val p = activity.prefs
        assertEquals(DriverPad.Steering.BUTTONS, p.steering)
        assertEquals(DriverPad.Sensitivity.NORMAL, p.sensitivity)
        tap(activity.getString(R.string.menu_settings))
        assertTrue(says(activity.getString(R.string.steering_buttons)))
        assertTrue(says("Normal"))
        arrow(activity.getString(R.string.set_sensitivity))
        arrow(activity.getString(R.string.set_sensitivity))
        assertTrue(says("Very quick"))
        assertEquals(DriverPad.Sensitivity.VERY_QUICK, p.sensitivity)
        arrow(activity.getString(R.string.set_sensitivity), forward = false)
        assertEquals(DriverPad.Sensitivity.QUICK, p.sensitivity)
        snap("settings-steering")

        // Buttons, at Quick, in the stage.
        tap(activity.getString(R.string.lobby_back))
        tap(activity.getString(R.string.menu_play))
        assertEquals(DriverPad.Steering.BUTTONS, game().hud.steering)
        assertEquals(DriverPad.Sensitivity.QUICK, game().hud.sensitivity)
        frames(4f)
        val right = game().hud.steerRight
        val now = android.os.SystemClock.uptimeMillis()
        game().dispatchTouchEvent(android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_DOWN, right.centerX(), right.centerY(), 0))
        frames(0.2f)
        assertEquals("Quick winds 2.5 locks a second", 0.5f, game().hud.pad.input.steer, 0.05f)
        snap("solo-steering-buttons")

        // Back out, choose the slide: the next stage slides.
        activity.showMenu()
        settle()
        tap(activity.getString(R.string.menu_settings))
        arrow(activity.getString(R.string.set_steering))
        assertTrue(says(activity.getString(R.string.steering_slide)))
        assertTrue(says(activity.getString(R.string.sensitivity_slide_note)))
        tap(activity.getString(R.string.lobby_back))
        tap(activity.getString(R.string.menu_play))
        assertEquals(DriverPad.Steering.SLIDE, game().hud.steering)
        assertEquals(game().driverArea.width() * DriverPad.Sensitivity.QUICK.slideShare, game().hud.pad.steerRange, 1f)
        // And it is kept for the next launch.
        assertEquals(DriverPad.Steering.SLIDE, com.pacenote.rally.data.Prefs(activity).steering)
    }

    @Test
    fun `both seats on one device puts the driver and the navigator side by side`() {
        tap(activity.getString(R.string.menu_settings))
        tap(activity.getString(R.string.dev_both))

        val session = activity.session!!
        assertEquals(Session.Mode.BOTH, session.mode)
        assertTrue(session.drives && session.navigates)
        key(KeyEvent.KEYCODE_W, true)
        frames(7f)
        key(KeyEvent.KEYCODE_K, true)
        frames(0.2f)
        assertEquals(Callout.CAUTION, session.run!!.callout)
        snap("both-seats")
    }

    // --- online -------------------------------------------------------------------------------------

    /**
     * A local MQTT broker in place of the public ones (which the build machine cannot reach),
     * behind every broker slot, with short timings.
     */
    private fun broker(): TestBroker {
        val b = TestBroker.start().also { server = it }
        MainActivity.roomOptions = com.pacenote.online.MqttOptions(
            brokers = listOf(b.url, b.url, b.url),
            joinTimeoutMs = 2_000,
            heartbeatMs = 500,
            backoffMs = listOf(100, 300),
        )
        return b
    }

    @Test
    fun `make a room needs no address, only a tap`() {
        broker()
        tap(activity.getString(R.string.menu_online))
        // Nothing to type but a name and, to join, a code.
        assertEquals(
            listOf(activity.getString(R.string.field_name), activity.getString(R.string.field_code)),
            all(activity.root).filterIsInstance<EditText>().map { it.hint.toString() },
        )
        assertFalse(says("server"))
        assertFalse(says("Server"))
        snap("online")
        tap(activity.getString(R.string.online_create))
        assertTrue(activity.screen is LobbyScreen)
        activity.step(frame)
        settle()
        assertTrue(says(activity.getString(R.string.link_connecting)))
        snap("lobby-connecting")
        await("a room code") { activity.room?.code != null }
        activity.step(frame)
        assertTrue(says(activity.room!!.code!!))
        assertTrue(says(activity.getString(R.string.link_waiting)))
        assertFalse(says("Server"))
        snap("lobby-host-alone")
    }

    @Test
    fun `join with a wrong code comes back to the online screen saying there is no such room`() {
        broker()
        tap(activity.getString(R.string.menu_online))
        field(R.string.field_code).setText("zzzzz")
        tap(activity.getString(R.string.online_join))
        assertTrue(activity.screen is LobbyScreen)

        await("the refusal") { activity.screen is OnlineScreen }
        settle()
        assertTrue(says(activity.getString(R.string.lost_no_room)))
        snap("online-no-such-room")
    }

    @Test
    fun `something that is not a code is not sent anywhere`() {
        tap(activity.getString(R.string.menu_online))
        field(R.string.field_code).setText("hi")
        tap(activity.getString(R.string.online_join))
        assertTrue(activity.screen is OnlineScreen)
        assertTrue(says(activity.getString(R.string.online_need_code)))
    }

    @Test
    fun `when no room service answers it says so, and says when the phone is offline`() {
        val dead = java.net.ServerSocket(0).use { "ws://127.0.0.1:${it.localPort}/mqtt" }
        MainActivity.roomOptions = com.pacenote.online.MqttOptions(brokers = listOf(dead, dead, dead), connectWindowMs = 1_500, backoffMs = listOf(100))
        MainActivity.networkCheck = { true }
        tap(activity.getString(R.string.menu_online))
        tap(activity.getString(R.string.online_create))
        await("giving up") { activity.screen is OnlineScreen }
        settle()
        assertTrue(says(activity.getString(R.string.lost_unreachable)))
        snap("online-unreachable")

        MainActivity.networkCheck = { false }
        tap(activity.getString(R.string.online_create))
        await("giving up") { activity.screen is OnlineScreen }
        settle()
        assertTrue(says(activity.getString(R.string.lost_offline)))
    }

    @Test
    fun `tapping the room code shares just the code, and the whole message pasted into Join works`() {
        broker()
        val driver = activity
        val navigator = launch()
        tap(driver.getString(R.string.menu_online), driver)
        tap(driver.getString(R.string.online_create), driver)
        await("a room code") { driver.room?.code != null }
        val code = driver.room!!.code!!
        driver.step(frame)

        find(code, driver)!!.performClick()
        val chooser = shadowOf(driver).nextStartedActivity
        assertEquals(android.content.Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION")
        val sent = chooser.getParcelableExtra<android.content.Intent>(android.content.Intent.EXTRA_INTENT)!!
        val text = sent.getStringExtra(android.content.Intent.EXTRA_TEXT)!!
        assertEquals("text/plain", sent.type)
        assertEquals("Pacenote Rally room code: $code", text)

        // The other phone pastes the whole message, as a chat app gives it.
        tap(navigator.getString(R.string.menu_online), navigator)
        field(R.string.field_code, navigator).setText("[12:01] Ada: $text")
        tap(navigator.getString(R.string.online_join), navigator)
        await("the two phones to meet", navigator) { driver.session?.peerConnected == true && navigator.session?.peerConnected == true }
        assertEquals(code, navigator.room!!.code)
    }

    /** Steps both phones until [done], as two real frame loops would. */
    private fun await(what: String, other: MainActivity? = null, seconds: Float = 10f, done: () -> Boolean) {
        val deadline = System.nanoTime() + (seconds * 1e9f).toLong()
        while (!done()) {
            if (System.nanoTime() > deadline) throw AssertionError("timed out waiting for $what")
            activity.step(frame)
            other?.step(frame)
            Thread.sleep(4)
        }
    }

    @Test
    fun `two phones meet in a room, drive a stage together and both get the result`() {
        broker()
        val driver = activity
        val navigator = launch()

        // Phone A makes a room.
        tap(driver.getString(R.string.menu_online), driver)
        field(R.string.field_name, driver).setText("Ada")
        tap(driver.getString(R.string.online_create), driver)
        assertTrue(driver.screen is LobbyScreen)
        await("a room code") { driver.room?.code != null }
        val code = driver.room!!.code!!
        assertEquals(5, code.length)
        driver.step(frame)
        assertTrue("the code is not on screen", says(code, driver))
        assertTrue(says(driver.getString(R.string.hint_share_code), driver))
        assertFalse(find(driver.getString(R.string.lobby_start), driver)!!.isEnabled)
        snap("lobby-host-waiting", driver)

        // Phone B joins with the code.
        tap(navigator.getString(R.string.menu_online), navigator)
        field(R.string.field_name, navigator).setText("Bo")
        field(R.string.field_code, navigator).setText(code.lowercase())
        tap(navigator.getString(R.string.online_join), navigator)
        await("the two phones to see each other", navigator) {
            driver.session!!.peerConnected && navigator.session!!.peerConnected && navigator.session!!.peerName == "Ada"
        }
        assertEquals("Bo", driver.session!!.peerName)
        assertTrue(driver.session!!.drives && !driver.session!!.navigates)
        assertTrue(navigator.session!!.navigates && !navigator.session!!.drives)

        // The host picks the stage; the guest sees the choice but cannot change it.
        arrow(driver.getString(R.string.setup_stage), true, driver)
        await("the stage choice to arrive", navigator) { navigator.session!!.stageIndex == 1 }
        arrow(driver.getString(R.string.setup_stage), false, driver)
        await("the stage choice to arrive", navigator) { navigator.session!!.stageIndex == 0 }
        settle(navigator)
        val guestRow = find(navigator.getString(R.string.setup_stage), navigator)!!.parent as ViewGroup
        assertEquals(View.INVISIBLE, guestRow.getChildAt(3).visibility)

        // Nobody starts until the guest is ready.
        assertFalse(driver.session!!.canStart)
        tap(navigator.getString(R.string.lobby_ready), navigator)
        await("ready to arrive", navigator) { driver.session!!.canStart }
        settle(driver)
        snap("lobby-host-ready", driver)
        snap("lobby-guest-ready", navigator)

        tap(driver.getString(R.string.lobby_start), driver)
        await("both phones to be in the stage", navigator) { driver.screen is GameScreen && navigator.screen is GameScreen }
        settle(driver)
        settle(navigator)

        // A drives; B's car is A's car, a moment later.
        val real = driver.session!!.run as StageRun
        key(KeyEvent.KEYCODE_W, true, driver)
        await("the car to be well under way", navigator, 30f) { real.phase == Phase.RUNNING && real.carS > 120f }
        val seen = navigator.session!!.run!!
        assertFalse("the navigator's phone must not simulate its own car", seen is StageRun)
        assertTrue("B is ${real.carS - seen.carS} m behind A", abs(real.carS - seen.carS) < 12f)
        assertEquals(real.stage.index, seen.stage.index)

        // B calls a corner and works the cabin; A gets both.
        key(KeyEvent.KEYCODE_K, true, navigator)
        await("the call to reach the driver", navigator) { real.callout == Callout.CAUTION }
        real.mess(mud = 0.9f, door = true)
        await("the mess to show on the navigator's phone", navigator) { seen.doorOpen && seen.mud > 0.5f }
        snap("online-navigator-phone", navigator)
        // Wipers and door are held, not tapped: both hands off the tablet while they are.
        key(KeyEvent.KEYCODE_1, true, navigator)
        key(KeyEvent.KEYCODE_2, true, navigator)
        await("wipers on and the door shut", navigator) { real.wipers && !real.doorOpen }
        assertFalse(real.tabletHeld)
        snap("online-driver-phone", driver)
        key(KeyEvent.KEYCODE_1, false, navigator)
        key(KeyEvent.KEYCODE_2, false, navigator)
        key(KeyEvent.KEYCODE_G, true, navigator)
        await("the wipers to park and the tablet to be held", navigator) { !real.wipers && real.tabletHeld }
        key(KeyEvent.KEYCODE_G, false, navigator)
        await("the grip to be let go", navigator) { !real.isHeld(com.pacenote.core.game.Hold.TABLET) }

        // The finish: both phones get the same result.
        real.placeAt(real.track.length - 50f, 0f, 30f)
        await("the result on both phones", navigator, 30f) { real.result != null && seen.result != null }
        assertEquals(Outcome.FINISHED, seen.result!!.outcome)
        assertEquals(real.result!!.totalTime, seen.result!!.totalTime, 0.001f)
        frames(2f, driver)
        frames(2f, navigator)
        assertEquals(View.VISIBLE, navigator.findViewById<View>(R.id.summary_panel).visibility)
        snap("online-navigator-summary", navigator)

        // Back to the room together.
        driver.findViewById<View>(R.id.summary_leave).performClick()
        await("both phones back in the room", navigator) { driver.screen is LobbyScreen && navigator.screen is LobbyScreen }

        // B leaves; A is told.
        tap(navigator.getString(R.string.lobby_leave), navigator)
        assertNull(navigator.room)
        await("the host to be told") { driver.screen is OnlineScreen }
        settle(driver)
        assertTrue(says(driver.getString(R.string.lost_left), driver))
    }

    @Test
    fun `online, each phone sees the stage from its own seat and the countdown waits for both to build it`() {
        broker()
        val worlds = HashMap<MainActivity, SlowWorld>()
        MainActivity.worldFactory = { a -> SlowWorld(a).also { worlds[a] = it } }
        val driver = activity
        val navigator = launch()
        tap(driver.getString(R.string.menu_online), driver)
        tap(driver.getString(R.string.online_create), driver)
        await("a room code") { driver.room?.code != null }
        tap(navigator.getString(R.string.menu_online), navigator)
        field(R.string.field_code, navigator).setText(driver.room!!.code!!)
        tap(navigator.getString(R.string.online_join), navigator)
        await("the two phones to see each other", navigator) { driver.session!!.peerConnected && navigator.session!!.peerConnected }
        tap(navigator.getString(R.string.lobby_ready), navigator)
        await("ready", navigator) { driver.session!!.canStart }
        settle(driver)
        tap(driver.getString(R.string.lobby_start), driver)
        await("the stage on both phones", navigator) { driver.screen is GameScreen && navigator.screen is GameScreen }

        val mine = worlds[driver] ?: throw AssertionError("the driver's phone made no 3D view")
        val theirs = worlds[navigator] ?: throw AssertionError("the navigator's phone made no 3D view")
        assertFalse("the driver sees from the driver's seat", mine.passenger)
        assertTrue("the navigator sees from the passenger seat", theirs.passenger)
        settle(navigator)
        assertEquals("the navigator's view fills the screen", 2400f, game(navigator).worldArea.width(), 0f)

        // The driver's phone is ready first; the countdown waits for the navigator's.
        mine.built = true
        val run = driver.session!!.run!!
        await("the driver's phone to wait for the other", navigator) { driver.session!!.waitingForPeerWorld }
        repeat(60) { driver.step(frame); navigator.step(frame); Thread.sleep(4) }
        assertEquals(Phase.COUNTDOWN, run.phase)
        assertEquals(StageRun.COUNTDOWN_SECONDS, run.countdown, 0f)
        assertTrue(game(navigator).navigator.loading)
        snap("online-navigator-building", navigator)
        snap("online-driver-waiting-for-navigator", driver)

        theirs.built = true
        await("the countdown to run out", navigator, 20f) { run.phase == Phase.RUNNING }
        assertFalse(driver.session!!.peerWorldLate)
        snap("online-navigator-seat", navigator)
    }

    @Test
    fun `the stage is held while the other phone is away`() {
        val broker = broker()
        val driver = activity
        val navigator = launch()
        tap(driver.getString(R.string.menu_online), driver)
        tap(driver.getString(R.string.online_create), driver)
        await("a room code") { driver.room?.code != null }
        tap(navigator.getString(R.string.menu_online), navigator)
        field(R.string.field_code, navigator).setText(driver.room!!.code!!)
        tap(navigator.getString(R.string.online_join), navigator)
        await("the two phones to see each other", navigator) { driver.session!!.peerConnected && navigator.session!!.peerConnected }
        tap(navigator.getString(R.string.lobby_ready), navigator)
        await("ready", navigator) { driver.session!!.canStart }
        settle(driver)
        tap(driver.getString(R.string.lobby_start), driver)
        await("the stage", navigator) { driver.screen is GameScreen && navigator.screen is GameScreen }
        key(KeyEvent.KEYCODE_W, true, driver)
        await("the car to move", navigator, 30f) { driver.session!!.run!!.speed > 5f }

        // The room service goes away under both phones.
        broker.stop()
        await("the stage to be held", navigator, 30f) { driver.session!!.run!!.paused }
        frames(0.2f, driver)
        settle(driver)
        assertEquals(View.VISIBLE, driver.findViewById<View>(R.id.pause_panel).visibility)
        assertTrue(says(driver.getString(R.string.pause_peer_away), driver))
        assertEquals(View.GONE, driver.findViewById<View>(R.id.pause_resume).visibility)
        snap("online-driver-waiting", driver)
    }
}
