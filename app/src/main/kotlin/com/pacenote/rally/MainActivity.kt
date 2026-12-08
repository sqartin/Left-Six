package com.pacenote.rally

import android.annotation.SuppressLint
import android.animation.ValueAnimator
import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.window.OnBackInvokedDispatcher
import com.pacenote.core.game.DriverInput
import com.pacenote.core.game.Stages
import com.pacenote.core.session.Session
import android.net.ConnectivityManager
import com.pacenote.online.MqttLink
import com.pacenote.online.MqttOptions
import com.pacenote.online.RoomLink
import com.pacenote.rally.ads.AdMobAds
import com.pacenote.rally.ads.AdPacing
import com.pacenote.rally.ads.Ads
import com.pacenote.rally.audio.GameAudio
import com.pacenote.rally.data.BestTimes
import com.pacenote.rally.data.Prefs
import com.pacenote.rally.game.Feedback
import com.pacenote.rally.gl.WorldView
import com.pacenote.rally.game.GameSound
import com.pacenote.rally.game.WorldLayer
import com.pacenote.rally.ui.Backdrop
import com.pacenote.rally.ui.GameScreen
import com.pacenote.rally.ui.GarageScreen
import com.pacenote.rally.ui.LobbyScreen
import com.pacenote.rally.ui.MenuScreen
import com.pacenote.rally.ui.OnlineScreen
import com.pacenote.rally.ui.Screen
import com.pacenote.rally.ui.SettingsScreen
import com.pacenote.rally.ui.SoloScreen
import com.pacenote.rally.ui.StageProfile
import com.pacenote.rally.voice.VoiceChat

/**
 * The app's one activity. It owns the frame loop, the current [Session] and the connection to
 * the other phone, and swaps between the menus, the lobby and the game.
 */
class MainActivity : Activity(), Choreographer.FrameCallback {

    lateinit var root: FrameLayout
        private set
    lateinit var bestTimes: BestTimes
        private set
    lateinit var prefs: Prefs
        private set
    var feedback: Feedback? = null
        private set
    var sound: GameSound? = null
        private set

    var session: Session? = null
        private set

    /** The connection to the other phone, while there is one. */
    var room: RoomLink? = null
        private set
    var screen: Screen? = null
        private set

    /** The 3D stage behind every screen but the game, kept across them (see ui/Backdrop.kt). */
    val backdrop: Backdrop by lazy { Backdrop(this) }

    val idleInput = DriverInput()

    /** Ads: banners on a few menu screens, a full-screen one now and then between stages (see ads/). */
    val ads: Ads by lazy { adsFactory(this) }
    private val adPacing = AdPacing()

    // [voice] Voice chat with the other phone, for the life of an online room (see voice/VoiceChat.kt).
    val voice: VoiceChat by lazy { VoiceChat(this) }

    private var lastFrameNanos = 0L
    private var looping = false
    private val background = Handler(Looper.getMainLooper())
    private val keepAlive = object : Runnable {
        override fun run() {
            // Keeps answering the other phone while this one is briefly in the background.
            session?.update(KEEP_ALIVE_SECONDS, idleInput)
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
        prefs = Prefs(this)
        feedback = Feedback(this)
        sound = soundFactory?.invoke(this)
        applySound()
        StageProfile.warm()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { goBack() }
        }
        showMenu()
        // Consent first, over the menu where the law asks for it; ads load only after that.
        ads.start(this)
    }

    /**
     * A stage's result has just come up on this phone. After a finished stage, now and then (see
     * [AdPacing]), a full-screen ad, with the game's sound held while it shows. Each phone keeps
     * its own count; the stage is over, and the other phone is still answered from the background
     * the way it is when this one is put away for a moment.
     */
    fun stageSummaryShown(finished: Boolean) {
        if (!finished || !adPacing.stageFinished(adClock())) return
        ads.showInterstitial(
            this,
            onOpen = {
                adPacing.shown(adClock())
                sound?.pause()
            },
            onClosed = { if (looping) sound?.resume() },
        )
    }

    /** Volumes and the buzz, as set in Settings. */
    fun applySound() {
        feedback?.enabled = prefs.haptics
        sound?.levels(Prefs.LEVELS[prefs.engineLevel.coerceIn(0, 3)], Prefs.LEVELS[prefs.effectsLevel.coerceIn(0, 3)])
    }

    // --- moving between screens -----------------------------------------------------------------

