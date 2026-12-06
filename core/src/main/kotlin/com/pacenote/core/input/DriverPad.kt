package com.pacenote.core.input

import com.pacenote.core.game.DriverInput

/**
 * Turns raw touches into driving input. The driver's region is cut into four full-height columns
 * with no gaps between them, so a thumb can never land on dead glass:
 *
 * ```
 * | steer left | steer right |   brake   |    gas    |
 * ```
 *
 * Every finger is tracked by its own pointer id, so steering and pedals never interfere, a thumb
 * can slide between neighbouring columns without lifting, and one that drifts off the edge of the
 * region keeps hold of the column it was nearest.
 */
class DriverPad {
    enum class Zone { LEFT, RIGHT, BRAKE, GAS }

    val input = DriverInput()

    private var left = 0f
    private var top = 0f
    private var right = 0f
    private var bottom = 0f

    private val ids = IntArray(MAX_POINTERS) { NONE }
    private val zones = arrayOfNulls<Zone>(MAX_POINTERS)

    private var steerSplit = 0f
    private var middleSplit = 0f
    private var pedalSplit = 0f

    /** Sets the driver's region and cuts it into four equal columns. */
    fun setRegion(left: Float, top: Float, right: Float, bottom: Float) {
        this.left = left
        this.top = top
        this.right = right
        this.bottom = bottom
        val quarter = (right - left) / 4f
        setSplits(left + quarter, left + 2f * quarter, left + 3f * quarter)
    }

    /**
     * Moves the three column boundaries (as x positions) so each zone contains the pad drawn
     * for it. The zones still tile the whole region.
     */
    fun setSplits(steer: Float, middle: Float, pedals: Float) {
        steerSplit = steer
        middleSplit = middle
        pedalSplit = pedals
    }

    fun zoneAt(x: Float): Zone = when {
        x < steerSplit -> Zone.LEFT
        x < middleSplit -> Zone.RIGHT
        x < pedalSplit -> Zone.BRAKE
        else -> Zone.GAS
    }

    /** Returns false, and ignores the touch, if it did not start inside the driver's region. */
    fun pointerDown(id: Int, x: Float, y: Float): Boolean {
        if (x < left || x > right || y < top || y > bottom) return false
        val slot = slotOf(id).takeIf { it >= 0 } ?: slotOf(NONE)
        if (slot < 0) return false
        ids[slot] = id
        zones[slot] = zoneAt(x)
        refresh()
        return true
    }

    /** Holds [zone] down under [id] without a touch position, for keys. Release with [pointerUp]. */
    fun press(id: Int, zone: Zone) {
        val slot = slotOf(id).takeIf { it >= 0 } ?: slotOf(NONE)
        if (slot < 0) return
        ids[slot] = id
        zones[slot] = zone
        refresh()
    }

    fun pointerMove(id: Int, x: Float, @Suppress("UNUSED_PARAMETER") y: Float) {
        val slot = slotOf(id)
        if (slot < 0) return
        zones[slot] = zoneAt(x)
        refresh()
    }

    fun pointerUp(id: Int) {
        val slot = slotOf(id)
        if (slot < 0) return
        ids[slot] = NONE
        zones[slot] = null
        refresh()
    }

    fun cancelAll() {
        ids.fill(NONE)
        zones.fill(null)
        refresh()
    }

    fun isPressed(zone: Zone): Boolean {
        for (z in zones) if (z == zone) return true
        return false
    }

    private fun slotOf(id: Int): Int {
        for (i in ids.indices) if (ids[i] == id) return i
        return -1
    }

    private fun refresh() {
        val l = isPressed(Zone.LEFT)
        val r = isPressed(Zone.RIGHT)
        input.steer = if (l == r) 0f else if (r) 1f else -1f
        input.brake = isPressed(Zone.BRAKE)
        input.throttle = isPressed(Zone.GAS) && !input.brake
    }

    private companion object {
        const val MAX_POINTERS = 10
        const val NONE = -1
    }
}
