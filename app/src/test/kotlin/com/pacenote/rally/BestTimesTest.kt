package com.pacenote.rally

import com.pacenote.rally.data.BestTimes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class BestTimesTest {

    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun `a stage nobody has finished has no best time`() {
        assertNull(BestTimes(context).of(0))
    }

    @Test
    fun `the first finish becomes the best time`() {
        val times = BestTimes(context)

        assertTrue(times.submit(1, 98.5f))

        assertEquals(98.5f, times.of(1))
    }

    @Test
    fun `a slower run leaves the best time alone`() {
        val times = BestTimes(context)
        times.submit(1, 98.5f)

        assertFalse(times.submit(1, 104f))

        assertEquals(98.5f, times.of(1))
    }

    @Test
    fun `a faster run replaces it`() {
        val times = BestTimes(context)
        times.submit(1, 98.5f)

        assertTrue(times.submit(1, 91.25f))

        assertEquals(91.25f, times.of(1))
    }

    @Test
    fun `times are kept per stage and survive a restart`() {
        BestTimes(context).submit(0, 80f)

        val reopened = BestTimes(context)

        assertEquals(80f, reopened.of(0))
        assertNull(reopened.of(2))
    }
}
