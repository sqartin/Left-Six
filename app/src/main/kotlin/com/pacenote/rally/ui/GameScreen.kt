package com.pacenote.rally.ui

import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.pacenote.core.game.Medal
import com.pacenote.core.game.Outcome
import com.pacenote.core.game.Phase
import com.pacenote.core.game.Readout
import com.pacenote.core.game.RunResult
import com.pacenote.core.game.RunView
import com.pacenote.core.game.SplitBoard
import com.pacenote.core.game.Stage
import com.pacenote.core.nav.PaceNotes
import com.pacenote.core.session.Session
import com.pacenote.core.sim.Cabin
import com.pacenote.core.sim.EventType
import com.pacenote.core.sim.GameEvent
import com.pacenote.rally.MainActivity
import com.pacenote.rally.R
import com.pacenote.rally.game.GameView
import com.pacenote.rally.game.WorldLayer
import com.pacenote.rally.ui.Ui.add
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The stage itself: the 3D view, the instruments over it, and over those the stage while it is
 * built, the pause menu and the end-of-stage result. The view is from the driver's seat on the
 * driving device and from the passenger seat on a navigator's own phone; with both seats on one
 * device it sits under the driver's half only.
 */
class GameScreen(activity: MainActivity, private val world: WorldLayer? = null) : Screen(activity, R.layout.screen_game) {

    val game: GameView = view.findViewById(R.id.game_view)
    private val worldHolder: FrameLayout = view.findViewById(R.id.world_holder)
    private val loadingCover: FrameLayout = view.findViewById(R.id.loading_cover)
    private val pausePanel: FrameLayout = view.findViewById(R.id.pause_panel)
    private val pauseColumn: View = view.findViewById(R.id.pause_column)
    private val pauseTitle: TextView = view.findViewById(R.id.pause_title)
    private val pauseWhere: TextView = view.findViewById(R.id.pause_where)
    private val pauseResume: TextView = view.findViewById(R.id.pause_resume)
    private val pauseRestart: TextView = view.findViewById(R.id.pause_restart)
    private val pauseLeave: TextView = view.findViewById(R.id.pause_leave)
    private val summaryPanel: FrameLayout = view.findViewById(R.id.summary_panel)
    private val board: LinearLayout = view.findViewById(R.id.summary_board)
    private val actions: View = view.findViewById(R.id.summary_actions)
    private val retry: TextView = view.findViewById(R.id.summary_retry)
    private val next: TextView = view.findViewById(R.id.summary_next)
    private val summaryLeave: TextView = view.findViewById(R.id.summary_leave)
    private val online = activity.session?.online == true
    private val accent = Ui.accent(activity)

    private var watched: RunView? = null
    private var summarised: RunView? = null
    private var endedFor = 0f
    /** The best run's splits as they were before this run, to read this one against. */
    private var before = SplitBoard.EMPTY
    private var bestBefore: Float? = null
    private var covering: RunView? = null
    private var uncovering = false
    private var coverStart = 0

    override val usesBackdrop: Boolean get() = false

