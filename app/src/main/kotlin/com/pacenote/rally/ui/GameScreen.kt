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
import com.pacenote.core.session.Session
import com.pacenote.rally.MainActivity
import com.pacenote.rally.R
import com.pacenote.rally.game.GameView
import kotlin.math.roundToInt

/** The stage itself, with the pause menu and the end-of-stage summary laid over it. */
class GameScreen(activity: MainActivity) : Screen(activity, R.layout.screen_game) {

    val game: GameView = view.findViewById(R.id.game_view)
    private val pausePanel: View = view.findViewById(R.id.pause_panel)
    private val summaryPanel: View = view.findViewById(R.id.summary_panel)
    private val rows: LinearLayout = view.findViewById(R.id.summary_rows)
    private val shared = activity.session?.mode == Session.Mode.SPLIT

    private var watched: RunView? = null
    private var summarised: RunView? = null
    private var endedFor = 0f

    init {
        game.session = activity.session
        game.feedback = activity.feedback
        game.onPauseRequested = { activity.session?.setPaused(true) }
        val leaveLabel = if (shared) R.string.back_to_menu else R.string.back_to_lobby
        view.findViewById<TextView>(R.id.pause_leave).setText(leaveLabel)
        view.findViewById<TextView>(R.id.summary_leave).setText(leaveLabel)
        view.findViewById<View>(R.id.pause_resume).setOnClickListener { activity.session?.setPaused(false) }
        view.findViewById<View>(R.id.pause_restart).setOnClickListener { activity.session?.retry() }
        view.findViewById<View>(R.id.pause_leave).setOnClickListener { leave() }
        view.findViewById<View>(R.id.summary_retry).setOnClickListener { activity.session?.retry() }
        view.findViewById<View>(R.id.summary_next).setOnClickListener { activity.session?.nextStage() }
        view.findViewById<View>(R.id.summary_leave).setOnClickListener { leave() }
        game.requestFocus()
    }

    override fun frame(dt: Float) {
        val session = activity.session ?: return
        game.advance(dt)
        val lost = session.lost
        if (lost != null) {
            activity.showMenu(activity.lostMessage(lost))
            return
        }
        if (session.screen == Session.Screen.LOBBY) {
            activity.showLobby()
            return
        }
        val run = session.run ?: return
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
        pausePanel.showIf(run.paused && result == null)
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

    private fun leave() {
        if (shared) activity.showMenu() else activity.session?.backToLobby()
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

        view.findViewById<View>(R.id.summary_next).showIf(finished)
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
    }
}
