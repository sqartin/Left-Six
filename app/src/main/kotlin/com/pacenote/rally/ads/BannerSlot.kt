package com.pacenote.rally.ads

import android.content.Context
import android.widget.FrameLayout

/**
 * The strip at the foot of a menu screen that holds a banner. It keeps the banner's height from
 * the start, so nothing moves when the ad arrives and no button is ever under it. The activity
 * fills it when its screen is shown and empties it when the screen goes (MainActivity.show).
 */
class BannerSlot(context: Context, ads: Ads) : FrameLayout(context) {
    init {
        minimumHeight = ads.bannerHeight(context)
    }
}
