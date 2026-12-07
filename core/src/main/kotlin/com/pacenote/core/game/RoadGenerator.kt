package com.pacenote.core.game

import com.pacenote.core.track.AnimalKind
import com.pacenote.core.track.Scenery
import com.pacenote.core.track.Side
import com.pacenote.core.track.SplitMix
import com.pacenote.core.track.Surface
import com.pacenote.core.track.Track
import com.pacenote.core.track.TrackBuilder
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.min

/**
 * Lays out a stage nobody wrote, the way rally roads run: fast stretches broken by square
 * junctions, hairpins, chicanes ("left 3 into right 3"), corners that tighten, crests and short
 * straights between, with surface changes, slopes, narrows and the odd hazard, all drawn from
 * the seed. Each leg is dealt the same hand of corner figures in a seeded order, so every road is
 * different but none is much harder than another. A layout whose road would cross itself is
 * thrown away and the next one tried, so the same seed always ends up with the same road on both
 * devices.
 */
object RoadGenerator {
    const val LEGS = 3
    private val LEG_BONUS = floatArrayOf(80f, 80f)

    /** The corner figures a leg is made of. */
    private enum class Figure { HAIRPIN, SQUARE, CHICANE, TIGHTENS, MEDIUM, FAST }

    /** One leg's hand: every leg gets these, shuffled, and ends when they are laid. */
    private val HAND = listOf(Figure.HAIRPIN, Figure.SQUARE, Figure.CHICANE, Figure.TIGHTENS, Figure.MEDIUM, Figure.FAST)

    fun layout(seed: Long): TrackBuilder {
        for (attempt in 0 until 80) {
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
            b.surface(pick(rng, Surface.GRAVEL, Surface.GRAVEL, Surface.ASPHALT, Surface.MUD))
            b.scenery(pick(rng, Scenery.FIELDS, Scenery.FARM, Scenery.WOODS, Scenery.VILLAGE))
            b.slope((rng.nextInt(9) - 4).toFloat())
            b.width(if (rng.nextInt(4) == 0) 3.8f else 4.8f)
            for (figure in shuffled(rng, HAND)) {
                // Turn back towards where the road set out once it has wandered far enough one way.
                val side = when {
                    bend > 100f -> Side.LEFT
                    bend < -100f -> Side.RIGHT
                    rng.nextBoolean() -> Side.RIGHT
                    else -> Side.LEFT
                }
                if (rng.nextInt(5) == 0) b.crest(ahead = -40f, length = 55f, height = 1.6f + rng.nextInt(10) * 0.1f)
                bend += side.sign * when (figure) {
                    Figure.HAIRPIN -> {
                        val angle = 145f + rng.nextInt(26)
                        b.turn(side, 12f + rng.nextInt(4), angle)
                        angle
                    }
                    Figure.SQUARE -> {
                        val angle = 82f + rng.nextInt(14)
                        b.turn(side, 10f + rng.nextInt(5), angle)
                        angle
                    }
                    Figure.CHICANE -> {
                        val radius = 24f + rng.nextInt(16)
                        val angle = 35f + rng.nextInt(25)
                        b.chicane(side, radius, angle, gap = rng.nextInt(3) * 6f)
                        0f
                    }
                    Figure.TIGHTENS -> {
                        val open = 30f + rng.nextInt(20)
                        val tight = 40f + rng.nextInt(40)
                        b.tightening(side, 50f + rng.nextInt(30), open, 17f + rng.nextInt(9), tight)
                        open + tight
                    }
                    Figure.MEDIUM -> {
                        val angle = 40f + rng.nextInt(60)
                        b.turn(side, 26f + rng.nextInt(30), angle)
                        angle
                    }
                    Figure.FAST -> {
                        val angle = 20f + rng.nextInt(30)
                        b.turn(side, 65f + rng.nextInt(80), angle)
                        angle
                    }
                }
                // Short straights between the slow corners, longer ones to wind up on.
                val run = if (figure == Figure.FAST) 80f + rng.nextInt(110) else 30f + rng.nextInt(80)
                if (run >= 70f) {
                    when (rng.nextInt(7)) {
                        0 -> b.rock(ahead = run * 0.6f, lat = 2.4f)
                        1 -> b.animal(ahead = run * 0.6f, kind = pick(rng, AnimalKind.SHEEP, AnimalKind.COW, AnimalKind.DEER))
                        2 -> if (run > 110f) b.log(ahead = run * 0.6f, keep = Side.LEFT)
                        3 -> if (run > 120f) b.water(ahead = run * 0.5f, length = 22f)
                        else -> Unit
                    }
                }
                b.straight(run)
            }
            if (leg < LEGS - 1) b.checkpoint(LEG_BONUS[leg])
        }
        return b.straight(140f).finish()
    }

    private fun <T> shuffled(rng: SplitMix, items: List<T>): List<T> {
        val out = items.toMutableList()
        for (i in out.lastIndex downTo 1) {
            val j = rng.nextInt(i + 1)
            val t = out[i]; out[i] = out[j]; out[j] = t
        }
        return out
    }

    /** True if two stretches of road far apart along the stage come close together on the ground. */
    fun crosses(track: Track): Boolean {
        val step = 10f
        // Up to and including the very end of the run-off.
        val n = ceil(track.length / step).toInt() + 1
        fun at(i: Int) = min(i * step, track.length)
        for (i in 0 until n) {
            val ax = track.centerX(at(i))
            val ay = track.centerY(at(i))
            var j = i + 8
            while (j < n) {
                if (hypot(track.centerX(at(j)) - ax, track.centerY(at(j)) - ay) < CLEARANCE) return true
                j++
            }
        }
        return false
    }

    private const val CLEARANCE = 26f

    private fun <T> pick(rng: SplitMix, vararg options: T): T = options[rng.nextInt(options.size)]
}
