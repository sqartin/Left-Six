package com.pacenote.render

import com.pacenote.core.game.Weather
import com.pacenote.core.track.Surface
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Dust, clods and spray thrown up by the rear wheels, and the rain or snow in the air around
 * the camera. A fixed pool, simulated on the CPU and written into an [FxBatch] each frame.
 */
internal class Particles {
    private val px = FloatArray(MAX); private val py = FloatArray(MAX); private val pz = FloatArray(MAX)
    private val vx = FloatArray(MAX); private val vy = FloatArray(MAX); private val vz = FloatArray(MAX)
    private val life = FloatArray(MAX); private val span = FloatArray(MAX)
    private val size = FloatArray(MAX); private val grow = FloatArray(MAX); private val gravity = FloatArray(MAX)
    private val cr = FloatArray(MAX); private val cg = FloatArray(MAX); private val cb = FloatArray(MAX); private val ca = FloatArray(MAX)
    private var next = 0
    private var debt = 0f
    private var seed = 1
    private var fall = 0f
    private var drift = 0f

    var alive = 0; private set

    fun clear() {
        life.fill(0f)
        debt = 0f
    }

    private fun rnd(): Float {
        seed += 0x6D2B79F5
        return M.unit(M.hash(seed))
    }

    /**
     * Advances the pool and emits from the rear wheels. ([rlx], [rly]) and ([rrx], [rry]) are
     * the rear wheels' contact points and [groundZ] the ground under them.
     */
    fun update(f: FrameState, rlx: Float, rly: Float, rrx: Float, rry: Float, groundZ: Float, dt: Float) {
        var n = 0
        for (i in 0 until MAX) {
            if (life[i] <= 0f) continue
            life[i] -= dt
            vz[i] -= gravity[i] * dt
            val damp = 1f - min(1f, dt * 1.6f)
            vx[i] *= damp; vy[i] *= damp
            // Smoke and dust float: their climb dies away too.
            if (gravity[i] < 0f) vz[i] *= damp
            px[i] += vx[i] * dt; py[i] += vy[i] * dt; pz[i] += vz[i] * dt
            if (pz[i] < groundZ - 0.3f) life[i] = 0f
            size[i] += grow[i] * dt
            if (life[i] > 0f) n++
        }
        alive = n

        val slide = max(f.slip, f.wheelspin).coerceIn(0f, 1f)
        val surface = if (f.inWater) Surface.FORD else f.surface
        val loose = surface == Surface.GRAVEL || surface == Surface.MUD || surface == Surface.SNOW || surface == Surface.GRASS
        val moving = M.clamp01(f.speed / 12f)
        val rate = when {
            surface == Surface.FORD -> 110f * moving
            surface == Surface.GRAVEL -> (16f + 80f * slide) * max(moving, slide)
            loose -> (10f + 80f * slide) * max(moving, slide)
            surface == Surface.WET -> (16f + 40f * slide) * moving
            else -> 55f * max(0f, slide - 0.35f)
        }
        debt = min(debt + rate * dt, 24f)
        val fx = cos(f.heading); val fy = sin(f.heading)
        while (debt >= 1f) {
            debt -= 1f
            val i = next
            next = (next + 1) % MAX
            val left = rnd() < 0.5f
            px[i] = (if (left) rlx else rrx) + (rnd() - 0.5f) * 0.3f
            py[i] = (if (left) rly else rry) + (rnd() - 0.5f) * 0.3f
            pz[i] = groundZ + 0.1f
            // Thrown back from the tyre, and carried along a little with the car.
            val back = 1.5f + 5f * slide + f.speed * 0.08f
            val side = (rnd() - 0.5f) * 3f
            vx[i] = -fx * back + -fy * side + fx * f.speed * 0.25f
            vy[i] = -fy * back + fx * side + fy * f.speed * 0.25f
            when (surface) {
                Surface.MUD -> {
                    // Clods: small, dark, thrown high, fall fast.
                    vz[i] = 2.5f + rnd() * 4f; gravity[i] = 9.8f
                    size[i] = 0.07f + rnd() * 0.09f; grow[i] = 0f; span[i] = 0.9f
                    cr[i] = 0.33f; cg[i] = 0.23f; cb[i] = 0.14f; ca[i] = 0.95f
                }
                Surface.FORD -> {
                    vz[i] = 3f + rnd() * 4.5f; gravity[i] = 9.8f
                    vx[i] += -fy * side * 1.5f; vy[i] += fx * side * 1.5f
                    size[i] = 0.25f + rnd() * 0.3f; grow[i] = 1.2f; span[i] = 0.8f
                    cr[i] = 0.82f; cg[i] = 0.88f; cb[i] = 0.92f; ca[i] = 0.5f
                }
                Surface.WET -> {
                    vz[i] = 1f + rnd() * 1.5f; gravity[i] = 2f
                    size[i] = 0.3f; grow[i] = 1.8f; span[i] = 0.7f
                    cr[i] = 0.78f; cg[i] = 0.82f; cb[i] = 0.86f; ca[i] = 0.22f
                }
                Surface.SNOW -> {
                    vz[i] = 1.2f + rnd() * 2f; gravity[i] = 3f
                    size[i] = 0.3f; grow[i] = 1.6f; span[i] = 0.9f + rnd() * 0.4f
                    cr[i] = 0.96f; cg[i] = 0.97f; cb[i] = 1f; ca[i] = 0.5f
                }
                Surface.GRASS -> {
                    vz[i] = 1.5f + rnd() * 2.5f; gravity[i] = 5f
                    size[i] = 0.2f; grow[i] = 0.9f; span[i] = 0.8f
                    cr[i] = 0.42f; cg[i] = 0.40f; cb[i] = 0.24f; ca[i] = 0.55f
                }
                Surface.GRAVEL -> {
                    // A plume: thrown low, then hanging and spreading in the air behind the car.
                    vz[i] = 0.6f + rnd() * 1.4f; gravity[i] = -0.12f
                    size[i] = 0.3f + rnd() * 0.2f; grow[i] = 2.0f + rnd() * 0.8f; span[i] = 1.6f + rnd() * 1.6f
                    val tone = 0.92f + rnd() * 0.12f
                    cr[i] = 0.86f * tone; cg[i] = 0.80f * tone; cb[i] = 0.68f * tone; ca[i] = 0.34f + rnd() * 0.12f
                }
                else -> {
                    // Tyre smoke on dry tarmac.
                    vz[i] = 0.6f + rnd(); gravity[i] = -0.4f
                    size[i] = 0.3f; grow[i] = 1.5f; span[i] = 1.1f
                    cr[i] = 0.85f; cg[i] = 0.85f; cb[i] = 0.85f; ca[i] = 0.25f
                }
            }
            life[i] = span[i]
        }
    }

