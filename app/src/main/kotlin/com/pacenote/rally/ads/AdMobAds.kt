package com.pacenote.rally.ads

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import com.pacenote.rally.BuildConfig
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Google AdMob behind [Ads]. Consent comes first (Google's User Messaging Platform: a form in the
 * EU, the UK and wherever else the rules ask for one); only once ads may be requested does the SDK
 * start, on a background thread as Google recommends, and only then are ads loaded. The unit IDs
 * come from BuildConfig (Google's test IDs unless real ones were given to Gradle; see README).
 */
class AdMobAds(context: Context) : Ads {
    private val app = context.applicationContext
    private val consent: ConsentInformation = UserMessagingPlatform.getConsentInformation(app)
    private val main = Handler(Looper.getMainLooper())
    private val starting = AtomicBoolean(false)
    private var ready = false
    private val slots = LinkedHashSet<FrameLayout>()
    private var interstitial: InterstitialAd? = null
    private var loading = false

    /** Off in a release build still on the test interstitial unit: no request is made at all. */
    private val interstitialsOn = AdUnits.interstitialsOn(release = !BuildConfig.DEBUG, unitId = BuildConfig.AD_INTERSTITIAL, testAds = BuildConfig.TEST_ADS)

    override fun start(activity: Activity) {
        val params = ConsentRequestParameters.Builder().build()
        consent.requestConsentInfoUpdate(
            activity,
            params,
            {
                if (activity.isFinishing || activity.isDestroyed) return@requestConsentInfoUpdate
                UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { error ->
                    if (error != null) Log.w(TAG, "consent form: ${error.errorCode} ${error.message}")
                    if (consent.canRequestAds()) startSdk()
                }
            },
            { error ->
                Log.w(TAG, "consent update: ${error.errorCode} ${error.message}")
                if (consent.canRequestAds()) startSdk()
            },
        )
        // A choice made on an earlier launch still holds: no need to wait for the update.
        if (consent.canRequestAds()) startSdk()
    }

    private fun startSdk() {
        if (!starting.compareAndSet(false, true)) return
        Thread({
            MobileAds.initialize(app) {
                main.post {
                    ready = true
                    for (slot in slots.toList()) fill(slot)
                    loadInterstitial()
                }
            }
        }, "ads-init").start()
    }

    // --- banners ------------------------------------------------------------------------------

    private fun size(context: Context, widthPx: Int): AdSize {
        val metrics = context.resources.displayMetrics
        val widthDp = if (widthPx > 0) (widthPx / metrics.density).toInt() else context.resources.configuration.screenWidthDp
        return AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(context, widthDp)
    }

    override fun bannerHeight(context: Context): Int = size(context, 0).getHeightInPixels(context)

    override fun showBanner(slot: FrameLayout) {
        slots += slot
        if (ready) fill(slot)
    }

    private fun fill(slot: FrameLayout) {
        if (slot.childCount > 0 || slot !in slots) return
        if (slot.width == 0) {
            // Not laid out yet: the banner is sized to the strip it sits in.
            slot.post { if (slot.width > 0) fill(slot) }
            return
        }
        val banner = AdView(slot.context).apply {
            adUnitId = BuildConfig.AD_BANNER
            setAdSize(size(slot.context, slot.width))
        }
        slot.addView(banner, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        banner.loadAd(AdRequest.Builder().build())
    }

    override fun removeBanner(slot: FrameLayout) {
        slots -= slot
        for (i in 0 until slot.childCount) (slot.getChildAt(i) as? AdView)?.destroy()
        slot.removeAllViews()
    }

    override fun pause() {
        for (slot in slots) for (i in 0 until slot.childCount) (slot.getChildAt(i) as? AdView)?.pause()
    }

    override fun resume() {
        for (slot in slots) for (i in 0 until slot.childCount) (slot.getChildAt(i) as? AdView)?.resume()
    }

    // --- between stages -----------------------------------------------------------------------

    private fun loadInterstitial() {
        if (!interstitialsOn || !ready || interstitial != null || loading) return
        loading = true
        InterstitialAd.load(app, BuildConfig.AD_INTERSTITIAL, AdRequest.Builder().build(), object : InterstitialAdLoadCallback() {
            override fun onAdLoaded(ad: InterstitialAd) {
                loading = false
                interstitial = ad
            }

            override fun onAdFailedToLoad(error: LoadAdError) {
                loading = false
                Log.w(TAG, "interstitial: ${error.code} ${error.message}")
            }
        })
    }

    override fun showInterstitial(activity: Activity, onOpen: () -> Unit, onClosed: () -> Unit): Boolean {
        val ad = interstitial
        if (ad == null) {
            // None ready: say nothing, and have one ready for next time.
            loadInterstitial()
            return false
        }
        interstitial = null
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                onClosed()
                loadInterstitial()
            }

            override fun onAdFailedToShowFullScreenContent(error: AdError) {
                Log.w(TAG, "interstitial show: ${error.code} ${error.message}")
                onClosed()
                loadInterstitial()
            }
        }
        onOpen()
        ad.show(activity)
        return true
    }

    // --- consent ------------------------------------------------------------------------------

    override val privacyOptionsRequired: Boolean
        get() = consent.privacyOptionsRequirementStatus == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED

    override fun showPrivacyOptions(activity: Activity, onClosed: () -> Unit) {
        UserMessagingPlatform.showPrivacyOptionsForm(activity) { error ->
            if (error != null) Log.w(TAG, "privacy options: ${error.errorCode} ${error.message}")
            // The choice may now allow ads where it did not before.
            if (consent.canRequestAds()) startSdk()
            onClosed()
        }
    }

    private companion object {
        const val TAG = "Ads"
    }
}
