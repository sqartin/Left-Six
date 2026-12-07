package com.pacenote.rally.game

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.pacenote.core.game.Callout
import com.pacenote.core.game.Phase
import com.pacenote.core.game.Readout
import com.pacenote.core.game.RunView
import com.pacenote.core.input.DriverPad
import com.pacenote.core.input.DriverPad.Zone
import com.pacenote.core.sim.EventType
import com.pacenote.core.sim.GameEvent
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Everything laid over the driver's windscreen: the clock, how far along the stage is, the state
 * of the car, what the navigator is shouting, and the four touch pads.
 *
 * All sizes hang off one [unit], a 36th of the view's height (less on a view too narrow for
 * that), so the layout is the same shape on every phone, on tablets and in split screen.
 */
class DriverHud(private val type: Type, private val words: Words) {

    val pad = DriverPad()
    val pauseRect = RectF()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val path = Path()

    val cameraRect = RectF()

    /**
     * Leaves out the progress bar, the distance to the next checkpoint and the speed, gear and
     * surface readout: the driver's-seat camera has its own dials. Pedals, steering, buttons,
     * callouts, warnings and the computer navigator's line stay.
     */
    var minimal = true

    /** True while the stage waits for its 3D world: the countdown says so instead of counting. */
    var loading = false
    private val hand = RectF()
    private val glass = RectF()
    private var wiperPhase = 0f
    private var pace: String? = null
    private var paceAge = 0f
    private var paceUrgent = false
    private val brake = RectF()
    private val gas = RectF()
    private var unit = 1f

    private var note: String? = null
    private var noteColor = 0
    private var noteAge = 0f
    private var goAge = GO_SECONDS
    private var calloutAge = 1f
    private var damagePulse = 0f

    // Labels that change rarely are rebuilt only when their numbers do.
    private var checkpointKey = -1
    private var checkpointLabel = ""

    fun layout(area: RectF) {
        unit = min(area.height() / 36f, area.width() / 37f)
        val u = unit
        val margin = u
        val gap = u * 0.5f
        // Leaves a gap in the middle wide enough for the speed readout.
        val padW = min(u * 8.5f, area.width() * 0.2f)
        val bottom = area.bottom - margin
        val top = bottom - u * 9.5f

        gas.set(area.right - margin - padW, top, area.right - margin, bottom)
        brake.set(gas.left - gap - padW, top, gas.left - gap, bottom)
        hand.set(brake.left, top - gap - u * 5.2f, brake.right, top - gap)

        // The touch zones tile the whole view; the drawn pads sit inside them.
        pad.setRegion(area.left, area.top, area.right, area.bottom)
        pad.setSplits(brake.left - gap, brake.right + gap / 2f, top - gap / 2f)
        glass.set(area)

        val side = u * 4.4f
        pauseRect.set(area.right - margin - side, area.top + margin, area.right - margin, area.top + margin + side)
        cameraRect.set(pauseRect.left - gap - side, pauseRect.top, pauseRect.left - gap, pauseRect.bottom)
    }

    fun onEvent(event: GameEvent) {
        when (event.type) {
            EventType.CHECKPOINT -> say(words.checkpointBonus(event.arg + 1, event.value.roundToInt()), Ink.GREEN)
            EventType.PENALTY -> say(words.penalty(event.value.roundToInt()), Ink.RED)
            EventType.GO -> goAge = 0f
            EventType.CALLOUT -> calloutAge = 0f
            EventType.IMPACT -> damagePulse = 1f
            EventType.RESET -> say(words.offRoad, Ink.RED)
            else -> Unit
        }
    }

    /** Shows what the AI navigator has just read out. */
    fun showPace(text: String, urgent: Boolean) {
        pace = text
        paceAge = 0f
        paceUrgent = urgent
    }

    private fun say(text: String, color: Int) {
        note = text
        noteColor = color
        noteAge = 0f
    }

