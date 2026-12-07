package com.pacenote.rally.game

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.util.SparseArray
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import com.pacenote.core.game.CabinAction
import com.pacenote.core.game.Callout
import com.pacenote.core.game.DriverInput
import com.pacenote.core.game.Hold
import com.pacenote.core.game.Outcome
import com.pacenote.core.game.Phase
import com.pacenote.core.game.RunView
import com.pacenote.core.game.SplitBoard
import com.pacenote.core.input.DriverPad.Zone
import com.pacenote.core.input.NavigatorPad.Action
import com.pacenote.core.session.Session
import com.pacenote.core.sim.EventType
import com.pacenote.core.sim.GameEvent

/**
 * Everything flat on the game screen: the driver's instruments and controls, the navigator's
 * tablet, or both side by side on one device. It turns touches into driving input, callouts
 * and cabin chores.
 *
 * The navigator's grip, wipers and door are held, not tapped: a finger (or the G, 1 and 2 keys)
 * held down on one of them holds it in the run, and lifting it, a cancelled gesture, a pause,
 * losing focus or a new session lets go. Each finger is tracked on its own, so a thumb can stay
 * on the grip while another finger taps the calls.
 *
 * The driver's side is left clear: the 3D world is a separate view underneath, placed to fill
 * [driverArea].
 *
 * It does not run the game: whoever owns it calls [advance] once a frame, which steps the
 * [Session] and asks for a redraw. That keeps the loop in one place and lets tests drive it.
 */
