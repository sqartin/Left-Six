package com.pacenote.core

import com.pacenote.core.game.Difficulty
import com.pacenote.core.game.Environment
import com.pacenote.core.game.Garage
import com.pacenote.core.game.Medal
import com.pacenote.core.game.Outcome
import com.pacenote.core.game.Stage
import com.pacenote.core.game.StageRun
import com.pacenote.core.game.Stages
import com.pacenote.core.game.Weather
import com.pacenote.core.nav.PaceNotes
import com.pacenote.core.support.CrewBot
import com.pacenote.core.track.Edge
import com.pacenote.core.track.HazardType
import com.pacenote.core.track.NoteKind
import com.pacenote.core.track.Side
import com.pacenote.core.track.Surface
import com.pacenote.core.track.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The five stages added after the first four: each built for its own kind of driving, each with
 * the notes to drive it by, and each with a clock and medal times taken from the bot crew.
 */
class NewStagesTest {

    private fun stage(name: String): Stage = Stages.all.single { it.name == name }

    private val moor = stage("Skylark Moor")
    private val gorge = stage("Rustwall Gorge")
    private val frost = stage("Frostmere")
    private val coast = stage("Gullscar Point")
    private val haul = stage("The Long Haul")
    private val added = listOf(moor, gorge, frost, coast, haul)

    private fun corners(track: Track) = track.notes.filter { PaceNotes.isCorner(it) }

    /** Metres of the stage, between start and finish, for which [test] holds, sampled every 5 m. */
    private fun metres(track: Track, test: (Float) -> Boolean): Float {
        var s = track.startS
        var n = 0f
        while (s < track.finishS) { if (test(s)) n += 5f; s += 5f }
        return n
    }

    @Test
    fun `they come after the first four, each in its own place, at the difficulty it was built for`() {
        assertEquals(listOf(4, 5, 6, 7, 8), added.map { it.index })
        assertEquals(
            listOf(Environment.MOOR, Environment.GORGE, Environment.SNOWFIELD, Environment.COAST, Environment.MOOR),
            added.map { it.environment },
        )
        assertEquals(
            listOf(Difficulty.MEDIUM, Difficulty.VERY_HARD, Difficulty.HARD, Difficulty.HARD, Difficulty.VERY_HARD),
            added.map { it.difficulty },
        )
    }

    @Test
    fun `each is as long as it was laid out to be`() {
        val lengths = mapOf(moor to 2900f..3400f, gorge to 2400f..2900f, frost to 2900f..3400f, coast to 2500f..3000f, haul to 5000f..6000f)
        for ((stage, range) in lengths) {
            val track = stage.buildTrack(1)
            assertTrue("${stage.name} is ${track.finishS} m", track.finishS in range)
        }
    }

    @Test
    fun `the same seed builds the same road, and every seed builds the same road under the hazards`() {
        for (stage in added) {
            val a = stage.buildTrack(5)
            val b = stage.buildTrack(5)
            val c = stage.buildTrack(6)
            assertEquals(a.notes, b.notes)
            assertEquals(a.hazards, b.hazards)
            assertEquals(a.finishS, c.finishS, 0f)
            var s = 0f
            while (s < a.length) {
                assertEquals(a.centerX(s), c.centerX(s), 0f)
                assertEquals(a.elevationAt(s), c.elevationAt(s), 0f)
                assertEquals(a.surfaceAt(s), c.surfaceAt(s))
                s += 13f
            }
        }
    }

    // --- every hazard is called ---------------------------------------------------------------

    @Test
    fun `every jump on every stage is called as a jump before the car gets there`() {
        for (stage in Stages.all) for (seed in listOf(1L, 2L)) {
            val track = stage.buildTrack(seed)
            val jumps = track.notes.filter { it.kind == NoteKind.JUMP }
            var s = 0f
            while (s < track.length) {
                if (track.loadAt(s, 40f) < 1f) {
                    assertTrue("${stage.name}: the road lifts at $s with no jump called", jumps.any { s >= it.s && s <= it.s + it.length })
                }
                s += 1f
            }
            for (j in jumps) assertTrue("${stage.name}: jump at ${j.s} never lifts", track.loadAt(j.s + j.length / 2f, 30f) < 0.5f)
        }
    }

    @Test
    fun `nothing turns while the car is in the air, and there is road to land on`() {
        for (stage in Stages.all) {
            val track = stage.buildTrack(1)
            for (j in track.notes.filter { it.kind == NoteKind.JUMP }) {
                var s = j.s
                while (s < j.s + j.length + 40f) {
                    assertTrue("${stage.name}: bend at $s just after the jump at ${j.s}", kotlin.math.abs(track.curvatureAt(s)) < 0.002f)
                    s += 2f
                }
            }
        }
    }