    init {
        val session = activity.session
        game.session = session
        game.hud.minimal = activity.prefs.minimalHud
        game.hud.steering = activity.prefs.steering
        game.hud.sensitivity = activity.prefs.sensitivity
        game.onPauseRequested = { activity.session?.setPaused(true) }
        game.onGameEvent = ::onEvent
        game.onArranged = ::placeWorld
        game.holdForWorld = {
            val run = activity.session?.run
            world != null && run != null && !world.ready(run)
        }
        game.worldBehind = world != null
        if (world != null) {
            world.passenger = session?.drives == false
            worldHolder.addView(world.view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        view.setBackgroundColor(activity.getColor(R.color.asphalt))

        // The pause menu: the main menu's own look, the stage still in view behind it.
        pausePanel.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xF7080A0D.toInt(), 0xEB080A0D.toInt(), 0xD9080A0D.toInt()))
        Ui.shadowed(pauseTitle)
        pauseWhere.setTextColor(0xFFB4BCC6.toInt())
        val leaveLabel = if (online) R.string.back_to_lobby else R.string.back_to_menu
        pauseLeave.setText(leaveLabel)
        entry(pauseResume, true) { activity.session?.setPaused(false) }
        entry(pauseRestart, false) { activity.session?.retry() }
        entry(pauseLeave, false) { leave() }

        // The result's actions: run again is the one to reach for.
        summaryPanel.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF161B22.toInt(), 0xFF101419.toInt(), 0xFF0B0E12.toInt()))
        summaryLeave.setText(leaveLabel)
        Ui.paintPrimary(retry, accent)
        retry.setPaddingRelative(Ui.dp(activity, 24f), 0, Ui.dp(activity, 32f), 0)
        for (quiet in listOf(next, summaryLeave)) {
            quiet.background = Ui.glass(activity)
            quiet.setTextColor(activity.getColor(R.color.headlamp))
        }
        Ui.onTap(retry) { activity.session?.retry() }
        Ui.onTap(next) { activity.session?.nextStage() }
        Ui.onTap(summaryLeave) { leave() }
        if (online) com.pacenote.rally.voice.VoiceOverlay.attach(activity, view as FrameLayout) // [voice] talking light / hold to talk
        game.requestFocus()
    }

    /** One choice in the pause menu: a large name; a stripe in the paint colour marks the main one and the one in focus. */
    private fun entry(view: TextView, main: Boolean, action: () -> Unit) {
        val c = activity
        fun layered(fill: Int, stripe: Int) = LayerDrawable(
            arrayOf(GradientDrawable().apply { setColor(fill) }, GradientDrawable().apply { setColor(stripe) }),
        ).apply {
            setLayerGravity(1, Gravity.START or Gravity.FILL_VERTICAL)
            setLayerWidth(1, Ui.dp(c, 4f))
        }
        view.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), layered(c.getColor(R.color.glass_lit), accent))
            addState(intArrayOf(android.R.attr.state_focused), layered(c.getColor(R.color.glass_lit), c.getColor(R.color.headlamp)))
            addState(intArrayOf(), layered(0, if (main) accent else 0))
        }
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (main) 34f else 26f)
        view.setTextColor(if (main) c.getColor(R.color.headlamp) else 0xFFC9CED6.toInt())
        Ui.shadowed(view)
        Ui.onTap(view, action)
    }

    /** Puts the 3D view exactly where the instruments leave a hole for it. */
    private fun placeWorld() {
        val area = game.worldArea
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
            activity.showOnline(activity.lostMessage(session, activity.room))
            return
        }
        if (session.screen == Session.Screen.LOBBY) {
            activity.showLobby()
            return
        }
        val run = session.run
        activity.sound?.frame(run, session.drives, game.hud.pad.input.throttle)
        if (run == null) return
        world?.show(run, dt)
        if (run !== watched) {
            // A fresh run: a retry, the next stage, or the first time through.
            watched = run
            endedFor = 0f
            before = splitsBefore(run)
            bestBefore = activity.bestTimes.of(run.stage.index)
            summaryPanel.showIf(false)
            game.visibility = View.VISIBLE
            game.requestFocus()
        }
        cover(run, game.hud.loading && run.phase == Phase.COUNTDOWN)
        val result = run.result
        if (result != null) {
            endedFor += dt
            if (endedFor >= SUMMARY_DELAY && summarised !== run) summarise(run, result)
        }
        // With the other phone away the stage is held for it; there is nothing to resume by hand.
        val away = session.online && !(session.peerConnected && session.peerPresent)
        val paused = run.paused && result == null
        if (paused && pausePanel.visibility != View.VISIBLE) pauseResume.requestFocus()
        pausePanel.showIf(paused)
        pauseTitle.setText(if (away) R.string.pause_peer_away else R.string.pause_title)
        if (paused) pauseWhere.show(activity.getString(R.string.pause_where, run.stage.name, Readout.stageTime(run.elapsed + run.penalty)))
        pauseResume.showIf(!away)
        pauseRestart.showIf(!away && session.inCharge)
        retry.showIf(session.inCharge)
        if (!session.inCharge) next.showIf(false)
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
        val edge = Ui.dp(activity, 14f)
        summaryPanel.setPadding(pad + left, edge + top, pad + right, edge + bottom)
        (pauseColumn.layoutParams as FrameLayout.LayoutParams).marginStart = Ui.dp(activity, 40f) + left
        coverStart = pad + left + Ui.dp(activity, 16f)
    }

    override fun onHostPause() {
        pauseForBackground()
        world?.pause()
    }

    override fun onHostResume() {
        world?.resume()
    }

    override fun onLeave() {
        world?.release()
        worldHolder.removeAllViews()
    }

    private fun leave() {
        val session = activity.session
        when {
            session == null || !online -> activity.leaveStage()
            // The guest's button says Back to lobby too: it asks the host to take both phones
            // there, rather than leaving the room. With the host gone there is nobody to ask.
            session.inCharge || (session.peerConnected && session.peerPresent) -> session.backToLobby()
            else -> activity.showMenu()
        }
    }

    /** The crew's best splits on this stage in this car, as the instruments keep them. */
    private fun splitsBefore(run: RunView): SplitBoard {
        if (!run.stage.sameRoadEveryRun) return SplitBoard.EMPTY
        val memory = activity.getSharedPreferences("race_memory", android.content.Context.MODE_PRIVATE)
        return SplitBoard.decode(memory.getString("splits_${run.stage.index}_${run.car.name}", null))
    }

    // --- while the stage is built ------------------------------------------------------------------

    /** What is about to be driven, over the instruments, until the 3D stage is up. */
    private fun cover(run: RunView, on: Boolean) {
        if (!on) {
            // Started once, not once a frame: animate() again would restart the fade from where it
            // stands before it has moved, and the cover would stay over the cockpit for good.
            if (loadingCover.visibility == View.VISIBLE && !uncovering) {
                uncovering = true
                if (Backdrop.animationsOn(activity)) {
                    loadingCover.animate().alpha(0f).setDuration(260).withEndAction(::uncovered).start()
                } else {
                    uncovered()
                }
            }
            return
        }
        if (covering === run && loadingCover.visibility == View.VISIBLE && !uncovering) return
        covering = run
        uncovering = false
        loadingCover.animate().cancel()
        val c = activity
        clearCover()
        loadingCover.alpha = 1f
        loadingCover.visibility = View.VISIBLE
        loadingCover.background = null
        // The stage in its light and weather, painted, while the real one is built.
        val session = activity.session
        loadingCover.addView(StillScene(c).apply {
            set(session?.setup?.time ?: run.stage.conditions.time, session?.setup?.weather ?: run.stage.conditions.weather)
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        loadingCover.addView(Ui.shade(c, GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xF0, 0xC8, 0x50, 0x10)), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val stage = run.stage
        val col = Ui.column(c)
        col.add(Ui.text(c, R.style.Text_Title, stage.name).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 46f) }, wide = false)
        col.add(Ui.text(c, R.style.Text_Body, conditions(stage)).apply { setTextColor(0xFFB4BCC6.toInt()) }, top = 2f, wide = false)
        val strip = RoadStrip(c).apply {
            profile = StageProfile.of(stage) ?: StageProfile.of(run.track)
            tick = accent
        }
        col.addView(strip, LinearLayout.LayoutParams(Ui.dp(c, 320f), Ui.dp(c, 12f)).apply { topMargin = Ui.dp(c, 18f) })
        col.add(medalTargets(stage, null), top = 16f, wide = false)
        val status = Ui.row(c)
        status.addView(Progress(c, accent), LinearLayout.LayoutParams(Ui.dp(c, 14f), Ui.dp(c, 14f)).apply { marginEnd = Ui.dp(c, 10f) })
        status.add(Ui.text(c, R.style.Text_Status, c.getString(R.string.hud_loading)))
        col.add(status, top = 22f, wide = false)
        loadingCover.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL or Gravity.START).apply {
            marginStart = coverStart
        })
    }

    /** The cover has gone: nothing of it left to draw or turn. */
    private fun uncovered() {
        uncovering = false
        loadingCover.visibility = View.GONE
        clearCover()
    }

    private fun clearCover() = loadingCover.removeAllViews()

    /** A small square that turns while the stage builds, so the wait reads as work. */
    private class Progress(c: android.content.Context, colour: Int) : View(c) {
        init {
            background = GradientDrawable().apply {
                setStroke(Ui.dp(c, 2.5f), colour)
            }
            if (Backdrop.animationsOn(c)) {
                animate().rotationBy(36000f).setDuration(100_000L).setInterpolator(android.view.animation.LinearInterpolator()).start()
            }
        }

        // Taken off with the cover: it stops turning, rather than run on for the full 100 s.
        override fun onDetachedFromWindow() {
            animate().cancel()
            super.onDetachedFromWindow()
        }
    }

    private fun conditions(stage: Stage): String {
        val s = activity.session
        val times = activity.resources.getStringArray(R.array.times)
        val weathers = activity.resources.getStringArray(R.array.weathers)
        val time = s?.setup?.time ?: stage.conditions.time
        val weather = s?.setup?.weather ?: stage.conditions.weather
        return activity.getString(R.string.stage_conditions, times[time.ordinal], weathers[weather.ordinal].lowercase(Locale.getDefault()))
    }

    // --- stage summary ------------------------------------------------------------------------

    private fun summarise(run: RunView, result: RunResult) {
        summarised = run
        val c = activity
        val stage = run.stage
        val finished = result.outcome == Outcome.FINISHED
        val previous = bestBefore
        val newBest = finished && activity.bestTimes.submit(stage.index, result.totalTime)
        val medalColour = Ui.medalColor(c, result.medal)
        board.removeAllViews()

        // Behind it all, a wash of the medal's colour from the top left: the moment.
        summaryPanel.background = LayerDrawable(
            arrayOf(
                GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF161B22.toInt(), 0xFF101419.toInt(), 0xFF0B0E12.toInt())),
                GradientDrawable().apply {
                    gradientType = GradientDrawable.RADIAL_GRADIENT
                    gradientRadius = c.resources.displayMetrics.widthPixels * 0.55f
                    setGradientCenter(0.12f, 0.2f)
                    colors = intArrayOf(
                        (if (finished && result.medal != Medal.NONE) medalColour else accent) and 0x00FFFFFF or 0x30000000,
                        0x00000000,
                    )
                },
            ),
        )

        val top = Ui.row(c).apply { gravity = Gravity.TOP }
        val left = Ui.column(c)
        left.add(Ui.text(c, R.style.Text_Heading).apply {
            setText(
                when (result.outcome) {
                    Outcome.FINISHED -> R.string.outcome_finished
                    Outcome.TIME_UP -> R.string.outcome_time_up
                    Outcome.WRECKED -> R.string.outcome_wrecked
                },
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            setTextColor(c.getColor(if (finished) R.color.headlamp else R.color.brake_red))
        }, wide = false)
        left.add(Ui.text(c, R.style.Text_Body, stage.name + ", " + conditions(stage).replaceFirstChar { it.lowercase(Locale.getDefault()) }).apply {
            setTextColor(0xFFB4BCC6.toInt())
        }, wide = false)
        val big = Ui.text(c, R.style.Text_Title).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 66f)
            fontFeatureSettings = "tnum"
            text = if (finished) Readout.stageTime(result.totalTime) else c.getString(R.string.summary_percent, (result.progress * 100f).roundToInt())
            contentDescription = text
        }
        left.add(big, top = 2f, wide = false)
        if (finished) {
            val medalLine = Ui.row(c)
            if (result.medal != Medal.NONE) medalLine.addView(Ui.dot(c, medalColour, 16f).apply {
                (layoutParams as LinearLayout.LayoutParams).marginEnd = Ui.dp(c, 10f)
            })
            medalLine.add(Ui.text(c, R.style.Text_Heading).apply {
                setText(
                    when (result.medal) {
                        Medal.GOLD -> R.string.medal_gold
                        Medal.SILVER -> R.string.medal_silver
                        Medal.BRONZE -> R.string.medal_bronze
                        Medal.NONE -> R.string.medal_none
                    },
                )
                setTextColor(medalColour)
            })
            medalLine.add(Ui.text(c, R.style.Text_Status, medalGap(stage, result.totalTime, result.medal)).apply {
                setTextColor(0xFFC9CED6.toInt())
                fontFeatureSettings = "tnum"
            }, start = 14f)
            left.add(medalLine, top = 2f, wide = false)
            left.add(Ui.text(c, R.style.Text_Status).apply {
                fontFeatureSettings = "tnum"
                if (newBest) {
                    setText(R.string.summary_new_best)
                    setTextColor(c.getColor(R.color.verge_green))
                } else if (previous != null) {
                    text = c.getString(R.string.summary_off_best, seconds(result.totalTime - previous), Readout.stageTime(previous))
                    setTextColor(c.getColor(R.color.dust))
                }
            }, top = 2f, wide = false)
        } else {
            left.add(Ui.text(c, R.style.Text_Status).apply {
                text = c.getString(if (result.outcome == Outcome.TIME_UP) R.string.summary_fail_time else R.string.summary_fail_wreck, (result.progress * 100f).roundToInt())
                setTextColor(c.getColor(R.color.headlamp))
            }, top = 2f, wide = false)
        }
        top.add(left, weight = 1.3f)

        // The timing board: the medal times, with this run slotted in where it falls.
        val right = Ui.column(c)
        right.add(medalTargets(stage, if (finished) result.totalTime else null))
        val tally = Ui.row(c)
        val penalty = result.penalty.roundToInt()
        tally.add(stat(R.string.summary_penalties, if (penalty > 0) c.getString(R.string.summary_seconds, penalty) else c.getString(R.string.summary_none)), weight = 1f)
        tally.add(stat(R.string.summary_impacts, result.impacts.toString()), weight = 1f)
        tally.add(stat(R.string.summary_damage, c.getString(R.string.summary_percent, result.damage.roundToInt())), weight = 1f)
        right.add(tally, top = 12f)
        top.add(right, weight = 1f, start = 28f)
        board.add(top)

        // The road, start to finish, the checkpoints on it and the time at each.
        val strip = RoadStrip(c).apply {
            profile = StageProfile.of(run.track)
            progress = if (finished) 1f else result.progress
            tick = c.getColor(R.color.headlamp)
        }
        board.add(View(c), weight = 1f)
        board.addView(strip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 12f)))
        board.add(splits(run, result), top = 6f)

        next.showIf(finished && activity.session?.inCharge == true)
        game.visibility = View.INVISIBLE
        summaryPanel.showIf(true)
        // The only place a full-screen ad may come: the stage is over and its result is up.
        activity.stageSummaryShown(finished)
        if (Backdrop.animationsOn(c) && MainActivity.transitions) {
            board.alpha = 0f
            board.translationY = Ui.dp(c, 10f).toFloat()
            board.animate().alpha(1f).translationY(0f).setDuration(320).start()
        }
        retry.requestFocus()
    }

    /** The checkpoints in a row under the road strip, each at its place along it. */
    private fun splits(run: RunView, result: RunResult): View {
        val c = activity
        val row = FrameLayout(c)
        val track = run.track
        val length = (track.finishS - track.startS).coerceAtLeast(1f)
        val marks = ArrayList<Triple<Float, String, String>>()
        for (i in result.splits.indices) {
            val at = track.checkpoints.getOrNull(i)?.let { (it.s - track.startS) / length } ?: ((i + 1f) / (result.splits.size + 1))
            val gap = before.delta(i, result.splits[i])
            marks += Triple(at, c.getString(R.string.summary_checkpoint, i + 1), Readout.stageTime(result.splits[i]) + (gap?.let { "  " + Readout.gap(it) } ?: ""))
        }
        if (result.outcome == Outcome.FINISHED) {
            val gap = before.finishDelta(result.totalTime)
            marks += Triple(1f, c.getString(R.string.hud_finish), Readout.stageTime(result.totalTime) + (gap?.let { "  " + Readout.gap(it) } ?: ""))
        }
        for ((at, label, time) in marks) {
            val cell = Ui.column(c).apply { gravity = if (at >= 0.99f) Gravity.END else Gravity.START }
            cell.add(Ui.text(c, R.style.Text_Body, label).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f) }, wide = false)
            cell.add(Ui.text(c, R.style.Text_Value, time).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f) }, wide = false)
            row.addView(cell, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, if (at >= 0.99f) Gravity.END else Gravity.START))
            cell.tag = at
        }
        // Each cell starts at its checkpoint, kept on screen and clear of the next.
        row.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            val group = v as FrameLayout
            var floor = 0
            for (i in 0 until group.childCount) {
                val cell = group.getChildAt(i)
                val at = cell.tag as Float
                if (at >= 0.99f) continue
                val x = ((group.width * at).toInt() - Ui.dp(c, 2f)).coerceAtLeast(floor).coerceAtMost(group.width - cell.width)
                if (cell.translationX != x.toFloat()) cell.translationX = x.toFloat()
                floor = x + cell.width + Ui.dp(c, 12f)
            }
        }
        return row
    }

    private fun stat(label: Int, value: String): View = Ui.column(activity).apply {
        add(Ui.text(activity, R.style.Text_Body, activity.getString(label)).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f) }, wide = false)
        add(Ui.text(activity, R.style.Text_Value, value).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f) }, wide = false)
    }

    /** The three medal times, fastest first, and [yours] slotted in where it falls. */
    private fun medalTargets(stage: Stage, yours: Float?): View {
        val c = activity
        val col = Ui.column(c)
        val rows = arrayListOf(
            Triple(Medal.GOLD, c.resources.getStringArray(R.array.medal_names)[2], stage.goldTime),
            Triple(Medal.SILVER, c.resources.getStringArray(R.array.medal_names)[1], stage.silverTime),
            Triple(Medal.BRONZE, c.resources.getStringArray(R.array.medal_names)[0], stage.bronzeTime),
        )
        var placed = yours == null
        fun line(colour: Int, name: String, time: Float, mine: Boolean) {
            val r = Ui.row(c).apply {
                minimumHeight = Ui.dp(c, 28f)
                setPadding(Ui.dp(c, 10f), 0, Ui.dp(c, 10f), 0)
                if (mine) background = LayerDrawable(
                    arrayOf(GradientDrawable().apply { setColor(c.getColor(R.color.glass_lit)) }, GradientDrawable().apply { setColor(accent) }),
                ).apply {
                    setLayerGravity(1, Gravity.START or Gravity.FILL_VERTICAL)
                    setLayerWidth(1, Ui.dp(c, 4f))
                }
            }
            r.addView(Ui.dot(c, colour, 10f).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = Ui.dp(c, 10f) })
            r.add(Ui.text(c, if (mine) R.style.Text_Heading else R.style.Text_Status, name).apply {
                if (mine) setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f) else setTextColor(0xFFC9CED6.toInt())
            }, weight = 1f)
            r.add(Ui.text(c, R.style.Text_Value, Readout.stageTime(time)).apply {
                if (!mine) setTextColor(0xFFC9CED6.toInt())
            }, start = 16f)
            col.add(r)
        }
        for ((medal, name, time) in rows) {
            if (!placed && yours!! <= time) {
                line(accent, c.getString(R.string.summary_you), yours, true)
                placed = true
            }
            line(Ui.medalColor(c, medal), name, time, false)
        }
        if (!placed) line(accent, c.getString(R.string.summary_you), yours!!, true)
        return col
    }

    /** How far inside the medal won, or how far off the next one up. */
    private fun medalGap(stage: Stage, time: Float, medal: Medal): String {
        val names = activity.resources.getStringArray(R.array.medal_names)
        return when (medal) {
            Medal.GOLD -> activity.getString(R.string.summary_inside, seconds(stage.goldTime - time), names[2].lowercase(Locale.getDefault()))
            Medal.SILVER -> activity.getString(R.string.summary_off_medal, seconds(time - stage.goldTime), names[2].lowercase(Locale.getDefault()))
            Medal.BRONZE -> activity.getString(R.string.summary_off_medal, seconds(time - stage.silverTime), names[1].lowercase(Locale.getDefault()))
            Medal.NONE -> activity.getString(R.string.summary_off_medal, seconds(time - stage.bronzeTime), names[0].lowercase(Locale.getDefault()))
        }
    }

    private fun seconds(value: Float) = String.format(Locale.getDefault(), "%.2f", abs(value))

    private companion object {
        /** Long enough to see the car cross the line, or stop, before the summary covers it. */
        const val SUMMARY_DELAY = 1.3f
        /** A note this close is read as an order, not as information. */
        const val URGENT_METRES = 45f
    }
}
