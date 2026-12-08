package com.pacenote.rally.ads

import android.app.Activity
import android.content.Context
import android.widget.FrameLayout

/**
 * Everything the app asks of an ad network, so the screens never touch an ad SDK themselves:
 * consent and start-up, a banner host at the foot of a few menu screens, and a full-screen ad
 * between stages. The phone uses [AdMobAds]; the tests put in a fake, so no SDK starts there.
 */
interface Ads {
    /** Asks for consent where the law needs it, then starts the SDK and loads ads. Once, at launch. */
    fun start(activity: Activity)

    /** The height a banner takes on this screen, in pixels; the layouts keep that much free for it. */
    fun bannerHeight(context: Context): Int

    /** Puts a banner in [slot], now or once ads may be shown. */
    fun showBanner(slot: FrameLayout)

    /** Takes the banner out of [slot] and lets it go; the screen is leaving. */
    fun removeBanner(slot: FrameLayout)

    /**
     * Shows a full-screen ad over [activity] if one is loaded, and loads the next one. Returns
     * false, having done nothing, when none is ready. [onOpen] runs just before it covers the
     * screen and [onClosed] once it has gone (or failed to show).
     */
    fun showInterstitial(activity: Activity, onOpen: () -> Unit, onClosed: () -> Unit): Boolean

    /** True when the consent rules where the player is ask for a way to change their choice (Settings). */
    val privacyOptionsRequired: Boolean

    /** The consent form again, to change the choice; [onClosed] when it is gone. */
    fun showPrivacyOptions(activity: Activity, onClosed: () -> Unit)

    /** The app went to the background, or came back: banners stop and start refreshing. */
    fun pause() = Unit
    fun resume() = Unit
}
