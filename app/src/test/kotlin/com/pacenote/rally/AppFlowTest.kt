package com.pacenote.rally

import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.pacenote.core.game.DriverInput
import com.pacenote.core.game.Outcome
import com.pacenote.core.game.Phase
import com.pacenote.core.game.Role
import com.pacenote.core.net.LocalLink
import com.pacenote.core.session.Session
import com.pacenote.rally.ui.GameScreen
import com.pacenote.rally.ui.JoinScreen
import com.pacenote.rally.ui.LobbyScreen
import com.pacenote.rally.ui.MenuScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import kotlin.math.max
import kotlin.math.sqrt

/** Walks the app the way two players would, on a 2400 x 1080 phone held sideways. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w800dp-h360dp-land-xxhdpi")
class AppFlowTest {

    private lateinit var activity: MainActivity
    private val frame = 1f / 60f

    @Before
    fun open() {
        // The app's frame loop re-arms itself forever; the tests step it by hand instead.
        ShadowChoreographer.setPaused(true)
        activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
    }
    private val idle = DriverInput()

    private fun frames(seconds: Float) = repeat((seconds / frame).toInt()) { activity.step(frame) }

    private fun click(id: Int) {
        assertTrue("nothing to click", activity.findViewById<View>(id).performClick())
        // With the frame loop held, nothing lays out a newly shown screen unless asked.
        Screens.size(activity.root, 2400, 1080)
    }

    private fun text(id: Int): String = activity.findViewById<TextView>(id).text.toString()

    private fun shown(id: Int): Boolean = activity.findViewById<View>(id).visibility == View.VISIBLE

    private fun snap(name: String) {
        shadowOf(Looper.getMainLooper()).idle()
        Screens.size(activity.root, 2400, 1080)
        Screens.save(activity.root, name)
    }

    private fun stageRow(index: Int): View = activity.findViewById<LinearLayout>(R.id.stage_list).getChildAt(index)

    @Test
    fun `opens on the menu with the three stages`() {
        assertTrue(activity.screen is MenuScreen)
        assertEquals(3, activity.findViewById<LinearLayout>(R.id.stage_list).childCount)
        assertEquals("Ridge Road", stageRow(0).findViewById<TextView>(R.id.stage_name).text)
        assertTrue(stageRow(0).isSelected)
        snap("menu")
    }

    @Test
    fun `play on this device starts the chosen stage in split screen`() {
        stageRow(1).performClick()
        click(R.id.menu_split)

        val session = activity.session!!
        assertTrue(activity.screen is GameScreen)
        assertEquals(Session.Mode.SPLIT, session.mode)
        assertEquals("Switchback Pass", session.run!!.stage.name)
    }

    @Test
    fun `running out of time shows the summary, and the crew can run it again`() {
        click(R.id.menu_split)
        val first = activity.session!!.run!!

        frames(3f + first.stage.startTime + 2f)

        assertEquals(Outcome.TIME_UP, first.result!!.outcome)
        assertTrue(shown(R.id.summary_panel))
        assertEquals("Out of time", text(R.id.summary_title))
        assertFalse("no next stage after a failure", shown(R.id.summary_next))
        snap("summary-out-of-time")

        click(R.id.summary_retry)
        frames(0.1f)

        val second = activity.session!!.run!!
        assertTrue(second !== first)
        assertEquals(Phase.COUNTDOWN, second.phase)
        assertFalse(shown(R.id.summary_panel))
    }

    @Test
    fun `a stage can be driven to the finish with the keyboard, and the time is kept as the best`() {
        click(R.id.menu_split)
        val game = (activity.screen as GameScreen).game
        val run = activity.session!!.run!!
        val held = HashSet<Int>()
        fun hold(key: Int, down: Boolean) {
            if (down == key in held) return
            if (down) held += key else held -= key
            val action = if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP
            game.dispatchKeyEvent(KeyEvent(action, key))
        }

        var guard = 200 * 60
        while (run.result == null && guard-- > 0) {
            // A plain "stay in the middle, slow down for bends" driver.
            val v = run.speed
            val here = run.track.curvatureAt(run.carS + 6f)
            var tightest = 0f
            var ahead = 0f
            while (ahead <= 70f) {
                tightest = max(tightest, abs(run.track.curvatureAt(run.carS + ahead)))
                ahead += 5f
            }
            val wanted = here * v * v * 0.075f - run.carLat * 0.45f
            hold(KeyEvent.KEYCODE_D, wanted > 0.12f)
            hold(KeyEvent.KEYCODE_A, wanted < -0.12f)
            val safe = if (tightest < 0.002f) 99f else sqrt(8.5f / tightest)
            hold(KeyEvent.KEYCODE_S, v > safe + 2f)
            hold(KeyEvent.KEYCODE_W, v < safe)
            activity.step(frame)
        }
        held.toList().forEach { hold(it, false) }

        val result = run.result!!
        assertEquals("damage ${result.damage}, covered ${result.progress}", Outcome.FINISHED, result.outcome)
        frames(2f)
        assertTrue(shown(R.id.summary_panel))
        assertEquals("Stage complete", text(R.id.summary_title))
        assertEquals("New best time", text(R.id.summary_best))
        assertEquals(result.totalTime, activity.bestTimes.of(0))
        assertTrue(shown(R.id.summary_next))
        snap("summary-finished")

        click(R.id.summary_next)
        frames(0.1f)
        assertEquals("Switchback Pass", activity.session!!.run!!.stage.name)
    }

    @Test
    fun `back pauses the stage and back again resumes it`() {
        click(R.id.menu_split)
        frames(4f)

        @Suppress("DEPRECATION")
        activity.onBackPressed()
        frames(0.1f)
        assertTrue(activity.session!!.run!!.paused)
        assertTrue(shown(R.id.pause_panel))
        snap("paused")

        @Suppress("DEPRECATION")
        activity.onBackPressed()
        frames(0.1f)
        assertFalse(activity.session!!.run!!.paused)
        assertFalse(shown(R.id.pause_panel))
    }

    @Test
    fun `leaving a shared-screen stage from the pause menu goes back to the menu`() {
        click(R.id.menu_split)
        frames(4f)
        activity.session!!.setPaused(true)
        frames(0.1f)

        click(R.id.pause_leave)

        assertTrue(activity.screen is MenuScreen)
        assertNull(activity.session)
    }

    @Test
    fun `the app going to the background pauses the stage`() {
        click(R.id.menu_split)
        frames(4f)

        (activity.screen as GameScreen).pauseForBackground()

        assertTrue(activity.session!!.run!!.paused)
    }

    @Test
    fun `a joining phone sees the host's choices and follows it into the stage`() {
        val (hostEnd, clientEnd) = LocalLink.pair()
        val host = Session.host(hostEnd) { 7L }
        activity.joined(clientEnd)
        fun both(seconds: Float) = repeat((seconds / frame).toInt()) {
            host.update(frame, idle)
            activity.step(frame)
        }
        both(0.1f)
        host.selectStage(2)
        host.swapRoles()
        both(0.1f)

        assertTrue(activity.screen is LobbyScreen)
        assertEquals("You drive", text(R.id.lobby_role))
        assertTrue(stageRow(2).isSelected)
        assertFalse("only the host starts", shown(R.id.lobby_start))
        snap("lobby-joined")

        host.start()
        both(0.1f)

        assertTrue(activity.screen is GameScreen)
        assertEquals(Role.DRIVER, activity.session!!.role)
        assertEquals("Drowned Wood", activity.session!!.run!!.stage.name)

        host.backToLobby()
        both(0.1f)
        assertTrue(activity.screen is LobbyScreen)
    }

    @Test
    fun `if the other phone leaves, the menu says so`() {
        val (hostEnd, clientEnd) = LocalLink.pair()
        val host = Session.host(hostEnd) { 7L }
        activity.joined(clientEnd)
        repeat(6) {
            host.update(frame, idle)
            activity.step(frame)
        }

        host.close()
        frames(0.1f)

        assertTrue(activity.screen is MenuScreen)
        assertEquals("The other player left.", text(R.id.menu_message))
        assertTrue(shown(R.id.menu_message))
    }

    @Test
    fun `hosting waits for a phone and cannot start alone`() {
        click(R.id.menu_host)
        frames(0.1f)

        assertTrue(activity.screen is LobbyScreen)
        assertTrue(activity.isHosting)
        assertEquals("Hosting on Wi-Fi", text(R.id.lobby_title))
        assertFalse(activity.findViewById<View>(R.id.lobby_start).isEnabled)
        snap("lobby-host")

        click(R.id.lobby_leave)
        assertTrue(activity.screen is MenuScreen)
        assertFalse(activity.isHosting)
    }

    @Test
    fun `join asks for an address when none was typed`() {
        click(R.id.menu_join)
        assertTrue(activity.screen is JoinScreen)

        click(R.id.join_connect)

        assertTrue(shown(R.id.join_error))
        assertEquals("Enter the address shown on the host's screen.", text(R.id.join_error))
        snap("join")
    }
}