    fun emitTo(batch: FxBatch, camX: Float, camY: Float, camZ: Float) {
        for (i in 0 until MAX) {
            if (life[i] <= 0f) continue
            val t = life[i] / span[i]
            // Fade in fast, out slowly.
            val a = ca[i] * min(1f, (1f - t) * 8f) * min(1f, t * 1.6f)
            batch.billboard(px[i] - camX, py[i] - camY, pz[i] - camZ, size[i], FxBatch.PUFF, cr[i], cg[i], cb[i], a)
        }
    }

    /**
     * Rain or snow in a box around a point [ahead] metres in front of the camera. Positions are
     * fixed in the world and wrap around the box, so driving through it looks like driving
     * through weather rather than dragging it along. ([cvx], [cvy]) is the camera's velocity:
     * rain streaks lean back the faster you go.
     */
    fun weather(
        batch: FxBatch, weather: Weather, amount: Float, camX: Float, camY: Float, camZ: Float,
        fwdX: Float, fwdY: Float, cvx: Float, cvy: Float, dt: Float,
    ) {
        if (weather != Weather.RAIN && weather != Weather.SNOW) return
        val rain = weather == Weather.RAIN
        val box = if (rain) 26f else 20f
        val count = ((if (rain) RAIN_COUNT else SNOW_COUNT) * amount).toInt()
        fall = (fall + (if (rain) 15f else 1.5f) * dt) % box
        drift = (drift + dt) % 1000f
        val ox = fwdX * box * 0.36f; val oy = fwdY * box * 0.36f
        // Camera position inside the repeating box.
        val mx = camX + ox - floor((camX + ox) / box) * box
        val my = camY + oy - floor((camY + oy) / box) * box
        val mz = camZ - floor(camZ / box) * box
        val exposure = 0.028f
        for (i in 0 until count) {
            val h = M.hash(i * 3 + 11)
            var x = M.unit(h) * box - mx
            var y = M.unit(M.hash(h)) * box - my
            var z = M.unit(M.hash(h + 77)) * box - fall - mz
            if (!rain) {
                x += sin(drift * 0.9f + i) * 0.4f
                y += cos(drift * 0.7f + i * 1.7f) * 0.4f
            }
            x -= floor(x / box + 0.5f) * box
            y -= floor(y / box + 0.5f) * box
            z -= floor(z / box + 0.5f) * box
            x += ox; y += oy
            if (rain) {
                batch.streak(x, y, z, -cvx * exposure, -cvy * exposure, -15f * exposure, 0.014f, FxBatch.STREAK, 0.82f, 0.86f, 0.95f, 0.5f)
            } else {
                batch.billboard(x, y, z, 0.035f + 0.02f * M.unit(M.hash(h + 5)), FxBatch.PUFF, 1f, 1f, 1f, 0.9f)
            }
        }
    }

    companion object {
        const val MAX = 440
        const val RAIN_COUNT = 420
        const val SNOW_COUNT = 520
    }
}