    fun draw(canvas: Canvas, area: RectF, run: RunView, dt: Float, showPause: Boolean) {
        if (!run.paused) {
            noteAge += dt
            goAge += dt
            calloutAge += dt
            damagePulse = max(0f, damagePulse - dt * 2.5f)
        }
        if (!run.paused) {
            paceAge += dt
            if (run.wipers) wiperPhase += dt * 2.2f
        }
        drawGlass(canvas, run)
        drawClock(canvas, area, run)
        drawDamage(canvas, area, run)
        if (!minimal) {
            drawProgress(canvas, area, run)
            drawSpeed(canvas, area, run)
        }
        drawPads(canvas)
        if (showPause) {
            drawPause(canvas, pauseRect, unit, fill, line)
            drawCamera(canvas)
        }
        drawWarnings(canvas, area, run)
        drawPace(canvas, area, run)
        drawCallout(canvas, area, run)
        drawNote(canvas, area)
        drawCountdown(canvas, area, run)
    }

    private fun drawClock(canvas: Canvas, area: RectF, run: RunView) {
        val u = unit
        val low = run.phase == Phase.RUNNING && run.timeLeft < LOW_TIME
        type.tight(canvas, Readout.clock(run.timeLeft), area.left + u * 1.2f, area.top + u * 5.2f, u * 5f, if (low) Ink.RED else Ink.HEADLAMP)
    }

    /** Under the pause button, clear of the callout banner in the middle. */
    private fun drawDamage(canvas: Canvas, area: RectF, run: RunView) {
        val u = unit
        val right = area.right - u
        val baseline = pauseRect.bottom + u * 2.3f
        val share = (run.damage / 100f).coerceIn(0f, 1f)
        val state = when {
            damagePulse > 0.05f || share >= 0.8f -> Ink.RED
            share >= 0.5f -> Ink.AMBER
            else -> Ink.HEADLAMP
        }
        val value = "${run.damage.roundToInt()}%"
        type.tight(canvas, value, right, baseline, u * 1.7f, state, Paint.Align.RIGHT)
        type.plain(canvas, words.damage, right - type.tightWidth(value, u * 1.7f) - u * 0.5f, baseline, u * 1.35f, Ink.DUST, Paint.Align.RIGHT)

        val barW = u * 7.5f
        val top = baseline + u * 0.7f
        fill.color = Ink.alpha(Ink.HEADLAMP, 0.22f)
        canvas.drawRect(right - barW, top, right, top + u * 0.5f, fill)
        fill.color = state
        canvas.drawRect(right - barW, top, right - barW + barW * share, top + u * 0.5f, fill)
    }

    private fun drawProgress(canvas: Canvas, area: RectF, run: RunView) {
        val u = unit
        val track = run.track
        // Between the clock and the pause button; centred when there is room to spare.
        val left = area.left + u * 14.4f
        val right = pauseRect.left - u * 1.4f
        val w = min(u * 26f, right - left)
        val x0 = max(left, min(area.centerX() - w / 2f, right - w))
        val y = area.top + u * 2.6f
        val span = track.finishS - track.startS

        fill.color = Ink.alpha(Ink.HEADLAMP, 0.22f)
        canvas.drawRect(x0, y - u * 0.18f, x0 + w, y + u * 0.18f, fill)
        fill.color = Ink.HEADLAMP
        canvas.drawRect(x0, y - u * 0.18f, x0 + w * run.progress, y + u * 0.18f, fill)

        val total = track.checkpoints.size
        for (i in 0 until total) {
            val x = x0 + w * (track.checkpoints[i].s - track.startS) / span
            fill.color = if (i < run.checkpointsPassed) Ink.GREEN else Ink.DUST
            canvas.drawRect(x - u * 0.12f, y - u * 0.7f, x + u * 0.12f, y + u * 0.7f, fill)
        }
        fill.color = Ink.HEADLAMP
        canvas.drawRect(x0 + w - u * 0.12f, y - u * 0.9f, x0 + w + u * 0.12f, y + u * 0.9f, fill)

        val passed = run.checkpointsPassed
        if (passed != checkpointKey) {
            checkpointKey = passed
            checkpointLabel = if (passed < total) words.checkpointOf(passed + 1, total) else words.finish
        }
        val next = if (passed < total) track.checkpoints[passed].s else track.finishS
        type.plain(canvas, checkpointLabel, x0, y + u * 2.5f, u * 1.35f, Ink.DUST)
        if (run.phase != Phase.ENDED) {
            type.tight(canvas, Readout.distance(max(0f, next - run.carS)), x0 + w, y + u * 2.5f, u * 1.6f, Ink.HEADLAMP, Paint.Align.RIGHT)
        }
    }

