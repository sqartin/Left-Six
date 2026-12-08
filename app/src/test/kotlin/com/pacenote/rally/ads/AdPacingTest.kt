package com.pacenote.rally.ads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a full-screen ad may follow a stage's summary: plain JUnit, a clock in milliseconds. */
class AdPacingTest {

    private val minute = 60_000L

    /** Finishes stages at the given times and says which of them an ad was due after. */
    private fun AdPacing.run(vararg at: Long, show: Boolean = true): List<Boolean> = at.map { now ->
        stageFinished(now).also { due -> if (due && show) shown(now) }
    }

    @Test
    fun `the first finish after launch never gets an ad`() {
        assertFalse(AdPacing().stageFinished(10 * minute))
        // Even when the rules would otherwise allow one after every finish.
        assertFalse(AdPacing(every = 1).stageFinished(10 * minute))
    }

    @Test
    fun `an ad is due on the third finish after launch, not before`() {
        assertEquals(listOf(false, false, true), AdPacing().run(1 * minute, 2 * minute, 3 * minute))
    }

    @Test
    fun `at most one ad every three finished stages`() {
        // Ten minutes apart, so time never holds one back: only the count does.
        val due = AdPacing().run(*LongArray(9) { (it + 1) * 10 * minute })
        assertEquals(listOf(false, false, true, false, false, true, false, false, true), due)
    }

    @Test
    fun `three finishes are not enough within three minutes of the last ad`() {
        val pacing = AdPacing()
        assertEquals(listOf(false, false, true), pacing.run(1 * minute, 2 * minute, 3 * minute))
        // Three quick stages after the ad at 3:00: still inside the three minutes.
        assertEquals(listOf(false, false, false), pacing.run(3 * minute + 40_000, 4 * minute + 20_000, 5 * minute + 59_999))
        // The next one, past 6:00, may have it.
        assertTrue(pacing.stageFinished(6 * minute + 10_000))
    }

    @Test
    fun `exactly three minutes after the last ad is long enough`() {
        val pacing = AdPacing()
        pacing.run(1 * minute, 2 * minute, 3 * minute)
        pacing.run(4 * minute, 5 * minute)
        assertTrue(pacing.stageFinished(6 * minute))
    }

    @Test
    fun `an ad that was due but not shown is tried again on the next finish`() {
        val pacing = AdPacing()
        // Nothing loaded on the third finish: skipped silently, nothing counted as shown.
        assertEquals(listOf(false, false, true), pacing.run(1 * minute, 2 * minute, 3 * minute, show = false))
        assertTrue(pacing.stageFinished(4 * minute))
        pacing.shown(4 * minute)
        // Shown on the fourth: the count and the clock start again from there.
        assertEquals(listOf(false, false, false), pacing.run(5 * minute, 6 * minute, 6 * minute + 59_000))
        assertTrue(pacing.stageFinished(7 * minute + 1))
    }

    @Test
    fun `a clock that goes backwards does not let an ad through early`() {
        val pacing = AdPacing()
        pacing.run(10 * minute, 11 * minute, 12 * minute)
        assertEquals(listOf(false, false, false), pacing.run(13 * minute, 14 * minute, 1 * minute))
    }

    @Test
    fun `the rules can be set`() {
        val pacing = AdPacing(every = 2, gapMillis = 1_000)
        assertEquals(listOf(false, true, false, true), pacing.run(1_000, 2_000, 3_000, 4_000))
    }
}
