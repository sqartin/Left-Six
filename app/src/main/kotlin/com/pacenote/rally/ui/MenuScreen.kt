package com.pacenote.rally.ui

import android.view.View
import android.widget.TextView
import com.pacenote.rally.MainActivity
import com.pacenote.rally.R

class MenuScreen(activity: MainActivity, message: String?) : Screen(activity, R.layout.screen_menu) {

    private val stages = StageList(view.findViewById(R.id.stage_list), activity) { pick(it) }

    init {
        stages.select(activity.selectedStage)
        view.findViewById<View>(R.id.menu_split).setOnClickListener { activity.playSplit() }
        view.findViewById<View>(R.id.menu_host).setOnClickListener { activity.hostGame() }
        view.findViewById<View>(R.id.menu_join).setOnClickListener { activity.joinGame() }
        if (message != null) {
            view.findViewById<TextView>(R.id.menu_message).apply {
                text = message
                visibility = View.VISIBLE
            }
        }
    }

    private fun pick(stage: Int) {
        activity.selectedStage = stage
        stages.select(stage)
    }
}
