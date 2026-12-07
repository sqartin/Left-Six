package com.pacenote.core

import com.pacenote.core.game.DriverInput
import com.pacenote.core.game.Phase
import com.pacenote.core.game.StageRun
import com.pacenote.core.game.Stages
import com.pacenote.core.track.Track
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

/** Things the bot playthrough ([PlaythroughTest]) found, each kept fixed by a quick check. */
class PlaytestFindingsTest {

    private fun StageRun.drive(seconds: Float, input: DriverInput, each: StageRun.() -> Unit = {}) {
        repeat((seconds / StageRun.TICK).toInt()) {
            step(input)
            events.clear()
            each()
        }
    }

    /** How far the car is from the point of the road its track position names. */
    private fun StageRun.offTheMap(): Float = hypot(track.worldX(carS, carLat) - carX, track.worldY(carS, carLat) - carY)

    @Test
    fun `reversing from the start line does not take the car off the end of the road into the void`() {
        for (stage in Stages.all) {
            val run = StageRun(stage, 3)
            run.startNow()
            var worst = 0f
            // Held on the brake from a standstill the car backs up: a minute of it, straight back.
            run.drive(60f, DriverInput(brake = true)) { worst = maxOf(worst, offTheMap()) }
            assertTrue("${stage.name}: the car backed ${"%.0f".format(worst)} m off the end of the road", worst < 3f)
            assertTrue("${stage.name}: behind the road at s=${run.carS}", run.carS >= 1f)
            assertTrue(run.phase == Phase.RUNNING)
            // And it can still drive off up the stage.
            run.drive(8f, DriverInput(throttle = true))
            assertTrue("${stage.name}: stuck at the start", run.carS > Track.STEP * 20)
        }
    }

    @Test
    fun `a car left to roll back on a slope stops at the end of the road`() {
        for (stage in Stages.all) {
            val run = StageRun(stage, 10)
            run.startNow()
            var worst = 0f
            run.drive(stage.startTime, DriverInput()) { worst = maxOf(worst, offTheMap()) }
            assertTrue("${stage.name}: rolled ${"%.1f".format(worst)} m off the end of the road", worst < 3f)
        }
    }
}
