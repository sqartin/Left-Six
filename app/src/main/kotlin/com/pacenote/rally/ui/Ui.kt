package com.pacenote.rally.ui

import android.content.Context
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.pacenote.rally.R

/**
 * The few building blocks every menu screen is made from, so they all share one look: a title
 * column on the left, the things to choose or press in a scrolling column on the right.
 */
object Ui {
    fun dp(c: Context, value: Float): Int = (value * c.resources.displayMetrics.density + 0.5f).toInt()

    fun text(c: Context, style: Int, value: CharSequence = ""): TextView =
        TextView(c, null, 0, style).apply { text = value }

    fun button(c: Context, primary: Boolean, label: Int, onClick: () -> Unit): TextView =
        TextView(c, null, 0, if (primary) R.style.Button_Primary else R.style.Button_Quiet).apply {
            setText(label)
            setOnClickListener { (c as? com.pacenote.rally.MainActivity)?.sound?.tap(); onClick() }
        }

    fun field(c: Context, hint: Int, value: String, maxLength: Int, capitals: Boolean = false): EditText =
        EditText(c, null, 0, R.style.Text_Status).apply {
            setHint(hint)
            setHintTextColor(c.getColor(R.color.dust))
            setText(value)
            setBackgroundResource(R.drawable.field)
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
            minHeight = dp(c, 52f)
            gravity = Gravity.CENTER_VERTICAL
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

    /** A screen with a heading column and a scrolling column of content. */
    class Page(c: Context, title: Int, blurb: Int?) {
        val root: LinearLayout = row(c).apply {
            gravity = Gravity.TOP
            setBackgroundColor(c.getColor(R.color.asphalt))
            val pad = c.resources.getDimensionPixelSize(R.dimen.screen_pad)
            setPadding(pad, pad, pad, pad)
            isBaselineAligned = false
        }
        val side: LinearLayout = column(c)
        val main: LinearLayout = column(c)
        val title: TextView = text(c, R.style.Text_Title).apply { setText(title) }
        val blurb: TextView = text(c, R.style.Text_Body)

        init {
            side.add(this.title)
            side.add(this.blurb, top = 10f)
            if (blurb != null) this.blurb.setText(blurb)
            root.addView(side, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.42f))
            val scroll = ScrollView(c).apply {
                isFillViewport = true
                isVerticalScrollBarEnabled = false
                addView(main, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.58f)
            lp.marginStart = c.resources.getDimensionPixelSize(R.dimen.gap_large)
            root.addView(scroll, lp)
        }
    }

    /**
     * One line of a setup list: what it is, the current value, and arrows to change it.
     * [step] gets -1 or +1; with no [step] the row only shows a value.
     */
    class Chooser(c: Context, label: Int, private val step: ((Int) -> Unit)?) {
        val view: LinearLayout = row(c).apply {
            minimumHeight = dp(c, 52f)
            setBackgroundResource(R.drawable.stage_row)
        }
        private val value = text(c, R.style.Text_Value)
        private val detail = text(c, R.style.Text_Body)
        private val prev = arrow(c, "‹", -1)
        private val next = arrow(c, "›", 1)

        init {
            val name = text(c, R.style.Text_Body).apply { setText(label) }
            val words = column(c)
            words.add(value)
            words.add(detail)
            detail.visibility = View.GONE
            view.setPadding(dp(c, 14f), dp(c, 6f), dp(c, 6f), dp(c, 6f))
            view.addView(name, LinearLayout.LayoutParams(dp(c, 92f), ViewGroup.LayoutParams.WRAP_CONTENT))
            view.addView(words, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            view.addView(prev)
            view.addView(next)
        }

        private fun arrow(c: Context, glyph: String, by: Int) = TextView(c, null, 0, R.style.Button_Quiet).apply {
            text = glyph
            textSize = 26f
            minWidth = dp(c, 52f)
            setPadding(0, 0, 0, dp(c, 4f))
            contentDescription = c.getString(if (by < 0) R.string.previous else R.string.next)
            setOnClickListener { (c as? com.pacenote.rally.MainActivity)?.sound?.tap(); step?.invoke(by) }
        }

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
    }
}
