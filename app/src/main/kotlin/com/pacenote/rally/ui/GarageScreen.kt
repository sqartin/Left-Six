package com.pacenote.rally.ui

import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.pacenote.core.game.Garage
import com.pacenote.core.game.Stages
import com.pacenote.core.sim.CarSpec
import com.pacenote.rally.MainActivity
import com.pacenote.rally.R
import com.pacenote.rally.data.Prefs
import com.pacenote.rally.ui.Ui.add
import com.pacenote.rally.ui.Ui.spring
import kotlin.math.roundToInt

/**
 * The car and its paint. The car itself stands behind the screen, in 3D, and changes as soon as
 * another car or colour is picked. Its numbers are the physics' own, drawn as bars against the
 * other cars so the differences read at a glance.
 */
class GarageScreen(activity: MainActivity) : Screen(activity, FrameLayout(activity)) {
    private val frame = Ui.Scaffold(activity, activity.getString(R.string.garage_title), { activity.showMenu() })
    override val banner = com.pacenote.rally.ads.BannerSlot(activity, activity.ads)
    private val tabs = ArrayList<TextView>()
    private val blurb: TextView
    private val bars = ArrayList<Bar>()
    private val swatches = ArrayList<View>()
    private val drive: TextView
    private val next: TextView
    private val compact = Ui.compact(activity)

    init {
        val c = activity
        (view as FrameLayout).addView(frame.root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        frame.reserveBanner(banner)
        val left = Ui.column(c)

        val names = Ui.row(c)
        for ((i, spec) in Garage.cars.withIndex()) {
            val tab = Ui.shadowed(Ui.text(c, R.style.Segment, spec.name)).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
                setPadding(Ui.dp(c, 2f), 0, Ui.dp(c, 2f), Ui.dp(c, 4f))
                Ui.onTap(this) {
                    activity.prefs.car = i
                    refresh()
                }
            }
            tabs += tab
            names.addView(tab, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(c, 48f)).apply {
                if (i > 0) marginStart = Ui.dp(c, 20f)
            })
        }
        left.add(names, wide = false)
        blurb = Ui.shadowed(Ui.text(c, R.style.Text_Body)).apply {
            setTextColor(c.getColor(R.color.headlamp))
            alpha = 0.88f
            // One line, where it fits, on a short screen that also holds a banner.
            maxWidth = Ui.dp(c, if (compact) 520f else 360f)
        }
        left.add(blurb, top = 2f, wide = false)

