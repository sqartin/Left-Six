package com.pacenote.rally.ui

import android.content.Intent
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.pacenote.core.game.Role
import com.pacenote.core.session.Session
import com.pacenote.online.RelayLink
import com.pacenote.online.RelayUrl
import com.pacenote.online.RoomInvite
import com.pacenote.rally.MainActivity
import com.pacenote.rally.R
import com.pacenote.rally.ui.Ui.add

/**
 * The online room: the code to pass on, who is here and whether they are connected, who drives,
 * what will be driven, and Ready / Start.
 */
class LobbyScreen(activity: MainActivity) : Screen(activity, Ui.Page(activity, R.string.lobby_title, null).root) {
    private val code: TextView
    private val you: TextView
    private val them: TextView
    private val link: TextView
    private val serverLine: TextView
    private var remembered = false
    private val roles: Ui.Chooser
    private val setup: SetupPanel
    private val act: TextView
    private val hint: TextView
    private val voiceRow = com.pacenote.rally.voice.VoiceRow(activity) // [voice]

    init {
        val c = activity
        val root = view as LinearLayout
        val side = root.getChildAt(0) as LinearLayout
        val main = (root.getChildAt(1) as ScrollView).getChildAt(0) as LinearLayout
        (side.getChildAt(0) as TextView).setText(R.string.lobby_title)

        code = Ui.text(c, R.style.Text_Title).apply {
            textSize = 56f
            letterSpacing = 0.12f
            setTextColor(c.getColor(R.color.amber))
            setOnClickListener { share() }
        }
        side.add(Ui.text(c, R.style.Text_Body, c.getString(R.string.lobby_code)), top = 4f)
        side.add(code)
        serverLine = Ui.text(c, R.style.Text_Body, c.getString(R.string.lobby_server, RelayUrl.display(c.prefs.server) ?: c.prefs.server))
        side.add(serverLine)
        link = Ui.text(c, R.style.Text_Body)
        side.add(link, top = 6f)
        you = Ui.text(c, R.style.Text_Status)
        them = Ui.text(c, R.style.Text_Status)
        side.add(you, top = 14f)
        side.add(them, top = 4f)
        side.add(voiceRow.view, top = 12f) // [voice]
        side.add(Ui.button(c, false, R.string.lobby_leave) { activity.showMenu() }, top = 16f, wide = false)

        roles = Ui.Chooser(c, R.string.setup_roles) { activity.session?.swapRoles() }
        main.add(roles.view)
        setup = SetupPanel(activity, main.also { it.add(android.view.View(c), top = 6f) }) { activity.session }
        act = Ui.button(c, true, R.string.lobby_start) { press() }
        main.add(act, top = 14f)
        hint = Ui.text(c, R.style.Text_Body)
        main.add(hint, top = 6f)
    }

    private fun press() {
        val s = activity.session ?: return
        if (s.mode == Session.Mode.HOST) s.start() else s.setReady(!s.myReady)
    }

    /** What is sent to the other phone: the room code and the server, which Join reads back whole. */
    fun shareText(): String? {
        val room = activity.relay?.code ?: return null
        return RoomInvite.text(room, activity.prefs.server)
    }

    private fun share() {
        val text = shareText() ?: return
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text)
        try {
            activity.startActivity(Intent.createChooser(send, null))
        } catch (_: RuntimeException) {
            // Nothing to share with; the code is on screen.
        }
    }

    override fun frame(dt: Float) {
        val s = activity.session ?: return
        val relay = activity.relay
        s.update(dt, activity.idleInput)
        if (s.lost != null || relay == null) {
            activity.showOnline(activity.lostMessage(s, relay))
            return
        }
        if (s.screen == Session.Screen.GAME) {
            activity.showGame()
            return
        }
        val host = s.mode == Session.Mode.HOST
        if (relay.code != null && !remembered) {
            // The server worked: offer it next time.
            remembered = true
            activity.prefs.lastGoodServer = activity.prefs.server
        }
        code.show(relay.code ?: "•••••")
        link.show(
            when (relay.status) {
                RelayLink.Status.CONNECTING -> activity.getString(R.string.link_connecting)
                RelayLink.Status.WAITING_FOR_PEER -> activity.getString(R.string.link_waiting)
                RelayLink.Status.LIVE -> relay.latencyMs?.let { activity.getString(R.string.link_live_ms, it) } ?: activity.getString(R.string.link_live)
                RelayLink.Status.PEER_AWAY -> activity.getString(R.string.link_peer_away)
                RelayLink.Status.RECONNECTING -> activity.getString(R.string.link_reconnecting)
                RelayLink.Status.CLOSED -> activity.getString(R.string.link_closed)
            },
        )
        val myRole = s.role ?: Role.DRIVER
        you.show(activity.getString(R.string.lobby_you, s.myName, roleName(myRole), readyWord(if (host) true else s.myReady)))
        val here = s.peerConnected && s.peerPresent
        them.show(
            if (!s.peerConnected) activity.getString(R.string.lobby_nobody)
            else activity.getString(
                R.string.lobby_them, s.peerName, roleName(myRole.other()),
                if (!here) activity.getString(R.string.lobby_away) else readyWord(if (host) s.peerReady else true),
            ),
        )
        roles.show(
            activity.getString(if (myRole == Role.DRIVER) R.string.roles_you_drive else R.string.roles_you_navigate),
            null, host,
        )
        setup.refresh()
        voiceRow.update(s.myName, if (here) s.peerName else null) // [voice]
        if (host) {
            act.setText(R.string.lobby_start)
            act.isEnabled = s.canStart
            act.alpha = if (s.canStart) 1f else 0.4f
            hint.show(
                when {
                    !s.peerConnected -> activity.getString(R.string.hint_share_code)
                    !here -> activity.getString(R.string.hint_peer_away)
                    !s.peerReady -> activity.getString(R.string.hint_wait_ready, s.peerName)
                    else -> ""
                },
            )
        } else {
            act.setText(if (s.myReady) R.string.lobby_not_ready else R.string.lobby_ready)
            act.isEnabled = here
            act.alpha = if (here) 1f else 0.4f
            hint.show(if (s.myReady) activity.getString(R.string.hint_wait_start, s.peerName) else "")
        }
    }

    private fun roleName(role: Role) = activity.getString(if (role == Role.DRIVER) R.string.seat_driver else R.string.seat_navigator)
    private fun readyWord(ready: Boolean) = activity.getString(if (ready) R.string.word_ready else R.string.word_not_ready)
}
