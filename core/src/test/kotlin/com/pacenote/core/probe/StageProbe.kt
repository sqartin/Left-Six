package com.pacenote.core.probe

import com.pacenote.core.game.Outcome
import com.pacenote.core.game.StageRun
import com.pacenote.core.game.Stages
import com.pacenote.core.nav.PaceNotes
import com.pacenote.core.support.CrewBot
import com.pacenote.core.track.NoteKind
import org.junit.Test

class StageProbe {
    @Test fun probe() {
        val sb = StringBuilder()
        for (stage in Stages.all) {
            val seeds = if (stage.index == 3) (1L..12L).toList() else (1L..6L).toList()
            val grades = IntArray(7); var hairpins = 0; var squares = 0; var links = 0; var tightens = 0; var crests = 0
            var lengths = 0f
            for (seed in seeds) {
                val t = stage.buildTrack(seed)
                lengths += t.finishS
                t.notes.forEachIndexed { i, n ->
                    if (!PaceNotes.isCorner(n)) return@forEachIndexed
                    if (n.kind == NoteKind.HAIRPIN) hairpins++ else grades[n.grade]++
                    if (n.kind == NoteKind.TURN && n.grade <= 2 && n.angleDeg in 70f..110f) squares++
                    if (PaceNotes.linked(t, i) != null) links++
                    if (PaceNotes.name(n).contains("tightens")) tightens++
                    if (PaceNotes.name(n).contains("crest")) crests++
                }
            }
            val k = seeds.size.toFloat()
            sb.append("%-16s len %5.0f m | per run: hairpin %.1f  1:%.1f 2:%.1f 3:%.1f 4:%.1f 5:%.1f 6:%.1f | square %.1f linked %.1f tightens %.1f crest %.1f\n".format(
                stage.name, lengths / k, hairpins / k, grades[1] / k, grades[2] / k, grades[3] / k, grades[4] / k, grades[5] / k, grades[6] / k, squares / k, links / k, tightens / k, crests / k))
            val times = ArrayList<Float>()
            val cps = ArrayList<String>()
            for (seed in seeds) {
                val run = StageRun(stage, seed)
                val r = CrewBot.attempt(run)
                times += r.totalTime
                // worst gap between checkpoints as share of the clock
                cps += "s$seed ${r.outcome.name.take(3)} %.1f dmg %.0f splits %s".format(r.totalTime, r.damage, r.splits.joinToString(",") { "%.0f".format(it) })
                if (r.outcome != Outcome.FINISHED) cps += "  !! not finished"
            }
            val lone = seeds.take(3).map { seed -> val run = StageRun(stage, seed); CrewBot.attempt(run, sight = run.sight, navigator = false) }
            sb.append("   bot best %.1f mean %.1f worst %.1f | clock start %.0f gold %.0f silver %.0f bronze %.0f | lone: %s\n".format(
                times.min(), times.average(), times.max(), stage.startTime, stage.goldTime, stage.silverTime, stage.bronzeTime,
                lone.joinToString { "${it.outcome.name.take(3)} %.1f".format(it.totalTime) }))
            cps.forEach { sb.append("     ").append(it).append('\n') }
        }
        java.io.File("/tmp/claude-0/s/620681595775/scratchpad/stages.txt").writeText(sb.toString())
    }
}