    private fun drawSpeed(canvas: Canvas, area: RectF, run: RunView) {
        val u = unit
        val cx = area.centerX()
        val bottom = area.bottom - u * 2.8f
        type.tight(canvas, Readout.kmh(run.speed).toString(), cx, bottom - u * 2.3f, u * 4.6f, Ink.HEADLAMP, Paint.Align.CENTER)
        type.plain(canvas, words.kmh, cx - u * 0.6f, bottom, u * 1.3f, Ink.DUST, Paint.Align.RIGHT)
        type.plain(canvas, words.gear, cx + u * 0.6f, bottom, u * 1.3f, Ink.DUST)
        val gearX = cx + u * 0.6f + type.plainWidth(words.gear, u * 1.3f) + u * 0.45f
        type.tight(canvas, run.gear.toString(), gearX, bottom, u * 1.9f, Ink.HEADLAMP)
        // Revs, and what is under the tyres.
        val w = u * 9f
        val y = bottom - u * 7.4f
        fill.color = Ink.alpha(Ink.HEADLAMP, 0.22f)
        canvas.drawRect(cx - w / 2f, y, cx + w / 2f, y + u * 0.45f, fill)
        fill.color = if (run.rpm > 0.9f) Ink.RED else Ink.HEADLAMP
        canvas.drawRect(cx - w / 2f, y, cx - w / 2f + w * run.rpm, y + u * 0.45f, fill)
        type.plain(canvas, words.surface(run.surface), cx, bottom + u * 1.3f, u * 1.1f, if (run.slip > 0.5f) Ink.AMBER else Ink.DUST, Paint.Align.CENTER)
    }

    // --- touch pads ---------------------------------------------------------------------------

    private fun drawPads(canvas: Canvas) {
        drawWheel(canvas)
        drawPadBody(canvas, hand, pad.isPressed(Zone.HANDBRAKE), Ink.AMBER)
        drawPadWord(canvas, hand, words.handbrake, pad.isPressed(Zone.HANDBRAKE), Ink.ASPHALT, 1.7f)
        drawPadBody(canvas, brake, pad.isPressed(Zone.BRAKE), Ink.RED)
        drawPadWord(canvas, brake, words.brakePedal, pad.isPressed(Zone.BRAKE), Ink.HEADLAMP)
        drawPadBody(canvas, gas, pad.isPressed(Zone.GAS), Ink.HEADLAMP)
        drawPadWord(canvas, gas, words.gasPedal, pad.isPressed(Zone.GAS), Ink.ASPHALT)
    }

    /**
     * The steering slide. At rest it is a faint track where the thumb goes; held, the track
     * moves to the thumb and a knob shows how much lock is on.
     */
    private fun drawWheel(canvas: Canvas) {
        val u = unit
        val range = pad.steerRange
        val cx = if (pad.steerHeld) pad.anchorX else pad.left + range + u * 3f
        val cy = if (pad.steerHeld) pad.anchorY else pad.bottom - u * 6f
        val amount = pad.input.steer
        line.color = Ink.alpha(Ink.HEADLAMP, if (pad.steerHeld) 0.7f else 0.35f)
        line.strokeWidth = max(2f, u * 0.14f)
        canvas.drawLine(cx - range, cy, cx + range, cy, line)
        canvas.drawLine(cx - range, cy - u, cx - range, cy + u, line)
        canvas.drawLine(cx + range, cy - u, cx + range, cy + u, line)
        canvas.drawLine(cx, cy - u * 0.6f, cx, cy + u * 0.6f, line)
        fill.color = if (pad.steerHeld) Ink.HEADLAMP else Ink.alpha(Ink.HEADLAMP, 0.45f)
        canvas.drawCircle(cx + amount * range, cy, u * 1.9f, fill)
        if (!pad.steerHeld) {
            type.plain(canvas, words.steerHint, cx, cy + u * 4f, u * 1.3f, Ink.alpha(Ink.HEADLAMP, 0.6f), Paint.Align.CENTER)
        }
    }

    // --- the windscreen -----------------------------------------------------------------------

