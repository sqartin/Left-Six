package com.pacenote.rally.game

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.pacenote.core.track.NoteKind
import com.pacenote.core.track.PaceNote
import com.pacenote.core.track.Side
import kotlin.math.cos
import kotlin.math.sin

/**
 * Tulip diagrams: the little pictograms a rally roadbook uses, one per note, so the navigator
 * can read the road from its shape before reading the words. Travel is always up the box.
 */
class Tulip {
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val path = Path()

    private var left = 0f
    private var top = 0f
    private var size = 1f

    fun draw(canvas: Canvas, box: RectF, note: PaceNote, ink: Int) {
        left = box.left
        top = box.top
        size = box.width()
        fill.color = Ink.ASPHALT
        canvas.drawRect(box, fill)
        stroke.color = Ink.RULE
        stroke.strokeWidth = (size * 0.025f).coerceAtLeast(1f)
        canvas.drawRect(box, stroke)

        when (note.kind) {
            NoteKind.TURN -> turn(canvas, note, ink)
            NoteKind.HAIRPIN -> hairpin(canvas, note, ink)
            NoteKind.ROCK -> rock(canvas, note)
            NoteKind.LOG -> log(canvas, note, ink)
            NoteKind.GATE -> gate(canvas, note, ink)
            NoteKind.WATER -> water(canvas)
            NoteKind.FORK -> fork(canvas, note, ink)
            NoteKind.CHECKPOINT -> checkpoint(canvas)
            NoteKind.FINISH -> finish(canvas)
            NoteKind.NARROW -> narrow(canvas, ink)
            NoteKind.SURFACE -> surface(canvas)
            NoteKind.ANIMALS -> animals(canvas)
        }
    }

    private fun x(t: Float) = left + size * t
    private fun y(t: Float) = top + size * t

    private fun route(color: Int) {
        stroke.color = color
        stroke.strokeWidth = size * 0.085f
    }

    private fun turn(canvas: Canvas, note: PaceNote, ink: Int) {
        val dir = note.side.sign.toFloat()
        val angle = Math.toRadians(note.angleDeg.coerceIn(22f, 135f).toDouble()).toFloat()
        // Start off-centre so the exit has room to swing across the box.
        val x0 = 0.5f - dir * 0.14f
        val ex = x0 + dir * sin(angle) * 0.36f
        val ey = 0.52f - cos(angle) * 0.36f
        route(ink)
        path.rewind()
        path.moveTo(x(x0), y(0.84f))
        path.lineTo(x(x0), y(0.52f))
        path.lineTo(x(ex), y(ey))
        canvas.drawPath(path, stroke)
        startDot(canvas, x0, 0.84f, ink)
        head(canvas, ex, ey, dir * sin(angle), -cos(angle), ink)
    }

    private fun hairpin(canvas: Canvas, note: PaceNote, ink: Int) {
        val dir = note.side.sign.toFloat()
        val x0 = 0.5f - dir * 0.17f
        val x1 = 0.5f + dir * 0.17f
        route(ink)
        path.rewind()
        path.moveTo(x(x0), y(0.84f))
        path.lineTo(x(x0), y(0.42f))
        path.cubicTo(x(x0), y(0.14f), x(x1), y(0.14f), x(x1), y(0.42f))
        path.lineTo(x(x1), y(0.6f))
        canvas.drawPath(path, stroke)
        startDot(canvas, x0, 0.84f, ink)
        head(canvas, x1, 0.6f, 0f, 1f, ink)
    }

    private fun rock(canvas: Canvas, note: PaceNote) {
        edges(canvas)
        val cx = 0.5f + note.side.sign * 0.17f
        path.rewind()
        path.moveTo(x(cx - 0.13f), y(0.6f))
        path.lineTo(x(cx - 0.09f), y(0.44f))
        path.lineTo(x(cx + 0.02f), y(0.38f))
        path.lineTo(x(cx + 0.12f), y(0.47f))
        path.lineTo(x(cx + 0.13f), y(0.6f))
        path.close()
        fill.color = Ink.AMBER
        canvas.drawPath(path, fill)
    }

    private fun log(canvas: Canvas, note: PaceNote, ink: Int) {
        edges(canvas)
        val keep = note.side.sign.toFloat()
        // The log lies from the far edge across most of the road; the kept side stays clear.
        val from = 0.5f - keep * 0.3f
        val to = from + keep * 0.37f
        fill.color = Ink.AMBER
        canvas.drawRect(x(minOf(from, to)), y(0.42f), x(maxOf(from, to)), y(0.54f), fill)
        through(canvas, 0.5f + keep * 0.19f, ink)
    }

    private fun gate(canvas: Canvas, note: PaceNote, ink: Int) {
        edges(canvas)
        val open = 0.5f + note.side.sign * 0.15f
        fill.color = Ink.AMBER
        canvas.drawRect(x(0.2f), y(0.42f), x(open - 0.1f), y(0.54f), fill)
        canvas.drawRect(x(open + 0.1f), y(0.42f), x(0.8f), y(0.54f), fill)
        through(canvas, open, ink)
    }

    private fun water(canvas: Canvas) {
        edges(canvas)
        stroke.color = Ink.WATER_MAP
        stroke.strokeWidth = size * 0.055f
        for (row in 0..2) {
            val base = 0.38f + row * 0.12f
            path.rewind()
            path.moveTo(x(0.24f), y(base))
            for (i in 1..4) path.lineTo(x(0.24f + i * 0.13f), y(base + if (i % 2 == 1) -0.05f else 0f))
            canvas.drawPath(path, stroke)
        }
    }

