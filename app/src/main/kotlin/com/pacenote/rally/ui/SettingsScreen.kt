package com.pacenote.rally.ui

import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.pacenote.core.input.DriverPad
import com.pacenote.rally.MainActivity
import com.pacenote.rally.R
import com.pacenote.rally.ui.Ui.add

/**
 * Driving, sound, picture and name, in two columns over the stage. Every control shows its
 * value as what it is: a switch for on and off, rising bars for how loud or how quick, words
 * side by side for a choice of two or three.
 */
class SettingsScreen(activity: MainActivity) : Screen(activity, FrameLayout(activity)) {
    private val frame = Ui.Scaffold(activity, activity.getString(R.string.settings_title), { leave() }, leftShade = 0xEC, bottomShade = 0xD0)
    private val name: EditText
    private val steering: Ui.Segmented
    private val steeringNote: TextView
    private val sensitivity: Ui.Steps
    private val sensitivityNote: TextView
    private val hud: Ui.Segmented
    private val hudNote: TextView
    private val engine: Ui.Steps
    private val effects: Ui.Steps
    private val voice: Ui.Toggle
    private val haptics: Ui.Toggle
    private val graphics: Ui.Segmented
    private val graphicsNote: TextView
    /** Only where the consent rules ask for a way back to the ad choice (UMP says so). */
    private val privacy: LinearLayout

