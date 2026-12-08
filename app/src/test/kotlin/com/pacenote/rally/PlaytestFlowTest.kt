package com.pacenote.rally

import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import com.pacenote.core.game.Outcome
import com.pacenote.core.game.Phase
import com.pacenote.core.game.StageRun
import com.pacenote.core.game.Stages
import com.pacenote.core.game.TimeOfDay
import com.pacenote.core.game.Weather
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import kotlin.math.abs

/**
 * The playtest of the app itself: every screen and button the way a player goes through them,
 * the stage's end on every stage, the app going to the background and coming back, the activity
 * being made again, and an online session played through to the end and round again.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w800dp-h360dp-land-xxhdpi")
class PlaytestFlowTest {

    private lateinit var controller: ActivityController<MainActivity>
    private lateinit var activity: MainActivity
    private val frame = 1f / 60f
    private var server: TestBroker? = null
    private val opened = ArrayList<MainActivity>()
    private var screenPx = 2400 to 1080

    @Before
    fun open() {
        ShadowChoreographer.setPaused(true)
        MainActivity.worldFactory = null
        MainActivity.soundFactory = null
        // No ad SDK in the tests: a fake that only counts.
        MainActivity.adsFactory = { FakeAds() }
        MainActivity.transitions = false
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        activity = controller.get().also { opened += it; settle(it) }
    }

    @After
    fun close() {
        opened.forEach { runCatching { it.showMenu() } }
        server?.stop()
        MainActivity.roomOptions = com.pacenote.online.MqttOptions()
        MainActivity.networkCheck = null
        MainActivity.transitions = true
    }

    private fun launch(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get().also { opened += it; settle(it) }

    private fun settle(a: MainActivity = activity) {
        shadowOf(Looper.getMainLooper()).idle()
        Screens.size(a.root, screenPx.first, screenPx.second)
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

    private fun findAny(label: String, a: MainActivity = activity): View? =
        find(label, a) ?: all(a.root).firstOrNull { it.contentDescription?.toString() == label && it.hasOnClickListeners() }

    private fun says(label: String, a: MainActivity = activity) = all(a.root).filterIsInstance<TextView>().any { it.text.toString().contains(label) }

    private fun tap(label: String, a: MainActivity = activity) {
        val words = findAny(label, a) ?: throw AssertionError("nothing on screen says \"$label\" on ${a.screen}")
        var view: View = words
        while (!view.hasOnClickListeners()) view = view.parent as? View ?: break
        assertTrue("\"$label\" is not a button", view.hasOnClickListeners() && view.isEnabled)
        view.performClick()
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

    private fun visible(id: Int, a: MainActivity = activity) = a.findViewById<View>(id).let { v ->
        var x: View? = v
        var shown = true
        while (x != null && x !== a.root) { if (x.visibility != View.VISIBLE) shown = false; x = x.parent as? View }
        shown
    }

    private fun back(a: MainActivity = activity) {
        @Suppress("DEPRECATION")
        a.onBackPressed()
        settle(a)
    }

    /** Puts the running stage's car just short of the line and lets it cross. */
    private fun finish(a: MainActivity = activity) {
        val run = a.session!!.run as StageRun
        if (run.phase == Phase.COUNTDOWN) run.startNow()
        run.placeAt(run.track.finishS - 20f, 0f, 25f)
        frames(3f, a)
        assertEquals(Outcome.FINISHED, run.result?.outcome)
    }

    // --- solo ----------------------------------------------------------------------------------------

    @Test
    fun `every stage's summary offers its actions, and Next goes round every card and back to the first`() {
        tap(activity.getString(R.string.menu_play))
        val seen = ArrayList<String>()
        for (i in 0..Stages.shown.size) {
            val run = activity.session!!.run!!
            seen += run.stage.name
            finish()
            assertTrue("no summary on ${run.stage.name}", visible(R.id.summary_panel))
            for (id in listOf(R.id.summary_retry, R.id.summary_next, R.id.summary_leave)) {
                assertTrue("${activity.resources.getResourceEntryName(id)} missing on ${run.stage.name}", visible(id))
            }
            if (i == Stages.shown.lastIndex) snap("playtest-summary-last-stage")
            activity.findViewById<View>(R.id.summary_next).performClick()
            frames(0.1f)
            assertFalse("the summary stayed up after Next", visible(R.id.summary_panel))
            assertEquals(Phase.COUNTDOWN, activity.session!!.run!!.phase)
        }
        assertEquals(Stages.shown.map { it.name } + Stages.shown.first().name, seen)

        // Run it again keeps the stage; back to the menu from the summary returns to the stage screen.
        val stage = activity.session!!.run!!.stage
        finish()
        activity.findViewById<View>(R.id.summary_retry).performClick()
        frames(0.1f)
        assertEquals(stage, activity.session!!.run!!.stage)
        assertEquals(Phase.COUNTDOWN, activity.session!!.run!!.phase)
        finish()
        activity.findViewById<View>(R.id.summary_leave).performClick()
        settle()
        assertTrue(activity.screen is SoloScreen)
    }

    @Test
    fun `the summary after running out of time and after a wreck has no Next, only run again and leave`() {
        tap(activity.getString(R.string.menu_play))
        val run = activity.session!!.run as StageRun
        run.startNow()
        run.addTime(-run.timeLeft + 0.05f)
        frames(3f)
        assertEquals(Outcome.TIME_UP, run.result?.outcome)
        assertTrue(visible(R.id.summary_panel))
        assertFalse(visible(R.id.summary_next))
        assertTrue(visible(R.id.summary_retry))
        snap("playtest-summary-time-up")
        // Back on the summary leaves it.
        back()
        assertTrue(activity.screen is SoloScreen)
    }

    @Test
    fun `back pauses and resumes the stage, during the countdown and the run`() {
        tap(activity.getString(R.string.menu_play))
        val run = activity.session!!.run!!
        frames(0.5f)
        assertEquals(Phase.COUNTDOWN, run.phase)
        back()
        frames(0.1f)
        assertTrue(run.paused)
        assertTrue(visible(R.id.pause_panel))
        val countdown = run.countdown
        frames(2f)
        assertEquals("the countdown ran while paused", countdown, run.countdown, 0f)
        back()
        frames(4f)
        assertFalse(run.paused)
        assertEquals(Phase.RUNNING, run.phase)
        back()
        frames(0.1f)
        assertTrue(run.paused)
        back()
        frames(0.1f)
        assertFalse(run.paused)
    }

    @Test
    fun `back from every menu screen comes to the menu, and from the menu closes the app`() {
        for (entry in listOf(R.string.menu_online, R.string.menu_solo, R.string.menu_garage, R.string.menu_settings)) {
            tap(activity.getString(entry))
            back()
            assertTrue("back from ${activity.getString(entry)} went to ${activity.screen}", activity.screen is MenuScreen)
        }
        back()
        assertTrue(activity.isFinishing)
    }

    @Test
    fun `going to the background mid-countdown and mid-run pauses the stage, and coming back keeps it paused`() {
        tap(activity.getString(R.string.menu_play))
        val run = activity.session!!.run!!
        frames(1f)
        controller.pause()
        controller.resume()
        settle()
        frames(0.2f)
        assertTrue("left the background running in the countdown", run.paused)
        assertTrue(visible(R.id.pause_panel))
        activity.findViewById<View>(R.id.pause_resume).performClick()
        frames(4f)
        assertEquals(Phase.RUNNING, run.phase)
        val elapsed = run.elapsed
        controller.pause()
        controller.stop()
        controller.start()
        controller.resume()
        settle()
        frames(1f)
        assertTrue(run.paused)
        assertEquals(elapsed, run.elapsed, 0.001f)
        activity.findViewById<View>(R.id.pause_resume).performClick()
        frames(0.5f)
        assertTrue(run.elapsed > elapsed)
    }

    @Test
    fun `the activity made again mid-stage comes back to a working menu, with nothing left running`() {
        tap(activity.getString(R.string.menu_play))
        frames(4f)
        val old = activity
        // As Android does to make it again (a change it does not handle itself, or the process
        // brought back): the old one is torn down mid-stage and a new one is made.
        controller.pause().stop().destroy()
        assertTrue(old.isDestroyed)
        assertEquals(null, old.session)
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        activity = controller.get().also { opened += it }
        settle()
        assertTrue(activity.screen is MenuScreen)
        // Everything still works from here.
        tap(activity.getString(R.string.menu_play))
        frames(4f)
        assertEquals(Phase.RUNNING, activity.session!!.run!!.phase)
    }

    /** A 3D layer that only counts what is asked of it. */
    private class CountingWorld(context: android.content.Context) : com.pacenote.rally.game.WorldLayer {
        override val view = View(context)
        override var passenger = false
        var released = 0
        override fun show(run: com.pacenote.core.game.RunView, dt: Float) = Unit
        override fun onEvent(event: com.pacenote.core.sim.GameEvent) = Unit
        override fun pause() = Unit
        override fun resume() = Unit
        override fun release() { released++ }
    }

    @Test
    fun `leaving a stage lets go of its 3D world, every time`() {
        val worlds = ArrayList<CountingWorld>()
        MainActivity.worldFactory = { CountingWorld(it).also { w -> worlds += w } }
        try {
            tap(activity.getString(R.string.menu_play))
            frames(1f)
            back()
            activity.findViewById<View>(R.id.pause_leave).performClick()
            settle()
            tap(activity.getString(R.string.lobby_start))
            activity.step(frame)
            frames(1f)
            activity.showMenu()
            settle()
            assertEquals(2, worlds.size)
            assertEquals("a stage's world was left holding its buffers", listOf(1, 1), worlds.map { it.released })
        } finally {
            MainActivity.worldFactory = null
        }
    }

    @Test
    fun `settings are kept across a relaunch`() {
        tap(activity.getString(R.string.menu_settings))
        tap(activity.getString(R.string.set_voice))
        tap(activity.getString(R.string.set_haptics))
        val p = activity.prefs
        val voice = p.voice
        val haptics = p.haptics
        val again = launch()
        assertEquals(voice, again.prefs.voice)
        assertEquals(haptics, again.prefs.haptics)
        assertEquals(haptics, again.feedback!!.enabled)
    }

    // --- every screen on a small phone and a big tablet --------------------------------------------

    private fun everyScreen(prefix: String) {
        snap("$prefix-menu")
        for ((entry, name) in listOf(R.string.menu_solo to "solo", R.string.menu_garage to "garage", R.string.menu_settings to "settings", R.string.menu_online to "online")) {
            tap(activity.getString(entry))
            snap("$prefix-$name")
            // Nothing that can be tapped may be outside the screen or overlap another.
            val taps = all(activity.root).filter { it.hasOnClickListeners() && it.width > 0 }
            for (v in taps) assertTrue("${describe(v)} is off the screen on $name", inside(v))
            back()
        }
        tap(activity.getString(R.string.menu_play))
        frames(5f)
        snap("$prefix-driving")
        back()
        frames(0.1f)
        snap("$prefix-paused")
        for (id in listOf(R.id.pause_resume, R.id.pause_restart, R.id.pause_leave)) assertTrue(inside(activity.findViewById(id)))
        activity.findViewById<View>(R.id.pause_resume).performClick()
        finish()
        snap("$prefix-summary")
        for (id in listOf(R.id.summary_retry, R.id.summary_next, R.id.summary_leave)) assertTrue("${activity.resources.getResourceEntryName(id)} is off the screen", inside(activity.findViewById(id)))
    }

    private fun describe(v: View) = (v as? TextView)?.text?.toString() ?: v.contentDescription?.toString() ?: v.javaClass.simpleName

    private fun inside(view: View): Boolean {
        var x = 0f
        var y = 0f
        var v: View? = view
        while (v != null && v !== activity.root) {
            x += v.left + v.translationX - (if (v !== view) v.scrollX else 0)
            y += v.top + v.translationY - (if (v !== view) v.scrollY else 0)
            v = v.parent as? View
        }
        // Inside a scrolling row a card may be out of sight; that is what scrolling is for.
        var p = view.parent
        while (p != null) { if (p is android.widget.HorizontalScrollView || p is android.widget.ScrollView) return true; p = p.parent }
        return x >= -1 && y >= -1 && x + view.width <= activity.root.width + 1 && y + view.height <= activity.root.height + 1
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land-xxhdpi")
    fun `every screen on a small phone`() {
        screenPx = 1920 to 1080
        settle()
        everyScreen("playtest-small")
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun `every screen on a big tablet`() {
        screenPx = 2560 to 1600
        settle()
        everyScreen("playtest-tablet")
    }

    // --- online --------------------------------------------------------------------------------------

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

    private fun await(what: String, other: MainActivity? = null, seconds: Float = 10f, done: () -> Boolean) {
        val deadline = System.nanoTime() + (seconds * 1e9f).toLong()
        while (!done()) {
            if (System.nanoTime() > deadline) throw AssertionError("timed out waiting for $what")
            activity.step(frame)
            other?.step(frame)
            Thread.sleep(4)
        }
    }

    /** Two phones in one room, the guest ready; returns the guest. */
    private fun room(): MainActivity {
        val guest = launch()
        tap(activity.getString(R.string.menu_online))
        tap(activity.getString(R.string.online_create))
        await("a room code") { activity.room?.code != null }
        tap(guest.getString(R.string.menu_online), guest)
        field(R.string.field_code, guest).setText(activity.room!!.code!!)
        tap(guest.getString(R.string.online_join), guest)
        await("the two phones to see each other", guest) { activity.session!!.peerConnected && guest.session!!.peerConnected }
        tap(guest.getString(R.string.lobby_ready), guest)
        await("ready", guest) { activity.session!!.canStart }
        settle()
        return guest
    }

    private fun startOnline(guest: MainActivity) {
        tap(activity.getString(R.string.lobby_start))
        await("both phones in the stage", guest) { activity.screen is GameScreen && guest.screen is GameScreen }
        settle()
        settle(guest)
    }

    @Test
    fun `the navigator's Back to lobby on the summary and in the pause menu takes both phones back to the room`() {
        broker()
        val guest = room()
        startOnline(guest)
        val run = activity.session!!.run as StageRun
        run.startNow()
        run.placeAt(run.track.finishS - 20f, 0f, 25f)
        await("the result on both phones", guest, 20f) { guest.session!!.run?.result != null }
        repeat(120) { activity.step(frame); guest.step(frame) }
        settle(guest)
        assertTrue(visible(R.id.summary_panel, guest))
        assertEquals(guest.getString(R.string.back_to_lobby), guest.findViewById<TextView>(R.id.summary_leave).text.toString())
        guest.findViewById<View>(R.id.summary_leave).performClick()
        await("both phones back in the room", guest) { activity.screen is LobbyScreen && guest.screen is LobbyScreen }
        assertNotNull("the guest left the room", guest.room)
        assertTrue(activity.session!!.peerConnected)

        // Again from the pause menu, mid-stage.
        tap(guest.getString(R.string.lobby_ready), guest)
        await("ready", guest) { activity.session!!.canStart }
        settle()
        startOnline(guest)
        key(KeyEvent.KEYCODE_P, true, guest)
        await("the stage to pause", guest) { activity.session!!.run!!.paused && guest.session!!.run?.paused == true }
        settle(guest)
        assertTrue(visible(R.id.pause_panel, guest))
        guest.findViewById<View>(R.id.pause_leave).performClick()
        await("both phones back in the room", guest) { activity.screen is LobbyScreen && guest.screen is LobbyScreen }
        assertNotNull(guest.room)
    }

    @Test
    fun `an online session played round, with choices, a stage to the end, next stage, pauses from either phone, a drop and back to the room`() {
        val broker = broker()
        val guest = room()
        // The host changes everything in the room; the guest follows.
        val farm = Stages.shown.first()
        val times = activity.resources.getStringArray(R.array.times)
        val weathers = activity.resources.getStringArray(R.array.weathers)
        tap(Stages.all[6].name)
        activity.session!!.selectTime(TimeOfDay.NIGHT)
        activity.session!!.selectWeather(Weather.SNOW)
        activity.session!!.selectCar(2)
        await("the choices on the guest's phone", guest) {
            guest.session!!.setup == activity.session!!.setup
        }
        settle(guest)
        assertTrue(says(times[TimeOfDay.NIGHT.ordinal], guest))
        assertTrue(says(weathers[Weather.SNOW.ordinal], guest))
        snap("playtest-online-lobby-guest", guest)
        activity.session!!.selectStage(farm.index)
        await("the stage on the guest's phone", guest) { guest.session!!.stageIndex == farm.index }

        startOnline(guest)
        val run = activity.session!!.run as StageRun
        assertEquals(farm, run.stage)
        // Pause from the navigator's phone, resume from the driver's.
        frames(4f)
        key(KeyEvent.KEYCODE_P, true, guest)
        await("the navigator's pause to stop the car", guest) { run.paused }
        await("both phones to show it", guest) { guest.session!!.run?.paused == true }
        frames(0.2f, guest)
        assertTrue(visible(R.id.pause_panel, guest))
        activity.findViewById<View>(R.id.pause_resume).performClick()
        await("the resume to reach the navigator", guest) { !run.paused && guest.session!!.run?.paused == false }

        // The room service cuts both phones off; they come back and the stage is held until resumed.
        key(KeyEvent.KEYCODE_W, true)
        await("the car to move", guest, 20f) { run.phase == Phase.RUNNING && run.speed > 3f }
        broker.dropAll()
        await("both back after the drop", guest, 20f) { activity.session!!.peerPresent && guest.session!!.peerPresent && activity.room?.status == com.pacenote.online.RoomLink.Status.LIVE }
        key(KeyEvent.KEYCODE_W, false)
        if (run.paused) activity.findViewById<View>(R.id.pause_resume).performClick()
        frames(0.5f)
        assertFalse(run.paused)

        // To the finish: both phones agree.
        run.placeAt(run.track.finishS - 20f, 0f, 25f)
        await("the result on both phones", guest, 20f) { run.result != null && guest.session!!.run?.result != null }
        assertEquals(run.result, guest.session!!.run!!.result)
        repeat(120) { activity.step(frame); guest.step(frame) }
        settle()
        settle(guest)
        assertTrue(visible(R.id.summary_panel))
        assertTrue(visible(R.id.summary_panel, guest))
        snap("playtest-online-summary-host")
        snap("playtest-online-summary-guest", guest)

        // Next stage: both go on to the next card.
        activity.findViewById<View>(R.id.summary_next).performClick()
        val next = Stages.after(farm.index)
        await("both phones on the next stage", guest) {
            activity.session!!.run?.stage == next && guest.session!!.run?.stage == next && guest.session!!.run?.result == null
        }
        assertFalse(visible(R.id.summary_panel, guest))

        // Back to the room, change the stage there, and play it.
        key(KeyEvent.KEYCODE_P, true)
        frames(0.1f)
        activity.findViewById<View>(R.id.pause_leave).performClick()
        await("both in the room", guest) { activity.screen is LobbyScreen && guest.screen is LobbyScreen }
        tap(Stages.all[5].name)
        await("the stage choice to arrive", guest) { guest.session!!.stageIndex == 5 }
        tap(guest.getString(R.string.lobby_ready), guest)
        await("ready", guest) { activity.session!!.canStart }
        settle()
        startOnline(guest)
        assertEquals(Stages.all[5], guest.session!!.run!!.stage)

        // The navigator's phone goes away for good mid-stage: the driver is told.
        guest.showMenu()
        await("the driver to be told", null, 15f) { activity.screen is OnlineScreen }
        settle()
        assertTrue(says(activity.getString(R.string.lost_left)))
    }

    @Test
    fun `roles swapped, the guest drives and the host navigates, and the result reaches both`() {
        broker()
        val guest = room()
        tap(activity.getString(R.string.lobby_swap))
        await("the swap to arrive", guest) { guest.session!!.drives && !activity.session!!.drives }
        startOnline(guest)
        val run = guest.session!!.run as StageRun
        await("the host's phone to follow", guest) { activity.session!!.run != null }
        run.startNow()
        run.placeAt(run.track.finishS - 20f, 0f, 25f)
        await("the result on both phones", guest, 20f) { run.result != null && activity.session!!.run?.result != null }
        assertEquals(run.result, activity.session!!.run!!.result)
        repeat(120) { activity.step(frame); guest.step(frame) }
        settle()
        // The host is in charge even when navigating: it has Next and Run it again.
        assertTrue(visible(R.id.summary_next))
        assertTrue(visible(R.id.summary_retry))
        activity.findViewById<View>(R.id.summary_retry).performClick()
        await("a fresh run on the guest's phone", guest) { (guest.session!!.run as? StageRun)?.let { it !== run && it.phase == Phase.COUNTDOWN } == true }
        assertTrue(abs(guest.session!!.run!!.carS - run.track.startS) < 1f)
    }
}
