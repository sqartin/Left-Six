package com.pacenote.rally.ui

import android.net.ConnectivityManager
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.pacenote.online.RelayCheck
import com.pacenote.online.RelayUrl
import com.pacenote.online.RoomInvite
import com.pacenote.rally.MainActivity
import com.pacenote.rally.R
import com.pacenote.rally.ui.Ui.add
import kotlin.math.roundToInt

/**
 * Make a room or join one. Two phones, anywhere, through the room server.
 *
 * The server's address is typed (or pasted from Render) once: Check server asks it whether it is
 * up, waiting for a sleeping free server to wake, and the last one that worked is filled in next
 * time. The code box takes the code alone or the whole message the other phone sent, which names
 * the server too.
 */
class OnlineScreen(activity: MainActivity, message: String? = null) : Screen(activity, Ui.Page(activity, R.string.online_title, R.string.online_blurb).root) {
    private val name: EditText
    private val server: EditText
    private val code: EditText
    private val status: TextView
    private val serverNote: TextView
    private var check: RelayCheck? = null
    private var shownState: RelayCheck.State? = null
    private var shownSecond = -1
    private var filling = false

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
        server = Ui.field(c, R.string.field_server, p.server.ifEmpty { p.lastGoodServer }, 300).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        // The whole message from the other phone fits; a code alone is typed in capitals.
        code = Ui.field(c, R.string.field_code, "", 600).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        serverNote = Ui.text(c, R.style.Text_Body)
        main.add(Ui.text(c, R.style.Text_Body, c.getString(R.string.label_name)))
        main.add(name, top = 4f)
        main.add(Ui.text(c, R.style.Text_Body, c.getString(R.string.label_server)), top = 12f)
        val serverRow = Ui.row(c)
        serverRow.add(server, weight = 1f)
        serverRow.add(Ui.button(c, false, R.string.online_check) { startCheck() }, start = 8f)
        main.add(serverRow, top = 4f)
        main.add(serverNote, top = 4f)
        main.add(Ui.button(c, true, R.string.online_create) { go(null) }, top = 14f)
        main.add(Ui.text(c, R.style.Text_Body, c.getString(R.string.online_or_join)), top = 18f)
        val row = Ui.row(c)
        row.add(code, weight = 1f)
        row.add(Ui.button(c, false, R.string.online_join) { go(code.text.toString()) }, start = 8f)
        main.add(row, top = 4f)

