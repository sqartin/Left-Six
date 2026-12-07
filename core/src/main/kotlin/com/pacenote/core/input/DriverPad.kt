package com.pacenote.core.input

import com.pacenote.core.game.DriverInput

/**
 * Turns raw touches into driving input. The driver's region is tiled with no gaps, so a thumb
 * can never land on dead glass:
 *
 * ```
 * |                      | handbrake |         |
 * |   steering (slide)   |-----------|   gas   |
 * |                      |   brake   |         |
 * ```
 *
 * Steering is a slide: wherever the left thumb lands becomes the centre of the wheel, and
 * moving it sideways turns the wheel in proportion, to full lock at [steerRange] pixels. Every
 * finger is tracked by its own pointer id, so steering and pedals never interfere; a pedal thumb
 * can roll between brake, handbrake and gas without lifting, and the steering thumb keeps the
 * wheel wherever it wanders.
 */
class DriverPad {
    /** LEFT and RIGHT are full-lock steering for keys; touches use STEER. */
    enum class Zone { STEER, BRAKE, HANDBRAKE, GAS, LEFT, RIGHT }

    val input = DriverInput()

    var left = 0f; private set
    var top = 0f; private set
    var right = 0f; private set
    var bottom = 0f; private set

    /** x where steering ends and the pedals begin, x between brake and gas, y under the handbrake. */
    var steerSplit = 0f; private set
    var pedalSplit = 0f; private set
    var handSplit = 0f; private set
    var steerRange = 1f; private set

    /** Where the steering thumb first landed and where it is now; for drawing the wheel. */
    var steerHeld = false; private set
    var anchorX = 0f; private set
    var anchorY = 0f; private set
    var thumbX = 0f; private set

    private val ids = IntArray(MAX_POINTERS) { NONE }
    private val zones = arrayOfNulls<Zone>(MAX_POINTERS)
    private var analog = 0f

    fun setRegion(left: Float, top: Float, right: Float, bottom: Float) {
        this.left = left
        this.top = top
        this.right = right
        this.bottom = bottom
        val w = right - left
        steerSplit = left + w * 0.5f
        pedalSplit = left + w * 0.75f
        handSplit = top + (bottom - top) * 0.45f
        steerRange = w * 0.1f
    }

    /** How far the thumb slides for full lock, in pixels; [setRegion] resets it to a tenth of the width. */
    fun setSteerRange(pixels: Float) {
        steerRange = pixels.coerceAtLeast(1f)
    }

    /** Moves the boundaries so each zone contains the pad drawn for it. The zones still tile the region. */
    fun setSplits(steer: Float, pedals: Float, hand: Float) {
        steerSplit = steer
        pedalSplit = pedals
        handSplit = hand
    }

    fun zoneAt(x: Float, y: Float): Zone = when {
        x < steerSplit -> Zone.STEER
        x >= pedalSplit -> Zone.GAS
        y < handSplit -> Zone.HANDBRAKE
        else -> Zone.BRAKE
    }

    /** Returns false, and ignores the touch, if it did not start inside the driver's region. */
    fun pointerDown(id: Int, x: Float, y: Float): Boolean {
        if (x < left || x > right || y < top || y > bottom) return false
        val slot = slotOf(id).takeIf { it >= 0 } ?: slotOf(NONE)
        if (slot < 0) return false
        val zone = zoneAt(x, y)
        // A second thumb in the steering area does not fight the first.
        if (zone == Zone.STEER && steerHeld) return true
        ids[slot] = id
        zones[slot] = zone
        if (zone == Zone.STEER) {
            steerHeld = true
            anchorX = x
            anchorY = y
            thumbX = x
            analog = 0f
        }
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

    fun pointerMove(id: Int, x: Float, y: Float) {
        val slot = slotOf(id)
        if (slot < 0) return
        if (zones[slot] == Zone.STEER) {
            thumbX = x
            analog = ((x - anchorX) / steerRange).coerceIn(-1f, 1f)
        } else if (zones[slot] != Zone.LEFT && zones[slot] != Zone.RIGHT) {
            // Pedal thumbs roll between pedals but never turn into the steering thumb.
            val z = zoneAt(maxOf(x, steerSplit), y)
            zones[slot] = z
        }
        refresh()
    }

    fun pointerUp(id: Int) {
        val slot = slotOf(id)
        if (slot < 0) return
        if (zones[slot] == Zone.STEER) {
            steerHeld = false
            analog = 0f
        }
        ids[slot] = NONE
        zones[slot] = null
        refresh()
    }

    fun cancelAll() {
        ids.fill(NONE)
        zones.fill(null)
        steerHeld = false
        analog = 0f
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
        input.steer = when {
            l != r -> if (r) 1f else -1f
            else -> analog
        }
        input.brake = isPressed(Zone.BRAKE)
        input.handbrake = isPressed(Zone.HANDBRAKE)
        input.throttle = isPressed(Zone.GAS) && !input.brake
    }

    private companion object {
        const val MAX_POINTERS = 10
        const val NONE = -1
    }
}
