package com.pacenote.core.game

import com.pacenote.core.track.AnimalKind
import com.pacenote.core.track.Scenery
import com.pacenote.core.track.Side
import com.pacenote.core.track.SplitMix
import com.pacenote.core.track.Surface
import com.pacenote.core.track.Track
import com.pacenote.core.track.TrackBuilder
import kotlin.math.hypot

/**
 * Lays out a stage nobody wrote: straights, turns of every severity, linked pairs, surface
 * changes, slopes, narrows and the odd hazard, all drawn from the seed. A layout whose road
 * would cross itself is thrown away and the next one tried, so the same seed always ends up
 * with the same road on both devices.
 */
object RoadGenerator {
    const val LEGS = 3
    private const val LEG_LENGTH = 720f
    private val LEG_BONUS = floatArrayOf(80f, 80f)

    fun layout(seed: Long): TrackBuilder {
        for (attempt in 0 until 60) {
            val builder = attempt(seed + attempt * 7919L)
            if (!crosses(builder.build(seed))) return builder
        }
        // Nothing can cross on a road that only ever bends gently one way and back.
        return TrackBuilder("Wild Card", 4.8f).straight(400f).left(120f, 30f).straight(400f).right(120f, 30f)
            .checkpoint(80f).straight(400f).left(90f, 40f).straight(300f).checkpoint(80f).straight(500f).finish()
    }

    private fun attempt(seed: Long): TrackBuilder {
        val rng = SplitMix(seed)
        val b = TrackBuilder("Wild Card", 4.8f).surface(Surface.GRAVEL).scenery(Scenery.FIELDS)
        b.straight(160f)
        // Keep the net turn near zero so the road wanders instead of spiralling.
        var bend = 0f
        for (leg in 0 until LEGS) {
            val legEnd = b.laid + LEG_LENGTH
            b.surface(pick(rng, Surface.GRAVEL, Surface.GRAVEL, Surface.ASPHALT, Surface.MUD))
            b.scenery(pick(rng, Scenery.FIELDS, Scenery.FARM, Scenery.WOODS, Scenery.VILLAGE))
            b.slope((rng.nextInt(9) - 4).toFloat())
            b.width(if (rng.nextInt(4) == 0) 3.8f else 4.8f)
            while (b.laid < legEnd) {
                val radius = pick(rng, 14f, 20f, 28f, 36f, 50f, 70f, 100f, 140f)
                val angle = if (radius < 18f) 120f + rng.nextInt(60) else 30f + rng.nextInt(if (radius < 40f) 80 else 45)
                val side = when {
                    bend > 110f -> Side.LEFT
                    bend < -110f -> Side.RIGHT
                    rng.nextBoolean() -> Side.RIGHT
                    else -> Side.LEFT
                }
                b.turn(side, radius, angle.toFloat())
                bend += side.sign * angle
                // Sometimes the next corner follows straight on.
                if (rng.nextInt(4) == 0) {
                    val back = 25f + rng.nextInt(50)
                    b.turn(side.mirrored(), 22f + rng.nextInt(50), back)
                    bend -= side.sign * back
                }
                val run = 70f + rng.nextInt(170)
                when (rng.nextInt(7)) {
                    0 -> b.rock(ahead = run * 0.6f, lat = 2.4f)
                    1 -> b.animal(ahead = run * 0.6f, kind = pick(rng, AnimalKind.SHEEP, AnimalKind.COW, AnimalKind.DEER))
                    2 -> if (run > 110f) b.log(ahead = run * 0.6f, keep = Side.LEFT)
                    3 -> if (run > 120f) b.water(ahead = run * 0.5f, length = 22f)
                    else -> Unit
                }
                b.straight(run)
            }
            if (leg < LEGS - 1) b.checkpoint(LEG_BONUS[leg])
        }
        return b.straight(140f).finish()
    }

    /** True if two stretches of road far apart along the stage come close together on the ground. */
    fun crosses(track: Track): Boolean {
        val step = 10f
        val n = (track.length / step).toInt()
        for (i in 0 until n) {
            val ax = track.centerX(i * step)
            val ay = track.centerY(i * step)
            var j = i + 8
            while (j < n) {
                if (hypot(track.centerX(j * step) - ax, track.centerY(j * step) - ay) < CLEARANCE) return true
                j++
            }
        }
        return false
    }

    private const val CLEARANCE = 26f

    private fun <T> pick(rng: SplitMix, vararg options: T): T = options[rng.nextInt(options.size)]
}
