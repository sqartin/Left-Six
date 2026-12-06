package com.pacenote.rally.game

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.pacenote.core.game.Callout
import com.pacenote.core.game.Phase
import com.pacenote.core.game.Readout
import com.pacenote.core.game.RunView
import com.pacenote.core.input.NavigatorPad
import com.pacenote.core.input.NavigatorPad.Action
import com.pacenote.core.track.HazardType
import com.pacenote.core.track.NoteKind
import com.pacenote.core.track.PaceNote
import com.pacenote.core.track.Side
import com.pacenote.core.track.Track
import com.pacenote.core.view.Roadbook
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The navigator's desk: a strip map of the road ahead, the roadbook that spells it out note by
 * note, and the buttons that put a call on the driver's screen. This is the only place the whole
 * road is visible; the driver's screen never draws any of it.
 */
class NavigatorRenderer(private val type: Type, private val words: Words) {

    val pad = NavigatorPad()
    val pauseRect = RectF()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val path = Path()
    private val box = RectF()
    private val tulip = Tulip()

    private val map = RectF()
    private val book = RectF()
    private var unit = 1f
    private var headerBottom = 0f

    // Map projection, rebuilt every frame: track-up, centred on the road under the car.
    private var mapTrack: Track? = null
    private var mapHeading = 0f
    private var originX = 0f
    private var originY = 0f
    private var forwardX = 0f
    private var forwardY = 1f
    private var scale = 1f
    private var carX = 0f
    private var carY = 0f
    private var px = 0f
    private var py = 0f

    private var noteTexts: Array<String> = emptyArray()
    private var turnLabels: Array<String?> = emptyArray()
    private var clock = 0f
    private var tapped: Action? = null
    private var tapAge = 1f

    fun layout(area: RectF) {
        unit = min(area.height() / 36f, area.width() / 27f)
        val u = unit
        headerBottom = area.top + u * 5f
        pad.setRegion(area.left + u, area.bottom - u * 7f, area.right - u, area.bottom - u)
        val top = headerBottom + u * 0.9f
        val bottom = pad.top - u * 0.9f
        val mapW = (area.width() * 0.36f).coerceIn(u * 8.5f, u * 30f)
        map.set(area.left + u, top, area.left + u + mapW, bottom)
        book.set(map.right + u, top, area.right - u, bottom)
        val side = u * 3.6f
        pauseRect.set(area.right - u - side, area.top + u * 0.7f, area.right - u, area.top + u * 0.7f + side)
    }

    /** Lights the button up at once, before the call has made the round trip to the driver. */
    fun onTap(action: Action) {
        tapped = action
        tapAge = 0f
    }

    fun draw(canvas: Canvas, area: RectF, run: RunView, dt: Float, showPause: Boolean) {
        clock += dt
        tapAge += dt
        val track = run.track
        if (mapTrack !== track) {
            noteTexts = Array(track.notes.size) { track.notes[it].text }
            turnLabels = Array(track.notes.size) { turnLabel(track.notes[it]) }
        }
        fill.color = Ink.ASPHALT
        canvas.drawRect(area, fill)
        drawHeader(canvas, area, run, showPause)
        drawMap(canvas, run, dt)
        drawBook(canvas, run)
        drawButtons(canvas, run)
    }

    private fun turnLabel(note: PaceNote): String? = when (note.kind) {
        NoteKind.TURN -> (if (note.side == Side.LEFT) "L" else "R") + note.grade
        NoteKind.HAIRPIN -> words.hairpin
        else -> null
    }

    // --- header -------------------------------------------------------------------------------

