package com.pacenote.rally

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView
import com.pacenote.rally.ads.Ads

/**
 * The ad network in the tests: nothing starts and nothing goes out. Banners are a grey box the
 * height an anchored adaptive banner would be (at least 50 dp, at most 90 dp or 15 % of the
 * screen's height), so the saved screens show the room they take; full-screen ads are counted.
 */
class FakeAds : Ads {
    var started = 0
    /** The banner strips showing one now. */
    val banners = LinkedHashSet<FrameLayout>()
    /** Every time the app asked for a full-screen ad, shown or not. */
    var interstitialRequests = 0
    var interstitialsShown = 0
    /** Whether a full-screen ad is loaded and ready. */
    var loaded = true
    var privacyRequired = false
    var privacyShown = 0
    private var closing: (() -> Unit)? = null

    override fun start(activity: Activity) {
        started++
    }

    override fun bannerHeight(context: Context): Int {
        val heightDp = context.resources.configuration.screenHeightDp
        val dp = minOf(90f, heightDp * 0.15f).coerceAtLeast(50f)
        return (dp * context.resources.displayMetrics.density + 0.5f).toInt()
    }

    override fun showBanner(slot: FrameLayout) {
        banners += slot
        if (slot.childCount > 0) return
        val c = slot.context
        val box = TextView(c).apply {
            text = "Test ad"
            gravity = Gravity.CENTER
            setTextColor(Color.DKGRAY)
            background = GradientDrawable().apply {
                setColor(0xFFE8E8E8.toInt())
                setStroke(2, Color.GRAY)
            }
        }
        // 320 dp wide or the strip, whichever is narrower, like a banner on a phone held sideways.
        val width = minOf((320 * c.resources.displayMetrics.density).toInt(), c.resources.displayMetrics.widthPixels)
        slot.addView(box, FrameLayout.LayoutParams(width, bannerHeight(c), Gravity.CENTER))
    }

    override fun removeBanner(slot: FrameLayout) {
        banners -= slot
        slot.removeAllViews()
    }

    override fun showInterstitial(activity: Activity, onOpen: () -> Unit, onClosed: () -> Unit): Boolean {
        interstitialRequests++
        if (!loaded) return false
        interstitialsShown++
        onOpen()
        closing = onClosed
        return true
    }

    /** Whether a full-screen ad is over the app now. */
    val covering: Boolean get() = closing != null

    /** The player closes the full-screen ad. */
    fun close() {
        closing?.invoke()
        closing = null
    }

    override val privacyOptionsRequired: Boolean get() = privacyRequired

    override fun showPrivacyOptions(activity: Activity, onClosed: () -> Unit) {
        privacyShown++
        onClosed()
    }
}
