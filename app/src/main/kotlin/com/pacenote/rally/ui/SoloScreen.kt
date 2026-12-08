package com.pacenote.rally.ui

import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.pacenote.core.game.Garage
import com.pacenote.core.nav.Personality
import com.pacenote.core.session.Session
import com.pacenote.rally.MainActivity
import com.pacenote.rally.R
import com.pacenote.rally.ui.Ui.add
import com.pacenote.rally.ui.Ui.spring

/**
 * Choose a stage, alone, with a computer reading the notes. The stage stands behind the screen
 * as it will be driven: pick another card, or another light or weather, and the scene follows.
 */
class SoloScreen(activity: MainActivity) : Screen(activity, FrameLayout(activity)) {
    private val frame = Ui.Scaffold(activity, "", { activity.showMenu() })
    override val banner = com.pacenote.rally.ads.BannerSlot(activity, activity.ads)
    private val about: TextView
    private val compact = Ui.compact(activity)
    private val picker = StagePicker(activity, slim = compact) { activity.session }
    private val navigator: Ui.Chooser
    private val car: Ui.Chooser
    private val start: TextView
    private var accent = Ui.accent(activity)

    init {
        val c = activity
        (view as FrameLayout).addView(frame.root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        frame.reserveBanner(banner)
        val body = frame.body

        about = Ui.shadowed(Ui.text(c, R.style.Text_Body)).apply {
            setTextColor(c.getColor(R.color.headlamp))
            alpha = 0.88f
            maxWidth = Ui.dp(c, 380f)
            maxLines = 4
        }
        navigator = Ui.Chooser(c, R.string.setup_navigator) { by ->
            val all = Personality.entries
            activity.prefs.personality = all[SetupPanel.wrap(activity.prefs.personality.ordinal + by, all.size)]
            activity.rebuildSolo()
            refresh()
        }
        navigator.limitNote(230f)
        car = Ui.Chooser(c, R.string.setup_car) { by ->
            activity.session?.let { it.selectCar(SetupPanel.wrap(it.setup.car + by, Garage.cars.size)) }
            refresh()
        }
        val choosers = Ui.row(c).apply { gravity = Gravity.TOP }
        choosers.add(navigator.view)
        choosers.add(car.view, start = 12f)
        // The stage's description under its name; who reads and what is driven, to its right.
        val top = Ui.row(c).apply { gravity = Gravity.TOP }
        top.add(about, weight = 1f)
        // On a narrow phone the cards say enough about each stage; the room goes to the choices.
        if (c.resources.configuration.screenWidthDp < NARROW_DP) about.visibility = android.view.View.GONE
        top.add(choosers, start = 20f)
        body.addView(top, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP).apply {
            marginStart = Ui.dp(c, 62f)
        })

        val bottom = Ui.column(c)
        bottom.add(picker.cards)
        val actions = Ui.row(c)
        actions.add(picker.time.view)
        actions.add(picker.weather.view, start = 10f)
        actions.spring()
        start = Ui.button(c, true, R.string.lobby_start) { start() }
        actions.addView(start, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(c, 48f)).apply { marginStart = Ui.dp(c, 10f) })
        bottom.add(actions, top = 10f)
        body.addView(bottom, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        // Everything shows its value from the first frame on, not only once the frame loop runs.
        refresh()
    }

    private fun start() {
        val s = activity.session ?: return
        activity.prefs.stage = s.stageIndex
        activity.prefs.car = s.setup.car
        s.start()
    }

    override fun setInsets(left: Int, top: Int, right: Int, bottom: Int) = frame.inset(left, top, right, bottom)

    override fun frame(dt: Float) {
        val s = activity.session ?: return
        if (s.screen == Session.Screen.GAME) {
            activity.showGame()
            return
        }
        refresh()
    }

    private fun refresh() {
        val s = activity.session ?: return
        val stage = s.stage
        if (frame.title.text.toString() != stage.name) frame.title.text = stage.name
        if (about.text.toString() != stage.summary) about.text = stage.summary
        val p = activity.prefs.personality
        // On a short screen the banner has the room the navigator's description had.
        navigator.show(p.label, if (compact) null else p.blurb)
        car.show(Garage.car(s.setup.car).name)
        picker.refresh(accent)
        activity.backdrop.show(stage.index, s.setup.car, activity.prefs.paintColor, s.setup.time, s.setup.weather)
    }

    private companion object {
        const val NARROW_DP = 700
    }
}
