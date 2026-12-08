package com.pacenote.rally.ads

/**
 * When a full-screen ad may follow a stage's summary. Pure Kotlin, one per phone, for the life of
 * the app: nothing is stored, so every launch starts again from nothing.
 *
 * An ad is due on a finish when at least [every] stages have been finished since the last ad (or
 * since launch), at least [gapMillis] have passed since the last ad, and it is not the first finish
 * since launch. A due ad that could not be shown (none loaded) is not counted: the next finish may
 * try again. Times are from a monotonic clock (SystemClock.elapsedRealtime on the phone).
 */
class AdPacing(private val every: Int = EVERY, private val gapMillis: Long = GAP_MILLIS) {
    private var finishes = 0
    private var sinceAd = 0
    private var lastAdAt: Long? = null

    /** A stage was finished and its summary is up, at [nowMillis]. True when an ad may show now. */
    fun stageFinished(nowMillis: Long): Boolean {
        finishes++
        sinceAd++
        if (finishes <= 1) return false
        if (sinceAd < every) return false
        val last = lastAdAt ?: return true
        // A clock that went backwards reads as no time at all having passed.
        return nowMillis - last >= gapMillis
    }

    /** The ad that was due was shown, at [nowMillis]: the count and the clock start again. */
    fun shown(nowMillis: Long) {
        sinceAd = 0
        lastAdAt = nowMillis
    }

    companion object {
        const val EVERY = 3
        const val GAP_MILLIS = 3 * 60_000L
    }
}