    /** Mud and rain on the glass, and the wipers clearing it. Drawn under every readout. */
    private fun drawGlass(canvas: Canvas, run: RunView) {
        val u = unit
        if (run.rain > 0.02f) {
            fill.color = Ink.alpha(0xFFB8C4CC.toInt(), run.rain * 0.42f)
            canvas.drawRect(glass, fill)
            fill.color = Ink.alpha(0xFFE8F0F4.toInt(), run.rain * 0.5f)
            for (i in 0 until 46) {
                val x = glass.left + glass.width() * hash(i * 7 + 1)
                val y = glass.top + glass.height() * hash(i * 13 + 5)
                canvas.drawCircle(x, y, u * (0.18f + 0.3f * hash(i * 3)), fill)
            }
        }
        if (run.mud > 0.02f) {
            // Blobs land in a fixed order, so the screen fills in rather than flickers.
            val blobs = (run.mud * MUD_BLOBS).toInt()
            fill.color = Ink.alpha(0xFF4A3B2A.toInt(), 0.96f)
            for (i in 0 until blobs) {
                val x = glass.left + glass.width() * hash(i * 17 + 3)
                val y = glass.top + glass.height() * (0.05f + 0.7f * hash(i * 29 + 11))
                val r = u * (2.2f + 4.6f * hash(i * 5 + 2))
                canvas.drawCircle(x, y, r, fill)
                canvas.drawCircle(x + r * 0.7f, y + r * 0.9f, r * 0.55f, fill)
            }
            fill.color = Ink.alpha(0xFF4A3B2A.toInt(), run.mud * 0.55f)
            canvas.drawRect(glass, fill)
        }
        if (run.wipers) {
            val swing = (sin(wiperPhase * Math.PI.toFloat()) * 0.5f + 0.5f)
            line.color = Ink.alpha(Ink.ASPHALT, 0.92f)
            line.strokeWidth = u * 0.7f
            for (k in 0..1) {
                val px = glass.left + glass.width() * (0.22f + 0.5f * k)
                val py = glass.bottom + u * 2f
                val angle = Math.toRadians((200f + swing * 110f).toDouble())
                val len = glass.height() * 0.95f
                canvas.drawLine(px, py, px + (cos(angle) * len).toFloat(), py + (sin(angle) * len).toFloat(), line)
            }
        }
    }

    private fun hash(n: Int): Float {
        var x = n * 374761393 + 668265263
        x = (x xor (x ushr 13)) * 1274126177
        return ((x xor (x ushr 16)) and 0xFFFF) / 65535f
    }

    private fun drawCamera(canvas: Canvas) {
        val r = cameraRect
        fill.color = Ink.alpha(Ink.ASPHALT, 0.62f)
        canvas.drawRect(r, fill)
        line.color = Ink.alpha(Ink.HEADLAMP, 0.42f)
        line.strokeWidth = max(1.5f, unit * 0.09f)
        canvas.drawRect(r, line)
        val w = r.width()
        fill.color = Ink.HEADLAMP
        canvas.drawRect(r.left + w * 0.24f, r.top + w * 0.38f, r.right - w * 0.24f, r.bottom - w * 0.28f, fill)
        canvas.drawRect(r.left + w * 0.4f, r.top + w * 0.28f, r.right - w * 0.4f, r.top + w * 0.4f, fill)
        fill.color = Ink.ASPHALT
        canvas.drawCircle(r.centerX(), r.top + w * 0.55f, w * 0.1f, fill)
    }

    /** Things the driver needs the navigator to deal with. */
    private fun drawWarnings(canvas: Canvas, area: RectF, run: RunView) {
        val u = unit
        var y = area.top + u * 11.2f
        if (run.doorOpen) {
            tag(canvas, area.left + u * 1.3f, y, words.doorWarning, Ink.RED)
            y += u * 3.4f
        }
        if (run.blinded > 0.35f && !run.wipers) tag(canvas, area.left + u * 1.3f, y, words.mudWarning, Ink.AMBER)
        if (run.paused && run.result == null) {
            type.plain(canvas, words.waiting, area.centerX(), area.bottom - u * 12f, u * 1.4f, Ink.DUST, Paint.Align.CENTER)
        }
    }

