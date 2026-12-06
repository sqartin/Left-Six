package com.pacenote.core.view

import com.pacenote.core.track.Track
import kotlin.math.cos
import kotlin.math.sin

/**
 * The chase camera behind the car, as plain maths with no drawing in it. Converts a point in the
 * world into "how far ahead" ([depth]) and "how far to the right" ([across]) of the camera, and
 * those into screen pixels.
 */
class RoadCamera {
    /** Metres the camera trails the car, and how high it rides. */
    var back = 7f
    var height = 2.8f

    /** Nothing nearer than this is drawn. */
    val near = 1f

    var horizonY = 0f
        private set
    private var centreX = 0f
    private var focal = 1f

    private var camX = 0f
    private var camY = 0f
    private var forwardX = 0f
    private var forwardY = 1f

    fun setViewport(left: Float, top: Float, width: Float, height: Float) {
        centreX = left + width / 2f
        horizonY = top + height * HORIZON
        focal = height * FOCAL
    }

    /** Puts the camera behind a car at ([carS], [carLat]), looking along the road there. */
    fun follow(track: Track, carS: Float, carLat: Float) {
        val heading = track.headingAt(carS)
        forwardX = cos(heading)
        forwardY = sin(heading)
        camX = track.worldX(carS, carLat) - forwardX * back
        camY = track.worldY(carS, carLat) - forwardY * back
    }

    /** Metres in front of the camera; negative is behind it. */
    fun depth(worldX: Float, worldY: Float): Float = (worldX - camX) * forwardX + (worldY - camY) * forwardY

    /** Metres to the right of where the camera is pointing. */
    fun across(worldX: Float, worldY: Float): Float = (worldX - camX) * forwardY - (worldY - camY) * forwardX

    fun screenX(across: Float, depth: Float): Float = centreX + focal * across / depth

    /** Screen y of a point [height] metres above the ground at [depth]. */
    fun screenY(depth: Float, height: Float = 0f): Float = horizonY + focal * (this.height - height) / depth

    /** Pixels per metre at [depth]. */
    fun scaleAt(depth: Float): Float = focal / depth

    private companion object {
        /** Horizon position and focal length as shares of the viewport height. */
        const val HORIZON = 0.36f
        const val FOCAL = 0.9f
    }
}