    private fun drawHeader(canvas: Canvas, area: RectF, run: RunView, showPause: Boolean) {
        val u = unit
        val left = area.left + u * 1.2f
        val baseline = area.top + u * 3.9f
        val low = run.phase == Phase.RUNNING && run.timeLeft < 10f
        type.tight(canvas, Readout.clock(run.timeLeft), left, baseline, u * 3.4f, if (low) Ink.RED else Ink.HEADLAMP)

        type.tight(canvas, Readout.kmh(run.speed).toString(), left + u * 13f, baseline, u * 2.5f, Ink.HEADLAMP, Paint.Align.RIGHT)
        type.plain(canvas, words.kmh, left + u * 13.4f, baseline, u * 1.2f, Ink.DUST)

        type.plain(canvas, words.damage, left + u * 17f, baseline, u * 1.2f, Ink.DUST)
        val damageX = left + u * 17.5f + type.plainWidth(words.damage, u * 1.2f)
        val damage = run.damage.roundToInt()
        type.tight(canvas, "$damage%", damageX, baseline, u * 2f, if (damage >= 80) Ink.RED else Ink.HEADLAMP)

        if (showPause) DriverHud.drawPause(canvas, pauseRect, u, fill, line)

        // The rule under the header doubles as the stage progress bar.
        val x0 = area.left + u
        val w = area.width() - u * 2f
        val track = run.track
        fill.color = Ink.RULE
        canvas.drawRect(x0, headerBottom - u * 0.1f, x0 + w, headerBottom + u * 0.1f, fill)
        fill.color = Ink.HEADLAMP
        canvas.drawRect(x0, headerBottom - u * 0.1f, x0 + w * run.progress, headerBottom + u * 0.1f, fill)
        val span = track.finishS - track.startS
        for (i in track.checkpoints.indices) {
            val x = x0 + w * (track.checkpoints[i].s - track.startS) / span
            fill.color = if (i < run.checkpointsPassed) Ink.GREEN else Ink.DUST
            canvas.drawRect(x - u * 0.1f, headerBottom - u * 0.5f, x + u * 0.1f, headerBottom + u * 0.5f, fill)
        }
    }

    // --- strip map ----------------------------------------------------------------------------

    /** Projects a point in track space onto the map; the answer lands in [px], [py]. */
    private fun place(track: Track, s: Float, lat: Float) {
        // Lateral offsets are stretched so "left of the road" and "right of it" can be told apart.
        val dx = track.worldX(s, lat * LATERAL) - originX
        val dy = track.worldY(s, lat * LATERAL) - originY
        px = carX + (dx * forwardY - dy * forwardX) * scale
        py = carY - (dx * forwardX + dy * forwardY) * scale
    }

    private fun drawMap(canvas: Canvas, run: RunView, dt: Float) {
        val u = unit
        val track = run.track
        val aim = track.headingAt(min(track.length, run.carS + 10f))
        if (mapTrack !== track) {
            mapTrack = track
            mapHeading = aim
        } else {
            // Turning the map a little behind the road keeps hairpins from spinning it.
            mapHeading += (aim - mapHeading) * min(1f, dt * 4f)
        }
        forwardX = cos(mapHeading)
        forwardY = sin(mapHeading)
        originX = track.centerX(run.carS)
        originY = track.centerY(run.carS)
        scale = map.height() * 0.76f / LOOKAHEAD
        carX = map.centerX()
        carY = map.top + map.height() * 0.8f

        fill.color = Ink.SLATE
        canvas.drawRect(map, fill)
        canvas.save()
        canvas.clipRect(map)

        drawRings(canvas)
        val from = max(0f, run.carS - 90f)
        val to = min(track.length, run.carS + LOOKAHEAD * 1.7f)
        road(track, from, min(to, run.carS))
        fill.color = Ink.ROAD_BEHIND
        canvas.drawPath(path, fill)
        // The stretch the driver can see for themselves is drawn lighter than the rest.
        val sight = min(to, run.carS + run.stage.visibility)
        road(track, run.carS, sight)
        fill.color = Ink.ROAD_SEEN
        canvas.drawPath(path, fill)
        road(track, sight, to)
        fill.color = Ink.ROAD_AHEAD
        canvas.drawPath(path, fill)

        drawForks(canvas, track, from, to)
        drawLines(canvas, run, from, to)
        drawHazards(canvas, run, from, to)
        drawTurnLabels(canvas, run, from, to)
        if (run.phase != Phase.ENDED) drawSight(canvas, run)
        if (run.flareLeft > 0f) drawPulse(canvas)
        drawCar(canvas, run)

        canvas.restore()
        line.color = Ink.RULE
        line.strokeWidth = max(1f, u * 0.06f)
        canvas.drawRect(map, line)
    }

