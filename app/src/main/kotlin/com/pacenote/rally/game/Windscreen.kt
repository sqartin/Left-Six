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
        drawCracks(canvas, glass, run.damage, u)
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

    /**
     * The damage, where the driver sees it: a star in the glass for every [CRACK_EVERY] percent,
     * each in a fixed place so the screen breaks up as the car does rather than flickering.
     */
    private fun drawCracks(canvas: Canvas, glass: RectF, damage: Float, u: Float) {
        val stars = (damage / CRACK_EVERY).toInt().coerceIn(0, MAX_CRACKS)
        if (stars == 0) return
        line.strokeWidth = kotlin.math.max(1f, u * 0.11f)
        for (k in 0 until stars) {
            val cx = glass.left + glass.width() * (0.18f + 0.64f * hash(k * 31 + 7))
            val cy = glass.top + glass.height() * (0.12f + 0.38f * hash(k * 43 + 19))
            val reach = u * (4f + 3f * hash(k * 11 + 3))
            line.color = Ink.alpha(0xFFFFFFFF.toInt(), 0.5f)
            for (r in 0 until RAYS) {
                val a = (r + 0.6f * hash(k * 97 + r * 13)) * (2f * Math.PI.toFloat() / RAYS)
                val len = reach * (0.45f + 0.55f * hash(k * 59 + r * 7 + 1))
                // Each ray kinks once on its way out.
                val mx = cx + cos(a) * len * 0.5f
                val my = cy + sin(a) * len * 0.5f
                val b = a + (hash(k * 71 + r * 5) - 0.5f) * 0.6f
                canvas.drawLine(cx, cy, mx, my, line)
                canvas.drawLine(mx, my, mx + cos(b) * len * 0.5f, my + sin(b) * len * 0.5f, line)
            }
            line.color = Ink.alpha(0xFFFFFFFF.toInt(), 0.3f)
            canvas.drawCircle(cx, cy, reach * 0.22f, line)
            fill.color = Ink.alpha(0xFFFFFFFF.toInt(), 0.55f)
            canvas.drawCircle(cx, cy, u * 0.25f, fill)
        }
    }

    private fun hash(n: Int): Float {
        var x = n * 374761393 + 668265263
        x = (x xor (x ushr 13)) * 1274126177
        return ((x xor (x ushr 16)) and 0xFFFF) / 65535f
    }

    private companion object {
        const val MUD_BLOBS = 26f
        const val CRACK_EVERY = 25f
        const val MAX_CRACKS = 3
        const val RAYS = 7
        const val MUD = 0xFF4A3B2A.toInt()
    }
}
