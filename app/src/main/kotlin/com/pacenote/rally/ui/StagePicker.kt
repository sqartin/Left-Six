package com.pacenote.rally.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.pacenote.core.game.Difficulty
import com.pacenote.core.game.Medal
import com.pacenote.core.game.Readout
import com.pacenote.core.game.Stage
import com.pacenote.core.game.Stages
import com.pacenote.core.game.TimeOfDay
import com.pacenote.core.game.Weather
import com.pacenote.core.session.Session
import com.pacenote.rally.MainActivity
import com.pacenote.rally.R
import com.pacenote.rally.ui.Ui.add
import java.util.Locale

/**
 * The stage, the light and the weather for the next run, as the solo screen and the online room
 * both show them: a row of stage cards to swipe through and tap, and the light and weather as
 * two segmented choices. Whoever is not in charge sees the same, without being able to change it.
 * [slim] cards, for a short screen with a banner, leave out the line of length and surface.
 */
class StagePicker(private val activity: MainActivity, private val slim: Boolean = false, private val session: () -> Session?) {
    private val c: Context = activity
    val cards = HorizontalScrollView(c).apply {
        isHorizontalScrollBarEnabled = false
        isHorizontalFadingEdgeEnabled = true
        setFadingEdgeLength(Ui.dp(c, 28f))
        clipToPadding = false
    }
    private val strip = Ui.row(c).apply { gravity = Gravity.TOP }
    // In the order the cards are meant to be read, easy to hard, the Wild Card last. Best times
    // are kept by stage index, so the tiles are looked up by index, never by position.
    private val tiles = Stages.shown.map { Tile(it) }

    val time = Ui.Segmented(c, c.resources.getStringArray(R.array.times).toList(), c.getString(R.string.setup_time)) { i ->
        session()?.selectTime(TimeOfDay.entries[i])
    }
    val weather = Ui.Segmented(c, c.resources.getStringArray(R.array.weathers).toList(), c.getString(R.string.setup_weather)) { i ->
        session()?.selectWeather(Weather.entries[i])
    }
    private var shown = -1

    init {
        for ((i, t) in tiles.withIndex()) {
            strip.addView(t.view, LinearLayout.LayoutParams(Ui.dp(c, CARD_DP), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (i > 0) marginStart = Ui.dp(c, 8f)
            })
        }
        cards.addView(strip, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        // A turn of the phone or a new screen width must not leave the chosen card out of sight.
        cards.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ -> if (r - l != or - ol) bringIntoView(smooth = false) }
    }

    /** Brings the screen up to date with the session; cheap enough for every frame. */
    fun refresh(accent: Int) {
        val s = session() ?: return
        val mine = s.inCharge && s.screen == Session.Screen.LOBBY
        for (t in tiles) t.show(t.stage.index == s.stageIndex, mine, accent)
        time.show(s.setup.time.ordinal, accent, mine)
        weather.show(s.setup.weather.ordinal, accent, mine)
        if (shown != s.stageIndex) {
            shown = s.stageIndex
            cards.post { bringIntoView(smooth = true) }
        }
    }

    /** Scrolls the row only as far as it takes to show the chosen card whole, with a little of its neighbours. */
    private fun bringIntoView(smooth: Boolean) {
        val tile = (tiles.firstOrNull { it.stage.index == shown } ?: return).view
        val width = cards.width - cards.paddingLeft - cards.paddingRight
        if (width <= 0 || tile.width <= 0) return
        val margin = Ui.dp(c, 24f).coerceAtMost(((width - tile.width) / 2).coerceAtLeast(0))
        val x = cards.scrollX
        val target = when {
            tile.left - margin < x -> tile.left - margin
            tile.right + margin > x + width -> tile.right + margin - width
            else -> return
        }.coerceIn(0, (strip.width - width).coerceAtLeast(0))
        if (smooth) cards.smoothScrollTo(target, 0) else cards.scrollTo(target, 0)
    }