    /** Builds the outline of the road between two distances into [path]. */
    private fun road(track: Track, from: Float, to: Float) {
        path.rewind()
        if (to <= from) return
        var s = from
        var first = true
        while (true) {
            place(track, s, -track.halfWidthAt(s))
            if (first) path.moveTo(px, py) else path.lineTo(px, py)
            first = false
            if (s >= to) break
            s = min(to, s + MAP_STEP)
        }
        while (true) {
            place(track, s, track.halfWidthAt(s))
            path.lineTo(px, py)
            if (s <= from) break
            s = max(from, s - MAP_STEP)
        }
        path.close()
    }

    private fun drawRings(canvas: Canvas) {
        val u = unit
        line.color = Ink.RULE
        line.strokeWidth = max(1f, u * 0.05f)
        var metres = 100
        while (metres <= 300) {
            val r = metres * scale
            canvas.drawCircle(carX, carY, r, line)
            val dx = min(r * 0.72f, carX - map.left - u * 2.4f)
            val y = carY - sqrt(max(0f, r * r - dx * dx))
            type.plain(canvas, words.metres(metres), carX - dx, y - u * 0.35f, u * 1.05f, Ink.DUST, Paint.Align.CENTER)
            metres += 100
        }
    }

    private fun drawForks(canvas: Canvas, track: Track, from: Float, to: Float) {
        val u = unit
        for (fork in track.forks) {
            if (fork.end < from || fork.start > to) continue
            // Shade the branch that is shut.
            val shut = -fork.open.sign.toFloat()
            path.rewind()
            var s = fork.start + 14f
            place(track, s, shut * Track.MEDIAN_HALF_WIDTH)
            path.moveTo(px, py)
            while (s < fork.end) {
                s = min(fork.end, s + MAP_STEP)
                place(track, s, shut * Track.MEDIAN_HALF_WIDTH)
                path.lineTo(px, py)
            }
            while (s > fork.start + 14f) {
                place(track, s, shut * track.halfWidthAt(s))
                path.lineTo(px, py)
                s = max(fork.start + 14f, s - MAP_STEP)
            }
            place(track, s, shut * track.halfWidthAt(s))
            path.lineTo(px, py)
            path.close()
            fill.color = Ink.alpha(Ink.RED, 0.34f)
            canvas.drawPath(path, fill)

            // The median itself.
            path.rewind()
            s = fork.start
            place(track, s, 0f)
            path.moveTo(px, py)
            while (s < fork.end) {
                s = min(fork.end, s + MAP_STEP)
                place(track, s, 0f)
                path.lineTo(px, py)
            }
            line.color = Ink.SLATE
            line.strokeWidth = u * 0.28f
            canvas.drawPath(path, line)
        }
    }

