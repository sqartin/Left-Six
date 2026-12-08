package com.pacenote.rally.ads

/**
 * Which ad units this build uses, and the one rule about them: a release build never asks for a
 * full-screen ad on Google's test unit, so a store build cannot show test ads between stages
 * while the owner has no interstitial unit of their own yet. Debug builds and tests always run on
 * the test units (app/build.gradle.kts), interstitials included.
 */
object AdUnits {
    const val TEST_APP_ID = "ca-app-pub-3940256099942544~3347511713"
    const val TEST_BANNER = "ca-app-pub-3940256099942544/9214589741"
    const val TEST_INTERSTITIAL = "ca-app-pub-3940256099942544/1033173712"

    /**
     * Whether interstitials are requested at all in a build that is [release] with unit [unitId].
     * [testAds] marks a release build made on purpose with Google's test units (-PadmobTestAds=true),
     * for a testing track, where test interstitials are wanted.
     */
    fun interstitialsOn(release: Boolean, unitId: String?, testAds: Boolean = false): Boolean {
        if (!release || testAds) return true
        val id = unitId?.trim().orEmpty()
        return id.isNotEmpty() && id != TEST_INTERSTITIAL
    }
}