    /** One stage as a card: name, length and what it is mostly, its road strip, the best time. */
    private inner class Tile(val stage: Stage) {
        val view: LinearLayout = Ui.column(c).apply {
            contentDescription = stage.name
            setPadding(Ui.dp(c, 12f), Ui.dp(c, 10f), Ui.dp(c, 12f), Ui.dp(c, 10f))
            Ui.onTap(this) { session()?.selectStage(stage.index) }
        }
        private val name = Ui.text(c, R.style.Text_Heading, stage.name).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f) }
        private val facts = Ui.text(c, R.style.Text_Body, facts(stage)).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            isSingleLine = true
        }
        private val road = RoadStrip(c).apply { profile = StageProfile.of(stage) }
        private val medal = View(c)
        private val best = Ui.text(c, R.style.Text_Value).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f) }
        private val level = Ui.text(c, R.style.Text_Body, difficulty(stage)).apply {
            maxLines = 1
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            // "Very hard" beside a long best time: smaller, never cut.
            setAutoSizeTextTypeUniformWithConfiguration(8, 12, 1, TypedValue.COMPLEX_UNIT_SP)
        }
        private var on: Boolean? = null
        private var accent = 0
        private var mine: Boolean? = null

        init {
            view.add(name)
            // Slim cards (a short screen with a banner) leave out the length and surface line.
            if (!slim) view.add(facts, top = 1f)
            view.addView(road, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 10f)).apply { topMargin = Ui.dp(c, 7f) })
            val line = Ui.row(c)
            line.addView(medal, LinearLayout.LayoutParams(Ui.dp(c, 10f), Ui.dp(c, 10f)).apply { marginEnd = Ui.dp(c, 7f) })
            line.add(best)
            line.addView(level, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { marginStart = Ui.dp(c, 6f) })
            view.add(line, top = 5f)
        }

        fun show(on: Boolean, mine: Boolean, accent: Int) {
            val time = activity.bestTimes.of(stage.index)
            if (time != null) {
                best.text = Readout.stageTime(time)
                best.setTextColor(c.getColor(R.color.headlamp))
                val m = stage.medalFor(time)
                medal.visibility = View.VISIBLE
                medal.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    if (m == Medal.NONE) setStroke(Ui.dp(c, 1.5f), c.getColor(R.color.dust)) else setColor(Ui.medalColor(c, m))
                }
            } else {
                best.text = c.getString(R.string.best_none)
                best.setTextColor(c.getColor(R.color.dust))
                medal.visibility = View.GONE
            }
            if (on == this.on && accent == this.accent && mine == this.mine) return
            this.on = on
            this.accent = accent
            this.mine = mine
            view.isSelected = on
            view.isClickable = mine
            view.isFocusable = mine
            view.background = card(on, accent)
            name.setTextColor(c.getColor(if (on) R.color.headlamp else R.color.dust).let { if (on) it else Ui.mix(it, 0xFFF3EBDD.toInt(), 0.45f) })
            view.alpha = if (on || mine) 1f else 0.55f
            road.tick = if (on) accent else 0xCCF3EBDD.toInt()
            level.setTextColor(levelColor(stage.difficulty))
        }

        private fun card(on: Boolean, accent: Int): StateListDrawable {
            fun layered(fill: Int, stroke: Int, w: Float) = LayerDrawable(
                arrayOf(
                    GradientDrawable().apply {
                        setColor(fill)
                        setStroke(Ui.dp(c, w), stroke)
                    },
                    GradientDrawable().apply { setColor(if (on) accent else Color.TRANSPARENT) },
                ),
            ).apply {
                setLayerGravity(1, Gravity.TOP or Gravity.FILL_HORIZONTAL)
                setLayerHeight(1, Ui.dp(c, 4f))
            }
            val glass = c.getColor(R.color.glass)
            val lit = c.getColor(R.color.glass_lit)
            return StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), layered(lit, 0x66F3EBDD, 1f))
                addState(intArrayOf(android.R.attr.state_focused), layered(lit, c.getColor(R.color.headlamp), 2f))
                addState(intArrayOf(), layered(if (on) lit else glass, if (on) 0x00000000 else c.getColor(R.color.hairline), 1f))
            }
        }
    }

    private fun facts(stage: Stage): String {
        val p = StageProfile.of(stage) ?: return c.getString(R.string.stage_new_road)
        return c.getString(R.string.stage_facts, String.format(Locale.getDefault(), "%.1f", p.length / 1000f), p.mostly.label)
    }

    /** How hard the stage is, as pips and a word: "●●●○ Hard". */
    private fun difficulty(stage: Stage): String {
        val n = stage.difficulty.ordinal + 1
        val word = c.resources.getStringArray(R.array.difficulties)[stage.difficulty.ordinal]
        return "\u25CF".repeat(n) + "\u25CB".repeat(Difficulty.entries.size - n) + " " + word
    }

    private fun levelColor(d: Difficulty): Int = when (d) {
        Difficulty.EASY -> 0xFF9FC27A.toInt()
        Difficulty.MEDIUM -> 0xFFE8C45A.toInt()
        Difficulty.HARD -> 0xFFE8904A.toInt()
        Difficulty.VERY_HARD -> 0xFFE0584A.toInt()
    }

    companion object {
        const val CARD_DP = 184f
    }
}

/** Lays its children out in rows, wrapping to the next row when one is full. */
class Flow(c: Context, private val gapDp: Float = 8f) : ViewGroup(c) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val max = MeasureSpec.getSize(widthMeasureSpec).let { if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE else it }
        val gap = Ui.dp(context, gapDp)
        var x = 0
        var y = 0
        var rowH = 0
        var wide = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            child.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            if (x > 0 && x + child.measuredWidth > max) {
                y += rowH + gap
                x = 0
                rowH = 0
            }
            x += child.measuredWidth + gap
            wide = maxOf(wide, x - gap)
            rowH = maxOf(rowH, child.measuredHeight)
        }
        setMeasuredDimension(resolveSize(wide, widthMeasureSpec), y + rowH)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val max = r - l
        val gap = Ui.dp(context, gapDp)
        var x = 0
        var y = 0
        var rowH = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            if (x > 0 && x + child.measuredWidth > max) {
                y += rowH + gap
                x = 0
                rowH = 0
            }
            child.layout(x, y, x + child.measuredWidth, y + child.measuredHeight)
            x += child.measuredWidth + gap
            rowH = maxOf(rowH, child.measuredHeight)
        }
    }
}