    private fun tag(canvas: Canvas, left: Float, top: Float, text: String, color: Int) {
        val u = unit
        val size = u * 1.7f
        val w = type.tightWidth(text, size) + u * 1.9f
        fill.color = Ink.alpha(Ink.SLATE, 0.92f)
        canvas.drawRect(left, top, left + w, top + u * 2.8f, fill)
        fill.color = color
        canvas.drawRect(left, top, left + u * 0.3f, top + u * 2.8f, fill)
        type.tight(canvas, text, left + u * 1.1f, top + u * 2f, size, Ink.HEADLAMP)
    }

    /** The AI navigator's last call, as text, for when the voice is off or drowned out. */
    private fun drawPace(canvas: Canvas, area: RectF, run: RunView) {
        val text = pace ?: return
        if (paceAge >= PACE_SECONDS || run.callout != null && paceAge > 0.9f) {
            if (paceAge >= PACE_SECONDS) pace = null
            return
        }
        val u = unit
        val size = min(u * 2.4f, (area.width() - u * 6f) * u * 2.4f / max(1f, type.tightWidth(text, u * 2.4f)))
        val w = type.tightWidth(text, size) + u * 2.4f
        val top = area.top + u * 11f
        val fade = min(1f, (PACE_SECONDS - paceAge) / 0.3f)
        fill.color = Ink.alpha(Ink.ASPHALT, 0.82f * fade)
        canvas.drawRect(area.centerX() - w / 2f, top, area.centerX() + w / 2f, top + u * 3.4f, fill)
        fill.color = Ink.alpha(if (paceUrgent) Ink.RED else Ink.AMBER, fade)
        canvas.drawRect(area.centerX() - w / 2f, top + u * 3.1f, area.centerX() + w / 2f, top + u * 3.4f, fill)
        type.tight(canvas, text, area.centerX(), top + u * 2.35f, size, Ink.alpha(Ink.HEADLAMP, fade), Paint.Align.CENTER)
    }

    private fun drawPadBody(canvas: Canvas, rect: RectF, pressed: Boolean, pressedColor: Int) {
        fill.color = if (pressed) Ink.alpha(pressedColor, 0.94f) else Ink.alpha(Ink.ASPHALT, 0.62f)
        canvas.drawRect(rect, fill)
        line.color = if (pressed) pressedColor else Ink.alpha(Ink.HEADLAMP, 0.42f)
        line.strokeWidth = max(1.5f, unit * 0.09f)
        canvas.drawRect(rect, line)
    }

    private fun drawPadWord(canvas: Canvas, rect: RectF, word: String, pressed: Boolean, pressedInk: Int, scale: Float = 2.3f) {
        val size = min(unit * scale, (rect.width() - unit) * unit * scale / max(1f, type.tightWidth(word, unit * scale)))
        type.tight(canvas, word, rect.centerX(), rect.centerY() + size * 0.35f, size, if (pressed) pressedInk else Ink.HEADLAMP, Paint.Align.CENTER)
    }

    // --- the navigator's voice ----------------------------------------------------------------

    private fun drawCallout(canvas: Canvas, area: RectF, run: RunView) {
        val callout = run.callout ?: return
        val u = unit
        val label = words.callout(callout)
        val size = u * 3.8f
        val glyph = if (callout == Callout.BRAKE) 0f else u * 2.4f
        val gap = if (glyph > 0f) u * 0.9f else 0f
        val textW = type.tightWidth(label, size)
        val w = textW + glyph + gap + u * 2.8f
        val h = u * 5f
        val cx = area.centerX()
        val top = area.top + u * 5.6f
        val urgent = callout == Callout.BRAKE
        val ink = if (urgent) Ink.HEADLAMP else Ink.ASPHALT

        // Lands slightly oversized and settles, so a repeat of the same call still registers.
        val pop = 1f + 0.2f * max(0f, 1f - calloutAge / 0.12f)
        canvas.save()
        canvas.scale(pop, pop, cx, top + h / 2f)
        fill.color = if (urgent) Ink.RED else Ink.AMBER
        canvas.drawRect(cx - w / 2f, top, cx + w / 2f, top + h, fill)

        val inner = cx - (textW + glyph + gap) / 2f
        val mid = top + h / 2f
        val textX = if (callout == Callout.RIGHT) inner else inner + glyph + gap
        type.tight(canvas, label, textX, mid + size * 0.34f, size, ink)

        fill.color = ink
        val g = glyph / 2f
        when (callout) {
            Callout.LEFT -> triangle(canvas, inner, mid, inner + glyph, mid - g, inner + glyph, mid + g)
            Callout.RIGHT -> {
                val x = inner + textW + gap
                triangle(canvas, x + glyph, mid, x, mid - g, x, mid + g)
            }
            Callout.CAUTION -> {
                triangle(canvas, inner + g, mid - g, inner + glyph, mid + g, inner, mid + g)
                fill.color = Ink.AMBER
                canvas.drawRect(inner + g - u * 0.14f, mid - g * 0.35f, inner + g + u * 0.14f, mid + g * 0.35f, fill)
                canvas.drawRect(inner + g - u * 0.14f, mid + g * 0.52f, inner + g + u * 0.14f, mid + g * 0.78f, fill)
            }
            Callout.BRAKE -> Unit
        }
        canvas.restore()
    }