    /** Water, checkpoints and the finish: things painted across the road. */
    private fun drawLines(canvas: Canvas, run: RunView, from: Float, to: Float) {
        val u = unit
        val track = run.track
        for (h in track.hazards) {
            if (h.startS > to) break
            if (h.type != HazardType.WATER || h.endS < from) continue
            path.rewind()
            place(track, h.startS, -h.halfWidth); path.moveTo(px, py)
            place(track, h.startS, h.halfWidth); path.lineTo(px, py)
            place(track, h.endS, h.halfWidth); path.lineTo(px, py)
            place(track, h.endS, -h.halfWidth); path.lineTo(px, py)
            path.close()
            fill.color = Ink.WATER_MAP
            canvas.drawPath(path, fill)
        }
        line.strokeWidth = u * 0.3f
        for (i in track.checkpoints.indices) {
            val s = track.checkpoints[i].s
            if (s < from || s > to) continue
            line.color = if (i < run.checkpointsPassed) Ink.RULE else Ink.GREEN
            across(canvas, track, s, 1.2f)
        }
        if (track.finishS in from..to) {
            line.color = Ink.HEADLAMP
            line.strokeWidth = u * 0.4f
            across(canvas, track, track.finishS, 1.2f)
            type.tight(canvas, words.finish, px + u * 0.7f, py + u * 0.5f, u * 1.5f, Ink.HEADLAMP)
        }
    }

    /** A straight line across the road at [s], overhanging each edge by [extra] metres. */
    private fun across(canvas: Canvas, track: Track, s: Float, extra: Float) {
        val hw = track.halfWidthAt(s) + extra
        place(track, s, -hw)
        val x = px
        val y = py
        place(track, s, hw)
        canvas.drawLine(x, y, px, py, line)
    }

    private fun drawHazards(canvas: Canvas, run: RunView, from: Float, to: Float) {
        val u = unit
        val track = run.track
        val lit = run.flareLeft > 0f
        for (h in track.hazards) {
            if (h.startS > to) break
            if (!h.type.solid || h.endS < from) continue
            val spent = run.isHazardHit(h.id)
            val color = when {
                spent -> Ink.RULE
                h.type == HazardType.ROADBLOCK -> Ink.RED
                else -> Ink.AMBER
            }
            if (h.type == HazardType.ROCK) {
                place(track, h.s, h.lat)
                fill.color = color
                canvas.drawCircle(px, py, u * 0.36f, fill)
            } else {
                place(track, h.s, h.lat - h.halfWidth)
                val x = px
                val y = py
                place(track, h.s, h.lat + h.halfWidth)
                line.color = color
                line.strokeWidth = u * 0.42f
                canvas.drawLine(x, y, px, py, line)
                px = (px + x) / 2f
                py = (py + y) / 2f
            }
            if (lit && !spent && h.s > run.carS && h.s < run.carS + FLARE_RANGE) {
                line.color = Ink.alpha(color, 0.5f + 0.5f * sin(clock * 9f))
                line.strokeWidth = u * 0.12f
                canvas.drawCircle(px, py, u * 0.85f, line)
            }
        }
    }

    private fun drawTurnLabels(canvas: Canvas, run: RunView, from: Float, to: Float) {
        val u = unit
        val track = run.track
        val notes = track.notes
        for (i in notes.indices) {
            val label = turnLabels[i] ?: continue
            val note = notes[i]
            val apex = note.s + note.length / 2f
            if (apex > to) break
            if (apex < from) continue
            // Hang the label off the outside of the bend, clear of the road.
            val outside = -note.side.sign * track.halfWidthAt(apex)
            place(track, apex, 0f)
            val mx = px
            val my = py
            place(track, apex, outside)
            val dx = px - mx
            val dy = py - my
            val len = max(0.001f, sqrt(dx * dx + dy * dy))
            val x = px + dx / len * u * 1.5f
            val y = py + dy / len * u * 1.3f + u * 0.55f
            val passed = apex < run.carS
            val ink = when {
                passed -> Ink.RULE
                note.demandsAction -> Ink.AMBER
                else -> Ink.HEADLAMP
            }
            type.tight(canvas, label, x, y, u * 1.7f, ink, Paint.Align.CENTER)
        }
    }