    fun showMenu(message: String? = null) {
        endSession()
        show(MenuScreen(this, message))
    }

    fun showOnline(message: String? = null) {
        endSession()
        show(OnlineScreen(this, message))
    }

    fun showGarage() {
        endSession()
        show(GarageScreen(this))
    }

    fun showSettings() {
        endSession()
        show(SettingsScreen(this))
    }

    /** Solo, set up: choose the stage, the weather and who reads the notes. */
    fun showSolo() {
        endSession()
        session = newSolo()
        show(SoloScreen(this))
    }

    /** The navigator was changed on the solo screen: same setup, different voice. */
    fun rebuildSolo() {
        val old = session ?: return
        val next = Session.solo(prefs.personality)
        next.selectStage(old.stageIndex)
        next.selectTime(old.setup.time)
        next.selectWeather(old.setup.weather)
        next.selectCar(old.setup.car)
        old.close()
        session = next
    }

    /** Straight into the last stage driven, alone, with the chosen navigator. */
    fun playSolo() {
        endSession()
        session = newSolo().also { it.start() }
        showGame()
    }

    /** Both seats on this one device, for trying things out. */
    fun playBoth() {
        endSession()
        session = Session.both().also {
            it.selectStage(prefs.stage.coerceIn(0, Stages.all.lastIndex))
            it.selectCar(prefs.car)
            it.start()
        }
        showGame()
    }

    private fun newSolo(): Session = Session.solo(prefs.personality).also {
        it.selectStage(prefs.stage.coerceIn(0, Stages.all.lastIndex))
        it.selectCar(prefs.car)
    }

    /** Makes a room when [roomCode] is null, joins that room otherwise. */
    fun goOnline(roomCode: String?) {
        endSession()
        val name = prefs.name.ifEmpty { getString(if (roomCode == null) R.string.name_host else R.string.name_guest) }
        val link = if (roomCode == null) MqttLink.create(name, roomOptions) else MqttLink.join(roomCode, name, roomOptions)
        room = link
        voice.start(link) // [voice]
        session = if (roomCode == null) {
            Session.host(link, name).also {
                it.selectStage(prefs.stage.coerceIn(0, Stages.all.lastIndex))
                it.selectCar(prefs.car)
            }
        } else {
            Session.client(link, name)
        }
        show(LobbyScreen(this))
    }

    /** Back to the lobby with the other phone still connected. */
    fun showLobby() {
        val current = session
        if (current == null || !current.online) leaveStage() else show(LobbyScreen(this))
    }

    /** Out of a stage that was not online. */
    fun leaveStage() {
        if (session?.mode == Session.Mode.SOLO) showSolo() else showMenu()
    }

    /** Into the stage; both seats get the 3D view, from their own side of the car. */
    fun showGame() = show(GameScreen(this, if (session != null) worldFactory?.invoke(this) else null))

    /** Why the room is gone, in words for the player. */
    fun lostMessage(session: Session, room: RoomLink?): String = getString(
        when (room?.failure) {
            RoomLink.Failure.UNREACHABLE -> if (hasNetwork()) R.string.lost_unreachable else R.string.lost_offline
            RoomLink.Failure.NO_ROOM -> R.string.lost_no_room
            RoomLink.Failure.ROOM_FULL -> R.string.lost_full
            RoomLink.Failure.BAD_VERSION -> R.string.lost_version
            RoomLink.Failure.BUSY -> R.string.lost_busy
            RoomLink.Failure.HOST_LEFT, RoomLink.Failure.PEER_GONE -> R.string.lost_left
            RoomLink.Failure.ROOM_EXPIRED -> R.string.lost_expired
            RoomLink.Failure.GAVE_UP -> if (hasNetwork()) R.string.lost_dropped else R.string.lost_offline
            null -> when (session.lost) {
                Session.Lost.NO_ANSWER -> R.string.lost_no_answer
                Session.Lost.WRONG_VERSION -> R.string.lost_version
                Session.Lost.PEER_LEFT -> R.string.lost_left
                else -> R.string.lost_dropped
            }
        },
    )

    /** False only when the phone knows it has no network at all. */
    fun hasNetwork(): Boolean = networkCheck?.invoke() ?: try {
        getSystemService(ConnectivityManager::class.java)?.activeNetwork != null
    } catch (_: SecurityException) {
        true
    }

