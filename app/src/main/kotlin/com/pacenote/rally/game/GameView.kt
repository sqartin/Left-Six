package com.pacenote.rally.game

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import com.pacenote.core.game.Callout
import com.pacenote.core.game.DriverInput
import com.pacenote.core.game.Phase
import com.pacenote.core.input.DriverPad.Zone
import com.pacenote.core.input.NavigatorPad.Action
import com.pacenote.core.session.Session

/**
 * The game screen. Draws the driver's view, the navigator's view, or both side by side on a
 * shared device, and turns touches into driving input and callouts.
 *
 * It does not run the game: whoever owns it calls [advance] once a frame, which steps the
 * [Session] and asks for a redraw. That keeps the loop in one place and lets tests drive it.
 */
class GameView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    var session: Session? = null
        set(value) {
            field = value
            hud.pad.cancelAll()
            requestLayout()
            invalidate()
        }

    /** Called when the pause button or key is pressed. */
    var onPauseRequested: (() -> Unit)? = null

    /** Buzzes and beeps; left null in tests. */
    var feedback: Feedback? = null

    private val type = Type(context)
    private val words = Words(context)
    private val driver = DriverRenderer()
    val hud = DriverHud(type, words)
    val navigator = NavigatorRenderer(type, words)

    private val driverArea = RectF()
    private val navigatorArea = RectF()
    private val divider = Paint().apply { color = Ink.RULE }
    private val idle = DriverInput()
    private var pendingDt = 0f
    private var insetLeft = 0
    private var insetRight = 0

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

    /** Steps the game by [dt] seconds and schedules a redraw. */
    fun advance(dt: Float) {
        val s = session ?: return
        val steering = s.drives && s.run?.phase != Phase.ENDED && s.run?.paused != true
        if (!steering) hud.pad.cancelAll()
        s.update(dt, if (steering) hud.pad.input else idle)
        for (i in s.events.indices) {
            val event = s.events[i]
            driver.onEvent(event)
            hud.onEvent(event)
            feedback?.onEvent(event, s.drives)
        }
        pendingDt += dt
        invalidate()
    }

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
        if (!driverArea.isEmpty) hud.layout(driverArea)
        if (!navigatorArea.isEmpty) navigator.layout(navigatorArea)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Ink.ASPHALT)
        val run = session?.run ?: return
        val dt = pendingDt
        pendingDt = 0f
        if (showsDriver) {
            driver.draw(canvas, driverArea, run, dt)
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
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> hud.pad.pointerUp(event.getPointerId(event.actionIndex))
            MotionEvent.ACTION_CANCEL -> hud.pad.cancelAll()
        }
        return true
    }

    private fun touchDown(id: Int, x: Float, y: Float) {
        val pause = if (showsDriver) hud.pauseRect else navigator.pauseRect
        if (pause.contains(x, y)) {
            onPauseRequested?.invoke()
            return
        }
        if (showsDriver && hud.pad.pointerDown(id, x, y)) return
        if (showsNavigator) navigator.pad.actionAt(x, y)?.let(::act)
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
        if (keyCode == KeyEvent.KEYCODE_P) {
            onPauseRequested?.invoke()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val zone = zoneFor(keyCode) ?: return super.onKeyUp(keyCode, event)
        hud.pad.pointerUp(KEY_POINTER + zone.ordinal)
        return true
    }

    private fun zoneFor(keyCode: Int): Zone? = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_A -> Zone.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_D -> Zone.RIGHT
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_W -> Zone.GAS
        KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_SPACE -> Zone.BRAKE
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
    }
}
