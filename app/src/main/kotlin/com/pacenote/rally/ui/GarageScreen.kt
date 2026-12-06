package com.pacenote.rally.ui

import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import com.pacenote.core.game.Garage
import com.pacenote.rally.MainActivity
import com.pacenote.rally.R
import com.pacenote.rally.data.Prefs
import com.pacenote.rally.ui.Ui.add
import kotlin.math.roundToInt

/** Pick the car and its paint. The numbers shown are the ones the physics uses. */
class GarageScreen(activity: MainActivity) : Screen(activity, Ui.Page(activity, R.string.garage_title, R.string.garage_blurb).root) {
    private val car: Ui.Chooser
    private val power: Ui.Chooser
    private val weight: Ui.Chooser
    private val drive: Ui.Chooser
    private val swatches = ArrayList<View>()

    init {
        val c = activity
        val root = view as LinearLayout
        val side = root.getChildAt(0) as LinearLayout
        val main = (root.getChildAt(1) as ScrollView).getChildAt(0) as LinearLayout
        side.add(Ui.button(c, false, R.string.lobby_back) { activity.showMenu() }, top = 18f, wide = false)
        car = Ui.Chooser(c, R.string.setup_car) { by ->
            activity.prefs.car = SetupPanel.wrap(activity.prefs.car + by, Garage.cars.size)
            refresh()
        }
        power = Ui.Chooser(c, R.string.garage_power, null)
        weight = Ui.Chooser(c, R.string.garage_weight, null)
        drive = Ui.Chooser(c, R.string.garage_drive, null)
        main.add(car.view)
        main.add(power.view, top = 6f)
        main.add(weight.view, top = 6f)
        main.add(drive.view, top = 6f)
        main.add(Ui.text(c, R.style.Text_Body, c.getString(R.string.garage_paint)), top = 14f)
        val row = Ui.row(c)
        for (i in Prefs.PAINTS.indices) {
            val swatch = View(c).apply {
                contentDescription = c.getString(R.string.garage_paint_n, i + 1)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    activity.prefs.paint = i
                    refresh()
                }
            }
            swatches += swatch
            row.addView(swatch, LinearLayout.LayoutParams(Ui.dp(c, 52f), Ui.dp(c, 52f)).apply { marginEnd = Ui.dp(c, 8f) })
        }
        main.add(row, top = 6f)
        refresh()
    }

    private fun refresh() {
        val index = activity.prefs.car
        val spec = Garage.car(index)
        car.show(spec.name, Garage.blurbs[index])
        power.show(activity.getString(R.string.garage_kw, (spec.power / 1000f).roundToInt()))
        weight.show(activity.getString(R.string.garage_kg, spec.mass.roundToInt()))
        drive.show(
            activity.getString(
                when {
                    spec.driveRear >= 0.99f -> R.string.garage_rwd
                    else -> R.string.garage_awd
                },
            ),
        )
        for (i in swatches.indices) {
            swatches[i].background = GradientDrawable().apply {
                setColor(0xFF000000.toInt() or Prefs.PAINTS[i])
                val on = i == activity.prefs.paint
                setStroke(Ui.dp(activity, if (on) 3f else 1f), activity.getColor(if (on) R.color.amber else R.color.rule))
            }
        }
    }
}
