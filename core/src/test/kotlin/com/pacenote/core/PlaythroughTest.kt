package com.pacenote.core

import com.pacenote.core.game.Conditions
import com.pacenote.core.game.DriverInput
import com.pacenote.core.game.Garage
import com.pacenote.core.game.Medal
import com.pacenote.core.game.Outcome
import com.pacenote.core.game.Phase
import com.pacenote.core.game.Stage
import com.pacenote.core.game.StageRun
import com.pacenote.core.game.Stages
import com.pacenote.core.game.TimeOfDay
import com.pacenote.core.game.Weather
import com.pacenote.core.nav.Personality
import com.pacenote.core.session.Session
import com.pacenote.core.support.CrewBot
import com.pacenote.core.support.Playtester
import com.pacenote.core.track.SplitMix
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/**
 * The whole game, played by a bot: every stage with every car, time of day and weather, through to
 * the finish, plus the things players do that a bot crew never would (mashing everything, spinning
 * on the handbrake, reversing up the stage, driving into the scenery, sitting still, pausing,
 * retrying, going through every stage with Next). Each run is watched by [Playtester].
 *
 * Slow (several minutes), so it only runs with `-Pplaytest`:
 * `gradle :core:test --tests '*PlaythroughTest*' -Pplaytest`. It writes a table to the file in
 * the `playtest.report` property (default `core/build/playtest.md`) and fails on any problem found.
 */
/** One example of each kind of problem, with how many times it came up. */
private fun List<String>.kinds(): List<String> =
    groupBy { it.replace(Regex("-?[0-9][0-9.]*"), "#") }.values.map { if (it.size > 1) "${it.first()} (x${it.size})" else it.first() }

private fun SplitMix.f(): Float = nextInt(1_000_000) / 1_000_000f

class PlaythroughTest {

    private val enabled = System.getProperty("playtest") != null
    private val report = StringBuilder()
    private val problems = ArrayList<String>()

    private fun write(name: String) {
        val path = System.getProperty("playtest.report.dir") ?: "build"
        File(path).mkdirs()
        File(path, "$name.md").writeText(report.toString())
    }

    private fun conditionsList() = TimeOfDay.entries.flatMap { t -> Weather.entries.map { w -> Conditions(t, w) } }

    @Test
    fun `every stage, car, time and weather, driven to the end by the crew bot`() {
        assumeTrue(enabled)
        report.appendLine("| stage | car | time | weather | outcome | time s | medal (gold/silver/bronze) | resets | impacts | damage | stuck s | late/total calls | missed corners | problems |")
        report.appendLine("|---|---|---|---|---|---|---|---|---|---|---|---|---|---|")
        var runs = 0
        var finished = 0
        val medals = IntArray(Medal.entries.size)
        for (stage in Stages.shown) for ((ci, car) in Garage.cars.withIndex()) for (c in conditionsList()) {
            val seed = 1000L + stage.index * 31 + ci * 7 + c.time.ordinal * 3 + c.weather.ordinal
            val run = StageRun(stage, seed, c, car)
            val bot = CrewBot(run)
            val p = Playtester(run)
            val r = runCatching { p.play({ bot.drive() }) }.getOrElse { p.problems += "threw $it"; null }
            runs++
            if (r?.outcome == Outcome.FINISHED) finished++
            if (r != null) medals[r.medal.ordinal]++
            p.problems.kinds().forEach { problems += "${stage.name}/${car.name}/${c.time}/${c.weather}: $it" }
            report.appendLine(
                "| ${stage.name} | ${car.name} | ${c.time} | ${c.weather} | ${r?.outcome} | ${r?.totalTime} | ${r?.medal} (${stage.goldTime.toInt()}/${stage.silverTime.toInt()}/${stage.bronzeTime.toInt()}) | ${p.resets} | ${r?.impacts} | ${r?.damage} | ${"%.1f".format(p.stuckFor)} | ${p.lateCalls}/${p.calls} | ${p.missedCorners.size} | ${p.problems.size} |",
            )
        }
        report.appendLine()
        report.appendLine("Runs: $runs, finished: $finished, medals: ${Medal.entries.zip(medals.toList())}")
        report.appendLine()
        report.appendLine("Problems:")
        problems.distinct().forEach { report.appendLine("- $it") }
        write("playtest-matrix")
        println(report)
    }

