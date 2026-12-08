package com.pacenote.rally

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import com.pacenote.core.game.Stages
import com.pacenote.rally.ads.Ads
import com.pacenote.rally.ui.LobbyScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import java.io.File

/**
 * The app's own screens for the store's "how to play" reel (`store/reels/make_reels_tr.py`): two
 * phones, one makes a room and the other types its code, both end up ready in the lobby. The
 * screens are the real views, saved at 2400 x 1080 into `<dir>/screens/`, with the banner strip
 * left empty (an ad of ours in a promo video would only be a grey box).
 *
 * Only runs when asked: `gradle :app:testDebugUnitTest --tests '*ReelScreensTest*' -Preel=<dir>`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w800dp-h360dp-land-xxhdpi")
class ReelScreensTest {

    private val dir = System.getProperty("reel.dir")?.takeIf { it.isNotBlank() }
    private val frame = 1f / 60f
    private var server: TestBroker? = null
    private val opened = ArrayList<MainActivity>()

    /** The test ad network without its grey banner. */
    private class NoBanner(private val ads: FakeAds = FakeAds()) : Ads by ads {
        override fun showBanner(slot: FrameLayout) = Unit
        override fun removeBanner(slot: FrameLayout) = Unit
    }

    @Before
    fun open() {
        ShadowChoreographer.setPaused(true)
        MainActivity.worldFactory = null
        MainActivity.soundFactory = null
        MainActivity.adsFactory = { NoBanner() }
        MainActivity.transitions = false
    }

    @After
    fun close() {
        opened.forEach { it.showMenu() }
        server?.stop()
        MainActivity.roomOptions = com.pacenote.online.MqttOptions()
        MainActivity.adsFactory = { FakeAds() }
        MainActivity.transitions = true
    }

    private fun launch(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get().also { opened += it; settle(it) }

    private fun settle(a: MainActivity) {
        shadowOf(Looper.getMainLooper()).idle()
        Screens.size(a.root, 2400, 1080)
    }

    private fun all(view: View, into: ArrayList<View> = ArrayList()): List<View> {
        if (view.visibility != View.VISIBLE) return into
        into += view
        if (view is ViewGroup) for (i in 0 until view.childCount) all(view.getChildAt(i), into)
        return into
    }

    private fun tap(label: String, a: MainActivity) {
        val words = all(a.root).filterIsInstance<TextView>().firstOrNull { it.text.toString() == label && it !is EditText }
            ?: all(a.root).firstOrNull { it.contentDescription?.toString() == label && it.hasOnClickListeners() }
            ?: throw AssertionError("nothing on screen says \"$label\"")
        var view: View = words
        while (!view.hasOnClickListeners()) view = view.parent as? View ?: break
        assertTrue("\"$label\" is not a button", view.hasOnClickListeners() && view.isEnabled)
        view.performClick()
        settle(a)
    }

    private fun field(hint: Int, a: MainActivity): EditText =
        all(a.root).filterIsInstance<EditText>().first { it.hint.toString() == a.getString(hint) }

    private fun snap(name: String, a: MainActivity) {
        a.step(frame)
        settle(a)
        val out = File(dir!!, "screens").apply { mkdirs() }
        val bitmap = android.graphics.Bitmap.createBitmap(a.root.width, a.root.height, android.graphics.Bitmap.Config.ARGB_8888)
        a.root.draw(android.graphics.Canvas(bitmap))
        File(out, "$name.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun await(what: String, a: MainActivity, b: MainActivity?, done: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (!done()) {
            if (System.nanoTime() > deadline) throw AssertionError("timed out waiting for $what")
            a.step(frame)
            b?.step(frame)
            Thread.sleep(4)
        }
    }

    @Test
    fun screens() {
        assumeTrue("only with -Preel=<dir>", dir != null)
        val b = TestBroker.start().also { server = it }
        MainActivity.roomOptions = com.pacenote.online.MqttOptions(
            brokers = listOf(b.url, b.url, b.url), joinTimeoutMs = 2_000, heartbeatMs = 500, backoffMs = listOf(100, 300),
        )
        val driver = launch()
        val navigator = launch()
        snap("menu", driver)

        // Phone A makes a room and gets a code.
        tap(driver.getString(R.string.menu_online), driver)
        field(R.string.field_name, driver).setText("Deniz")
        snap("online", driver)
        tap(driver.getString(R.string.online_create), driver)
        assertTrue(driver.screen is LobbyScreen)
        await("a room code", driver, null) { driver.room?.code != null }
        val code = driver.room!!.code!!
        assertEquals(5, code.length)
        snap("host-code", driver)
        File(dir!!, "screens/code.txt").writeText(code)

        // Phone B types it.
        tap(navigator.getString(R.string.menu_online), navigator)
        field(R.string.field_name, navigator).setText("Efe")
        snap("join-empty", navigator)
        field(R.string.field_code, navigator).setText(code)
        snap("join-typed", navigator)
        tap(navigator.getString(R.string.online_join), navigator)
        await("the two phones to see each other", driver, navigator) {
            driver.session!!.peerConnected && navigator.session!!.peerConnected && navigator.session!!.peerName == "Deniz"
        }
        snap("host-joined", driver)
        snap("guest-joined", navigator)
        tap(navigator.getString(R.string.lobby_ready), navigator)
        await("ready to arrive", driver, navigator) { driver.session!!.canStart }
        snap("host-ready", driver)
        snap("guest-ready", navigator)

        // The stage list with its difficulty ratings, for the "challenge" reel.
        val solo = launch()
        tap(solo.getString(R.string.menu_solo), solo)
        snap("stages", solo)
        for (i in listOf(5, 6, 8)) {
            runCatching { tap(Stages.all[i].name, solo) }.onSuccess { snap("stage-$i", solo) }
        }
    }
}
