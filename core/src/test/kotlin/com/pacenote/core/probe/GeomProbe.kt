package com.pacenote.core.probe

import com.pacenote.core.game.RoadGenerator
import com.pacenote.core.game.Stages
import com.pacenote.core.nav.PaceNotes
import com.pacenote.core.support.StagePreview
import com.pacenote.core.track.Track
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot

class GeomProbe {
    private fun closest(track: Track): Pair<Float, String> {
        val step = 4f
        val n = (track.length / step).toInt()
        var c = Float.MAX_VALUE; var where = ""
        for (i in 0 until n) for (j in i + 1 until n) {
            if ((j - i) * step < 70f) continue
            val d = hypot(track.centerX(i * step) - track.centerX(j * step), track.centerY(i * step) - track.centerY(j * step))
            if (d < c) { c = d; where = "${i * 4}~${j * 4}" }
        }
        return c to where
    }

    @Test fun geom() {
        val sb = StringBuilder()
        val dir = File("/tmp/claude-0/s/620681595775/scratchpad/prev"); dir.mkdirs()
        for (stage in Stages.all) {
            val seeds = if (stage.index == 3) (1L..40L) else (1L..1L)
            for (seed in seeds) {
                val t = stage.buildTrack(seed)
                val (c, w) = closest(t)
                val overlap = 2f * (t.baseHalfWidth + Track.SHOULDER) + 2f
                val bad = t.hazards.filter { it.type.solid && abs(t.curvatureAt(it.s)) >= 0.004f }.map { "${it.type}@${it.s.toInt()}" }
                sb.append("%s seed %d: finish %.0f closest %.1f at %s (need > %.1f) crosses=%s hazardsInTurns=%s\n".format(
                    stage.name, seed, t.finishS, c, w, overlap, RoadGenerator.crosses(t), bad))
                if (seed <= 4L) {
                    StagePreview.write(t, File(dir, "stage-${stage.index + 1}-$seed.png"))
                    if (stage.index != 3 || seed == 1L) sb.append("   ").append(t.notes.filter { PaceNotes.isCorner(it) || it.kind.name == "CHECKPOINT" }.joinToString(" | ") { "${it.s.toInt()} ${PaceNotes.name(it)}" }).append('\n')
                }
            }
        }
        File("/tmp/claude-0/s/620681595775/scratchpad/geom.txt").writeText(sb.toString())
    }
}
