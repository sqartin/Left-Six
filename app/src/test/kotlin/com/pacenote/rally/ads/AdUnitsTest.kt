package com.pacenote.rally.ads

import com.pacenote.rally.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which units a build uses, and when a release build asks for interstitials at all. */
class AdUnitsTest {

    @Test
    fun `a release build on the test interstitial unit, or none, requests no interstitials`() {
        assertFalse(AdUnits.interstitialsOn(release = true, unitId = AdUnits.TEST_INTERSTITIAL))
        assertFalse(AdUnits.interstitialsOn(release = true, unitId = " ${AdUnits.TEST_INTERSTITIAL} "))
        assertFalse(AdUnits.interstitialsOn(release = true, unitId = ""))
        assertFalse(AdUnits.interstitialsOn(release = true, unitId = null))
    }

    @Test
    fun `a release build with the owner's own interstitial unit requests them`() {
        assertTrue(AdUnits.interstitialsOn(release = true, unitId = "ca-app-pub-1111111111111111/2222222222"))
    }

    @Test
    fun `a release build made on purpose with test ads requests interstitials on the test unit`() {
        assertTrue(AdUnits.interstitialsOn(release = true, unitId = AdUnits.TEST_INTERSTITIAL, testAds = true))
    }

    @Test
    fun `this debug build is not marked as a test-ads store build`() {
        assertFalse(BuildConfig.TEST_ADS)
    }

    @Test
    fun `debug builds request interstitials on the test unit`() {
        assertTrue(AdUnits.interstitialsOn(release = false, unitId = AdUnits.TEST_INTERSTITIAL))
    }

    @Test
    fun `this debug build is on Google's test units, whatever gradle properties hold`() {
        // gradle.properties carries the owner's real IDs; only release builds take them.
        assertTrue(BuildConfig.DEBUG)
        assertEquals(AdUnits.TEST_BANNER, BuildConfig.AD_BANNER)
        assertEquals(AdUnits.TEST_INTERSTITIAL, BuildConfig.AD_INTERSTITIAL)
        assertTrue(AdUnits.interstitialsOn(release = !BuildConfig.DEBUG, unitId = BuildConfig.AD_INTERSTITIAL))
    }
}
