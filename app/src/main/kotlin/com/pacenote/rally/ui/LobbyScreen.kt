package com.pacenote.rally.ui

import android.view.View
import android.widget.TextView
import com.pacenote.core.game.DriverInput
import com.pacenote.core.game.Role
import com.pacenote.core.session.Session
import com.pacenote.rally.MainActivity
import com.pacenote.rally.R

/**
 * Where two phones meet before a stage. The host picks the stage and who drives; the joining
 * phone sees those choices and waits for the start.
 */
class LobbyScreen(activity: MainActivity) : Screen(activity, R.layout.screen_lobby) {

    private val hosting = activity.isHosting
    private val stages = StageList(view.findViewById(R.id.stage_list), activity, if (hosting) ::pick else null)
    private val title: TextView = view.findViewById(R.id.lobby_title)
    private val status: TextView = view.findViewById(R.id.lobby_status)
    private val detail: TextView = view.findViewById(R.id.lobby_detail)
    private val role: TextView = view.findViewById(R.id.lobby_role)
    private val drive: View = view.findViewById(R.id.lobby_drive)
    private val navigate: View = view.findViewById(R.id.lobby_navigate)
    private val start: View = view.findViewById(R.id.lobby_start)

    private val idle = DriverInput()
    private var wantedRole = activity.session?.hostRole ?: Role.DRIVER
    private var notice: String? = null

    init {
        title.setText(if (hosting) R.string.host_title else R.string.client_title)
        view.findViewById<View>(R.id.lobby_roles).showIf(hosting)
        role.showIf(!hosting)
        start.showIf(hosting)
        drive.setOnClickListener { wantedRole = Role.DRIVER }
        navigate.setOnClickListener { wantedRole = Role.NAVIGATOR }
        start.setOnClickListener { activity.session?.start() }
        view.findViewById<View>(R.id.lobby_leave).setOnClickListener { activity.showMenu() }
        refresh()
    }

    private fun pick(stage: Int) {
        activity.selectedStage = stage
    }

    override fun frame(dt: Float) {
        if (hosting) activity.acceptPeer()
        val session = activity.session
        if (session != null) {
            session.update(dt, idle)
            val lost = session.lost
            if (lost != null) {
                if (!hosting) {
                    activity.showMenu(activity.lostMessage(lost))
                    return
                }
                // A host keeps the door open for the next phone.
                notice = activity.lostMessage(lost)
                activity.dropPeer()
            } else if (session.screen == Session.Screen.GAME) {
                activity.showGame()
                return
            } else if (hosting) {
                // The lobby is the host's to arrange; the session is told whenever it differs.
                if (session.stageIndex != activity.selectedStage) session.selectStage(activity.selectedStage)
                if (session.hostRole != wantedRole) session.swapRoles()
            }
        }
        refresh()
    }

    private fun refresh() {
        val session = activity.session
        val connected = session?.peerConnected == true
        if (connected) notice = null
        if (hosting) {
            status.show(
                when {
                    connected -> activity.getString(R.string.host_connected)
                    notice != null -> notice + " " + activity.getString(R.string.host_waiting)
                    else -> activity.getString(R.string.host_waiting)
                },
            )
            val address = activity.hostAddress()
            detail.show(
                when {
                    connected -> ""
                    address != null -> activity.getString(R.string.host_address, address)
                    else -> activity.getString(R.string.host_no_wifi)
                },
            )
            drive.isSelected = wantedRole == Role.DRIVER
            navigate.isSelected = wantedRole == Role.NAVIGATOR
            start.isEnabled = connected
            stages.select(activity.selectedStage)
        } else {
            status.show(activity.getString(R.string.client_waiting))
            detail.show("")
            role.show(activity.getString(if (session?.role == Role.DRIVER) R.string.role_drive else R.string.role_navigate))
            stages.select(session?.stageIndex ?: 0)
        }
    }
}