    @Test
    fun `every change of surface is called, and one in a corner is called with the corner`() {
        for (stage in added) {
            val track = stage.buildTrack(1)
            var s = track.startS + 2f
            var changes = 0
            while (s < track.finishS) {
                val before = track.surfaceAt(s - 2f)
                val now = track.surfaceAt(s)
                if (now != before) {
                    changes++
                    assertTrue(
                        "${stage.name}: onto $now at $s without a note",
                        track.notes.any { it.kind == NoteKind.SURFACE && Surface.entries[it.number] == now && kotlin.math.abs(it.s - s) <= 2f },
                    )
                }
                s += 2f
            }
            for ((i, note) in track.notes.withIndex()) {
                if (note.kind != NoteKind.SURFACE) continue
                val corner = track.notes.indices.firstOrNull { k ->
                    PaceNotes.isCorner(track.notes[k]) && track.notes[k].s + 1f < note.s && note.s < track.notes[k].s + track.notes[k].length - 1f
                } ?: continue
                assertTrue(
                    "${stage.name}: ${note.text} at ${note.s} is in the middle of a corner but not in its call",
                    PaceNotes.call(track, corner, 80f, 10f).contains(", onto ${Surface.entries[note.number].label}"),
                )
                assertTrue(i > corner)
            }
            if (stage === frost || stage === coast) assertTrue("${stage.name}: $changes changes of surface", changes >= 4)
        }
    }

    @Test
    fun `a crest that hides a corner is read with it`() {
        for (stage in listOf(moor, gorge, frost, haul)) {
            val track = stage.buildTrack(1)
            val hidden = track.notes.indices.filter { PaceNotes.isBrow(track.notes[it]) && PaceNotes.linked(track, it) != null } +
                track.notes.indices.filter { PaceNotes.isCorner(track.notes[it]) && track.notes[it].crest }
            assertTrue("${stage.name}: a corner behind a crest", hidden.isNotEmpty())
        }
    }

    // --- what each one is ---------------------------------------------------------------------

    @Test
    fun `Skylark Moor is fast and open, with a ladder of jumps`() {
        val track = moor.buildTrack(1)
        val turns = corners(track)

        assertTrue(track.notes.count { it.kind == NoteKind.JUMP } >= 4)
        assertTrue(track.notes.count { it.kind == NoteKind.CREST } >= 2)
        assertTrue("mostly open corners", turns.count { it.grade >= 3 } * 3 >= turns.size * 2)
        assertTrue("wide road", track.baseHalfWidth >= 5f)
        assertTrue(metres(track) { track.surfaceAt(it) == Surface.GRAVEL } > track.finishS * 0.95f)
        // A crest that hides a corner closing up: "Crest, into fast right tightens".
        val i = track.notes.indices.first { PaceNotes.isBrow(track.notes[it]) && PaceNotes.linked(track, it)?.tightens == true }
        assertTrue(PaceNotes.call(track, i, 120f, 30f).contains("tightens"))
    }

    @Test
    fun `Rustwall Gorge is a narrow ledge with a wall and a drop the whole way, and hairpins that close up`() {
        val track = gorge.buildTrack(1)

        assertTrue(track.baseHalfWidth < 4f)
        assertTrue("narrows in the steps", metres(track) { track.halfWidthAt(it) < 3.3f } > 300f)
        val walled = metres(track) {
            setOf(track.edgeAt(it, Side.LEFT), track.edgeAt(it, Side.RIGHT)) == setOf(Edge.WALL, Edge.CLIFF)
        }
        assertEquals(track.finishS - track.startS, walled, 10f)
        assertTrue(track.notes.count { it.kind == NoteKind.HAIRPIN } >= 5)
        assertTrue("a corner that closes into a hairpin", track.notes.indices.any { i ->
            track.notes[i].tightens && PaceNotes.linked(track, i)?.kind == NoteKind.HAIRPIN
        })
        assertTrue("one tightens over a crest", corners(track).any { it.tightens && it.crest })
        assertTrue("climbs", track.elevationAt(1000f) > track.elevationAt(track.startS) + 40f)
        // A chicane at the end of the one long fast straight.
        val chicane = track.notes.indices.first { i ->
            val n = track.notes[i]
            PaceNotes.isCorner(n) && n.grade <= 2 && PaceNotes.linked(track, i)?.let { it.side != n.side } == true && n.s > 1900f
        }
        val before = track.notes.subList(0, chicane).last { PaceNotes.isCorner(it) }
        assertTrue("a long way flat out first", track.notes[chicane].s - (before.s + before.length) > 200f)
    }

