package com.pacenote.rally.ui

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.StateListAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.text.InputFilter
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.pacenote.core.game.Medal
import com.pacenote.rally.MainActivity
import com.pacenote.rally.R

/**
 * The parts every screen after the menu is made from, so they read as one game: the 3D stage
 * (or its still) behind everything, smoked-glass controls over it, condensed type for names and
 * numbers, and the player's paint colour as the one accent. Every control answers a touch: it
 * sinks a little, lightens, ticks and clicks.
 */
object Ui {
    fun dp(c: Context, value: Float): Int = (value * c.resources.displayMetrics.density + 0.5f).toInt()

    /**
     * A short screen (a phone held sideways) where a banner takes part of the foot: the screens
     * with one leave out a line or two of description so every control still has its room.
     */
    fun compact(c: Context): Boolean = c.resources.configuration.screenHeightDp < COMPACT_BELOW_DP

    private const val COMPACT_BELOW_DP = 480

    fun text(c: Context, style: Int, value: CharSequence = ""): TextView =
        TextView(c, null, 0, style).apply { text = value }

    /** Text laid over the 3D stage: a soft shadow keeps it readable over bright sky. */
    fun shadowed(view: TextView): TextView = view.apply {
        setShadowLayer(dp(context, 6f).toFloat(), 0f, dp(context, 1f).toFloat(), 0x99000000.toInt())
    }

    fun column(c: Context): LinearLayout = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    fun row(c: Context): LinearLayout = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    fun LinearLayout.add(view: View, weight: Float = 0f, top: Float = 0f, start: Float = 0f, wide: Boolean = true): View {
        val vertical = orientation == LinearLayout.VERTICAL
        val lp = LinearLayout.LayoutParams(
            if (vertical) (if (wide) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT)
            else (if (weight > 0f) 0 else ViewGroup.LayoutParams.WRAP_CONTENT),
            if (vertical && weight > 0f) 0 else ViewGroup.LayoutParams.WRAP_CONTENT,
            weight,
        )
        lp.topMargin = dp(context, top)
        lp.marginStart = dp(context, start)
        addView(view, lp)
        return view
    }

    /** Takes up the room left in a row, and nothing more. */
    fun LinearLayout.spring() {
        addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
    }

    // --- colour -------------------------------------------------------------------------------

    /** The player's paint, lifted where it is too dark to read against the night. */
    fun accentFrom(paint: Int): Int {
        val r = paint shr 16 and 0xFF
        val g = paint shr 8 and 0xFF
        val b = paint and 0xFF
        val light = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
        if (light >= 0.4f) return Color.rgb(r, g, b)
        val t = ((0.4f - light) / 0.4f).coerceIn(0f, 1f) * 0.6f
        return Color.rgb((r + (255 - r) * t).toInt(), (g + (255 - g) * t).toInt(), (b + (255 - b) * t).toInt())
    }

    fun accent(activity: MainActivity): Int = accentFrom(activity.prefs.paintColor)

    /** Dark or light text, whichever reads on [color]. */
    fun inkOn(color: Int): Int {
        val light = (0.2126f * Color.red(color) + 0.7152f * Color.green(color) + 0.0722f * Color.blue(color)) / 255f
        return if (light > 0.55f) 0xFF12161B.toInt() else 0xFFF3EBDD.toInt()
    }

