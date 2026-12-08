package com.pacenote.rally.ads

import android.content.Context
import android.widget.FrameLayout

/**
 * The strip at the foot of a menu screen that holds a banner. It keeps the banner's height from
 * the start, so nothing moves when the ad arrives and no button is ever under it, and it asks for
 * the banner while it is on screen and gives it back when the screen goes.
 */
class BannerSlot(context: Context, private val ads: Ads) : FrameLayout(context) {
    init {
        minimumHeight = ads.bannerHeight(context)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ads.showBanner(this)
    }

    override fun onDetachedFromWindow() {
        ads.removeBanner(this)
        super.onDetachedFromWindow()
    }
}
