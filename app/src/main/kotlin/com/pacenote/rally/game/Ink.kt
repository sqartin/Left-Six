package com.pacenote.rally.game

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import com.pacenote.rally.R

/** The palette. Mirrors res/values/colors.xml for everything drawn on a Canvas. */
object Ink {
    const val ASPHALT = 0xFF12161B.toInt()
    const val SLATE = 0xFF1C232B.toInt()
    const val RULE = 0xFF2D3743.toInt()
    const val HEADLAMP = 0xFFF3EBDD.toInt()
    const val DUST = 0xFF8E99A6.toInt()
    const val AMBER = 0xFFF5A800.toInt()
    const val RED = 0xFFE0452F.toInt()
    const val GREEN = 0xFF58B07A.toInt()

    // Medals, for the finish banner.
    const val GOLD = 0xFFE8B931.toInt()
    const val SILVER = 0xFFC9CED6.toInt()
    const val BRONZE = 0xFFC07A45.toInt()

    const val WATER = 0xFF27425C.toInt()
    const val ROCK = 0xFF7B838C.toInt()
    const val WOOD = 0xFF80603F.toInt()

    /** Water as drawn on the navigator's map, where the windscreen colour would be too dark to read. */
    const val WATER_MAP = 0xFF4F86B5.toInt()
    const val ROAD_SEEN = 0xFF5F6C7A.toInt()
    const val ROAD_AHEAD = 0xFF3F4A56.toInt()
    const val ROAD_BEHIND = 0xFF272F38.toInt()

    fun mix(from: Int, to: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        val a = (from ushr 24) + (((to ushr 24) - (from ushr 24)) * k).toInt()
        val r = (from shr 16 and 0xFF) + (((to shr 16 and 0xFF) - (from shr 16 and 0xFF)) * k).toInt()
        val g = (from shr 8 and 0xFF) + (((to shr 8 and 0xFF) - (from shr 8 and 0xFF)) * k).toInt()
        val b = (from and 0xFF) + (((to and 0xFF) - (from and 0xFF)) * k).toInt()
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun alpha(color: Int, alpha: Float): Int =
        (color and 0x00FFFFFF) or ((alpha.coerceIn(0f, 1f) * 255f).toInt() shl 24)
}

/** The two typefaces: condensed for numbers and controls, regular for sentences. */
class Type(context: Context) {
    val condensed: Typeface = load(context, R.font.barlow_condensed_semibold, Typeface.DEFAULT_BOLD)
    val body: Typeface = load(context, R.font.barlow_medium, Typeface.DEFAULT)

    /** Tabular digits, so a running clock does not jitter sideways. */
    private val tightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = condensed
        fontFeatureSettings = "tnum"
    }
    private val plainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = body }

    /** Condensed type: numbers, controls, anything read at a glance. [y] is the baseline. */
    fun tight(canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int, align: Paint.Align = Paint.Align.LEFT) =
        draw(tightPaint, canvas, text, x, y, size, color, align)

    /** Regular type: short labels and sentences. [y] is the baseline. */
    fun plain(canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int, align: Paint.Align = Paint.Align.LEFT) =
        draw(plainPaint, canvas, text, x, y, size, color, align)

    fun tightWidth(text: String, size: Float): Float {
        tightPaint.textSize = size
        return tightPaint.measureText(text)
    }

    fun plainWidth(text: String, size: Float): Float {
        plainPaint.textSize = size
        return plainPaint.measureText(text)
    }

    private fun draw(paint: Paint, canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int, align: Paint.Align) {
        paint.textSize = size
        paint.color = color
        paint.textAlign = align
        canvas.drawText(text, x, y, paint)
    }

    private fun load(context: Context, id: Int, fallback: Typeface): Typeface =
        try {
            context.resources.getFont(id)
        } catch (_: RuntimeException) {
            fallback
        }
}

/** The words drawn on the game screen, read from resources once so drawing never looks them up. */
class Words(context: Context) {
    private val res = context.resources

