package com.pacenote.rally.ui

import android.view.View
import android.widget.TextView
import com.pacenote.rally.MainActivity

/** One full-screen state of the app: the menu, a lobby, the game. */
abstract class Screen(protected val activity: MainActivity, val view: View) {

    constructor(activity: MainActivity, layout: Int) :
        this(activity, activity.layoutInflater.inflate(layout, activity.root, false))

    private val padLeft = view.paddingLeft
    private val padTop = view.paddingTop
    private val padRight = view.paddingRight
    private val padBottom = view.paddingBottom

    /** Whether the shared 3D stage (the [Backdrop]) stands behind this screen. */
    open val usesBackdrop: Boolean get() = true

    /** The banner strip at this screen's foot, on the few screens that have one. */
    open val banner: com.pacenote.rally.ads.BannerSlot? get() = null

    /** Called once per display frame while this screen is showing. */
    open fun frame(dt: Float) = Unit

    /** Returns true if the screen handled the back gesture itself. */
    open fun onBack(): Boolean = false

    open fun onLeave() = Unit
    open fun onHostPause() = Unit
    open fun onHostResume() = Unit

    /** Keeps content clear of camera cutouts, system bars and the keyboard. */
    open fun setInsets(left: Int, top: Int, right: Int, bottom: Int) {
        view.setPadding(padLeft + left, padTop + top, padRight + right, padBottom + bottom)
    }

    /** Sets text only when it differs, so it is cheap to call every frame. */
    protected fun TextView.show(value: CharSequence) {
        if (text.toString() != value.toString()) text = value
    }

    protected fun View.showIf(visible: Boolean) {
        val wanted = if (visible) View.VISIBLE else View.GONE
        if (visibility != wanted) visibility = wanted
    }
}
