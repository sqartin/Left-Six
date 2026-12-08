package com.pacenote.rally.ui

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.pacenote.core.game.Garage
import com.pacenote.core.game.Role
import com.pacenote.core.session.Session
import com.pacenote.online.RoomCode
import com.pacenote.online.RoomLink
import com.pacenote.rally.MainActivity
import com.pacenote.rally.R
import com.pacenote.rally.ui.Ui.add
import com.pacenote.rally.ui.Ui.spring

/**
 * The online room. On the left, the room: its code to pass on, the connection, who is here, in
 * which seat and whether they are ready, and voice. On the right, the run: stage, light, weather
 * and car, which the host sets and the guest watches, and Start or Ready.
 */
class LobbyScreen(activity: MainActivity) : Screen(activity, FrameLayout(activity)) {
    private val frame = Ui.Scaffold(activity, activity.getString(R.string.lobby_title), { activity.showMenu() }, leftShade = 0xE8, bottomShade = 0x90)
    override val banner = com.pacenote.rally.ads.BannerSlot(activity, activity.ads)
    private val code: TextView
    private val link: TextView
    private val you = Player()
    private val them = Player()
    private val seats: TextView
    private val swap: TextView
    private val compact = Ui.compact(activity)
    private val picker = StagePicker(activity, slim = compact) { activity.session }
    private val car: Ui.Chooser
    private val act: TextView
    private val hint: TextView
    private val voiceRow = com.pacenote.rally.voice.VoiceRow(activity) // [voice]

