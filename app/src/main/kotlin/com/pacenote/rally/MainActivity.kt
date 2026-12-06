package com.pacenote.rally

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.window.OnBackInvokedDispatcher
import com.pacenote.core.game.DriverInput
import com.pacenote.core.net.Address
import com.pacenote.core.net.Link
import com.pacenote.core.net.LinkHost
import com.pacenote.core.session.Session
import com.pacenote.rally.data.BestTimes
import com.pacenote.rally.game.Feedback
import com.pacenote.rally.net.Discovery
import com.pacenote.rally.net.Lan
import com.pacenote.rally.ui.GameScreen
import com.pacenote.rally.ui.JoinScreen
import com.pacenote.rally.ui.LobbyScreen
import com.pacenote.rally.ui.MenuScreen
import com.pacenote.rally.ui.Screen
import java.io.IOException

/**
 * The app's one activity. It owns the frame loop, the current [Session] and the network
 * plumbing, and swaps between the menu, the lobbies and the game.
 */
class MainActivity : Activity(), Choreographer.FrameCallback {

    lateinit var root: FrameLayout
        private set
    lateinit var bestTimes: BestTimes
        private set
    lateinit var discovery: Discovery
        private set
    var feedback: Feedback? = null
        private set

    /** The stage highlighted in the menu or the host's lobby. */
    var selectedStage = 0

    var session: Session? = null
        private set
    var screen: Screen? = null
        private set

    private var linkHost: LinkHost? = null
    val isHosting: Boolean get() = linkHost != null

    private var lastFrameNanos = 0L
    private var looping = false
    private val idle = DriverInput()
    private val background = Handler(Looper.getMainLooper())
    private val keepAlive = object : Runnable {
        override fun run() {
            // Keeps answering the other phone while this one is briefly in the background.
            session?.update(KEEP_ALIVE_SECONDS, idle)
            background.postDelayed(this, (KEEP_ALIVE_SECONDS * 1000f).toLong())
        }
    }
    private val insets = IntArray(4)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        root = FrameLayout(this)
        setContentView(root)
        root.setOnApplyWindowInsetsListener { _, windowInsets ->
            readInsets(windowInsets)
            screen?.setInsets(insets[0], insets[1], insets[2], insets[3])
            windowInsets
        }
        bestTimes = BestTimes(this)
        discovery = Discovery(this)
        feedback = Feedback(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { goBack() }
        }
        showMenu()
    }

    // --- moving between screens -----------------------------------------------------------------

    fun showMenu(message: String? = null) {
        endSession()
        show(MenuScreen(this, message))
    }

    fun playSplit() {
        endSession()
        session = Session.split().also {
            it.selectStage(selectedStage)
            it.start()
        }
        show(GameScreen(this))
    }

    fun hostGame() {
        endSession()
        val host = try {
            LinkHost()
        } catch (_: IOException) {
            showMenu(getString(R.string.host_failed))
            return
        }
        linkHost = host
        discovery.advertise(host.port)
        show(LobbyScreen(this))
    }

    fun joinGame() {
        endSession()
        show(JoinScreen(this))
    }

    /** The joining phone reached a host. */
    fun joined(link: Link) {
        session = Session.client(link)
        show(LobbyScreen(this))
    }

    /** Back to the lobby with the other phone still connected. */
    fun showLobby() {
        val current = session
        if (current == null || current.mode == Session.Mode.SPLIT) {
            showMenu()
            return
        }
        selectedStage = current.stageIndex
        show(LobbyScreen(this))
    }

    fun showGame() = show(GameScreen(this))

    /** While hosting: takes on a phone that has connected, if one is waiting. */
    fun acceptPeer() {
        if (session != null) return
        val link = linkHost?.takeLink() ?: return
        session = Session.host(link)
    }

    /** While hosting: forgets a phone that has gone, and waits for another. */
    fun dropPeer() {
        session?.close()
        session = null
    }

    /** What a joining player should type to reach this phone, or null off the network. */
    fun hostAddress(): String? {
        val host = linkHost ?: return null
        return Lan.localAddress()?.let { Address(it, host.port).toString() }
    }

    fun lostMessage(lost: Session.Lost): String = getString(
        when (lost) {
            Session.Lost.LINK_DROPPED -> R.string.lost_dropped
            Session.Lost.NO_ANSWER -> R.string.lost_no_answer
            Session.Lost.WRONG_VERSION -> R.string.lost_version
            Session.Lost.PEER_LEFT -> R.string.lost_left
        },
    )

    private fun show(next: Screen) {
        screen?.onLeave()
        currentFocus?.let { getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(it.windowToken, 0) }
        root.removeAllViews()
        screen = next
        root.addView(next.view)
        next.setInsets(insets[0], insets[1], insets[2], insets[3])
    }

    private fun endSession() {
        session?.close()
        session = null
        linkHost?.close()
        linkHost = null
        discovery.stopAdvertising()
    }

    private fun goBack() {
        val current = screen
        when {
            current == null || current.onBack() -> Unit
            current is MenuScreen -> finish()
            else -> showMenu()
        }
    }

    // Android 13 and later go through the back-invoked callback registered in onCreate;
    // this override is the same handler for the versions below it.
    @SuppressLint("GestureBackNavigation")
    @Deprecated("Only reached below Android 13.")
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() = goBack()

    // --- the frame loop -------------------------------------------------------------------------

    override fun doFrame(frameTimeNanos: Long) {
        if (!looping) return
        val dt = if (lastFrameNanos == 0L) 0f else ((frameTimeNanos - lastFrameNanos) / 1e9f).coerceIn(0f, MAX_FRAME_SECONDS)
        lastFrameNanos = frameTimeNanos
        step(dt)
        Choreographer.getInstance().postFrameCallback(this)
    }

    /** One frame of whatever screen is showing. The loop calls this; so can a test. */
    fun step(dt: Float) {
        screen?.frame(dt)
    }

    override fun onResume() {
        super.onResume()
        background.removeCallbacks(keepAlive)
        looping = true
        lastFrameNanos = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onPause() {
        super.onPause()
        looping = false
        Choreographer.getInstance().removeFrameCallback(this)
        (screen as? GameScreen)?.pauseForBackground()
        val current = session
        if (current != null && current.mode != Session.Mode.SPLIT) {
            background.postDelayed(keepAlive, (KEEP_ALIVE_SECONDS * 1000f).toLong())
        }
    }

    override fun onDestroy() {
        background.removeCallbacks(keepAlive)
        screen?.onLeave()
        endSession()
        feedback?.release()
        feedback = null
        super.onDestroy()
    }

    // --- full screen ----------------------------------------------------------------------------

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
    }

    private fun readInsets(windowInsets: WindowInsets) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val safe = windowInsets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime(),
            )
            insets[0] = safe.left
            insets[1] = safe.top
            insets[2] = safe.right
            insets[3] = safe.bottom
        } else {
            @Suppress("DEPRECATION")
            run {
                insets[0] = windowInsets.systemWindowInsetLeft
                insets[1] = windowInsets.systemWindowInsetTop
                insets[2] = windowInsets.systemWindowInsetRight
                insets[3] = windowInsets.systemWindowInsetBottom
            }
        }
    }

    private companion object {
        const val MAX_FRAME_SECONDS = 0.1f
        const val KEEP_ALIVE_SECONDS = 0.1f
    }
}