        code.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (!filling) takeInvite(s?.toString() ?: "")
            }
        })
        server.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (filling) return
                // A new address: an earlier check says nothing about it.
                check?.cancel()
                check = null
                shownState = null
                showServerNote()
            }
        })
        showServerNote()
    }

    /** The address in the server box, cleaned up: a pasted message gives up its server. */
    private fun typedServer(): String {
        val raw = server.text.toString().trim()
        if (raw.any(Char::isWhitespace) || RelayUrl.normalize(raw) == null) return RoomInvite.serverIn(raw) ?: raw
        return raw
    }

    /**
     * When the whole invite is pasted into the code box, the code stays there and the server goes
     * into its own box.
     */
    private fun takeInvite(text: String) {
        if (text.trim().length <= CODE_LENGTH) return
        val found = RoomInvite.parse(text)
        filling = true
        try {
            if (found.code != null) {
                code.setText(found.code)
                code.setSelection(code.text.length)
            }
            if (found.server != null && RelayUrl.normalize(found.server!!) != RelayUrl.normalize(server.text.toString())) {
                server.setText(found.server)
                check?.cancel()
                check = null
                shownState = null
                serverNote.setTextColor(activity.getColor(R.color.verge_green))
                serverNote.text = activity.getString(R.string.server_from_message, found.server)
            } else {
                showServerNote()
            }
        } finally {
            filling = false
        }
    }

    /** Under the address: the last server that worked, or nothing. */
    private fun showServerNote() {
        val last = activity.prefs.lastGoodServer
        val typed = RelayUrl.normalize(server.text.toString())
        serverNote.setTextColor(activity.getColor(R.color.dust))
        serverNote.text = if (last.isNotEmpty() && typed != null && typed == RelayUrl.normalize(last)) {
            activity.getString(R.string.server_last_used, RelayUrl.display(last) ?: last)
        } else {
            activity.getString(R.string.server_where)
        }
    }

    private fun startCheck() {
        val address = typedServer()
        activity.prefs.server = address
        if (address != server.text.toString()) {
            filling = true
            server.setText(address)
            filling = false
        }
        check?.cancel()
        check = RelayCheck.start(address, options)
        shownState = null
        shownSecond = -1
        status.text = ""
        frame(0f)
    }

    override fun frame(dt: Float) {
        val c = check ?: return
        val state = c.state
        val second = (c.elapsedMs / 1000).toInt()
        if (state == shownState && (state != RelayCheck.State.WAKING || second == shownSecond)) return
        shownState = state
        shownSecond = second
        val where = c.display ?: server.text.toString().trim()
        val a = activity
        val (text, color) = when (state) {
            RelayCheck.State.CHECKING -> a.getString(R.string.check_checking, where) to R.color.dust
            RelayCheck.State.WAKING -> a.getString(R.string.check_waking, second, (options.totalMs / 1000f).roundToInt()) to R.color.amber
            RelayCheck.State.UP -> {
                a.prefs.lastGoodServer = server.text.toString().trim()
                a.getString(R.string.check_up, where, (c.tookMs ?: 0L).toInt()) to R.color.verge_green
            }
            RelayCheck.State.EMPTY -> a.getString(R.string.online_need_server) to R.color.amber
            RelayCheck.State.MALFORMED -> a.getString(R.string.check_malformed) to R.color.marshal_red
            RelayCheck.State.NO_SUCH_HOST ->
                (if (hasNetwork()) a.getString(R.string.check_no_such_host, where) else a.getString(R.string.check_offline)) to R.color.marshal_red
            RelayCheck.State.REFUSED -> a.getString(R.string.check_refused, where) to R.color.marshal_red
            RelayCheck.State.NOT_FOUND -> a.getString(R.string.check_not_found, where) to R.color.marshal_red
            RelayCheck.State.NOT_A_RELAY -> a.getString(R.string.check_not_relay, where, c.detail ?: "") to R.color.marshal_red
            RelayCheck.State.SECURE_FAILED -> a.getString(R.string.check_secure, where) to R.color.marshal_red
            RelayCheck.State.TIMED_OUT ->
                (if (hasNetwork()) a.getString(R.string.check_timed_out, (options.totalMs / 1000f).roundToInt()) else a.getString(R.string.check_offline)) to R.color.marshal_red
            RelayCheck.State.CANCELLED -> return
        }
        serverNote.setTextColor(a.getColor(color))
        serverNote.text = text
    }

    /** False only when the phone knows it has no network at all. */
    private fun hasNetwork(): Boolean = try {
        activity.getSystemService(ConnectivityManager::class.java)?.activeNetwork != null
    } catch (_: SecurityException) {
        true
    }

    private fun go(roomText: String?) {
        val p = activity.prefs
        p.name = name.text.toString()
        val address = typedServer()
        p.server = address
        val roomCode = roomText?.let { RoomInvite.parse(it).code }
        when {
            address.isEmpty() -> status.setText(R.string.online_need_server)
            RelayUrl.normalize(address) == null -> status.setText(R.string.check_malformed)
            roomText != null && roomCode == null -> status.setText(R.string.online_need_code)
            else -> {
                check?.cancel()
                activity.goOnline(roomCode)
            }
        }
    }

    override fun onLeave() {
        check?.cancel()
    }

    companion object {
        private const val CODE_LENGTH = 5

        /** How long Check server keeps trying, and when it says the server is waking. Tests shorten it. */
        var options = com.pacenote.online.CheckOptions()
    }
}
