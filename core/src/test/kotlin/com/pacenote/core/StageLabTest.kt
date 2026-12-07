package com.pacenote.core

import com.pacenote.core.game.Garage
import com.pacenote.core.game.StageRun
import com.pacenote.core.game.Stages
import com.pacenote.core.support.CrewBot
import com.pacenote.core.support.StagePreview
import com.pacenote.core.track.Track
import org.junit.Test
import java.io.File
import kotlin.math.hypot

/** SCRATCH: prints numbers for the new stages while laying them out. */
class StageLabTest {
    private fun closest(track: Track): Pair<Float, Float> {
        val step = 4f
        val n = (track.length / step).toInt()
        var closest = Float.MAX_VALUE
        var at = 0f
        for (i in 0 until n) for (j in i + 1 until n) {
            if ((j - i) * step < 70f) continue
            val d = hypot(track.centerX(i * step) - track.centerX(j * step), track.centerY(i * step) - track.centerY(j * step))
            if (d < closest) { closest = d; at = i * step }
        }
        return closest to at
    }

    @Test
    fun lab() {
        val which = System.getProperty("lab.stages", "4,5,6,7,8").split(',').map { it.trim().toInt() }
        val cars = System.getProperty("lab.cars", "0,1,2").split(',').map { it.trim().toInt() }
        val seeds = System.getProperty("lab.seeds", "1,2").split(',').map { it.trim().toLong() }
        for (idx in which) {
            val stage = Stages.all[idx]
            val track = stage.buildTrack(1)
            StagePreview.write(track, File(System.getProperty("preview.dir"), "lab-${stage.index}.png"))
            val (c, at) = closest(track)
            println("LAB ${stage.name}: finish ${track.finishS} closest $c at $at (need > ${2f * (track.baseHalfWidth + Track.SHOULDER) + 2f}) cps ${track.checkpoints.map { it.s }}")
            println("LAB notes: " + track.notes.joinToString(" | ") { "${it.s.toInt()}:${it.text}" })
            for (car in cars) for (seed in seeds) {
                val run = StageRun(stage, seed, stage.conditions, Garage.cars[car])
                run.addTime(1000f)
                val r = CrewBot.attempt(run)
                val legs = (r.splits.toList() + r.totalTime).let { l -> l.mapIndexed { i, t -> t - (if (i == 0) 0f else l[i - 1]) } }
                println("LAB   legs ${legs.joinToString { "%.1f".format(it) }}")
                println("LAB   ${stage.name} car ${Garage.cars[car].name} seed $seed: ${r.outcome} t=${"%.1f".format(r.totalTime)} dmg=${"%.0f".format(r.damage)} pen=${r.penalty} splits=${r.splits.joinToString { "%.1f".format(it) }} medal=${r.medal}")
            }
        }
    }
}
