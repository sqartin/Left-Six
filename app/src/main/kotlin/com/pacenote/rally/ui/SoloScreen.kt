package com.pacenote.rally.ui

import android.widget.LinearLayout
import android.widget.ScrollView
import com.pacenote.core.nav.Personality
import com.pacenote.core.session.Session
import com.pacenote.rally.MainActivity
import com.pacenote.rally.R
import com.pacenote.rally.ui.Ui.add

/** Drive alone with a computer in the navigator's seat. Pick the stage, the weather and who reads. */
class SoloScreen(activity: MainActivity) : Screen(activity, Ui.Page(activity, R.string.solo_title, R.string.solo_blurb).root) {
    private val navigator: Ui.Chooser
    private val setup: SetupPanel

    init {
        val c = activity
        val root = view as LinearLayout
        val side = root.getChildAt(0) as LinearLayout
        val main = (root.getChildAt(1) as ScrollView).getChildAt(0) as LinearLayout
        side.add(Ui.button(c, false, R.string.lobby_back) { activity.showMenu() }, top = 18f, wide = false)
        navigator = Ui.Chooser(c, R.string.setup_navigator) { by ->
            val all = Personality.entries
            activity.prefs.personality = all[SetupPanel.wrap(activity.prefs.personality.ordinal + by, all.size)]
            activity.rebuildSolo()
        }
        main.add(navigator.view)
        setup = SetupPanel(activity, main.also { it.add(android.view.View(c), top = 6f) }) { activity.session }
        main.add(Ui.button(c, true, R.string.lobby_start) { start() }, top = 14f)
    }

    private fun start() {
        val s = activity.session ?: return
        activity.prefs.stage = s.stageIndex
        activity.prefs.car = s.setup.car
        s.start()
    }

    override fun frame(dt: Float) {
        val s = activity.session ?: return
        if (s.screen == Session.Screen.GAME) {
            activity.showGame()
            return
        }
        val p = activity.prefs.personality
        navigator.show(p.label, p.blurb)
        setup.refresh()
    }
}
