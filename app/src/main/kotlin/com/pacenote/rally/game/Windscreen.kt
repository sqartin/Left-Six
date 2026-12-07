package com.pacenote.rally.game

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import com.pacenote.core.game.RunView
import kotlin.math.cos
import kotlin.math.sin

/**
 * Mud and rain on the windscreen, and the wipers clearing it, drawn over the view of the road
 * from either front seat. Sizes hang off the caller's unit.
 */
class Windscreen {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var wiperPhase = 0f

    /** Draws the glass over [glass]; [dt] moves the wipers while they run. */
    fun draw(canvas: Canvas, glass: RectF, run: RunView, unit: Float, dt: Float) {
        if (!run.paused && run.wipers) wiperPhase += dt * 2.2f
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
            fill.color = Ink.alpha(MUD, 0.96f)
            for (i in 0 until blobs) {
                val x = glass.left + glass.width() * hash(i * 17 + 3)
                val y = glass.top + glass.height() * (0.05f + 0.7f * hash(i * 29 + 11))
                val r = u * (2.2f + 4.6f * hash(i * 5 + 2))
                canvas.drawCircle(x, y, r, fill)
                canvas.drawCircle(x + r * 0.7f, y + r * 0.9f, r * 0.55f, fill)
            }
            fill.color = Ink.alpha(MUD, run.mud * 0.55f)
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

    private companion object {
        const val MUD_BLOBS = 26f
        const val MUD = 0xFF4A3B2A.toInt()
    }
}
