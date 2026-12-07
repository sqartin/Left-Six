package com.pacenote.core.probe

import com.pacenote.core.game.DriverInput
import com.pacenote.core.game.StageRun
import com.pacenote.core.game.Stages
import com.pacenote.core.support.CrewBot
import org.junit.Test

class StopProbe {
    @Test fun stop() {
        val sb = StringBuilder()
        for (stage in Stages.all) for (seed in 1L..6L) {
            val run = StageRun(stage, seed)
            CrewBot.attempt(run)
            val v0 = run.speed; val s0 = run.carS; val surf = run.surface
            var maxDrift = 0f
            var ticks = (20f / StageRun.TICK).toInt()
            while (run.speed > 0.1f && ticks-- > 0) { run.step(DriverInput()); maxDrift = maxOf(maxDrift, kotlin.math.abs(run.driftAngle)) }
            sb.append("%s %d: v %.1f at %.0f on %s, stopped after %.1f m (len %.0f) drift %.0f\n".format(stage.name, seed, v0, s0, surf, run.carS - s0, run.track.length - s0, Math.toDegrees(maxDrift.toDouble())))
        }
        java.io.File("/tmp/claude-0/s/620681595775/scratchpad/stop.txt").writeText(sb.toString())
    }
}