    init {
        val c = activity
        val p = activity.prefs
        (view as FrameLayout).addView(frame.root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        steering = Ui.Segmented(c, listOf(c.getString(R.string.steering_buttons_short), c.getString(R.string.steering_slide_short)), c.getString(R.string.set_steering)) { i ->
            p.steering = if (i == 0) DriverPad.Steering.BUTTONS else DriverPad.Steering.SLIDE
            refresh()
        }
        steeringNote = note()
        sensitivity = Ui.Steps(c, DriverPad.Sensitivity.entries.size, c.getString(R.string.set_sensitivity), false) { i ->
            p.sensitivity = DriverPad.Sensitivity.entries[i]
            refresh()
        }
        sensitivityNote = note()
        hud = Ui.Segmented(c, listOf(c.getString(R.string.hud_minimal_short), c.getString(R.string.hud_full_short)), c.getString(R.string.set_hud)) { i ->
            p.minimalHud = i == 0
            refresh()
        }
        hudNote = note()
        name = Ui.field(c, R.string.field_name, p.name, 16)

        engine = Ui.Steps(c, 4, c.getString(R.string.set_engine), true) { i -> p.engineLevel = i; refresh() }
        effects = Ui.Steps(c, 4, c.getString(R.string.set_effects), true) { i -> p.effectsLevel = i; refresh() }
        voice = Ui.Toggle(c, c.getString(R.string.set_voice)) { p.voice = !p.voice; refresh() }
        haptics = Ui.Toggle(c, c.getString(R.string.set_haptics)) { p.haptics = !p.haptics; refresh() }
        graphics = Ui.Segmented(c, listOf(c.getString(R.string.graphics_full_short), c.getString(R.string.graphics_reduced_short)), c.getString(R.string.set_graphics)) { i ->
            p.reducedGraphics = i == 1
            refresh()
            // The 3D stage behind goes, or comes back, with the setting.
            activity.backdrop.attach(activity.root)
        }
        graphicsNote = note()

        val driving = Ui.column(c)
        driving.add(heading(R.string.section_driving), wide = false)
        driving.add(line(R.string.set_steering, steering.view), top = 4f)
        driving.add(steeringNote)
        // A long name over five steps: the name goes above them.
        driving.add(Ui.shadowed(Ui.text(c, R.style.Text_Status, c.getString(R.string.set_sensitivity))), top = 10f)
        driving.add(sensitivity.view, wide = false)
        driving.add(sensitivityNote)
        driving.add(line(R.string.set_hud, hud.view), top = 6f)
        driving.add(hudNote)
        driving.add(heading(R.string.section_you), top = 18f, wide = false)
        driving.add(Ui.label(c, c.getString(R.string.label_name)), top = 4f)
        driving.add(name, top = 4f)
        privacy = Ui.column(c)
        privacy.add(Ui.label(c, c.getString(R.string.privacy_options_about)))
        privacy.add(Ui.button(c, false, R.string.privacy_options) {
            activity.ads.showPrivacyOptions(activity) { refreshPrivacy() }
        }, top = 6f, wide = false)
        driving.add(privacy, top = 14f)

        val sound = Ui.column(c)
        sound.add(heading(R.string.section_sound), wide = false)
        sound.add(line(R.string.set_engine, engine.view), top = 4f)
        sound.add(line(R.string.set_effects, effects.view))
        sound.add(voice.view, top = 2f)
        sound.add(haptics.view)
        sound.add(heading(R.string.section_picture), top = 18f, wide = false)
        sound.add(line(R.string.set_graphics, graphics.view), top = 4f)
        sound.add(graphicsNote)
        sound.add(Ui.label(c, c.getString(R.string.dev_blurb)), top = 18f)
        sound.add(Ui.button(c, false, R.string.dev_both) { save(); activity.playBoth() }, top = 6f, wide = false)

        // Side by side on a wide screen, one under the other on a narrow one.
        val wide = c.resources.configuration.screenWidthDp >= TWO_COLUMNS_DP
        val columns = if (wide) Ui.row(c).apply { gravity = android.view.Gravity.TOP } else Ui.column(c)
        if (wide) {
            columns.add(driving, weight = 1f)
            columns.add(sound, weight = 1f, start = 36f)
        } else {
            columns.add(driving)
            columns.add(sound, top = 22f)
        }
        val scroll = ScrollView(c).apply {
            isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(Ui.dp(c, 36f))
            clipToPadding = false
            setPadding(Ui.dp(c, 62f), 0, 0, Ui.dp(c, 12f))
            addView(columns, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        frame.body.addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        refresh()
        refreshPrivacy()
    }

    // The answer about consent can come in after the screen opens.
    override fun frame(dt: Float) = refreshPrivacy()

    private fun refreshPrivacy() = privacy.showIf(activity.ads.privacyOptionsRequired)

    private fun heading(words: Int) = Ui.shadowed(Ui.text(activity, R.style.Text_Heading, activity.getString(words))).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
    }

    private fun note() = Ui.shadowed(Ui.text(activity, R.style.Text_Body)).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTextColor(0xFFB4BCC6.toInt())
    }

    /** A setting's name on the left, its control on the right. */
    private fun line(label: Int, control: View): LinearLayout = Ui.row(activity).apply {
        minimumHeight = Ui.dp(activity, 52f)
        add(Ui.shadowed(Ui.text(activity, R.style.Text_Status, activity.getString(label))), weight = 1f)
        add(control, start = 10f)
    }

    private fun refresh() {
        val p = activity.prefs
        val accent = Ui.accent(activity)
        val buttons = p.steering == DriverPad.Steering.BUTTONS
        steering.show(if (buttons) 0 else 1, accent)
        steeringNote.setText(if (buttons) R.string.steering_buttons else R.string.steering_slide)
        sensitivity.show(p.sensitivity.ordinal, activity.resources.getStringArray(R.array.sensitivities)[p.sensitivity.ordinal], accent)
        sensitivityNote.setText(if (buttons) R.string.sensitivity_buttons_note else R.string.sensitivity_slide_note)
        hud.show(if (p.minimalHud) 0 else 1, accent)
        hudNote.setText(if (p.minimalHud) R.string.hud_minimal else R.string.hud_full)
        val levels = activity.resources.getStringArray(R.array.levels)
        engine.show(p.engineLevel, levels[p.engineLevel.coerceIn(0, 3)], accent)
        effects.show(p.effectsLevel, levels[p.effectsLevel.coerceIn(0, 3)], accent)
        voice.show(p.voice, accent)
        haptics.show(p.haptics, accent)
        graphics.show(if (p.reducedGraphics) 1 else 0, accent)
        graphicsNote.setText(if (p.reducedGraphics) R.string.graphics_reduced else R.string.graphics_full_note)
        activity.applySound()
    }

    override fun setInsets(left: Int, top: Int, right: Int, bottom: Int) = frame.inset(left, top, right, bottom)

    private fun save() {
        activity.prefs.name = name.text.toString()
    }

    private fun leave() {
        save()
        activity.showMenu()
    }

    override fun onBack(): Boolean {
        leave()
        return true
    }

    override fun onLeave() = save()

    private companion object {
        const val TWO_COLUMNS_DP = 700
    }
}