        val stats = Ui.column(c)
        bars += Bar(R.string.garage_power, { it.power }, { c.getString(R.string.garage_kw, (it.power / 1000f).roundToInt()) })
        bars += Bar(R.string.garage_weight, { it.mass }, { c.getString(R.string.garage_kg, it.mass.roundToInt()) })
        bars += Bar(R.string.garage_agility, { 1f / it.yawInertia }, { "" })
        bars += Bar(R.string.garage_stability, { it.catchAssist }, { "" })
        for ((i, b) in bars.withIndex()) stats.add(b.view, top = if (i == 0) 0f else 2f, wide = false)
        left.add(stats, top = if (compact) 4f else 8f, wide = false)
        drive = Ui.shadowed(Ui.text(c, R.style.Text_Status))
        if (compact) {
            // A short screen with a banner: the drive goes beside the car names, not on a line of its own.
            names.addView(drive, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = Ui.dp(c, 28f)
            })
        } else {
            left.add(drive, top = 6f, wide = false)
        }
        frame.body.addView(left, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START))

        val bottom = Ui.row(c)
        bottom.add(Ui.label(c, c.getString(R.string.garage_paint)))
        for (i in Prefs.PAINTS.indices) {
            val swatch = View(c).apply {
                contentDescription = c.getString(R.string.garage_paint_n, i + 1)
                Ui.onTap(this) {
                    activity.prefs.paint = i
                    refresh()
                }
            }
            swatches += swatch
            bottom.addView(swatch, LinearLayout.LayoutParams(Ui.dp(c, 48f), Ui.dp(c, 48f)).apply { marginStart = if (i == 0) Ui.dp(c, 10f) else Ui.dp(c, 2f) })
        }
        bottom.spring()
        next = Ui.button(c, true, R.string.menu_solo) { activity.showSolo() }
        bottom.addView(next, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(c, 48f)))
        frame.body.addView(bottom, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        refresh()
    }

    override fun setInsets(left: Int, top: Int, right: Int, bottom: Int) = frame.inset(left, top, right, bottom)

    private fun refresh() {
        val index = activity.prefs.car
        val spec = Garage.car(index)
        val accent = Ui.accent(activity)
        for ((i, tab) in tabs.withIndex()) {
            val on = i == index
            tab.isSelected = on
            tab.setTextColor(activity.getColor(if (on) R.color.headlamp else R.color.dust))
            tab.background = underline(on, accent)
        }
        blurb.text = Garage.blurbs[index]
        for (b in bars) b.show(spec, accent)
        drive.setText(if (spec.driveRear >= 0.99f) R.string.garage_rwd else R.string.garage_awd)
        for (i in swatches.indices) {
            val on = i == activity.prefs.paint
            swatches[i].isSelected = on
            swatches[i].background = swatch(Prefs.PAINTS[i], on)
        }
        Ui.paintPrimary(next, accent)
        activity.backdrop.show(activity.prefs.stage.coerceIn(0, Stages.all.lastIndex), index, activity.prefs.paintColor)
    }

    private fun underline(on: Boolean, accent: Int) = StateListDrawable().apply {
        fun bar(colour: Int) = LayerDrawable(arrayOf(GradientDrawable().apply { setColor(colour) })).apply {
            setLayerGravity(0, Gravity.BOTTOM or Gravity.FILL_HORIZONTAL)
            setLayerHeight(0, Ui.dp(activity, 3f))
        }
        addState(intArrayOf(android.R.attr.state_focused), bar(activity.getColor(R.color.headlamp)))
        addState(intArrayOf(), bar(if (on) accent else 0))
    }

    /** A paint chip: a disc of the colour, ringed when it is the one on the car. */
    private fun swatch(paint: Int, on: Boolean) = LayerDrawable(
        arrayOf(
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0)
                if (on) setStroke(Ui.dp(activity, 2f), activity.getColor(R.color.headlamp))
            },
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF000000.toInt() or paint)
                setStroke(Ui.dp(activity, 1f), 0x55FFFFFF)
            },
        ),
    ).apply {
        val inset = Ui.dp(activity, if (on) 7f else 10f)
        setLayerInset(1, inset, inset, inset, inset)
        val ring = Ui.dp(activity, 3f)
        setLayerInset(0, ring, ring, ring, ring)
    }

    /**
     * One of the car's numbers as a bar, filled to where this car stands among all of them, with
     * a notch for each of the others.
     */
    private inner class Bar(label: Int, private val measure: (CarSpec) -> Float, private val words: (CarSpec) -> String) {
        val view: LinearLayout = Ui.row(activity)
        private val track = LinearLayout(activity)
        private val fill = View(activity)
        private val value = Ui.shadowed(Ui.text(activity, R.style.Text_Value)).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f) }
        private val marks = Garage.cars.map { View(activity) }
        private val holder = FrameLayout(activity)

        init {
            val name = Ui.shadowed(Ui.text(activity, R.style.Text_Body, activity.getString(label))).apply {
                setTextColor(activity.getColor(R.color.headlamp))
                alpha = 0.85f
            }
            view.addView(name, LinearLayout.LayoutParams(Ui.dp(activity, 82f), Ui.dp(activity, if (compact) 22f else 26f)))
            holder.background = GradientDrawable().apply { setColor(0x40F3EBDD) }
            holder.addView(fill, FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT))
            for (m in marks) holder.addView(m, FrameLayout.LayoutParams(Ui.dp(activity, 2f), ViewGroup.LayoutParams.MATCH_PARENT))
            view.addView(holder, LinearLayout.LayoutParams(Ui.dp(activity, BAR_DP), Ui.dp(activity, 8f)))
            view.add(value, start = 12f)
        }

        fun show(spec: CarSpec, accent: Int) {
            val all = Garage.cars.map(measure)
            val top = all.max()
            val floor = all.min() * 0.55f
            fun share(v: Float) = ((v - floor) / (top - floor)).coerceIn(0.06f, 1f)
            val width = Ui.dp(activity, BAR_DP)
            fill.setBackgroundColor(accent)
            (fill.layoutParams as FrameLayout.LayoutParams).width = (width * share(measure(spec))).roundToInt()
            fill.requestLayout()
            for ((i, m) in marks.withIndex()) {
                val other = Garage.cars[i]
                m.visibility = if (other == spec) View.GONE else View.VISIBLE
                m.setBackgroundColor(0xE60B0E12.toInt())
                (m.layoutParams as FrameLayout.LayoutParams).leftMargin = (width * share(measure(other))).roundToInt() - Ui.dp(activity, 1f)
            }
            value.text = words(spec)
        }
    }

    private companion object {
        const val BAR_DP = 170f
    }
}
