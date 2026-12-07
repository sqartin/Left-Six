package com.pacenote.rally.ui

import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.pacenote.core.game.Medal
import com.pacenote.core.game.Outcome
import com.pacenote.core.game.Phase
import com.pacenote.core.game.Readout
import com.pacenote.core.game.RunResult
import com.pacenote.core.game.RunView
import com.pacenote.core.nav.PaceNotes
import com.pacenote.core.session.Session
import com.pacenote.core.sim.Cabin
import com.pacenote.core.sim.EventType
import com.pacenote.core.sim.GameEvent
import com.pacenote.rally.MainActivity
import com.pacenote.rally.R
import com.pacenote.rally.data.Prefs
import com.pacenote.rally.game.GameView
import com.pacenote.rally.game.WorldLayer
import android.widget.FrameLayout
import kotlin.math.roundToInt

/**
 * The stage itself: the 3D view, the instruments over it, and the pause menu and the
 * end-of-stage summary over those.
 */
class GameScreen(activity: MainActivity, private val world: WorldLayer? = null) : Screen(activity, R.layout.screen_game) {

    val game: GameView = view.findViewById(R.id.game_view)
    private val worldHolder: FrameLayout = view.findViewById(R.id.world_holder)
    private val pausePanel: View = view.findViewById(R.id.pause_panel)
    private val pauseTitle: TextView = view.findViewById(R.id.pause_title)
    private val pauseResume: View = view.findViewById(R.id.pause_resume)
    private val pauseRestart: View = view.findViewById(R.id.pause_restart)
    private val summaryPanel: View = view.findViewById(R.id.summary_panel)
    private val rows: LinearLayout = view.findViewById(R.id.summary_rows)
    private val online = activity.session?.online == true

    private var watched: RunView? = null
    private var summarised: RunView? = null
    private var endedFor = 0f

