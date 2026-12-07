package com.pacenote.core.scratch

import com.pacenote.core.game.*
import com.pacenote.core.support.CrewBot
import com.pacenote.core.track.SplitMix
import org.junit.Test

class ScratchTest {
    @Test fun wild() {
        val wild = Stages.all[3]
        val names = HashMap<String, Int>()
        var fallback = 0
        val rng = java.util.Random(4)
        repeat(300) {
            val seed = rng.nextLong()
            val t = wild.buildTrack(seed)
            if (t.notes.size < 12) fallback++
            val key = t.notes.take(8).joinToString { it.kind.name + it.angleDeg }
            names[key] = (names[key] ?: 0) + 1
        }
        println("WILD distinct=${names.size} of 300, fallback=$fallback, maxdup=${names.values.max()}")
    }
    @Test fun stoat() {
        for ((st, w) in listOf(4 to Weather.RAIN, 1 to Weather.SNOW, 5 to Weather.SNOW, 8 to Weather.RAIN)) {
            val stage = Stages.all[st]
            val run = StageRun(stage, 1, Conditions(TimeOfDay.DAY, w), Garage.cars[1])
            val bot = CrewBot(run)
            var minSpeed = 99f; var t = 0
            val sb = StringBuilder()
            while (run.phase != Phase.ENDED && t < 120*400) {
                run.step(bot.drive()); run.events.clear(); t++
                if (t % 1200 == 0) sb.append(" [${t/120}s s=${run.carS.toInt()} v=${"%.1f".format(run.speed)} grade=${"%.2f".format(run.track.gradeAt(run.carS))} surf=${run.surface} spin=${"%.1f".format(run.wheelspin)}]")
            }
            println("STOAT ${stage.name} $w: ${run.result} cp=${run.track.checkpoints.map{it.s.toInt()}} $sb")
            val k = StageRun(stage, 1, Conditions(TimeOfDay.DAY, w), Garage.cars[0])
            println("  kestrel: ${CrewBot.attempt(k).let { it.outcome.toString() + " " + it.totalTime }}")
        }
    }
}