    @Test
    fun `pace notes match the road on every stage and Wild Card seeds`() {
        assumeTrue(enabled)
        for (stage in Stages.all) {
            val seeds = if (stage.sameRoadEveryRun) listOf(1L, 2L) else (1L..40L).toList()
            for (seed in seeds) Playtester.noteProblems(stage.buildTrack(seed)).forEach { problems += "${stage.name} seed $seed: $it" }
        }
        report.appendLine("Note problems: ${problems.size}")
        problems.forEach { report.appendLine("- $it") }
        write("playtest-notes")
        println(report)
    }

    private fun stress(name: String, stage: Stage, seed: Long, car: Int = 0, limit: Float = 600f, nav: Boolean = true, driver: (StageRun, Int) -> DriverInput): Playtester {
        val run = StageRun(stage, seed, stage.conditions, Garage.car(car))
        val p = Playtester(run, if (nav) com.pacenote.core.nav.AiNavigator(Personality.DEDE) else null, limit)
        val r = runCatching { p.play({ driver(it, p.ticks) }) }.getOrElse { p.problems += "threw $it"; null }
        p.problems.kinds().forEach { problems += "$name ${stage.name}: $it" }
        report.appendLine("| $name | ${stage.name} | ${r?.outcome} | ${r?.totalTime} | ${"%.0f".format(r?.progress?.times(100) ?: 0f)}% | ${p.resets} | ${r?.impacts} | ${r?.damage} | ${"%.1f".format(p.maxOver)} | ${"%.1f".format(p.maxFromRoad)} | ${"%.0f".format(p.stuckFor)} | ${p.problems.size} |")
        return p
    }

    @Test
    fun `what players do that the bot never would`() {
        assumeTrue(enabled)
        report.appendLine("| scenario | stage | outcome | time | progress | resets | impacts | damage | max m off road | max m from road | stuck s | problems |")
        report.appendLine("|---|---|---|---|---|---|---|---|---|---|---|---|")
        for (stage in Stages.shown) {
            val rng = SplitMix(stage.index.toLong() + 77)
            // Mashing: every control at random, changed every few tenths of a second.
            val mash = DriverInput()
            stress("mash", stage, 5L) { _, t ->
                if (t % 30 == 0) {
                    mash.steer = rng.f() * 2f - 1f
                    mash.throttle = rng.f() < 0.6f
                    mash.brake = rng.f() < 0.25f
                    mash.handbrake = rng.f() < 0.2f
                }
                mash
            }
            // Handbrake spins: full lock, gas and handbrake for 15 s, then the bot takes over.
            stress("spin then drive", stage, 6L) { run, t ->
                if (t < 15 * 120) DriverInput(steer = 1f, throttle = true, handbrake = true) else bots.getOrPut(run) { CrewBot(run) }.drive()
            }
            // Reversing up the stage from the start for a minute, then the bot.
            stress("reverse 60 s then drive", stage, 7L) { run, t ->
                if (t < 60 * 120) DriverInput(brake = true, steer = 0f) else bots.getOrPut(run) { CrewBot(run) }.drive()
            }
            // Into the scenery: full lock right and gas, all the way.
            stress("into scenery", stage, 8L, limit = 400f) { _, _ -> DriverInput(steer = 1f, throttle = true) }
            stress("into scenery left", stage, 8L, limit = 400f) { _, _ -> DriverInput(steer = -1f, throttle = true) }
            // Flat out in a straight line.
            stress("flat out, no steering", stage, 9L, limit = 400f) { _, _ -> DriverInput(throttle = true) }
            // Sitting on the line until the clock runs out.
            val idle = stress("sit still", stage, 10L) { _, _ -> DriverInput() }
            idle.run.result?.let { if (it.outcome != Outcome.TIME_UP) problems += "sit still ${stage.name}: ended ${it.outcome}" }
            // Pausing for a minute every 20 s, and during the countdown.
            stress("pause and resume", stage, 11L) { run, t ->
                run.paused = (t / 120) % 20 == 3 && t < 120 * 200
                bots.getOrPut(run) { CrewBot(run) }.drive()
            }
            // Turning round and driving back to the start at speed.
            stress("drive back to the start", stage, 12L, limit = 300f) { run, t ->
                if (t < 120 * 20) bots.getOrPut(run) { CrewBot(run) }.drive()
                else DriverInput(steer = if (abs(run.carLat) > 2f) -kotlin.math.sign(run.carLat) * 0.5f else 0f, throttle = t % 240 < 200, handbrake = t in 2400..2520).also {
                    if (t in 2400..2700) it.steer = 1f
                }
            }
        }
        report.appendLine()
        report.appendLine("Problems:")
        problems.distinct().forEach { report.appendLine("- $it") }
        write("playtest-stress")
        println(report)
    }