    /** Where the driver's view ends. Past this line the driver knows only what they are told. */
    private fun drawSight(canvas: Canvas, run: RunView) {
        val u = unit
        val track = run.track
        val s = run.carS + run.stage.visibility
        if (s >= track.length) return
        val hw = track.halfWidthAt(s) + 2.5f
        place(track, s, -hw)
        val x0 = px
        val y0 = py
        place(track, s, hw)
        line.color = Ink.HEADLAMP
        line.strokeWidth = max(1.5f, u * 0.09f)
        for (i in 0 until 5) {
            val a = i / 5f
            val b = a + 0.12f
            canvas.drawLine(x0 + (px - x0) * a, y0 + (py - y0) * a, x0 + (px - x0) * b, y0 + (py - y0) * b, line)
        }
        // Say what the line means wherever the words fit; on a narrow map the shading carries it.
        val size = u * 1.05f
        val room = type.plainWidth(words.sight, size) + u
        val right = max(x0, px)
        val left = min(x0, px)
        if (right + room < map.right) {
            type.plain(canvas, words.sight, right + u * 0.5f, (if (px > x0) py else y0) + u * 0.35f, size, Ink.HEADLAMP)
        } else if (left - room > map.left) {
            type.plain(canvas, words.sight, left - u * 0.5f, (if (px < x0) py else y0) + u * 0.35f, size, Ink.HEADLAMP, Paint.Align.RIGHT)
        }
    }

    private fun drawPulse(canvas: Canvas) {
        val u = unit
        val phase = (clock * 0.9f) % 1f
        line.color = Ink.alpha(Ink.AMBER, 1f - phase)
        line.strokeWidth = u * 0.14f
        canvas.drawCircle(carX, carY, phase * FLARE_RANGE * scale, line)
    }

    private fun drawCar(canvas: Canvas, run: RunView) {
        val u = unit
        val track = run.track
        place(track, run.carS, run.carLat)
        canvas.save()
        canvas.rotate(Math.toDegrees((mapHeading - track.headingAt(run.carS)).toDouble()).toFloat(), px, py)
        path.rewind()
        path.moveTo(px, py - u * 0.95f)
        path.lineTo(px + u * 0.6f, py + u * 0.6f)
        path.lineTo(px - u * 0.6f, py + u * 0.6f)
        path.close()
        fill.color = Ink.ASPHALT
        canvas.drawCircle(px, py, u * 1.05f, fill)
        fill.color = Ink.AMBER
        canvas.drawPath(path, fill)
        canvas.restore()
    }

    // --- roadbook -----------------------------------------------------------------------------

    private fun drawBook(canvas: Canvas, run: RunView) {
        val u = unit
        val notes = run.track.notes
        val wide = book.width() > u * 26f
        var index = Roadbook.firstAhead(run.track, run.carS)
        var top = book.top
        var row = 0
        while (index < notes.size) {
            val h = if (row == 0) u * 6.2f else u * 4.7f
            if (top + h > book.bottom + 1f) break
            drawRow(canvas, run, notes[index], noteTexts[index], row, top, h, wide)
            top += h
            fill.color = Ink.RULE
            canvas.drawRect(book.left, top - max(1f, u * 0.04f), book.right, top, fill)
            index++
            row++
        }
    }

    private fun drawRow(canvas: Canvas, run: RunView, note: PaceNote, text: String, row: Int, top: Float, h: Float, wide: Boolean) {
        val u = unit
        val first = row == 0
        val distance = note.s - run.carS
        val urgent = first && note.demandsAction && distance < URGENT_WITHIN
        val ink = when {
            urgent -> Ink.AMBER
            first -> Ink.HEADLAMP
            else -> Ink.mix(Ink.HEADLAMP, Ink.DUST, 0.3f + 0.2f * (row - 1))
        }
        val side = h - u * 0.9f
        val distanceText = Readout.distance(distance)
        val distanceInk = if (first) Ink.HEADLAMP else Ink.DUST

        if (wide) {
            // The classic roadbook page: distance, diagram, note.
            val column = u * 8f
            val baseline = top + h / 2f + (if (first) u else u * 0.75f)
            type.tight(canvas, distanceText, book.left + column - u, baseline, if (first) u * 2.8f else u * 2.1f, distanceInk, Paint.Align.RIGHT)
            box.set(book.left + column, top + u * 0.45f, book.left + column + side, top + u * 0.45f + side)
            tulip.draw(canvas, box, note, ink)
            val x = box.right + u * 1.2f
            fitted(canvas, text, x, baseline, if (first) u * 3.2f else u * 2.3f, book.right - x, ink)
        } else {
            box.set(book.left, top + u * 0.45f, book.left + side, top + u * 0.45f + side)
            tulip.draw(canvas, box, note, ink)
            val x = box.right + u * 0.9f
            type.tight(canvas, distanceText, x, top + h * 0.39f, if (first) u * 1.9f else u * 1.5f, distanceInk)
            fitted(canvas, text, x, top + h * 0.84f, if (first) u * 2.8f else u * 2.1f, book.right - x, ink)
        }
    }