class GameView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    var session: Session? = null
        set(value) {
            if (field !== value) letGo()
            field = value
            hud.pad.cancelAll()
            requestLayout()
            invalidate()
        }

    /** Called when the pause button or key is pressed. */
    var onPauseRequested: (() -> Unit)? = null

    /** Every game event, once, as it happens: for sound, speech and the buzz in the hand. */
    var onGameEvent: ((GameEvent) -> Unit)? = null

    /** Called when where the driver's view goes has changed. */
    var onArranged: (() -> Unit)? = null

    private val type = Type(context)
    private val words = Words(context)
    val hud = DriverHud(type, words)
    val navigator = NavigatorRenderer(type, words)

    /** Where the driver's side is; empty on a navigator's phone. */
    val driverArea = RectF()
    private val navigatorArea = RectF()

    /**
     * Where the 3D view shows through: the driver's side, or on a navigator's own phone the
     * whole screen (the view from the passenger seat, under the tablet).
     */
    val worldArea = RectF()

    /** Whether a 3D view is drawn under this view. Without one the navigator's seat gets a plain cabin. */
    var worldBehind: Boolean
        get() = navigator.worldBehind
        set(value) { navigator.worldBehind = value }

    private var toldLate = false
    private val divider = Paint().apply { color = Ink.RULE }
    private val idle = DriverInput()
    private var pendingDt = 0f
    private var insetLeft = 0
    private var insetRight = 0

    /** Which hold each finger on the navigator's side has, by pointer id. */
    private val fingers = SparseArray<Hold>()
    private val keysHeld = BooleanArray(Hold.entries.size)

    /**
     * What this device remembers between stages for the race itself: each stage's best run split
     * by split (for the gaps at checkpoints and the line), and whether the first-run hints have
     * been shown.
     */
    private val memory = context.getSharedPreferences("race_memory", Context.MODE_PRIVATE)
    private var lastRun: RunView? = null
    private var board = SplitBoard.EMPTY

    private val showsDriver: Boolean get() = session?.drives == true
    private val showsNavigator: Boolean get() = session?.navigates == true

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        contentDescription = context.getString(com.pacenote.rally.R.string.game_view)
    }

    /** Keeps the controls out from under a camera cutout or a gesture bar on the short edges. */
    fun setSideInsets(left: Int, right: Int) {
        if (left == insetLeft && right == insetRight) return
        insetLeft = left
        insetRight = right
        arrange(width, height)
        invalidate()
    }

    /**
     * Asked once a frame: true while this device's 3D world of the run is not up yet. On the
     * driving device that holds the stage (clock and countdown); on a navigator's phone it keeps
     * the driving phone waiting. See [Session.update].
     */
    var holdForWorld: () -> Boolean = { false }

    /** Steps the game by [dt] seconds and schedules a redraw. */
    fun advance(dt: Float) {
        val s = session ?: return
        val steering = s.drives && s.run?.phase != Phase.ENDED && s.run?.paused != true
        if (!steering) hud.pad.cancelAll()
        // The steering buttons wind the wheel on over time.
        hud.pad.update(dt)
        syncHolds()
        val hold = holdForWorld()
        hud.loading = hold
        navigator.loading = hold
        s.update(dt, if (steering) hud.pad.input else idle, hold)
        val run = s.run
        if (run !== lastRun) {
            lastRun = run
            hud.newRun()
            board = if (run != null && run.stage.sameRoadEveryRun) SplitBoard.decode(memory.getString(boardKey(run), null)) else SplitBoard.EMPTY
            hud.firstRun = run != null && !memory.getBoolean(HINTS_SEEN, false)
        }
        hud.waitingForPeer = s.waitingForPeerWorld
        if (s.peerWorldLate && !toldLate) hud.say(words.navigatorLate, Ink.AMBER)
        toldLate = s.peerWorldLate
        for (i in s.events.indices) {
            val event = s.events[i]
            hud.onEvent(event)
            if (run != null) moment(event, run)
            onGameEvent?.invoke(event)
        }
        if (run != null && s.drives) feedback?.frame(run, dt)
        pendingDt += dt
        invalidate()
    }

    /** The buzz in the hand lives on the activity, which owns the vibrator and the setting. */
    private val feedback: Feedback? get() = (context as? com.pacenote.rally.MainActivity)?.feedback

    /** Checkpoint splits and the finish, against the crew's best run on this stage. */
    private fun moment(event: GameEvent, run: RunView) {
        when (event.type) {
            EventType.CHECKPOINT -> {
                val split = run.elapsed + run.penalty
                hud.showSplit(event.arg, split, board.delta(event.arg, split))
            }
            EventType.GO -> if (hud.firstRun) memory.edit().putBoolean(HINTS_SEEN, true).apply()
            EventType.STAGE_END -> {
                val result = run.result ?: return
                val outcome = Outcome.entries[event.arg]
                hud.showFinish(outcome, result.totalTime, result.medal, board.finishDelta(result.totalTime))
                if (run.stage.sameRoadEveryRun) {
                    val better = board.record(result)
                    if (better !== board) {
                        board = better
                        memory.edit().putString(boardKey(run), better.encode()).apply()
                    }
                }
            }
            else -> Unit
        }
    }

    private fun boardKey(run: RunView) = "splits_${run.stage.index}_${run.car.name}"

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        arrange(w, h)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        arrange(width, height)
    }

    private fun arrange(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val left = insetLeft.toFloat()
        val right = (w - insetRight).toFloat()
        val bottom = h.toFloat()
        when {
            showsDriver && showsNavigator -> {
                val split = left + (right - left) * SPLIT_SHARE
                driverArea.set(left, 0f, split, bottom)
                navigatorArea.set(split, 0f, right, bottom)
            }
            showsNavigator -> {
                driverArea.setEmpty()
                navigatorArea.set(left, 0f, right, bottom)
            }
            else -> {
                driverArea.set(left, 0f, right, bottom)
                navigatorArea.setEmpty()
            }
        }
        // A navigator with the phone to themselves sits in the passenger seat, over the 3D view.
        navigator.seat = showsNavigator && !showsDriver
        if (navigator.seat) worldArea.set(navigatorArea) else worldArea.set(driverArea)
        if (!driverArea.isEmpty) hud.layout(driverArea)
        if (!navigatorArea.isEmpty) navigator.layout(navigatorArea)
        onArranged?.invoke()
    }

    override fun onDraw(canvas: Canvas) {
        val run = session?.run
        if (run == null) {
            canvas.drawColor(Ink.ASPHALT)
            return
        }
        val dt = pendingDt
        pendingDt = 0f
        if (showsDriver) {
            hud.draw(canvas, driverArea, run, dt, showPause = true)
        }
        if (showsNavigator) {
            navigator.draw(canvas, navigatorArea, run, dt, showPause = !showsDriver)
        }
        if (showsDriver && showsNavigator) {
            canvas.drawRect(navigatorArea.left - 1.5f, 0f, navigatorArea.left + 1.5f, height.toFloat(), divider)
        }
    }

    // --- touch --------------------------------------------------------------------------------

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = event.actionIndex
                touchDown(event.getPointerId(i), event.getX(i), event.getY(i))
            }
            MotionEvent.ACTION_MOVE -> {
                // The pad ignores pointers it did not take, so every finger can be offered.
                for (i in 0 until event.pointerCount) hud.pad.pointerMove(event.getPointerId(i), event.getX(i), event.getY(i))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val id = event.getPointerId(event.actionIndex)
                hud.pad.pointerUp(id)
                if (fingers.get(id) != null) {
                    fingers.remove(id)
                    syncHolds()
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                hud.pad.cancelAll()
                fingers.clear()
                syncHolds()
            }
        }
        return true
    }

    /** Whether this device's navigator has a finger or a key on [what]. */
    fun isHolding(what: Hold): Boolean {
        if (keysHeld[what.ordinal]) return true
        for (i in 0 until fingers.size()) if (fingers.valueAt(i) == what) return true
        return false
    }

    /**
     * Tells the session what is held now. Nothing is held while the run is paused or over, or
     * on a device without the navigator's seat; a finger still down when play resumes holds again.
     */
    private fun syncHolds() {
        val s = session
        val run = s?.run
        val live = s != null && showsNavigator && run != null && run.phase != Phase.ENDED && !run.paused
        for (what in HOLDS) {
            val want = live && isHolding(what)
            navigator.showHeld(what, want)
            if (s != null && s.isHeld(what) != want) s.hold(what, want)
        }
    }

    /** Takes every finger and key off everything, and tells the session. */
    fun letGo() {
        fingers.clear()
        keysHeld.fill(false)
        val s = session
        for (what in Hold.entries) {
            navigator.showHeld(what, false)
            if (s != null && s.isHeld(what)) s.hold(what, false)
        }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) letGo()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible) letGo()
    }

    override fun onDetachedFromWindow() {
        letGo()
        super.onDetachedFromWindow()
    }

    private fun touchDown(id: Int, x: Float, y: Float) {
        val pause = if (showsDriver) hud.pauseRect else navigator.pauseRect
        if (pause.contains(x, y)) {
            letGo()
            onPauseRequested?.invoke()
            return
        }
        if (showsNavigator && navigatorArea.contains(x, y)) {
            val hold = navigator.holdAt(x, y)
            if (hold != null) {
                fingers.put(id, hold)
                syncHolds()
                return
            }
            val job = navigator.cabinAt(x, y)
            if (job != null) chore(job) else navigator.actionAt(x, y)?.let(::act)
            return
        }
        if (showsDriver) hud.pad.pointerDown(id, x, y)
    }

    private fun chore(action: CabinAction) {
        navigator.onCabinTap(action)
        session?.cabin(action)
    }

    private fun act(action: Action) {
        val s = session ?: return
        navigator.onTap(action)
        if (action == Action.FLARE) s.flare() else s.callout(Callout.entries[action.ordinal])
    }

    // --- keys, for emulators and keyboards ------------------------------------------------------

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val zone = zoneFor(keyCode)
        if (zone != null) {
            if (showsDriver && event.repeatCount == 0) hud.pad.press(KEY_POINTER + zone.ordinal, zone)
            return true
        }
        val action = actionFor(keyCode)
        if (action != null) {
            if (showsNavigator && event.repeatCount == 0) act(action)
            return true
        }
        val hold = holdFor(keyCode)
        if (hold != null) {
            if (showsNavigator && event.repeatCount == 0) {
                keysHeld[hold.ordinal] = true
                syncHolds()
            }
            return true
        }
        val job = choreFor(keyCode)
        if (job != null) {
            if (showsNavigator && event.repeatCount == 0) chore(job)
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_P) {
            letGo()
            onPauseRequested?.invoke()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val hold = holdFor(keyCode)
        if (hold != null) {
            keysHeld[hold.ordinal] = false
            syncHolds()
            return true
        }
        val zone = zoneFor(keyCode) ?: return super.onKeyUp(keyCode, event)
        hud.pad.pointerUp(KEY_POINTER + zone.ordinal)
        return true
    }

    private fun zoneFor(keyCode: Int): Zone? = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_A -> Zone.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_D -> Zone.RIGHT
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_W -> Zone.GAS
        KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_S -> Zone.BRAKE
        KeyEvent.KEYCODE_SPACE -> Zone.HANDBRAKE
        else -> null
    }

    private fun holdFor(keyCode: Int): Hold? = when (keyCode) {
        KeyEvent.KEYCODE_G -> Hold.TABLET
        KeyEvent.KEYCODE_1 -> Hold.WIPERS
        KeyEvent.KEYCODE_2 -> Hold.DOOR
        else -> null
    }

    private fun choreFor(keyCode: Int): CabinAction? = when (keyCode) {
        KeyEvent.KEYCODE_3 -> CabinAction.HORN
        KeyEvent.KEYCODE_4 -> CabinAction.TABLET
        KeyEvent.KEYCODE_5 -> CabinAction.CLUTTER
        else -> null
    }

    private fun actionFor(keyCode: Int): Action? = when (keyCode) {
        KeyEvent.KEYCODE_J -> Action.LEFT
        KeyEvent.KEYCODE_L -> Action.RIGHT
        KeyEvent.KEYCODE_K -> Action.CAUTION
        KeyEvent.KEYCODE_I -> Action.BRAKE
        KeyEvent.KEYCODE_F -> Action.FLARE
        else -> null
    }

    private companion object {
        /** On a shared device the driver gets the larger share; the navigator needs less width. */
        const val SPLIT_SHARE = 0.58f
        /** Pointer ids used for keys, far above anything a touchscreen reports. */
        const val KEY_POINTER = 1000
        const val HINTS_SEEN = "hints_seen"
        /** Walked every frame: an array, so the walk makes no iterator. */
        val HOLDS = Hold.entries.toTypedArray()
    }
}
