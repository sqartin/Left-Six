package com.pacenote.rally

import android.graphics.Rect
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.pacenote.core.game.Outcome
import com.pacenote.core.game.Phase
import com.pacenote.core.game.RunView
import com.pacenote.core.game.StageRun
import com.pacenote.core.sim.GameEvent
import com.pacenote.rally.ads.BannerSlot
import com.pacenote.rally.game.GameSound
import com.pacenote.rally.ui.Ui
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

/**
 * Where ads go and where they never do. Banners only at the foot of the stage select, the
 * garage, the online screen and the room, never over a button; a full-screen ad only as a
 * finished stage's result comes up, paced by AdPacing, never in a race. The ad SDK never starts
 * here: the app gets a [FakeAds].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w800dp-h360dp-land-xxhdpi")
class AdsFlowTest {

    private lateinit var activity: MainActivity
    private val frame = 1f / 60f
    private var server: TestBroker? = null
    private val opened = ArrayList<MainActivity>()
    private var screenPx = 2400 to 1080
    private var now = 0L
    private val minute = 60_000L

    /** The game's sound, as far as ads care: whether it is held. */
    private class Sound : GameSound {
        var paused = false
        var pauses = 0
        override fun frame(run: RunView?, driving: Boolean, throttle: Boolean) = Unit
        override fun onEvent(event: GameEvent, run: RunView) = Unit
        override fun say(text: String, pitch: Float, rate: Float, urgent: Boolean) = Unit
        override fun tap() = Unit
        override fun levels(engine: Float, effects: Float) = Unit
        override fun pause() { paused = true; pauses++ }
        override fun resume() { paused = false }
        override fun release() = Unit
    }

    private val sounds = HashMap<MainActivity, Sound>()

    @Before
    fun open() {
        ShadowChoreographer.setPaused(true)
        MainActivity.worldFactory = null
        MainActivity.soundFactory = { a -> Sound().also { sounds[a] = it } }
        MainActivity.adsFactory = { FakeAds() }
        MainActivity.adClock = { now }
        MainActivity.transitions = false
        activity = launch()
    }

    @After
    fun close() {
        opened.forEach { runCatching { it.showMenu() } }
        server?.stop()
        MainActivity.roomOptions = com.pacenote.online.MqttOptions()
        MainActivity.soundFactory = null
        MainActivity.adClock = { android.os.SystemClock.elapsedRealtime() }
        MainActivity.transitions = true
    }

    private fun launch(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get().also { opened += it; settle(it) }

    private fun ads(a: MainActivity = activity) = a.ads as FakeAds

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

    private fun tap(label: String, a: MainActivity = activity) {
        var view: View = all(a.root).filterIsInstance<TextView>().firstOrNull { it.text.toString() == label }
            ?: all(a.root).firstOrNull { it.contentDescription?.toString() == label && it.hasOnClickListeners() }
            ?: throw AssertionError("nothing on screen says \"$label\"")
        while (!view.hasOnClickListeners()) view = view.parent as? View ?: break
        view.performClick()
        settle(a)
    }

    private fun says(label: String, a: MainActivity = activity) = all(a.root).filterIsInstance<TextView>().any { it.text.toString() == label }

    private fun bannerSlots(a: MainActivity = activity) = all(a.root).filterIsInstance<BannerSlot>()

    private fun snap(name: String, a: MainActivity = activity) {
        settle(a)
        Screens.save(a.root, name)
    }

    /** Puts the running stage's car just short of the line, lets it cross and waits for the result. */
    private fun finishStage(a: MainActivity = activity) {
        val run = a.session!!.run as StageRun
        if (run.phase == Phase.COUNTDOWN) run.startNow()
        run.placeAt(run.track.finishS - 20f, 0f, 25f)
        frames(3f, a)
        assertEquals(Outcome.FINISHED, run.result?.outcome)
        assertEquals(View.VISIBLE, a.findViewById<View>(R.id.summary_panel).visibility)
    }

    private fun retry(a: MainActivity = activity) {
        a.findViewById<View>(R.id.summary_retry).performClick()
        frames(0.1f, a)
        assertEquals(Phase.COUNTDOWN, a.session!!.run!!.phase)
    }

    // --- banners --------------------------------------------------------------------------------

    @Test
    fun `consent and the ads start once, at launch`() {
        assertEquals(1, ads().started)
    }

    @Test
    fun `banners show on the stage select, garage, online and room screens and nowhere else`() {
        broker()
        assertTrue(activity.screen is MenuScreen)
        assertTrue("a banner on the main menu", bannerSlots().isEmpty())
        assertTrue(ads().banners.isEmpty())

        val withBanner = listOf(
            R.string.menu_solo to SoloScreen::class.java,
            R.string.menu_garage to GarageScreen::class.java,
            R.string.menu_online to OnlineScreen::class.java,
        )
        for ((entry, screen) in withBanner) {
            tap(activity.getString(entry))
            assertTrue(screen.isInstance(activity.screen))
            assertEquals("${screen.simpleName} has no banner", 1, bannerSlots().size)
            assertEquals("${screen.simpleName} did not ask for one", 1, ads().banners.size)
            tap(activity.getString(R.string.lobby_back))
            assertTrue("the banner stayed after ${screen.simpleName}", ads().banners.isEmpty())
            assertTrue(bannerSlots().isEmpty())
        }

        tap(activity.getString(R.string.menu_settings))
        assertTrue(activity.screen is SettingsScreen)
        assertTrue("a banner in Settings", bannerSlots().isEmpty() && ads().banners.isEmpty())
        tap(activity.getString(R.string.lobby_back))

        // The room.
        activity.goOnline(null)
        settle()
        assertTrue(activity.screen is LobbyScreen)
        assertEquals(1, bannerSlots().size)
        assertEquals(1, ads().banners.size)
        activity.showMenu()
        settle()

        // The stage, its pause card and its result: none.
        tap(activity.getString(R.string.menu_play))
        assertTrue(activity.screen is GameScreen)
        frames(5f)
        assertTrue("a banner in the race", bannerSlots().isEmpty() && ads().banners.isEmpty())
        (activity.screen as GameScreen).game.onKeyDown(KeyEvent.KEYCODE_P, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_P))
        frames(0.2f)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.pause_panel).visibility)
        assertTrue("a banner on the pause card", bannerSlots().isEmpty() && ads().banners.isEmpty())
        activity.findViewById<View>(R.id.pause_resume).performClick()
        frames(0.2f)
        finishStage()
        assertTrue("a banner on the result", bannerSlots().isEmpty() && ads().banners.isEmpty())
    }

    /**
     * Where [view] shows on the screen, in the root's pixels, cut down to what its parents let be
     * seen (a list scrolled past it), or null when none of it shows.
     */
    private fun shown(view: View): Rect? {
        val r = Rect(0, 0, view.width, view.height)
        var v: View = view
        while (v !== activity.root) {
            val parent = v.parent as? View ?: return null
            r.offset(v.left + v.translationX.toInt() - parent.scrollX, v.top + v.translationY.toInt() - parent.scrollY)
            if (!r.intersect(0, 0, parent.width, parent.height)) return null
            v = parent
        }
        return if (r.isEmpty) null else r
    }

    /** No button, field or card may be under the banner, or off the screen. */
    private fun assertBannerClear(where: String) {
        val slot = bannerSlots().singleOrNull() ?: throw AssertionError("$where: no banner")
        val strip = shown(slot) ?: throw AssertionError("$where: the banner strip is not on screen")
        assertTrue("$where: the banner is ${strip.height()} px, under its reserved ${slot.minimumHeight}", strip.height() >= slot.minimumHeight)
        val screen = Rect(0, 0, activity.root.width, activity.root.height)
        assertEquals("$where: the banner is not at the foot of the screen", screen.bottom, strip.bottom)
        val controls = all(activity.root).filter { v ->
            (v.hasOnClickListeners() || v is android.widget.EditText) && !isInside(v, slot)
        }
        assertTrue("$where: no controls found", controls.size > 3)
        for (v in controls) {
            val r = shown(v) ?: continue // scrolled out of its list
            val name = (v as? TextView)?.text ?: v.contentDescription ?: v.javaClass.simpleName
            assertFalse("$where: \"$name\" $r is under the banner $strip", Rect.intersects(r, strip))
            assertTrue("$where: \"$name\" $r is off the screen $screen", screen.contains(r))
        }
        // And with the room the banner takes, no control has been pushed over another.
        val placed = controls.mapNotNull { v -> shown(v)?.let { v to it } }
        for ((i, a) in placed.withIndex()) for (b in placed.drop(i + 1)) {
            if (isInside(a.first, b.first) || isInside(b.first, a.first)) continue
            assertFalse("$where: ${label(a.first)} ${a.second} overlaps ${label(b.first)} ${b.second}", Rect.intersects(a.second, b.second))
        }
    }

    private fun label(v: View) = "\"" + ((v as? TextView)?.text ?: v.contentDescription ?: v.javaClass.simpleName) + "\""

    private fun isInside(v: View, parent: View): Boolean {
        var p: View? = v
        while (p != null) {
            if (p === parent) return true
            p = p.parent as? View
        }
        return false
    }

    private fun bannerScreens(prefix: String) {
        broker()
        for ((entry, name) in listOf(R.string.menu_solo to "solo", R.string.menu_garage to "garage", R.string.menu_online to "online")) {
            tap(activity.getString(entry))
            assertBannerClear("$prefix $name")
            snap("ads-$prefix-$name")
            tap(activity.getString(R.string.lobby_back))
        }
        activity.goOnline(null)
        await("a room code") { activity.room?.code != null }
        frames(0.1f)
        settle()
        assertBannerClear("$prefix lobby")
        snap("ads-$prefix-lobby")
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land-xxhdpi")
    fun `on a 640 x 360 phone the banner keeps clear of every control`() {
        screenPx = 1920 to 1080
        settle()
        bannerScreens("640x360")
    }

    @Test
    @Config(qualifiers = "w915dp-h412dp-land-xxhdpi")
    fun `on a 915 x 412 phone the banner keeps clear of every control`() {
        screenPx = 2745 to 1236
        settle()
        bannerScreens("915x412")
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun `on a 1280 x 800 tablet the banner keeps clear of every control`() {
        screenPx = 2560 to 1600
        settle()
        bannerScreens("1280x800")
    }

    @Test
    fun `with the keyboard up on the online screen the banner steps aside`() {
        tap(activity.getString(R.string.menu_online))
        val slot = bannerSlots().single()
        activity.screen!!.setInsets(0, 0, 0, Ui.dp(activity, 200f))
        settle()
        assertEquals(View.GONE, slot.visibility)
        activity.screen!!.setInsets(0, 0, 0, 0)
        settle()
        assertEquals(View.VISIBLE, slot.visibility)
    }

    // --- full-screen ads ------------------------------------------------------------------------

    @Test
    fun `a full-screen ad comes only on a result, every third finish at most and three minutes apart`() {
        val fake = ads()
        tap(activity.getString(R.string.menu_play))

        // A whole race and its pause card: never.
        (activity.screen as GameScreen).game.onKeyDown(KeyEvent.KEYCODE_W, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_W))
        frames(8f)
        assertEquals(Phase.RUNNING, activity.session!!.run!!.phase)
        (activity.screen as GameScreen).game.onKeyDown(KeyEvent.KEYCODE_P, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_P))
        frames(2f)
        assertEquals(0, fake.interstitialRequests)
        activity.findViewById<View>(R.id.pause_resume).performClick()
        frames(0.2f)

        // The first finish after launch, and the second: no.
        now = 1 * minute
        finishStage()
        assertEquals(0, fake.interstitialRequests)
        retry()
        now = 2 * minute
        finishStage()
        assertEquals(0, fake.interstitialRequests)

        // The third: one, with the game's sound held until it is closed.
        retry()
        now = 3 * minute
        val sound = sounds.getValue(activity)
        finishStage()
        assertEquals(1, fake.interstitialRequests)
        assertTrue(fake.covering)
        assertTrue("the game's sound plays over the ad", sound.paused)
        frames(1f)
        fake.close()
        assertFalse("the sound did not come back", sound.paused)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.summary_panel).visibility)

        // Three more, but inside three minutes of that one: no.
        for (t in listOf(3 * minute + 40_000, 4 * minute + 20_000, 5 * minute + 50_000)) {
            retry()
            now = t
            finishStage()
        }
        assertEquals(1, fake.interstitialRequests)

        // The next, past the three minutes: yes. Nothing loaded: skipped without a word.
        fake.loaded = false
        retry()
        now = 6 * minute + 30_000
        val pausesBefore = sound.pauses
        finishStage()
        assertEquals(2, fake.interstitialRequests)
        assertEquals(1, fake.interstitialsShown)
        assertFalse(fake.covering)
        assertEquals("the sound was held for an ad that never came", pausesBefore, sound.pauses)

        // One loaded by the next finish: that one shows.
        fake.loaded = true
        retry()
        now = 7 * minute
        finishStage()
        assertEquals(3, fake.interstitialRequests)
        assertEquals(2, fake.interstitialsShown)
        fake.close()
    }

    @Test
    fun `a stage that ends in a wreck or out of time is not a finish`() {
        val fake = ads()
        tap(activity.getString(R.string.menu_play))
        for (i in 1..4) {
            val run = activity.session!!.run as StageRun
            run.startNow()
            now = i * 10 * minute
            // Out of time: the clock runs out with the car stood at the start.
            run.addTime(-run.timeLeft - 1f)
            frames(3f)
            assertEquals(Outcome.TIME_UP, run.result?.outcome)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.summary_panel).visibility)
            retry()
        }
        assertEquals(0, fake.interstitialRequests)
    }

    // --- online ---------------------------------------------------------------------------------

    private fun broker(): TestBroker {
        server?.let { return it }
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

    @Test
    fun `online, each phone has its own full-screen ad on the result and the room carries on`() {
        broker()
        val driver = activity
        val navigator = launch()
        driver.goOnline(null)
        settle(driver)
        await("a room code") { driver.room?.code != null }
        navigator.goOnline(driver.room!!.code)
        settle(navigator)
        await("the two phones to see each other", navigator) { driver.session!!.peerConnected && navigator.session!!.peerConnected }
        tap(navigator.getString(R.string.lobby_ready), navigator)
        await("ready to arrive", navigator) { driver.session!!.canStart }
        tap(driver.getString(R.string.lobby_start), driver)
        await("both phones in the stage", navigator) { driver.screen is GameScreen && navigator.screen is GameScreen }

        // The navigator's phone has its own count: it has finished fewer stages since launch.
        repeat(3) { i ->
            now = (i + 1) * 10 * minute
            val real = driver.session!!.run as StageRun
            await("the stage under way on both phones", navigator) { navigator.session!!.run?.phase != null }
            if (real.phase == Phase.COUNTDOWN) real.startNow()
            assertEquals(0, ads(driver).interstitialRequests + ads(navigator).interstitialRequests)
            real.placeAt(real.track.finishS - 20f, 0f, 25f)
            await("the result on both phones", navigator, 30f) {
                driver.findViewById<View>(R.id.summary_panel).visibility == View.VISIBLE &&
                    navigator.findViewById<View>(R.id.summary_panel).visibility == View.VISIBLE
            }
            if (i < 2) {
                assertEquals(0, ads(driver).interstitialRequests)
                assertEquals(0, ads(navigator).interstitialRequests)
                driver.findViewById<View>(R.id.summary_retry).performClick()
                await("the next run on both phones", navigator) {
                    navigator.findViewById<View>(R.id.summary_panel).visibility != View.VISIBLE &&
                        driver.findViewById<View>(R.id.summary_panel).visibility != View.VISIBLE
                }
            }
        }
        assertEquals("the driver's phone", 1, ads(driver).interstitialRequests)
        assertEquals("the navigator's phone", 1, ads(navigator).interstitialRequests)
        assertTrue(sounds.getValue(navigator).paused)

        // The navigator is still in the ad when the driver goes again: the room keeps up.
        driver.findViewById<View>(R.id.summary_retry).performClick()
        await("the next run on the navigator's phone", navigator) {
            navigator.session!!.run?.result == null && navigator.session!!.run?.stage?.index == driver.session!!.run!!.stage.index
        }
        assertNull(navigator.session!!.lost)
        ads(navigator).close()
        ads(driver).close()
        assertFalse(sounds.getValue(navigator).paused)
        await("the navigator's result to clear", navigator) { navigator.findViewById<View>(R.id.summary_panel).visibility != View.VISIBLE }
        assertNotNull(navigator.session!!.run)
    }

    // --- privacy ----------------------------------------------------------------------------------

    @Test
    fun `privacy options are in Settings only when the consent rules ask for them`() {
        tap(activity.getString(R.string.menu_settings))
        assertFalse(says(activity.getString(R.string.privacy_options)))
        ads().privacyRequired = true
        activity.step(frame)
        settle()
        assertTrue(says(activity.getString(R.string.privacy_options)))
        tap(activity.getString(R.string.privacy_options))
        assertEquals(1, ads().privacyShown)
        snap("ads-settings-privacy")
    }
}
