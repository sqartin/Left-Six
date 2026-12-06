package com.pacenote.rally.ui

import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.pacenote.core.game.Light
import com.pacenote.core.game.Readout
import com.pacenote.core.game.Stage
import com.pacenote.core.game.Stages
import com.pacenote.rally.MainActivity
import com.pacenote.rally.R
import java.util.Locale

/** The three stages as rows: name, what to expect, length and light, and the crew's best time. */
class StageList(container: LinearLayout, private val activity: MainActivity, onPick: ((Int) -> Unit)?) {

    private val rows: List<View> = Stages.all.map { stage ->
        val row = activity.layoutInflater.inflate(R.layout.row_stage, container, false)
        row.findViewById<TextView>(R.id.stage_name).text = stage.name
        row.findViewById<TextView>(R.id.stage_summary).text = stage.summary
        row.findViewById<TextView>(R.id.stage_meta).text = activity.getString(R.string.stage_meta, kilometres(stage), light(stage))
        if (onPick != null) {
            row.setOnClickListener { onPick(stage.index) }
        } else {
            row.isClickable = false
            row.isFocusable = false
        }
        container.addView(row)
        row
    }

    init {
        refreshBest()
    }

    fun select(index: Int) {
        for (i in rows.indices) rows[i].isSelected = i == index
    }

    fun refreshBest() {
        for (i in rows.indices) {
            val best = activity.bestTimes.of(i)
            rows[i].findViewById<TextView>(R.id.stage_best).text =
                if (best != null) activity.getString(R.string.best_time, Readout.stageTime(best)) else activity.getString(R.string.best_none)
        }
    }

    private fun kilometres(stage: Stage): String =
        activity.getString(R.string.stage_km, String.format(Locale.getDefault(), "%.1f", lengths[stage.index] / 1000f))

    private fun light(stage: Stage): String = activity.getString(
        when (stage.light) {
            Light.DUSK -> R.string.light_dusk
            Light.NIGHT -> R.string.light_night
            Light.FOG -> R.string.light_fog
        },
    )

    private companion object {
        /** Start to finish, in metres. The road's shape does not depend on the seed, so any will do. */
        val lengths: List<Float> by lazy {
            Stages.all.map { stage -> stage.buildTrack(0L).let { it.finishS - it.startS } }
        }
    }
}