    private fun triangle(canvas: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float) {
        path.rewind()
        path.moveTo(x0, y0)
        path.lineTo(x1, y1)
        path.lineTo(x2, y2)
        path.close()
        canvas.drawPath(path, fill)
    }

    /** A short tag under the clock: time gained at a checkpoint, time lost to a wrong turn. */
    private fun drawNote(canvas: Canvas, area: RectF) {
        val text = note ?: return
        if (noteAge >= NOTE_SECONDS) {
            note = null
            return
        }
        val u = unit
        val fade = min(1f, (NOTE_SECONDS - noteAge) / 0.35f)
        val size = u * 1.9f
        val w = type.tightWidth(text, size) + u * 1.9f
        val left = area.left + u * 1.3f
        val top = area.top + u * 6.8f
        fill.color = Ink.alpha(Ink.SLATE, 0.92f * fade)
        canvas.drawRect(left, top, left + w, top + u * 3f, fill)
        fill.color = Ink.alpha(noteColor, fade)
        canvas.drawRect(left, top, left + u * 0.3f, top + u * 3f, fill)
        type.tight(canvas, text, left + u * 1.1f, top + u * 2.15f, size, Ink.alpha(Ink.HEADLAMP, fade))
    }

    private fun drawCountdown(canvas: Canvas, area: RectF, run: RunView) {
        val u = unit
        val y = area.top + area.height() * 0.36f + u * 4.2f
        if (run.phase == Phase.COUNTDOWN && loading) {
            type.tight(canvas, words.loading, area.centerX(), y - u * 3f, u * 3.6f, Ink.HEADLAMP, Paint.Align.CENTER)
        } else if (run.phase == Phase.COUNTDOWN) {
            val count = ceil(run.countdown).toInt().coerceAtLeast(1)
            type.tight(canvas, count.toString(), area.centerX(), y, u * 12f, Ink.HEADLAMP, Paint.Align.CENTER)
        } else if (goAge < GO_SECONDS && run.phase == Phase.RUNNING) {
            val fade = min(1f, (GO_SECONDS - goAge) / 0.25f)
            type.tight(canvas, words.go, area.centerX(), y, u * 12f, Ink.alpha(Ink.AMBER, fade), Paint.Align.CENTER)
        }
    }

    companion object {
        private const val LOW_TIME = 10f
        private const val NOTE_SECONDS = 2.2f
        private const val GO_SECONDS = 0.8f
        private const val PACE_SECONDS = 3.2f
        private const val MUD_BLOBS = 26f

        /** The pause button, shared with the navigator's screen. */
        fun drawPause(canvas: Canvas, rect: RectF, unit: Float, fill: Paint, line: Paint) {
            fill.color = Ink.alpha(Ink.ASPHALT, 0.62f)
            canvas.drawRect(rect, fill)
            line.color = Ink.alpha(Ink.HEADLAMP, 0.42f)
            line.strokeWidth = max(1.5f, unit * 0.09f)
            canvas.drawRect(rect, line)
            fill.color = Ink.HEADLAMP
            val w = rect.width()
            canvas.drawRect(rect.left + w * 0.3f, rect.top + w * 0.28f, rect.left + w * 0.43f, rect.bottom - w * 0.28f, fill)
            canvas.drawRect(rect.right - w * 0.43f, rect.top + w * 0.28f, rect.right - w * 0.3f, rect.bottom - w * 0.28f, fill)
        }
    }
}