    val kmh: String = res.getString(R.string.hud_kmh)
    val gear: String = res.getString(R.string.hud_gear)
    val damage: String = res.getString(R.string.hud_damage)
    val finish: String = res.getString(R.string.hud_finish)
    val go: String = res.getString(R.string.hud_go)
    val loading: String = res.getString(R.string.hud_loading)
    val brakePedal: String = res.getString(R.string.pad_brake)
    val gasPedal: String = res.getString(R.string.pad_gas)
    val flare: String = res.getString(R.string.nav_flare)
    val sight: String = res.getString(R.string.nav_sight)
    val hairpin: String = res.getString(R.string.nav_hairpin)

    private val callouts = arrayOf(
        res.getString(R.string.callout_left),
        res.getString(R.string.callout_right),
        res.getString(R.string.callout_caution),
        res.getString(R.string.callout_brake),
    )

    fun callout(what: com.pacenote.core.game.Callout): String = callouts[what.ordinal]

    fun checkpointOf(number: Int, total: Int): String = res.getString(R.string.hud_checkpoint_of, number, total)
    fun checkpointBonus(number: Int, seconds: Int): String = res.getString(R.string.hud_checkpoint_bonus, number, seconds)
    fun penalty(seconds: Int): String = res.getString(R.string.hud_penalty, seconds)
    fun flareWait(seconds: Int): String = res.getString(R.string.nav_flare_wait, seconds)
    fun metres(value: Int): String = res.getString(R.string.nav_metres, value)

    val timeUp: String = res.getString(R.string.hud_time_up)
    val wrecked: String = res.getString(R.string.hud_wrecked)
    val newBest: String = res.getString(R.string.hud_new_best)
    val hintSteer: String = res.getString(R.string.hud_hint_steer)
    val hintPedals: String = res.getString(R.string.hud_hint_pedals)
    fun split(number: Int): String = res.getString(R.string.hud_split, number)

    val handbrake: String = res.getString(R.string.pad_handbrake)
    val steerHint: String = res.getString(R.string.pad_steer)
    val wipers: String = res.getString(R.string.cabin_wipers)
    val door: String = res.getString(R.string.cabin_door)
    val doorShut: String = res.getString(R.string.cabin_door_shut)
    val doorOpen: String = res.getString(R.string.cabin_door_open)
    val doorOk: String = res.getString(R.string.cabin_door_ok)
    val horn: String = res.getString(R.string.cabin_horn)
    val hornIdle: String = res.getString(R.string.cabin_horn_idle)
    val animalAhead: String = res.getString(R.string.cabin_animal)
    val tabletDown: String = res.getString(R.string.cabin_tablet_down)
    val tabletGrab: String = res.getString(R.string.cabin_tablet_grab)
    val clutterHint: String = res.getString(R.string.cabin_clutter_hint)
    val hold: String = res.getString(R.string.cabin_hold)
    val grip: String = res.getString(R.string.nav_grip)
    val slipping: String = res.getString(R.string.nav_slipping)
    val offRoad: String = res.getString(R.string.hud_reset)
    val doorWarning: String = res.getString(R.string.hud_door)
    val mudWarning: String = res.getString(R.string.hud_mud)
    val waiting: String = res.getString(R.string.hud_waiting)
    val waitingNavigator: String = res.getString(R.string.hud_waiting_navigator)
    val waitingDriver: String = res.getString(R.string.hud_waiting_driver)
    val navigatorLate: String = res.getString(R.string.hud_navigator_late)
    private val clutterNames = res.getStringArray(R.array.clutter)
    private val surfaces = res.getStringArray(R.array.surfaces)

    fun clutter(index: Int): String = clutterNames[index % clutterNames.size]
    fun screen(percent: Int): String = res.getString(R.string.cabin_screen, percent)
    fun surface(surface: com.pacenote.core.track.Surface): String = surfaces[surface.ordinal]
}
