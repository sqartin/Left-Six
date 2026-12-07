package com.pacenote.core

import com.pacenote.core.game.Medal
import com.pacenote.core.game.Outcome
import com.pacenote.core.game.Readout
import com.pacenote.core.game.RunResult
import com.pacenote.core.game.SplitBoard
import com.pacenote.core.game.Stages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitBoardTest {

    private fun finished(total: Float, vararg splits: Float) =
        RunResult(Outcome.FINISHED, total, 0f, 0, 0f, Medal.NONE, splits.toList(), 1f)

    @Test
    fun `an empty board has nothing to compare with`() {
        val board = SplitBoard.EMPTY
        assertNull(board.delta(0, 30f))
        assertNull(board.finishDelta(120f))
    }

    @Test
    fun `a split is compared with the best run's split at the same checkpoint`() {
        val board = SplitBoard.EMPTY.record(finished(120f, 30f, 70f))
        assertEquals(-1.5f, board.delta(0, 28.5f)!!, 1e-4f)
        assertEquals(2f, board.delta(1, 72f)!!, 1e-4f)
        assertNull("no third checkpoint on the best run", board.delta(2, 100f))
        assertEquals(-0.25f, board.finishDelta(119.75f)!!, 1e-4f)
    }

    @Test
    fun `only a faster finished run replaces the best`() {
        val best = SplitBoard.EMPTY.record(finished(120f, 30f, 70f))
        assertSame(best, best.record(finished(121f, 29f, 69f)))
        assertSame(best, best.record(RunResult(Outcome.TIME_UP, 90f, 0f, 0, 0f, Medal.NONE, listOf(20f), 0.5f)))
        val better = best.record(finished(118f, 31f, 69f))
        assertEquals(118f, better.total!!, 0f)
        assertEquals(31f, better.splits[0], 0f)
    }

    @Test
    fun `a board survives being written down and read back`() {
        val board = SplitBoard.EMPTY.record(finished(118.37f, 31.02f, 69.5f))
        val back = SplitBoard.decode(board.encode())
        assertEquals(board.total!!, back.total!!, 0f)
        assertEquals(board.splits.toList(), back.splits.toList())
    }

    @Test
    fun `anything unreadable reads as an empty board`() {
        for (junk in listOf(null, "", "x", "12;a,b", "nan;1")) {
            assertNull(junk, SplitBoard.decode(junk).total)
        }
    }

    @Test
    fun `a gap reads signed, to the hundredth`() {
        assertEquals("-1.50", Readout.gap(-1.5f))
        assertEquals("+0.07", Readout.gap(0.068f))
        assertEquals("+0.00", Readout.gap(0f))
        assertEquals("+12.30", Readout.gap(12.3f))
        assertEquals("-0.01", Readout.gap(-0.006f))
    }

    @Test
    fun `only stages with the same road every run keep splits`() {
        assertTrue(Stages.all[0].sameRoadEveryRun)
        assertTrue(Stages.all[1].sameRoadEveryRun)
        assertTrue(Stages.all[2].sameRoadEveryRun)
        assertFalse("the Wild Card", Stages.all[3].sameRoadEveryRun)
    }
}