    /** Draws [text] at [size], or smaller if that is what it takes to fit in [room]. */
    private fun fitted(canvas: Canvas, text: String, x: Float, baseline: Float, size: Float, room: Float, ink: Int) {
        val natural = type.tightWidth(text, size)
        val fit = if (natural > room) size * room / natural else size
        type.tight(canvas, text, x, baseline, fit, ink)
    }

    // --- callouts and the flare -----------------------------------------------------------------

    private fun drawButtons(canvas: Canvas, run: RunView) {
        val u = unit
        val inset = u * 0.2f
        val widest = type.tightWidth(words.callout(Callout.CAUTION), u * 2.3f)
        val room = pad.rightOf(Action.LEFT) - pad.leftOf(Action.LEFT) - inset * 2f - u * 1.2f
        val size = if (widest > room) u * 2.3f * room / widest else u * 2.3f
        val live = run.phase == Phase.RUNNING

        for (action in Action.entries) {
            val l = pad.leftOf(action) + inset
            val r = pad.rightOf(action) - inset
            val cx = (l + r) / 2f
            val mid = (pad.top + pad.bottom) / 2f
            val flare = action == Action.FLARE
            val recharging = flare && run.flareCooldown > 0f && run.flareLeft <= 0f
            val active = if (flare) run.flareLeft > 0f else run.callout?.ordinal == action.ordinal
            val urgent = action == Action.BRAKE

            fill.color = when {
                active && urgent -> Ink.RED
                active -> Ink.AMBER
                else -> Ink.SLATE
            }
            canvas.drawRect(l, pad.top, r, pad.bottom, fill)
            line.color = if (tapped == action && tapAge < TAP_SECONDS) Ink.HEADLAMP else if (active) fill.color else Ink.RULE
            line.strokeWidth = max(1.5f, u * 0.09f)
            canvas.drawRect(l, pad.top, r, pad.bottom, line)

            val ink = when {
                active && urgent -> Ink.HEADLAMP
                active -> Ink.ASPHALT
                recharging || !live -> Ink.DUST
                else -> Ink.HEADLAMP
            }
            val label = if (flare) words.flare else words.callout(Callout.entries[action.ordinal])
            if (recharging) {
                type.tight(canvas, label, cx, mid - u * 0.2f, size, ink, Paint.Align.CENTER)
                type.tight(canvas, words.flareWait(ceil(run.flareCooldown).toInt()), cx, mid + u * 1.9f, u * 1.5f, Ink.DUST, Paint.Align.CENTER)
            } else {
                type.tight(canvas, label, cx, mid + size * 0.34f, size, ink, Paint.Align.CENTER)
            }
        }
    }

    private companion object {
        /** Metres of road shown ahead of the car on the strip map. */
        const val LOOKAHEAD = 250f
        const val LATERAL = 1.8f
        const val MAP_STEP = 4f
        const val FLARE_RANGE = 170f
        const val URGENT_WITHIN = 150f
        const val TAP_SECONDS = 0.18f
    }
}