    fun mix(from: Int, to: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        fun ch(shift: Int) = ((from shr shift and 0xFF) + (((to shr shift and 0xFF) - (from shr shift and 0xFF)) * k)).toInt()
        return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    fun medalColor(c: Context, medal: Medal): Int = c.getColor(
        when (medal) {
            Medal.GOLD -> R.color.medal_gold
            Medal.SILVER -> R.color.medal_silver
            Medal.BRONZE -> R.color.medal_bronze
            Medal.NONE -> R.color.dust
        },
    )

    /** A small filled disc, for medals and paint. */
    fun dot(c: Context, color: Int, size: Float = 12f): View = View(c).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            setStroke(dp(c, 1f), 0x55FFFFFF)
        }
        layoutParams = LinearLayout.LayoutParams(dp(c, size), dp(c, size))
    }

    // --- touch ----------------------------------------------------------------------------------

    /** Sinks to 97% while pressed and springs back: every control gets this. */
    fun feel(view: View) {
        val down = ObjectAnimator.ofPropertyValuesHolder(
            null as Any?,
            PropertyValuesHolder.ofFloat(View.SCALE_X, PRESSED_SCALE),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, PRESSED_SCALE),
        ).setDuration(PRESS_MS)
        val up = ObjectAnimator.ofPropertyValuesHolder(
            null as Any?,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f),
        ).setDuration(RELEASE_MS)
        up.interpolator = DecelerateInterpolator()
        view.stateListAnimator = StateListAnimator().apply {
            addState(intArrayOf(android.R.attr.state_pressed), down)
            addState(intArrayOf(), up)
        }
    }

    /** The click and the tick of a tap; the tick follows the Vibration setting. */
    fun tick(view: View) {
        val activity = view.context as? MainActivity ?: return
        activity.sound?.tap()
        if (activity.prefs.haptics) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    /** Makes [view] a control: focusable, pressable, ticking. */
    fun onTap(view: View, action: () -> Unit) {
        view.isClickable = true
        view.isFocusable = true
        feel(view)
        view.setOnClickListener {
            tick(it)
            action()
        }
    }

    // --- buttons ----------------------------------------------------------------------------------

    /**
     * Primary: a solid bar in the paint colour with its leading-out corner cut, like a pacenote
     * arrow. Quiet: smoked glass with a hairline.
     */
    fun button(c: Context, primary: Boolean, label: Int, onClick: () -> Unit): TextView =
        button(c, primary, c.getString(label), onClick)

    fun button(c: Context, primary: Boolean, label: CharSequence, onClick: () -> Unit): TextView =
        TextView(c, null, 0, R.style.Button).apply {
            text = label
            if (primary) paintPrimary(this, (c as? MainActivity)?.let { accent(it) } ?: c.getColor(R.color.amber))
            else {
                background = glass(c)
                setTextColor(ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()), intArrayOf(c.getColor(R.color.rule), c.getColor(R.color.headlamp))))
            }
            onTap(this, onClick)
        }

    /** Re-tints a primary button, for when the paint changes under it. */
    fun paintPrimary(button: TextView, accent: Int) {
        val cut = dp(button.context, 12f).toFloat()
        button.background = Slant(accent, cut, button.context.getColor(R.color.headlamp), dp(button.context, 2f).toFloat())
        button.setTextColor(
            ColorStateList(
                arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
                intArrayOf(button.context.getColor(R.color.dust), inkOn(accent)),
            ),
        )
        button.setPaddingRelative(dp(button.context, 24f), 0, dp(button.context, 30f), 0)
    }

    /** Smoked glass, lighter while pressed, ringed while focused. */
    fun glass(c: Context, selectedStroke: Int? = null): Drawable {
        fun shape(fill: Int, stroke: Int, width: Float) = GradientDrawable().apply {
            setColor(fill)
            setStroke(dp(c, width), stroke)
        }
        val glass = c.getColor(R.color.glass)
        val lit = c.getColor(R.color.glass_lit)
        val hair = c.getColor(R.color.hairline)
        return StateListDrawable().apply {
            addState(intArrayOf(-android.R.attr.state_enabled), shape(0x66000000, 0x22FFFFFF, 1f))
            addState(intArrayOf(android.R.attr.state_pressed), shape(lit, 0x66F3EBDD, 1f))
            addState(intArrayOf(android.R.attr.state_focused), shape(lit, c.getColor(R.color.headlamp), 2f))
            if (selectedStroke != null) addState(intArrayOf(android.R.attr.state_selected), shape(lit, selectedStroke, 2f))
            addState(intArrayOf(), shape(glass, hair, 1f))
        }
    }

    /** The round back control that sits before every screen's title. */
    fun backButton(c: Context, onClick: () -> Unit): View = ImageView(c).apply {
        setImageResource(R.drawable.ic_back)
        scaleType = ImageView.ScaleType.CENTER
        contentDescription = c.getString(R.string.lobby_back)
        background = StateListDrawable().apply {
            fun ring(fill: Int, stroke: Int, w: Float) = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(fill)
                setStroke(dp(c, w), stroke)
            }
            addState(intArrayOf(android.R.attr.state_pressed), ring(c.getColor(R.color.glass_lit), 0x99F3EBDD.toInt(), 1f))
            addState(intArrayOf(android.R.attr.state_focused), ring(c.getColor(R.color.glass_lit), c.getColor(R.color.headlamp), 2f))
            addState(intArrayOf(), ring(c.getColor(R.color.glass), c.getColor(R.color.hairline), 1f))
        }
        onTap(this, onClick)
    }

    fun field(c: Context, hint: Int, value: String, maxLength: Int, capitals: Boolean = false): EditText =
        EditText(c, null, 0, R.style.Text_Status).apply {
            setHint(hint)
            setHintTextColor(c.getColor(R.color.dust))
            setText(value)
            background = StateListDrawable().apply {
                fun box(stroke: Int, bottom: Int) = LayerDrawable(
                    arrayOf(
                        GradientDrawable().apply {
                            setColor(c.getColor(R.color.glass))
                            setStroke(dp(c, 1f), c.getColor(R.color.hairline))
                        },
                        GradientDrawable().apply { setColor(stroke) },
                    ),
                ).apply {
                    setLayerGravity(1, Gravity.BOTTOM or Gravity.FILL_HORIZONTAL)
                    setLayerHeight(1, dp(c, bottom.toFloat()))
                }
                val accent = (c as? MainActivity)?.let { accent(it) } ?: c.getColor(R.color.amber)
                addState(intArrayOf(android.R.attr.state_focused), box(accent, 3))
                addState(intArrayOf(), box(c.getColor(R.color.rule), 1))
            }
            isSingleLine = true
            // Built without the platform's EditText style, so it must be told it takes touches and focus.
            isFocusable = true
            isFocusableInTouchMode = true
            isClickable = true
            isLongClickable = true
            isCursorVisible = true
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
                (if (capitals) InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS else 0)
            filters = if (capitals) arrayOf(InputFilter.LengthFilter(maxLength), InputFilter.AllCaps())
            else arrayOf(InputFilter.LengthFilter(maxLength))
            val pad = dp(c, 14f)
            setPadding(pad, 0, pad, 0)
            minHeight = dp(c, 48f)
            gravity = Gravity.CENTER_VERTICAL
        }

    // --- the screen frame -----------------------------------------------------------------------

    /**
     * Every screen after the menu: the backdrop shows through; shade falls where the words are;
     * a back control and the title sit top left; [body] takes the rest.
     */
    class Scaffold(c: Context, title: CharSequence, onBack: () -> Unit, leftShade: Int = 0xE0, bottomShade: Int = 0xC0) {
        val root = FrameLayout(c)
        private val content = FrameLayout(c)
        val header: LinearLayout = row(c)
        val title: TextView = shadowed(text(c, R.style.Text_Title, title)).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 32f)
        }
        val body = FrameLayout(c)
        private val pad = c.resources.getDimensionPixelSize(R.dimen.screen_pad)
        private val top = dp(c, 12f)
        private val bottom = dp(c, 12f)
        private var banner: View? = null

        init {
            val match = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            root.addView(shade(c, GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(leftShade, (leftShade * 0.8f).toInt(), leftShade / 3, 0x10)), match)
            root.addView(shade(c, GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(bottomShade, bottomShade / 2, 0, 0)), match)
            root.addView(shade(c, GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x90, 0x00, 0x00, 0x00, 0x00)), match)
            root.addView(content, match)
            header.addView(backButton(c, onBack), LinearLayout.LayoutParams(dp(c, 48f), dp(c, 48f)))
            header.add(this.title, start = 14f)
            content.addView(header, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(c, 48f)))
            content.addView(body, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply {
                topMargin = dp(c, HEADER_DP)
            })
            inset(0, 0, 0, 0)
        }

        fun inset(left: Int, top: Int, right: Int, bottom: Int) {
            content.setPadding(pad + left, this.top + top, pad + right, this.bottom + bottom)
            val slot = banner ?: return
            // The keyboard is up (typing a code): the banner steps aside until it goes.
            slot.visibility = if (bottom > dp(slot.context, KEYBOARD_DP)) View.GONE else View.VISIBLE
            (slot.layoutParams as FrameLayout.LayoutParams).apply {
                leftMargin = left
                rightMargin = right
                bottomMargin = bottom
            }
            slot.requestLayout()
            keepClearOf(slot)
        }

        /**
         * A banner across the foot of the screen, under the screen's own content: the body stops
         * a small gap above the banner's full height, whether or not an ad has arrived yet.
         */
        fun reserveBanner(slot: View) {
            banner = slot
            root.addView(slot, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
            slot.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> keepClearOf(v) }
            keepClearOf(slot)
        }

        private fun keepClearOf(slot: View) {
            val height = if (slot.visibility == View.VISIBLE) maxOf(slot.height, slot.minimumHeight) else 0
            // The content's own bottom padding already lies over the banner's lower part.
            val clear = if (height > 0) (height + dp(slot.context, BANNER_GAP_DP) - this.bottom).coerceAtLeast(0) else 0
            val params = body.layoutParams as FrameLayout.LayoutParams
            if (params.bottomMargin != clear) {
                params.bottomMargin = clear
                body.layoutParams = params
            }
        }

        companion object {
            const val HEADER_DP = 58f
            /** Between the lowest button and the top of the banner. */
            const val BANNER_GAP_DP = 10f
            /** A bottom inset this tall is the keyboard, not a navigation bar. */
            const val KEYBOARD_DP = 120f
        }
    }

    fun shade(c: Context, orientation: GradientDrawable.Orientation, alphas: IntArray): View = View(c).apply {
        background = GradientDrawable(orientation, IntArray(alphas.size) { (alphas[it].coerceIn(0, 255) shl 24) or SHADE })
        isClickable = false
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** A small label over a control, in sentence case. */
    fun label(c: Context, words: CharSequence): TextView = shadowed(text(c, R.style.Text_Body, words)).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
    }

    // --- choosing -------------------------------------------------------------------------------

    /**
     * A row of words, one of them chosen: a segmented control. Read-only ([editable] false) it
     * still shows the choice, with the others faded.
     */
    class Segmented(private val c: Context, options: List<String>, name: CharSequence, private val pick: (Int) -> Unit) {
        val view: LinearLayout = row(c).apply {
            contentDescription = name
            background = GradientDrawable().apply {
                setColor(c.getColor(R.color.glass))
                setStroke(dp(c, 1f), c.getColor(R.color.hairline))
            }
            setPadding(dp(c, 1f), dp(c, 1f), dp(c, 1f), dp(c, 1f))
        }
        val segments: List<TextView> = options.mapIndexed { i, words ->
            TextView(c, null, 0, R.style.Segment).apply {
                text = words
                onTap(this) { if (editable) pick(i) }
                view.addView(this, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(c, 46f)))
            }
        }
        private var chosen = -1
        private var accent = 0
        var editable = true
            private set

        fun show(index: Int, accent: Int, editable: Boolean = true) {
            if (index == chosen && accent == this.accent && editable == this.editable) return
            chosen = index
            this.accent = accent
            this.editable = editable
            for ((i, s) in segments.withIndex()) {
                val on = i == index
                s.isSelected = on
                s.isClickable = editable
                s.isFocusable = editable
                s.background = segment(c, accent, on)
                s.setTextColor(if (on) c.getColor(R.color.headlamp) else c.getColor(R.color.dust))
                s.alpha = if (on || editable) 1f else 0.45f
            }
        }

        private fun segment(c: Context, accent: Int, on: Boolean): Drawable {
            val fill = GradientDrawable().apply { setColor(if (on) c.getColor(R.color.glass_lit) else Color.TRANSPARENT) }
            val bar = GradientDrawable().apply { setColor(if (on) accent else Color.TRANSPARENT) }
            val pressed = GradientDrawable().apply { setColor(0x33F3EBDD) }
            val focus = GradientDrawable().apply { setStroke(dp(c, 2f), c.getColor(R.color.headlamp)) }
            fun layered(extra: Drawable?) = LayerDrawable(listOfNotNull(fill, bar, extra).toTypedArray()).apply {
                setLayerGravity(1, Gravity.BOTTOM or Gravity.FILL_HORIZONTAL)
                setLayerHeight(1, dp(c, 3f))
            }
            return StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), layered(pressed))
                addState(intArrayOf(android.R.attr.state_focused), layered(focus))
                addState(intArrayOf(), layered(null))
            }
        }
    }

    /**
     * Rising bars, like a volume or a signal: [count] steps, the first [value] + 1 lit. With
     * [zeroIsOff] the first step is a flat dash that turns the thing off.
     */
    class Steps(private val c: Context, private val count: Int, name: CharSequence, private val zeroIsOff: Boolean, pick: (Int) -> Unit) {
        val view: LinearLayout = row(c).apply { contentDescription = name }
        private val bars = ArrayList<View>()
        val word: TextView = text(c, R.style.Text_Value).apply { minWidth = dp(c, 84f) }

        init {
            for (i in 0 until count) {
                val bar = View(c)
                val cell = FrameLayout(c).apply {
                    contentDescription = "$name ${i + 1}"
                    onTap(this) { pick(i) }
                    val h = if (zeroIsOff && i == 0) 4f else 10f + 26f * i / (count - 1).coerceAtLeast(1)
                    addView(bar, FrameLayout.LayoutParams(dp(c, 14f), dp(c, h), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                        bottomMargin = dp(c, 8f)
                    })
                    background = StateListDrawable().apply {
                        addState(intArrayOf(android.R.attr.state_pressed), GradientDrawable().apply { setColor(0x22F3EBDD) })
                        addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply { setStroke(dp(c, 2f), c.getColor(R.color.headlamp)) })
                    }
                }
                bars += bar
                view.addView(cell, LinearLayout.LayoutParams(dp(c, 30f), dp(c, 48f)))
            }
            view.add(word, start = 12f)
        }

        fun show(value: Int, words: CharSequence, accent: Int) {
            for ((i, bar) in bars.withIndex()) {
                val lit = if (zeroIsOff) i in 1..value else i <= value
                bar.setBackgroundColor(if (lit) accent else 0x40F3EBDD)
            }
            if (word.text.toString() != words.toString()) word.text = words
        }
    }

    /** An on/off switch drawn as one: a track and a knob that sits right when on. */
    class Toggle(private val c: Context, name: CharSequence, flip: () -> Unit) {
        val view: LinearLayout = row(c).apply {
            minimumHeight = dp(c, 52f)
            contentDescription = name
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), GradientDrawable().apply { setColor(0x1FF3EBDD) })
                addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply { setStroke(dp(c, 2f), c.getColor(R.color.headlamp)) })
            }
            onTap(this, flip)
        }
        val label: TextView = shadowed(text(c, R.style.Text_Status, name))
        private val knob = SwitchDrawable(c)

        init {
            view.add(label, weight = 1f)
            view.addView(View(c).apply { background = knob }, LinearLayout.LayoutParams(dp(c, 50f), dp(c, 28f)).apply {
                marginEnd = dp(c, 4f)
            })
        }

        fun show(on: Boolean, accent: Int) {
            view.isActivated = on
            knob.set(on, accent)
        }
    }

    private class SwitchDrawable(private val c: Context) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private var on = false
        private var accent = 0

        fun set(on: Boolean, accent: Int) {
            if (on == this.on && accent == this.accent) return
            this.on = on
            this.accent = accent
            invalidateSelf()
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            rect.set(b)
            val r = b.height() / 2f
            paint.color = if (on) accent else c.getColor(R.color.rule)
            canvas.drawRoundRect(rect, r, r, paint)
            val k = r - dp(c, 3f)
            paint.color = if (on) inkOn(accent) else c.getColor(R.color.dust)
            canvas.drawCircle(if (on) b.right - r else b.left + r, b.exactCenterY(), k, paint)
        }

        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: ColorFilter?) = Unit
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    /**
     * One thing picked from a short list with arrows either side of its name: ‹ Marta ›. [step]
     * gets -1 or +1; with no [step], or not [show]n as editable, the arrows go.
     */
    class Chooser(c: Context, label: Int, private val step: ((Int) -> Unit)?) {
        val view: LinearLayout = column(c)
        val name: TextView = label(c, c.getString(label))
        private val value = shadowed(text(c, R.style.Text_Value)).apply {
            gravity = Gravity.CENTER
            minWidth = dp(c, 92f)
            setPadding(dp(c, 6f), 0, dp(c, 6f), 0)
        }
        private val detail = shadowed(text(c, R.style.Text_Body)).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            visibility = View.GONE
        }
        private val prev = arrow(c, "‹", -1)
        private val next = arrow(c, "›", 1)

        init {
            val line = row(c).apply {
                background = GradientDrawable().apply {
                    setColor(c.getColor(R.color.glass))
                    setStroke(dp(c, 1f), c.getColor(R.color.hairline))
                }
                contentDescription = c.getString(label)
            }
            line.addView(prev, LinearLayout.LayoutParams(dp(c, 48f), dp(c, 48f)))
            line.addView(value, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            line.addView(next, LinearLayout.LayoutParams(dp(c, 48f), dp(c, 48f)))
            view.add(name, wide = false)
            view.add(line, top = 4f, wide = false)
            view.add(detail, top = 4f, wide = false)
        }

        private fun arrow(c: Context, glyph: String, by: Int) = TextView(c, null, 0, R.style.Segment).apply {
            text = glyph
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            setTextColor(c.getColor(R.color.headlamp))
            setPadding(0, 0, 0, dp(c, 4f))
            contentDescription = c.getString(if (by < 0) R.string.previous else R.string.next)
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), GradientDrawable().apply { setColor(0x33F3EBDD) })
                addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply { setStroke(dp(c, 2f), c.getColor(R.color.headlamp)) })
            }
            onTap(this) { step?.invoke(by) }
        }

        /** The value now; [note] goes under it. */
        fun show(text: CharSequence, note: CharSequence? = null, enabled: Boolean = true) {
            if (value.text.toString() != text.toString()) value.text = text
            val wanted = if (note.isNullOrEmpty()) View.GONE else View.VISIBLE
            if (detail.visibility != wanted) detail.visibility = wanted
            if (note != null && detail.text.toString() != note.toString()) detail.text = note
            val arrows = if (step != null && enabled) View.VISIBLE else View.INVISIBLE
            if (prev.visibility != arrows) {
                prev.visibility = arrows
                next.visibility = arrows
            }
        }

        fun limitNote(widthDp: Float) {
            detail.maxWidth = dp(view.context, widthDp)
        }
    }

    // --- drawing ----------------------------------------------------------------------------------

    /** A bar with its far end cut at a slant; lighter while pressed, outlined while focused. */
    private class Slant(private val color: Int, private val cut: Float, private val ring: Int, private val ringWidth: Float) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = ringWidth
        }
        private val path = Path()
        private var pressed = false
        private var focused = false
        private var enabled = true

        override fun isStateful() = true

        override fun onStateChange(state: IntArray): Boolean {
            val p = android.R.attr.state_pressed in state
            val f = android.R.attr.state_focused in state
            val e = android.R.attr.state_enabled in state
            val changed = p != pressed || f != focused || e != enabled
            pressed = p
            focused = f
            enabled = e
            if (changed) invalidateSelf()
            return changed
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            path.reset()
            path.moveTo(b.left.toFloat(), b.top.toFloat())
            path.lineTo(b.right.toFloat(), b.top.toFloat())
            path.lineTo(b.right - cut, b.bottom.toFloat())
            path.lineTo(b.left.toFloat(), b.bottom.toFloat())
            path.close()
            paint.color = when {
                !enabled -> 0x99232B35.toInt()
                pressed -> mix(color, 0xFFFFFFFF.toInt(), 0.18f)
                else -> color
            }
            canvas.drawPath(path, paint)
            if (focused) {
                line.color = ring
                canvas.drawPath(path, line)
            }
        }

        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: ColorFilter?) = Unit
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private const val SHADE = 0x080A0D
    private const val PRESSED_SCALE = 0.97f
    private const val PRESS_MS = 90L
    private const val RELEASE_MS = 140L
}
