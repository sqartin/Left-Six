package com.pacenote.rally.ui

import com.pacenote.rally.MainActivity
import com.pacenote.rally.R
import com.pacenote.rally.ui.Ui.add

/** Where the app starts: play, online, solo, garage, settings. */
class MenuScreen(activity: MainActivity, message: String? = null) : Screen(activity, Ui.Page(activity, R.string.app_name, R.string.menu_tagline).also { page ->
    val c = activity
    if (message != null) {
        page.side.add(Ui.text(c, R.style.Text_Status, message).apply { setTextColor(c.getColor(R.color.amber)) }, top = 18f)
    }
    page.main.add(Ui.button(c, true, R.string.menu_play) { activity.playSolo() })
    page.main.add(Ui.text(c, R.style.Text_Body, c.getString(R.string.menu_play_hint)), top = 6f)
    page.main.add(Ui.button(c, false, R.string.menu_online) { activity.showOnline() }, top = 16f)
    page.main.add(Ui.button(c, false, R.string.menu_solo) { activity.showSolo() }, top = 8f)
    page.main.add(Ui.button(c, false, R.string.menu_garage) { activity.showGarage() }, top = 8f)
    page.main.add(Ui.button(c, false, R.string.menu_settings) { activity.showSettings() }, top = 8f)
}.root)
