package com.pacenote.rally.ui

import android.widget.EditText
import android.widget.TextView
import com.pacenote.rally.MainActivity
import com.pacenote.rally.R
import com.pacenote.rally.ui.Ui.add

/** Make a room or join one with a code. Two phones, anywhere, through the room server. */
class OnlineScreen(activity: MainActivity, message: String? = null) : Screen(activity, Ui.Page(activity, R.string.online_title, R.string.online_blurb).root) {
    private val name: EditText
    private val server: EditText
    private val code: EditText
    private val status: TextView

    init {
        val c = activity
        val root = view as android.widget.LinearLayout
        val side = root.getChildAt(0) as android.widget.LinearLayout
        val main = (root.getChildAt(1) as android.widget.ScrollView).getChildAt(0) as android.widget.LinearLayout
        status = Ui.text(c, R.style.Text_Status, message ?: "").apply { setTextColor(c.getColor(R.color.amber)) }
        side.add(status, top = 18f)
        side.add(Ui.button(c, false, R.string.lobby_back) { activity.showMenu() }, top = 18f, wide = false)

        name = Ui.field(c, R.string.field_name, activity.prefs.name, 16)
        server = Ui.field(c, R.string.field_server, activity.prefs.server, 120)
        code = Ui.field(c, R.string.field_code, "", 5, capitals = true)
        main.add(Ui.text(c, R.style.Text_Body, c.getString(R.string.label_name)))
        main.add(name, top = 4f)
        main.add(Ui.text(c, R.style.Text_Body, c.getString(R.string.label_server)), top = 12f)
        main.add(server, top = 4f)
        main.add(Ui.button(c, true, R.string.online_create) { go(null) }, top = 18f)
        main.add(Ui.text(c, R.style.Text_Body, c.getString(R.string.online_or_join)), top = 18f)
        val row = Ui.row(c)
        row.add(code, weight = 1f)
        row.add(Ui.button(c, false, R.string.online_join) { go(code.text.toString().trim()) }, start = 8f)
        main.add(row, top = 4f)
    }

    private fun go(roomCode: String?) {
        activity.prefs.name = name.text.toString()
        activity.prefs.server = server.text.toString()
        when {
            activity.prefs.server.isEmpty() -> status.setText(R.string.online_need_server)
            roomCode != null && roomCode.length < 5 -> status.setText(R.string.online_need_code)
            else -> activity.goOnline(roomCode)
        }
    }
}
