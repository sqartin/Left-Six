package com.pacenote.rally.ui

import android.app.ActivityManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.pacenote.core.game.Garage
import com.pacenote.core.game.Medal
import com.pacenote.core.game.Readout
import com.pacenote.core.game.Stages
import com.pacenote.rally.MainActivity
import com.pacenote.rally.R
import com.pacenote.rally.game.WorldLayer
import com.pacenote.rally.ui.Ui.add

/**
 * Where the app starts. The player's car stands on their stage at golden hour, full screen,
 * with the camera slowly circling it; the choices run down the left, and the stage's timing
 * board sits bottom right. Without 3D (reduced graphics, no GL, tests) a still dusk sky stands
 * in for it.
 */
class MenuScreen(activity: MainActivity, message: String? = null) : Screen(activity, FrameLayout(activity)) {

    private val root = view as FrameLayout
    private val content = FrameLayout(activity)
    private val world: WorldLayer? = makeWorld(activity)
    private val accent = accentFrom(activity.prefs.paintColor)
    private val entries = ArrayList<Entry>()

    /** Where the player's stage and car are, for the showcase. */
    private val stageIndex = activity.prefs.stage.coerceIn(0, Stages.all.lastIndex)
    private val carIndex = activity.prefs.car

    init {
        val c = activity
        val match = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        root.setBackgroundColor(c.getColor(R.color.asphalt))
        root.addView(world?.view ?: DuskBackdrop(c), match)
        // Shade only where the words are: down the left and along the bottom.
        root.addView(scrim(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xE0, 0xB0, 0x40, 0x00, 0x00)), match)
        root.addView(scrim(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xC8, 0x60, 0x00, 0x00)), match)
        root.addView(content, match)
        val pad = c.resources.getDimensionPixelSize(R.dimen.screen_pad)
        content.setPadding(pad, Ui.dp(c, TOP_PAD), pad, Ui.dp(c, BOTTOM_PAD))

        val stack = Ui.column(c)
        val wordmark = shadowed(Ui.text(c, R.style.Text_Title, c.getString(R.string.app_name))).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 40f)
            letterSpacing = -0.01f
        }
        stack.add(wordmark, wide = false)
        if (message != null) {
            stack.add(shadowed(Ui.text(c, R.style.Text_Status, message)).apply { setTextColor(c.getColor(R.color.amber)) }, top = 8f)
        }
        val stage = Stages.all[stageIndex]
        entries += Entry(c, R.string.menu_play, c.getString(R.string.menu_play_about, stage.name)) { activity.playSolo() }
        entries += Entry(c, R.string.menu_online, c.getString(R.string.menu_online_about)) { activity.showOnline() }
        entries += Entry(c, R.string.menu_solo, c.getString(R.string.menu_solo_about)) { activity.showSolo() }
        entries += Entry(c, R.string.menu_garage, c.getString(R.string.menu_garage_about)) { activity.showGarage() }
        entries += Entry(c, R.string.menu_settings, c.getString(R.string.menu_settings_about)) { activity.showSettings() }
        for ((i, e) in entries.withIndex()) stack.add(e.view, top = if (i == 0) 8f else 0f, wide = false)
        select(entries[0])

        val scroll = ScrollView(c).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            addView(stack, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        content.addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START))
        content.addView(stageCard(c), FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END))

        world?.showcase(stageIndex, carIndex, activity.prefs.paintColor, intro = animationsOn(c))
    }

    // --- the choices ----------------------------------------------------------------------------

    /**
     * One choice: a large name, and under it, while it is the one picked out, a line saying
     * what it does. The first is picked out until a keyboard or pad moves the focus.
     */
    private inner class Entry(c: Context, label: Int, line: String, open: () -> Unit) {
        val stripe = View(c)
        val name: TextView = shadowed(Ui.text(c, R.style.Text_Heading, c.getString(label)))
        val about: TextView = shadowed(Ui.text(c, R.style.Text_Body, line)).apply {
            setTextColor(c.getColor(R.color.headlamp))
            alpha = 0.82f
            maxWidth = Ui.dp(c, 460f)
        }
        val view: LinearLayout = Ui.row(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = Ui.dp(c, 48f)
            isClickable = true
            isFocusable = true
            contentDescription = c.getString(label)
            val ripple = TypedValue()
            c.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
            setBackgroundResource(ripple.resourceId)
            setPaddingRelative(0, 0, Ui.dp(c, 16f), 0)
            setOnClickListener { activity.sound?.tap(); open() }
            setOnFocusChangeListener { _, focused -> if (focused) select(this@Entry) }
        }

        init {
            val words = Ui.column(c)
            words.add(name, wide = false)
            words.add(about, top = 2f, wide = false)
            view.addView(stripe, LinearLayout.LayoutParams(Ui.dp(c, 4f), ViewGroup.LayoutParams.MATCH_PARENT).apply {
                marginEnd = Ui.dp(c, 14f)
            })
            view.addView(words, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = Ui.dp(c, 4f)
                bottomMargin = Ui.dp(c, 6f)
            })
        }

        fun picked(on: Boolean) {
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (on) 32f else 24f)
            name.setTextColor(if (on) activity.getColor(R.color.headlamp) else QUIET)
            about.showIf(on)
            stripe.setBackgroundColor(if (on) accent else Color.TRANSPARENT)
        }
    }

    private fun select(entry: Entry) {
        for (e in entries) e.picked(e === entry)
    }

    // --- the timing board -------------------------------------------------------------------------

    /** The player's stage, their best time on it and its medal, and the car they will drive. */
    private fun stageCard(c: Context): View {
        val stage = Stages.all[stageIndex]
        val best = activity.bestTimes.of(stageIndex)
        val card = Ui.row(c).apply {
            gravity = Gravity.TOP
            isClickable = true
            isFocusable = true
            contentDescription = c.getString(R.string.menu_stage_card, stage.name)
            setOnClickListener { activity.sound?.tap(); activity.showSolo() }
        }
        card.addView(View(c).apply { setBackgroundColor(accent) }, LinearLayout.LayoutParams(Ui.dp(c, 3f), ViewGroup.LayoutParams.MATCH_PARENT).apply {
            marginEnd = Ui.dp(c, 14f)
        })
        val board = Ui.column(c)
        board.add(shadowed(Ui.text(c, R.style.Text_Heading, stage.name)), wide = false)
        if (best != null) {
            val line = Ui.row(c).apply { gravity = Gravity.BOTTOM }
            line.add(shadowed(Ui.text(c, R.style.Text_Value, Readout.stageTime(best))).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 44f)
                includeFontPadding = false
            })
            val medal = stage.medalFor(best)
            if (medal != Medal.NONE) line.add(medalTag(c, medal), start = 14f)
            board.add(line, top = 4f, wide = false)
            board.add(shadowed(Ui.text(c, R.style.Text_Body, c.getString(R.string.menu_best))).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            }, wide = false)
        } else {
            board.add(shadowed(Ui.text(c, R.style.Text_Value, c.getString(R.string.best_none))).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
                setTextColor(QUIET)
            }, top = 2f, wide = false)
            board.add(shadowed(Ui.text(c, R.style.Text_Body, c.getString(R.string.menu_no_time))).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            }, wide = false)
        }
        val car = Ui.row(c)
        car.addView(View(c).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF000000.toInt() or activity.prefs.paintColor)
                setStroke(Ui.dp(c, 1f), 0x66FFFFFF)
            }
        }, LinearLayout.LayoutParams(Ui.dp(c, 12f), Ui.dp(c, 12f)).apply { marginEnd = Ui.dp(c, 8f) })
        car.add(shadowed(Ui.text(c, R.style.Text_Status, Garage.car(carIndex).name)))
        board.add(car, top = 10f, wide = false)
        card.addView(board)
        return card
    }

    private fun medalTag(c: Context, medal: Medal): View {
        val (colour, words) = when (medal) {
            Medal.GOLD -> R.color.medal_gold to R.string.medal_gold
            Medal.SILVER -> R.color.medal_silver to R.string.medal_silver
            else -> R.color.medal_bronze to R.string.medal_bronze
        }
        val tag = Ui.row(c).apply { setPadding(0, 0, 0, Ui.dp(c, 8f)) }
        tag.addView(View(c).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(c.getColor(colour))
            }
        }, LinearLayout.LayoutParams(Ui.dp(c, 14f), Ui.dp(c, 14f)).apply { marginEnd = Ui.dp(c, 6f) })
        tag.add(shadowed(Ui.text(c, R.style.Text_Status, c.getString(words))).apply { setTextColor(c.getColor(colour)) })
        return tag
    }

    // --- lifecycle ------------------------------------------------------------------------------

    /** The bars and cutouts push the words in; the picture behind stays full bleed. */
    override fun setInsets(left: Int, top: Int, right: Int, bottom: Int) {
        val pad = activity.resources.getDimensionPixelSize(R.dimen.screen_pad)
        content.setPadding(pad + left, Ui.dp(activity, TOP_PAD) + top, pad + right, Ui.dp(activity, BOTTOM_PAD) + bottom)
    }

    // Paused, the GL thread stops drawing altogether; the scene is kept for coming back.
    override fun onHostPause() {
        world?.pause()
    }

    override fun onHostResume() {
        world?.resume()
    }

    override fun onLeave() {
        world?.stopShowcase()
        world?.pause()
        root.removeAllViews()
    }

    // --- pieces -------------------------------------------------------------------------------

    private fun scrim(orientation: GradientDrawable.Orientation, alphas: IntArray) = View(activity).apply {
        background = GradientDrawable(orientation, IntArray(alphas.size) { (alphas[it] shl 24) or SHADE })
    }

    private fun shadowed(view: TextView): TextView = view.apply {
        setShadowLayer(Ui.dp(context, 6f).toFloat(), 0f, Ui.dp(context, 1f).toFloat(), 0x99000000.toInt())
    }

    /** A still golden-hour sky over a dark road, for when there is no 3D. */
    private class DuskBackdrop(c: Context) : View(c) {
        private val sky = Paint()
        private val glow = Paint()
        private val ground = Paint()

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            val horizon = h * 0.56f
            sky.shader = LinearGradient(0f, 0f, 0f, horizon, intArrayOf(0xFF2B2230.toInt(), 0xFF6B4535.toInt(), 0xFFC07A45.toInt()), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
            glow.shader = RadialGradient(w * 0.68f, horizon, maxOf(w, h) * 0.45f, intArrayOf(0x88F3B562.toInt(), 0x00F3B562), null, Shader.TileMode.CLAMP)
            ground.shader = LinearGradient(0f, horizon, 0f, h.toFloat(), intArrayOf(0xFF5A3C2E.toInt(), 0xFF1A1A1F.toInt(), 0xFF12161B.toInt()), null, Shader.TileMode.CLAMP)
        }

        override fun onDraw(canvas: Canvas) {
            val horizon = height * 0.56f
            canvas.drawRect(0f, 0f, width.toFloat(), horizon, sky)
            canvas.drawRect(0f, horizon, width.toFloat(), height.toFloat(), ground)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), glow)
        }
    }

    companion object {
        private const val SHADE = 0x080A0D
        private const val TOP_PAD = 14f
        private const val BOTTOM_PAD = 12f
        private const val QUIET = 0xFFC9CED6.toInt()

        /** The 3D showcase, unless graphics are turned down, the phone has no OpenGL ES 3, or it cannot be made. */
        private fun makeWorld(activity: MainActivity): WorldLayer? {
            if (activity.prefs.reducedGraphics) return null
            val factory = MainActivity.worldFactory ?: return null
            val gl = activity.getSystemService(ActivityManager::class.java)?.deviceConfigurationInfo?.reqGlEsVersion ?: 0
            if (gl < 0x30000) return null
            return try {
                factory(activity)
            } catch (_: RuntimeException) {
                null
            }
        }

        /** Whether the phone allows animations (Settings, Accessibility, Remove animations). */
        private fun animationsOn(c: Context): Boolean =
            Settings.Global.getFloat(c.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f

        /** The paint, lifted where it is too dark to read against the night. */
        fun accentFrom(paint: Int): Int {
            val r = paint shr 16 and 0xFF
            val g = paint shr 8 and 0xFF
            val b = paint and 0xFF
            val light = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
            if (light >= 0.4f) return Color.rgb(r, g, b)
            val t = ((0.4f - light) / 0.4f).coerceIn(0f, 1f) * 0.6f
            return Color.rgb((r + (255 - r) * t).toInt(), (g + (255 - g) * t).toInt(), (b + (255 - b) * t).toInt())
        }
    }
}
