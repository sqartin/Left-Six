package com.pacenote.rally.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import com.pacenote.core.game.Stage
import com.pacenote.core.game.Stages
import com.pacenote.core.track.Surface
import com.pacenote.core.track.Track

/**
 * A stage read from start to finish as one strip: what the road is made of along it, and where
 * its checkpoints fall. It is the roadbook's view of a stage, so it is how stages are told
 * apart here and how a run is read back at the finish.
 */
class StageProfile(
    /** Metres from start to finish. */
    val length: Float,
    /** Surface of each equal piece of the road, start to finish. */
    val pieces: Array<Surface>,
    /** Checkpoints as shares of the way, 0 to 1. */
    val checkpoints: FloatArray,
) {
    /** The surface that covers most of the road. */
    val mostly: Surface get() = pieces.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: Surface.GRAVEL

    companion object {
        private const val PIECES = 96
        private val cache = HashMap<Int, StageProfile?>()

        fun of(track: Track): StageProfile {
            val run = (track.finishS - track.startS).coerceAtLeast(1f)
            val pieces = Array(PIECES) { track.surfaceAt(track.startS + run * (it + 0.5f) / PIECES) }
            val cps = FloatArray(track.checkpoints.size) { ((track.checkpoints[it].s - track.startS) / run).coerceIn(0f, 1f) }
            return StageProfile(run, pieces, cps)
        }

        /** The stage's road as it is always driven; null for one laid out new every run. */
        fun of(stage: Stage): StageProfile? = synchronized(cache) {
            cache.getOrPut(stage.index) {
                if (!stage.sameRoadEveryRun) null else try {
                    of(stage.buildTrack(1L))
                } catch (_: RuntimeException) {
                    null
                }
            }
        }

        /** Builds every stage's profile, off the main thread, so the stage screen opens at once. */
        fun warm() {
            Thread({ for (s in Stages.all) of(s) }, "stage-profiles").apply { isDaemon = true }.start()
        }

        fun colour(surface: Surface): Int = when (surface) {
            Surface.ASPHALT -> 0xFF76808C.toInt()
            Surface.GRAVEL -> 0xFFB8925F.toInt()
            Surface.MUD -> 0xFF7A5434.toInt()
            Surface.WET -> 0xFF4F7189.toInt()
            Surface.SNOW -> 0xFFE3EAEE.toInt()
            Surface.GRASS -> 0xFF5E8A4E.toInt()
            Surface.FORD -> 0xFF3F86B0.toInt()
            Surface.ICE -> 0xFF9CC4DC.toInt()
        }
    }
}

/**
 * Draws a [StageProfile]: the surfaces as a coloured band, checkpoints as ticks through it, and
 * with [progress] below 1 the part not reached dimmed. Without a profile it draws a dashed band:
 * a road nobody knows yet.
 */
class RoadStrip(c: Context) : View(c) {
    var profile: StageProfile? = null
        set(value) {
            field = value
            invalidate()
        }
    var progress = 1f
        set(value) {
            field = value
            invalidate()
        }
    /** Colour of the checkpoint ticks and the reached marker. */
    var tick = 0xFFF3EBDD.toInt()
        set(value) {
            field = value
            invalidate()
        }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val band = h * 0.5f
        val top = (h - band) / 2f
        val p = profile
        if (p == null) {
            paint.color = 0x55F3EBDD
            val dash = band * 2.2f
            var x = 0f
            while (x < w) {
                canvas.drawRect(x, top, (x + dash).coerceAtMost(w), top + band, paint)
                x += dash * 1.8f
            }
            return
        }
        val n = p.pieces.size
        for (i in 0 until n) {
            paint.color = StageProfile.colour(p.pieces[i])
            canvas.drawRect(w * i / n, top, w * (i + 1) / n + 0.5f, top + band, paint)
        }
        if (progress < 1f) {
            paint.color = 0xB3000000.toInt()
            canvas.drawRect(w * progress.coerceIn(0f, 1f), top, w, top + band, paint)
            paint.color = tick
            val x = w * progress.coerceIn(0f, 1f)
            canvas.drawRect(x - h * 0.08f, 0f, x + h * 0.08f, h, paint)
        }
        paint.color = tick
        val half = (h * 0.07f).coerceAtLeast(1.5f)
        for (cp in p.checkpoints) {
            val x = w * cp
            canvas.drawRect(x - half, 0f, x + half, h, paint)
        }
        // The finish line.
        canvas.drawRect(w - half * 2f, 0f, w, h, paint)
    }
}