    private fun show(next: Screen) {
        screen?.onLeave()
        screen?.banner?.let { ads.removeBanner(it) }
        currentFocus?.let { getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(it.windowToken, 0) }
        for (i in root.childCount - 1 downTo 0) if (root.getChildAt(i) !== backdrop.view) root.removeViewAt(i)
        screen = next
        if (next.usesBackdrop) backdrop.attach(root) else backdrop.detach()
        root.addView(next.view)
        next.banner?.let { ads.showBanner(it) }
        next.setInsets(insets[0], insets[1], insets[2], insets[3])
        enter(next.view)
    }

    /** The new screen comes in: a short fade with a slight slide, unless animations are off. */
    private fun enter(view: View) {
        if (!transitions || !ValueAnimator.areAnimatorsEnabled()) return
        val slide = resources.displayMetrics.density * ENTER_SLIDE_DP
        view.alpha = 0f
        view.translationX = slide
        // Its own animator, not view.animate(): a later animate() on the same view would cancel
        // that and leave the screen stuck part-way, shifted to the right.
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ENTER_MS
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener {
                val t = it.animatedValue as Float
                view.alpha = t
                view.translationX = slide * (1f - t)
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) = settle(view)
                override fun onAnimationCancel(animation: android.animation.Animator) = settle(view)
            })
            start()
        }
    }

    private fun settle(view: View) {
        view.alpha = 1f
        view.translationX = 0f
    }

    private fun endSession() {
        voice.stop() // [voice]
        session?.close()
        session = null
        room?.close()
        room = null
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
        if (screen?.usesBackdrop == true) backdrop.frame()
        if (screen !is GameScreen) sound?.frame(null, false, false)
    }

    override fun onResume() {
        super.onResume()
        background.removeCallbacks(keepAlive)
        looping = true
        lastFrameNanos = 0L
        Choreographer.getInstance().postFrameCallback(this)
        sound?.resume()
        voice.resumeFromBackground() // [voice]
        backdrop.resume()
        ads.resume()
        screen?.onHostResume()
    }

    override fun onPause() {
        super.onPause()
        looping = false
        Choreographer.getInstance().removeFrameCallback(this)
        screen?.onHostPause()
        backdrop.pause()
        ads.pause()
        sound?.pause()
        voice.pauseForBackground() // [voice] the mic and the speaker are let go while in the background
        val current = session
        if (current != null && current.online) {
            background.postDelayed(keepAlive, (KEEP_ALIVE_SECONDS * 1000f).toLong())
        }
    }

    // [voice] The answer to the microphone permission, asked for when the mic is first turned on.
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (!voice.onPermissionResult(requestCode, grantResults)) super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    }

    override fun onDestroy() {
        background.removeCallbacks(keepAlive)
        screen?.onLeave()
        screen?.banner?.let { ads.removeBanner(it) }
        backdrop.detach()
        endSession()
        sound?.release()
        sound = null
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

    companion object {
        private const val MAX_FRAME_SECONDS = 0.1f
        private const val ENTER_MS = 200L
        private const val ENTER_SLIDE_DP = 18f

        /** Screens fade in when they open. Tests turn it off: their frame clock is held. */
        var transitions = true
        private const val KEEP_ALIVE_SECONDS = 0.1f

        /** How the 3D view and the sound are made. Tests clear these to run without either. */
        var worldFactory: ((MainActivity) -> WorldLayer)? = { WorldView(it, worldQuality(it), it.prefs.paintColor) }

        /**
         * The navigator's view is the lighter one: the road is on the tablet too, so a shorter
         * draw distance and fewer props there cost nothing and spare the phone.
         */
        private fun worldQuality(activity: MainActivity): Float {
            val full = if (activity.prefs.reducedGraphics) 0.6f else 1f
            return if (activity.session?.drives == false) full * NAVIGATOR_QUALITY else full
        }

        private const val NAVIGATOR_QUALITY = 0.85f
        var soundFactory: ((MainActivity) -> GameSound)? = { GameAudio(it) }

        /** The ad network. Tests put a fake in, so the ad SDK never starts in them. */
        var adsFactory: (MainActivity) -> Ads = { AdMobAds(it) }

        /** The clock ads are paced by; a test can hold it. */
        var adClock: () -> Long = { SystemClock.elapsedRealtime() }

        /** Where online rooms are made: the public brokers. Tests point it at a local one. */
        var roomOptions = MqttOptions()

        /** Whether the phone has a network, when a test says so; null asks the phone. */
        var networkCheck: (() -> Boolean)? = null
    }
}