    init {
        val c = activity
        (view as FrameLayout).addView(frame.root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        (frame.header.getChildAt(0)).contentDescription = c.getString(R.string.lobby_leave)
        frame.reserveBanner(banner)

        // --- the room, on the left
        val room = Ui.column(c)
        room.add(Ui.label(c, c.getString(R.string.lobby_code)), wide = false)
        code = Ui.shadowed(Ui.text(c, R.style.Text_Title)).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 46f)
            letterSpacing = 0.14f
            setPadding(0, Ui.dp(c, 2f), Ui.dp(c, 8f), Ui.dp(c, 2f))
            contentDescription = c.getString(R.string.lobby_code)
            Ui.onTap(this) { share() }
        }
        room.add(code, wide = false)
        link = Ui.shadowed(Ui.text(c, R.style.Text_Body)).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f) }
        room.add(link, wide = false)
        room.add(you.view, top = 12f, wide = false)
        room.add(them.view, top = 4f, wide = false)
        val seatLine = Ui.row(c)
        seats = Ui.shadowed(Ui.text(c, R.style.Text_Body)).apply {
            setTextColor(c.getColor(R.color.headlamp))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        }
        seatLine.add(seats, weight = 1f)
        swap = Ui.button(c, false, R.string.lobby_swap) { activity.session?.swapRoles() }
        seatLine.addView(swap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(c, 48f)).apply { marginStart = Ui.dp(c, 10f) })
        room.add(seatLine, top = 8f)
        room.add(voiceRow.view, top = 12f) // [voice]
        val roomScroll = ScrollView(c).apply {
            isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(Ui.dp(c, 28f))
            setPadding(Ui.dp(c, 62f), 0, 0, 0)
            clipToPadding = false
            addView(room, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        // --- the run, on the right
        val run = Ui.column(c)
        val conditions = Flow(c, 10f)
        conditions.addView(picker.time.view)
        conditions.addView(picker.weather.view)
        if (compact) {
            // A short screen with a banner: the stage first, so its cards are in sight without scrolling.
            run.add(picker.cards)
            run.add(conditions, top = 10f)
        } else {
            run.add(conditions)
            run.add(picker.cards, top = 10f)
        }
        car = Ui.Chooser(c, R.string.setup_car) { by ->
            activity.session?.let { it.selectCar(SetupPanel.wrap(it.setup.car + by, Garage.cars.size)) }
        }
        val runScroll = ScrollView(c).apply {
            isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(Ui.dp(c, 28f))
            addView(run, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val right = Ui.column(c)
        right.add(runScroll, weight = 1f)
        hint = Ui.shadowed(Ui.text(c, R.style.Text_Body)).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(c.getColor(R.color.headlamp))
            gravity = Gravity.END
        }
        right.add(hint, top = 4f)
        val actions = Ui.row(c).apply { gravity = Gravity.BOTTOM }
        actions.add(car.view)
        actions.spring()
        act = Ui.button(c, true, R.string.lobby_start) { press() }
        actions.addView(act, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(c, 48f)).apply { marginStart = Ui.dp(c, 12f) })
        right.add(actions, top = 4f)

        val split = Ui.row(c).apply { gravity = Gravity.TOP }
        split.addView(roomScroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.42f))
        split.addView(right, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.58f).apply { marginStart = Ui.dp(c, 24f) })
        frame.body.addView(split, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        refresh()
    }

    /** One player: a light for ready, their name, their seat and where they are. */
    private inner class Player {
        val view: LinearLayout = Ui.row(activity)
        private val light = View(activity)
        private val words = Ui.shadowed(Ui.text(activity, R.style.Text_Status))
        private var colour = 0

        init {
            view.addView(light, LinearLayout.LayoutParams(Ui.dp(activity, 10f), Ui.dp(activity, 10f)).apply { marginEnd = Ui.dp(activity, 10f) })
            view.add(words)
        }

        fun show(text: String, colour: Int) {
            if (words.text.toString() != text) words.text = text
            if (colour != this.colour) {
                this.colour = colour
                light.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(colour)
                }
            }
        }
    }

    private fun press() {
        val s = activity.session ?: return
        if (s.mode == Session.Mode.HOST) s.start() else s.setReady(!s.myReady)
    }

    /** What is sent to the other phone: the room code, which Join reads back from the whole message. */
    fun shareText(): String? = activity.room?.code?.let { RoomCode.shareText(it) }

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

    override fun setInsets(left: Int, top: Int, right: Int, bottom: Int) = frame.inset(left, top, right, bottom)

    override fun frame(dt: Float) {
        val s = activity.session ?: return
        val room = activity.room
        s.update(dt, activity.idleInput)
        if (s.lost != null || room == null) {
            activity.showOnline(activity.lostMessage(s, room))
            return
        }
        if (s.screen == Session.Screen.GAME) {
            activity.showGame()
            return
        }
        refresh()
    }

    private fun refresh() {
        val s = activity.session ?: return
        val room = activity.room ?: return
        val accent = Ui.accent(activity)
        val host = s.mode == Session.Mode.HOST
        val green = activity.getColor(R.color.verge_green)
        val dust = activity.getColor(R.color.dust)
        val amber = activity.getColor(R.color.amber)
        if (code.text.toString() != (room.code ?: "•••••")) code.text = room.code ?: "•••••"
        code.setTextColor(accent)
        val words = when (room.status) {
            RoomLink.Status.CONNECTING -> activity.getString(R.string.link_connecting)
            RoomLink.Status.WAITING_FOR_PEER -> activity.getString(R.string.link_waiting)
            RoomLink.Status.LIVE -> room.latencyMs?.let { activity.getString(R.string.link_live_ms, it) } ?: activity.getString(R.string.link_live)
            RoomLink.Status.PEER_AWAY -> activity.getString(R.string.link_peer_away)
            RoomLink.Status.RECONNECTING -> activity.getString(R.string.link_reconnecting)
            RoomLink.Status.CLOSED -> activity.getString(R.string.link_closed)
        }
        if (link.text.toString() != words) link.text = words
        val myRole = s.role ?: Role.DRIVER
        val meReady = if (host) true else s.myReady
        you.show(activity.getString(R.string.lobby_you, s.myName, roleName(myRole), readyWord(meReady)), if (meReady) green else dust)
        val here = s.peerConnected && s.peerPresent
        if (!s.peerConnected) {
            them.show(activity.getString(R.string.lobby_nobody), 0x55F3EBDD)
        } else {
            val ready = if (host) s.peerReady else true
            them.show(
                activity.getString(
                    R.string.lobby_them, s.peerName, roleName(myRole.other()),
                    if (!here) activity.getString(R.string.lobby_away) else readyWord(ready),
                ),
                if (!here) amber else if (ready) green else dust,
            )
        }
        val seatWords = activity.getString(if (myRole == Role.DRIVER) R.string.roles_you_drive else R.string.roles_you_navigate)
        if (seats.text.toString() != seatWords) seats.text = seatWords
        swap.showIf(host)
        picker.refresh(accent)
        car.show(Garage.car(s.setup.car).name, null, s.inCharge && s.screen == Session.Screen.LOBBY)
        activity.backdrop.show(s.stageIndex, s.setup.car, activity.prefs.paintColor, s.setup.time, s.setup.weather)
        voiceRow.update(s.myName, if (here) s.peerName else null) // [voice]
        if (host) {
            if (act.text.toString() != activity.getString(R.string.lobby_start)) act.setText(R.string.lobby_start)
            act.isEnabled = s.canStart
            hint.show(
                when {
                    !s.peerConnected -> activity.getString(R.string.hint_share_code)
                    !here -> activity.getString(R.string.hint_peer_away)
                    !s.peerReady -> activity.getString(R.string.hint_wait_ready, s.peerName)
                    else -> ""
                },
            )
        } else {
            val label = activity.getString(if (s.myReady) R.string.lobby_not_ready else R.string.lobby_ready)
            if (act.text.toString() != label) act.text = label
            act.isEnabled = here
            hint.show(if (s.myReady) activity.getString(R.string.hint_wait_start, s.peerName) else "")
        }
    }

    private fun roleName(role: Role) = activity.getString(if (role == Role.DRIVER) R.string.seat_driver else R.string.seat_navigator)
    private fun readyWord(ready: Boolean) = activity.getString(if (ready) R.string.word_ready else R.string.word_not_ready)
}