    private val bots = HashMap<StageRun, CrewBot>()

    @Test
    fun `the Wild Card across many seeds and the solo session through every stage`() {
        assumeTrue(enabled)
        report.appendLine("| Wild Card seed | car | outcome | time | medal | resets | stuck s | problems |")
        report.appendLine("|---|---|---|---|---|---|---|---|")
        val wild = Stages.all.single { !it.sameRoadEveryRun }
        for (seed in 1L..30L) {
            val car = (seed % 3).toInt()
            val run = StageRun(wild, seed * 1_000_003 + 17, wild.conditions, Garage.car(car))
            val bot = CrewBot(run)
            val p = Playtester(run)
            val r = runCatching { p.play({ bot.drive() }) }.getOrElse { p.problems += "threw $it"; null }
            p.problems.kinds().forEach { problems += "Wild Card seed ${seed * 1_000_003 + 17}: $it" }
            report.appendLine("| ${seed * 1_000_003 + 17} | ${Garage.car(car).name} | ${r?.outcome} | ${r?.totalTime} | ${r?.medal} | ${p.resets} | ${"%.0f".format(p.stuckFor)} | ${p.problems.size} |")
        }

        // A solo session: start, drive each stage to the end, Next through all nine and round again,
        // Retry, pause, back to the lobby.
        var seq = 0L
        val session = Session.solo(Personality.MARTA) { ++seq }
        session.start()
        val visited = ArrayList<String>()
        for (i in 0 until Stages.shown.size + 1) {
            visited += session.stage.name
            val run = session.run as StageRun
            val bot = CrewBot(run)
            var frames = 0
            while (run.phase != Phase.ENDED && frames < 60 * 700) {
                session.update(1f / 60f, bot.drive())
                if (frames == 600) session.setPaused(true)
                if (frames == 700) session.setPaused(false)
                frames++
            }
            if (run.phase != Phase.ENDED) problems += "solo ${session.stage.name}: did not end"
            if (i == 2) {
                session.retry()
                if (session.run === run) problems += "retry did not start a new run"
                if (session.stage.name != visited.last()) problems += "retry changed the stage"
            }
            session.nextStage()
        }
        report.appendLine()
        report.appendLine("Solo Next order: ${visited.joinToString(" > ")}")
        if (visited.first() != visited.last()) problems += "Next did not wrap round: $visited"
        if (visited.dropLast(1).toSet().size != Stages.all.size) problems += "Next did not visit every stage: $visited"
        session.backToLobby()
        if (session.run != null || session.screen != Session.Screen.LOBBY) problems += "back to lobby left a run"
        report.appendLine()
        report.appendLine("Problems:")
        problems.distinct().forEach { report.appendLine("- $it") }
        write("playtest-wild-solo")
        println(report)
    }
}