    @Test
    fun `Frostmere is snow with ice on the lake and on the apex of corners`() {
        val track = frost.buildTrack(1)

        assertEquals(Weather.SNOW, frost.conditions.weather)
        assertTrue(metres(track) { track.surfaceAt(it) == Surface.SNOW } > 1800f)
        assertTrue("the lake", metres(track) { track.surfaceAt(it) == Surface.ICE } > 400f)
        assertTrue(
            "ice part way round a corner, at least twice",
            corners(track).indices.count { k -> PaceNotes.onto(track, track.notes.indexOf(corners(track)[k])) == Surface.ICE } >= 2,
        )
        assertTrue(track.hazards.any { it.type == HazardType.LOG })
    }

    @Test
    fun `Gullscar Point changes surface every few hundred metres and crosses the creek three times`() {
        val track = coast.buildTrack(1)
        val surfaces = HashSet<Surface>()
        var s = track.startS
        while (s < track.finishS) { surfaces += track.surfaceAt(s); s += 5f }

        assertEquals(setOf(Surface.ASPHALT, Surface.GRAVEL, Surface.MUD), surfaces)
        assertEquals(3, track.hazards.count { it.type == HazardType.WATER })
        assertTrue(track.notes.count { it.kind == NoteKind.SURFACE } >= 7)
        assertTrue("the sea on one side", metres(track) { track.edgeAt(it, Side.RIGHT) == Edge.CLIFF || track.edgeAt(it, Side.LEFT) == Edge.CLIFF } > 500f)
        assertTrue("the quarry between walls", metres(track) { track.edgeAt(it, Side.LEFT) == Edge.WALL && track.edgeAt(it, Side.RIGHT) == Edge.WALL } > 300f)
        assertTrue(track.hazards.any { it.type == HazardType.BARRIER })
    }

    @Test
    fun `The Long Haul has a bit of everything, over twice the distance, and the rain comes`() {
        val track = haul.buildTrack(1)

        assertTrue(track.finishS > 5000f)
        assertTrue(track.checkpoints.size >= 4)
        assertEquals(HazardType.entries.toSet(), track.hazards.map { it.type }.toSet())
        assertTrue(track.notes.any { it.kind == NoteKind.JUMP })
        assertTrue(track.notes.count { it.kind == NoteKind.HAIRPIN } >= 4)
        assertTrue(track.forks.isNotEmpty())
        assertTrue(track.animals.size >= 2)
        assertEquals(Weather.RAIN, haul.weatherTurn)
        val sceneries = HashSet<com.pacenote.core.track.Scenery>()
        var s = track.startS
        while (s < track.finishS) { sceneries += track.sceneryAt(s); s += 10f }
        assertEquals(com.pacenote.core.track.Scenery.entries.toSet(), sceneries)
    }

    // --- the clock and the medals -------------------------------------------------------------

    private fun botTimes(stage: Stage): List<Float> = Garage.cars.map { car ->
        val run = StageRun(stage, 1L, stage.conditions, car)
        val result = CrewBot.attempt(run)
        assertEquals("${stage.name} in the ${car.name}", Outcome.FINISHED, result.outcome)
        assertTrue("${stage.name} in the ${car.name}: damage ${result.damage}", result.damage < 40f)
        result.totalTime
    }

    @Test
    fun `every car finishes every new stage inside the clock and under bronze, and gold takes the fastest car's best`() {
        val goldShare = mapOf(Difficulty.MEDIUM to 1.10f, Difficulty.HARD to 1.06f, Difficulty.VERY_HARD to 1.03f)
        for (stage in added) {
            val times = botTimes(stage)
            val fastest = times.min()
            val slowest = times.max()
            println("MEDALS ${stage.name}: bot ${times.joinToString { "%.1f".format(it) }} s; gold ${stage.goldTime} (${"%.2f".format(stage.goldTime / fastest)}x)")
            assertTrue("${stage.name}: slowest car ${slowest} s, bronze ${stage.bronzeTime}", slowest < stage.bronzeTime)
            assertTrue("${stage.name}: gold ${stage.goldTime} is out of the bot's reach ($fastest s)", fastest <= stage.goldTime)
            val share = stage.goldTime / fastest
            assertTrue("${stage.name}: gold is ${share}x the bot", share <= goldShare.getValue(stage.difficulty) + 0.01f)
            assertEquals(Medal.GOLD, stage.medalFor(fastest))
        }
    }

    @Test
    fun `the harder the stage the less room the medals leave`() {
        fun room(stage: Stage) = stage.bronzeTime / stage.goldTime
        assertTrue(room(moor) > room(coast))
        assertTrue(room(coast) > room(gorge))
        assertTrue(room(frost) > room(haul))
        for (stage in added) {
            assertTrue(stage.goldTime < stage.silverTime && stage.silverTime < stage.bronzeTime)
            val clock = stage.startTime + stage.buildTrack(1).checkpoints.sumOf { it.bonus.toDouble() }.toFloat()
            assertTrue("${stage.name}: the clock gives $clock s for a $stage.bronzeTime s bronze", clock >= stage.bronzeTime * 1.1f)
        }
    }
}
