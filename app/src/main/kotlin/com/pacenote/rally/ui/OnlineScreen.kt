package com.pacenote.rally.ui

import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.pacenote.online.RoomCode
import com.pacenote.rally.MainActivity
import com.pacenote.rally.R
import com.pacenote.rally.ui.Ui.add

/**
 * Make a room or join one. Two phones, anywhere: nothing to set up. Making a room gives a code;
 * the other phone types it (or pastes the message it came in) and joins.
 */
class OnlineScreen(activity: MainActivity, message: String? = null) : Screen(activity, Ui.Page(activity, R.string.online_title, R.string.online_blurb).root) {
    private val name: EditText
    private val code: EditText
    private val status: TextView

    init {
        val c = activity
        val p = activity.prefs
        val root = view as LinearLayout
        val side = root.getChildAt(0) as LinearLayout
        val main = (root.getChildAt(1) as ScrollView).getChildAt(0) as LinearLayout
        status = Ui.text(c, R.style.Text_Status, message ?: "").apply { setTextColor(c.getColor(R.color.amber)) }
        side.add(status, top = 18f)
        side.add(Ui.button(c, false, R.string.lobby_back) { activity.showMenu() }, top = 18f, wide = false)

        name = Ui.field(c, R.string.field_name, p.name, 16)
        // A code alone is typed in capitals; a whole pasted message fits too.
        code = Ui.field(c, R.string.field_code, "", 200).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        main.add(Ui.text(c, R.style.Text_Body, c.getString(R.string.label_name)))
        main.add(name, top = 4f)
        main.add(Ui.button(c, true, R.string.online_create) { go(null) }, top = 14f)
        main.add(Ui.text(c, R.style.Text_Body, c.getString(R.string.online_or_join)), top = 18f)
        val row = Ui.row(c)
        row.add(code, weight = 1f)
        row.add(Ui.button(c, false, R.string.online_join) { go(code.text.toString()) }, start = 8f)
        main.add(row, top = 4f)
    }

    private fun go(roomText: String?) {
        activity.prefs.name = name.text.toString()
        if (roomText == null) {
            activity.goOnline(null)
            return
        }
        val roomCode = RoomCode.parse(roomText)
        if (roomCode == null) {
            status.setText(R.string.online_need_code)
        } else {
            activity.goOnline(roomCode)
        }
    }
}