    init {
        val session = activity.session
        game.session = session
        game.hud.minimal = activity.prefs.minimalHud
        game.onPauseRequested = { activity.session?.setPaused(true) }
        game.onCameraRequested = { toggleCamera() }
        game.onGameEvent = ::onEvent
        game.onArranged = ::placeWorld
        game.holdForWorld = {
            val s = activity.session
            val run = s?.run
            world != null && s?.drives == true && run != null && !world.ready(run)
        }
        if (world != null && session?.drives == true) {
            world.camera = activity.prefs.camera
            worldHolder.addView(world.view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        val leaveLabel = if (online) R.string.back_to_lobby else R.string.back_to_menu
        view.findViewById<TextView>(R.id.pause_leave).setText(leaveLabel)
        view.findViewById<TextView>(R.id.summary_leave).setText(leaveLabel)
        pauseResume.setOnClickListener { tap(); activity.session?.setPaused(false) }
        pauseRestart.setOnClickListener { tap(); activity.session?.retry() }
        view.findViewById<View>(R.id.pause_leave).setOnClickListener { tap(); leave() }
        view.findViewById<View>(R.id.summary_retry).setOnClickListener { tap(); activity.session?.retry() }
        view.findViewById<View>(R.id.summary_next).setOnClickListener { tap(); activity.session?.nextStage() }
        view.findViewById<View>(R.id.summary_leave).setOnClickListener { tap(); leave() }
        if (online) com.pacenote.rally.voice.VoiceOverlay.attach(activity, view as FrameLayout) // [voice] talking light / hold to talk
        game.requestFocus()
    }

    private fun tap() {
        activity.sound?.tap()
    }

    /** Puts the 3D view exactly where the instruments leave a hole for it. */
    private fun placeWorld() {
        val area = game.driverArea
        val params = worldHolder.layoutParams as FrameLayout.LayoutParams
        val w = area.width().toInt()
        val left = area.left.toInt()
        if (params.width != w || params.leftMargin != left) {
            params.width = w
            params.leftMargin = left
            worldHolder.layoutParams = params
        }
        worldHolder.showIf(w > 0)
    }

    private fun toggleCamera() {
        val layer = world ?: return
        layer.camera = (layer.camera + 1) % Prefs.CAMERAS
        activity.prefs.camera = layer.camera
        tap()
    }

    /** Sound, speech and the buzz for one thing that happened in the car. */
    private fun onEvent(event: GameEvent) {
        val session = activity.session ?: return
        val run = session.run ?: return
        world?.onEvent(event)
        activity.feedback?.onEvent(event, session.drives)
        activity.sound?.onEvent(event, run)
        val who = session.personality ?: return
        when (event.type) {
            EventType.PACE -> {
                val urgent = event.value < URGENT_METRES
                val line = who.say(PaceNotes.call(run.track, event.arg, event.value, run.speed, run.surface.grip), urgent)
                game.hud.showPace(line, urgent)
                if (activity.prefs.voice) activity.sound?.say(line, who.pitch, who.rate, urgent)
            }
            EventType.CABIN -> {
                val line = who.remark(event.arg) ?: return
                game.hud.showPace(line, event.arg == Cabin.DOOR_OPEN)
                if (activity.prefs.voice) activity.sound?.say(line, who.pitch, who.rate, false)
            }
            else -> Unit
        }
    }

    override fun frame(dt: Float) {
        val session = activity.session ?: return
        game.advance(dt)
        if (session.lost != null) {
            activity.showOnline(activity.lostMessage(session, activity.relay))
            return
        }
        if (session.screen == Session.Screen.LOBBY) {
            activity.showLobby()
            return
        }
        val run = session.run
        activity.sound?.frame(run, session.drives, game.hud.pad.input.throttle)
        if (run == null) return
        if (world != null && session.drives) world.show(run, dt)
        if (run !== watched) {
            // A fresh run: a retry, the next stage, or the first time through.
            watched = run
            endedFor = 0f
            summaryPanel.showIf(false)
            game.requestFocus()
        }
        val result = run.result
        if (result != null) {
            endedFor += dt
            if (endedFor >= SUMMARY_DELAY && summarised !== run) summarise(run, result)
        }
        // With the other phone away the stage is held for it; there is nothing to resume by hand.
        val away = session.online && !(session.peerConnected && session.peerPresent)
        pausePanel.showIf(run.paused && result == null)
        pauseTitle.setText(if (away) R.string.pause_peer_away else R.string.pause_title)
        pauseResume.showIf(!away)
        pauseRestart.showIf(!away && session.inCharge)
        view.findViewById<View>(R.id.summary_retry).showIf(session.inCharge)
        if (!session.inCharge) view.findViewById<View>(R.id.summary_next).showIf(false)
    }

    override fun onBack(): Boolean {
        val session = activity.session ?: return false
        val run = session.run ?: return false
        when {
            run.result != null -> leave()
            else -> session.setPaused(!run.paused)
        }
        return true
    }

    /** The app is going to the background: stop the clock rather than punish a phone call. */
    fun pauseForBackground() {
        val session = activity.session ?: return
        val run = session.run ?: return
        if (run.phase != Phase.ENDED && !run.paused) session.setPaused(true)
    }

    override fun setInsets(left: Int, top: Int, right: Int, bottom: Int) {
        game.setSideInsets(left, right)
        val pad = activity.resources.getDimensionPixelSize(R.dimen.screen_pad)
        summaryPanel.setPadding(pad + left, pad + top, pad + right, pad + bottom)
    }

    override fun onHostPause() {
        pauseForBackground()
        world?.pause()
    }

    override fun onHostResume() {
        world?.resume()
    }

    override fun onLeave() {
        world?.pause()
        worldHolder.removeAllViews()
    }

    private fun leave() {
        val session = activity.session
        when {
            session == null || !online -> activity.leaveStage()
            session.inCharge -> session.backToLobby()
            else -> activity.showMenu()
        }
    }

    // --- stage summary ------------------------------------------------------------------------

    private fun summarise(run: RunView, result: RunResult) {
        summarised = run
        val stage = run.stage
        val finished = result.outcome == Outcome.FINISHED
        val title: TextView = view.findViewById(R.id.summary_title)
        val time: TextView = view.findViewById(R.id.summary_time)
        val medal: TextView = view.findViewById(R.id.summary_medal)
        val best: TextView = view.findViewById(R.id.summary_best)

        title.setText(
            when (result.outcome) {
                Outcome.FINISHED -> R.string.outcome_finished
                Outcome.TIME_UP -> R.string.outcome_time_up
                Outcome.WRECKED -> R.string.outcome_wrecked
            },
        )
        view.findViewById<TextView>(R.id.summary_stage).text = stage.name

        val previous = activity.bestTimes.of(stage.index)
        time.showIf(finished)
        if (finished) {
            time.text = Readout.stageTime(result.totalTime)
            medal.setText(
                when (result.medal) {
                    Medal.GOLD -> R.string.medal_gold
                    Medal.SILVER -> R.string.medal_silver
                    Medal.BRONZE -> R.string.medal_bronze
                    Medal.NONE -> R.string.medal_none
                },
            )
            medal.setTextColor(activity.getColor(if (result.medal == Medal.NONE) R.color.dust else R.color.amber))
            if (activity.bestTimes.submit(stage.index, result.totalTime)) {
                best.setText(R.string.summary_new_best)
                best.setTextColor(activity.getColor(R.color.verge_green))
            } else {
                best.text = activity.getString(R.string.summary_best, Readout.stageTime(previous ?: result.totalTime))
                best.setTextColor(activity.getColor(R.color.dust))
            }
        } else {
            val covered = (result.progress * 100f).roundToInt()
            medal.text = activity.getString(
                if (result.outcome == Outcome.TIME_UP) R.string.summary_fail_time else R.string.summary_fail_wreck,
                covered,
            )
            medal.setTextColor(activity.getColor(R.color.headlamp))
            best.text = if (previous != null) activity.getString(R.string.summary_best, Readout.stageTime(previous)) else ""
            best.setTextColor(activity.getColor(R.color.dust))
        }

        rows.removeAllViews()
        for (i in result.splits.indices) {
            row(activity.getString(R.string.summary_checkpoint, i + 1), Readout.stageTime(result.splits[i]))
        }
        val penalty = result.penalty.roundToInt()
        row(R.string.summary_penalties, if (penalty > 0) activity.getString(R.string.summary_seconds, penalty) else activity.getString(R.string.summary_none))
        row(R.string.summary_impacts, result.impacts.toString())
        row(R.string.summary_damage, activity.getString(R.string.summary_percent, result.damage.roundToInt()))
        row(
            R.string.summary_medal_times,
            activity.getString(
                R.string.summary_medal_values,
                Readout.stageTime(stage.goldTime), Readout.stageTime(stage.silverTime), Readout.stageTime(stage.bronzeTime),
            ),
        )

        view.findViewById<View>(R.id.summary_next).showIf(finished && activity.session?.inCharge == true)
        summaryPanel.showIf(true)
        view.findViewById<View>(R.id.summary_retry).requestFocus()
    }

    private fun row(label: Int, value: String) = row(activity.getString(label), value)

    private fun row(label: String, value: String) {
        val row = activity.layoutInflater.inflate(R.layout.row_summary, rows, false)
        row.findViewById<TextView>(R.id.row_label).text = label
        row.findViewById<TextView>(R.id.row_value).text = value
        rows.addView(row)
    }

    private companion object {
        /** Long enough to see the car cross the line, or stop, before the summary covers it. */
        const val SUMMARY_DELAY = 1.3f
        /** A note this close is read as an order, not as information. */
        const val URGENT_METRES = 45f
    }
}
