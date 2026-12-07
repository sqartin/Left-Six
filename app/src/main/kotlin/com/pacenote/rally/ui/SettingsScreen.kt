package com.pacenote.rally.ui

import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import com.pacenote.core.input.DriverPad
import com.pacenote.rally.MainActivity
import com.pacenote.rally.R
import com.pacenote.rally.ui.Ui.add

/** Name, server, sound, graphics, and the two-roles-on-one-phone test mode. */
class SettingsScreen(activity: MainActivity) : Screen(activity, Ui.Page(activity, R.string.settings_title, R.string.settings_blurb).root) {
    private val name: EditText
    private val server: EditText
    private val engine: Ui.Chooser
    private val effects: Ui.Chooser
    private val voice: Ui.Chooser
    private val haptics: Ui.Chooser
    private val graphics: Ui.Chooser
    private val hud: Ui.Chooser
    private val steering: Ui.Chooser
    private val sensitivity: Ui.Chooser

    init {
        val c = activity
        val p = activity.prefs
        val root = view as LinearLayout
        val side = root.getChildAt(0) as LinearLayout
        val main = (root.getChildAt(1) as ScrollView).getChildAt(0) as LinearLayout
        side.add(Ui.button(c, false, R.string.lobby_back) { leave() }, top = 18f, wide = false)

        name = Ui.field(c, R.string.field_name, p.name, 16)
        server = Ui.field(c, R.string.field_server, p.server, 120)
        main.add(Ui.text(c, R.style.Text_Body, c.getString(R.string.label_name)))
        main.add(name, top = 4f)
        main.add(Ui.text(c, R.style.Text_Body, c.getString(R.string.label_server)), top = 12f)
        main.add(server, top = 4f)

        engine = Ui.Chooser(c, R.string.set_engine) { by -> p.engineLevel = SetupPanel.wrap(p.engineLevel + by, 4); refresh() }
        effects = Ui.Chooser(c, R.string.set_effects) { by -> p.effectsLevel = SetupPanel.wrap(p.effectsLevel + by, 4); refresh() }
        voice = Ui.Chooser(c, R.string.set_voice) { p.voice = !p.voice; refresh() }
        haptics = Ui.Chooser(c, R.string.set_haptics) { p.haptics = !p.haptics; refresh() }
        graphics = Ui.Chooser(c, R.string.set_graphics) { p.reducedGraphics = !p.reducedGraphics; refresh() }
        hud = Ui.Chooser(c, R.string.set_hud) { p.minimalHud = !p.minimalHud; refresh() }
        steering = Ui.Chooser(c, R.string.set_steering) {
            p.steering = if (p.steering == DriverPad.Steering.BUTTONS) DriverPad.Steering.SLIDE else DriverPad.Steering.BUTTONS
            refresh()
        }
        sensitivity = Ui.Chooser(c, R.string.set_sensitivity) { by ->
            val all = DriverPad.Sensitivity.entries
            p.sensitivity = all[SetupPanel.wrap(p.sensitivity.ordinal + by, all.size)]
            refresh()
        }
        for (row in listOf(steering, sensitivity, engine, effects, voice, haptics, graphics, hud)) main.add(row.view, top = 6f)

        main.add(Ui.text(c, R.style.Text_Body, c.getString(R.string.dev_blurb)), top = 18f)
        main.add(Ui.button(c, false, R.string.dev_both) { save(); activity.playBoth() }, top = 6f)
        refresh()
    }

    private fun refresh() {
        val p = activity.prefs
        val levels = activity.resources.getStringArray(R.array.levels)
        engine.show(levels[p.engineLevel])
        effects.show(levels[p.effectsLevel])
        voice.show(onOff(p.voice))
        haptics.show(onOff(p.haptics))
        graphics.show(activity.getString(if (p.reducedGraphics) R.string.graphics_reduced else R.string.graphics_full))
        hud.show(activity.getString(if (p.minimalHud) R.string.hud_minimal else R.string.hud_full))
        steering.show(activity.getString(if (p.steering == DriverPad.Steering.BUTTONS) R.string.steering_buttons else R.string.steering_slide))
        sensitivity.show(
            activity.resources.getStringArray(R.array.sensitivities)[p.sensitivity.ordinal],
            activity.getString(if (p.steering == DriverPad.Steering.BUTTONS) R.string.sensitivity_buttons_note else R.string.sensitivity_slide_note),
        )
        activity.applySound()
    }

    private fun onOff(on: Boolean) = activity.getString(if (on) R.string.word_on else R.string.word_off)

    private fun save() {
        activity.prefs.name = name.text.toString()
        activity.prefs.server = server.text.toString()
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
}