    private fun fork(canvas: Canvas, note: PaceNote, ink: Int) {
        val open = note.side.sign.toFloat()
        // The closed branch: shorter, dim, and capped with a red bar.
        route(Ink.DUST)
        canvas.drawLine(x(0.5f), y(0.56f), x(0.5f - open * 0.2f), y(0.3f), stroke)
        stroke.color = Ink.RED
        canvas.drawLine(x(0.5f - open * 0.31f), y(0.26f), x(0.5f - open * 0.11f), y(0.26f), stroke)

        route(ink)
        path.rewind()
        path.moveTo(x(0.5f), y(0.84f))
        path.lineTo(x(0.5f), y(0.56f))
        path.lineTo(x(0.5f + open * 0.22f), y(0.26f))
        canvas.drawPath(path, stroke)
        startDot(canvas, 0.5f, 0.84f, ink)
        head(canvas, 0.5f + open * 0.22f, 0.26f, open * 0.59f, -0.81f, ink)
    }

    private fun checkpoint(canvas: Canvas) {
        edges(canvas)
        fill.color = Ink.GREEN
        canvas.drawRect(x(0.14f), y(0.44f), x(0.86f), y(0.54f), fill)
    }

    private fun finish(canvas: Canvas) {
        edges(canvas)
        val cell = 0.11f
        for (row in 0..1) for (col in 0..5) {
            fill.color = if ((row + col) % 2 == 0) Ink.HEADLAMP else Ink.RULE
            canvas.drawRect(x(0.17f + col * cell), y(0.39f + row * cell), x(0.17f + (col + 1) * cell), y(0.39f + (row + 1) * cell), fill)
        }
    }

    private fun narrow(canvas: Canvas, ink: Int) {
        stroke.color = Ink.DUST
        stroke.strokeWidth = (size * 0.03f).coerceAtLeast(1f)
        for (side in intArrayOf(-1, 1)) {
            path.rewind()
            path.moveTo(x(0.5f + side * 0.32f), y(0.86f))
            path.lineTo(x(0.5f + side * 0.32f), y(0.6f))
            path.lineTo(x(0.5f + side * 0.15f), y(0.42f))
            path.lineTo(x(0.5f + side * 0.15f), y(0.14f))
            canvas.drawPath(path, stroke)
        }
        through(canvas, 0.5f, ink)
    }

    private fun surface(canvas: Canvas) {
        edges(canvas)
        fill.color = Ink.DUST
        for (row in 0..2) for (col in 0..2) {
            canvas.drawCircle(x(0.34f + col * 0.16f + (row % 2) * 0.05f), y(0.24f + row * 0.13f), size * 0.03f, fill)
        }
        stroke.color = Ink.AMBER
        stroke.strokeWidth = size * 0.05f
        canvas.drawLine(x(0.2f), y(0.6f), x(0.8f), y(0.6f), stroke)
    }

    private fun animals(canvas: Canvas) {
        edges(canvas)
        fill.color = Ink.AMBER
        // A body, a head and four legs.
        canvas.drawRect(x(0.34f), y(0.4f), x(0.62f), y(0.56f), fill)
        canvas.drawRect(x(0.6f), y(0.33f), x(0.7f), y(0.46f), fill)
        for (leg in floatArrayOf(0.36f, 0.43f, 0.53f, 0.59f)) canvas.drawRect(x(leg), y(0.56f), x(leg + 0.03f), y(0.68f), fill)
    }

    /** The two edges of the road, for notes about something lying on it. */
    private fun edges(canvas: Canvas) {
        stroke.color = Ink.DUST
        stroke.strokeWidth = (size * 0.03f).coerceAtLeast(1f)
        canvas.drawLine(x(0.2f), y(0.14f), x(0.2f), y(0.86f), stroke)
        canvas.drawLine(x(0.8f), y(0.14f), x(0.8f), y(0.86f), stroke)
    }

    /** A straight run up the box at [at], for "go through here". */
    private fun through(canvas: Canvas, at: Float, ink: Int) {
        stroke.color = ink
        stroke.strokeWidth = size * 0.06f
        canvas.drawLine(x(at), y(0.84f), x(at), y(0.28f), stroke)
        head(canvas, at, 0.28f, 0f, -1f, ink, 0.1f)
    }

    private fun startDot(canvas: Canvas, at: Float, down: Float, ink: Int) {
        fill.color = ink
        canvas.drawCircle(x(at), y(down), size * 0.07f, fill)
    }

    /** An arrowhead at ([hx], [hy]) pointing along ([dx], [dy]). */
    private fun head(canvas: Canvas, hx: Float, hy: Float, dx: Float, dy: Float, ink: Int, reach: Float = 0.13f) {
        path.rewind()
        path.moveTo(x(hx + dx * reach), y(hy + dy * reach))
        path.lineTo(x(hx - dy * reach * 0.8f), y(hy + dx * reach * 0.8f))
        path.lineTo(x(hx + dy * reach * 0.8f), y(hy - dx * reach * 0.8f))
        path.close()
        fill.color = ink
        canvas.drawPath(path, fill)
    }
}
