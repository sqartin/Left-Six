package com.pacenote.core.input

import com.pacenote.core.game.DriverInput

/**
 * Turns raw touches into driving input. The driver's region is tiled with no gaps, so a thumb
 * can never land on dead glass:
 *
 * ```
 * |                      | handbrake |         |
 * |   steering           |-----------|   gas   |
 * |                      |   brake   |         |
 * ```
 *
 * Steering works one of two ways ([steering]):
 *
 * - [Steering.BUTTONS] (the default): the steering area is split at [buttonSplit] into a Left
 *   and a Right button. Holding one winds the wheel towards full lock at
 *   [Sensitivity.windPerSecond]; letting go brings it back to the centre at
 *   [Sensitivity.returnPerSecond], which is quicker; both held is the centre. Even the shortest
 *   tap winds for [MIN_TAP_SECONDS], so it always gives a small correction. The wheel moves with
 *   time, so whoever owns the pad calls [update] once a frame.
 * - [Steering.SLIDE]: wherever the left thumb lands becomes the centre of the wheel, and moving
 *   it sideways turns the wheel in proportion, to full lock at [steerRange] pixels.
 *
 * Every finger is tracked by its own pointer id, so steering and pedals never interfere; a pedal
 * thumb can roll between brake, handbrake and gas without lifting, a steering thumb can roll
 * between Left and Right, and neither ever turns into the other.
 */
class DriverPad {
    /**
     * LEFT and RIGHT are full-lock steering for keys; STEER is the sliding thumb; STEER_LEFT and
     * STEER_RIGHT are the steering buttons.
     */
    enum class Zone { STEER, BRAKE, HANDBRAKE, GAS, LEFT, RIGHT, STEER_LEFT, STEER_RIGHT }

    enum class Steering { BUTTONS, SLIDE }

    /**
     * How quick the steering is. For the buttons: how fast holding one winds the wheel on, in
     * full locks a second, and how fast it comes back. For the slide: how far the thumb slides
     * for full lock, as a share of the driver's width ([slideShare]).
     */
    enum class Sensitivity(val windPerSecond: Float, val returnPerSecond: Float, val slideShare: Float) {
        VERY_GENTLE(0.9f, 2.2f, 0.25f),
        GENTLE(1.3f, 2.9f, 0.19f),
        NORMAL(1.8f, 3.6f, 0.15f),
        QUICK(2.5f, 4.6f, 0.11f),
        VERY_QUICK(3.5f, 6f, 0.08f),
    }

    var steering = Steering.BUTTONS
        set(value) {
            if (field == value) return
            field = value
            cancelAll()
        }

    var sensitivity = Sensitivity.NORMAL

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

    /** x between the Left and the Right steering button. */
    var buttonSplit = 0f; private set

    /** Where the buttons have wound the wheel to, -1 (full left) to 1 (full right). */
    var wheel = 0f; private set

    /** Where the steering thumb first landed and where it is now; for drawing the wheel. */
    var steerHeld = false; private set
    var anchorX = 0f; private set
    var anchorY = 0f; private set
    var thumbX = 0f; private set

    private val ids = IntArray(MAX_POINTERS) { NONE }
    private val zones = arrayOfNulls<Zone>(MAX_POINTERS)
    private var analog = 0f

    /** A tap shorter than [MIN_TAP_SECONDS] keeps winding this way (-1 or 1) for [tapLeft] seconds. */
    private var tapSide = 0
    private var tapLeft = 0f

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
        buttonSplit = left + (steerSplit - left) / 2f
    }

    /** How far the thumb slides for full lock, in pixels; [setRegion] resets it to a tenth of the width. */
    fun setSteerRange(pixels: Float) {
        steerRange = pixels.coerceAtLeast(1f)
    }

    /** Moves the boundaries so each zone contains the pad drawn for it. The zones still tile the region. */
    fun setSplits(steer: Float, pedals: Float, hand: Float, buttons: Float = left + (steer - left) / 2f) {
        steerSplit = steer
        pedalSplit = pedals
        handSplit = hand
        buttonSplit = buttons
    }

    fun zoneAt(x: Float, y: Float): Zone = when {
        x < steerSplit -> when {
            steering == Steering.SLIDE -> Zone.STEER
            x < buttonSplit -> Zone.STEER_LEFT
            else -> Zone.STEER_RIGHT
        }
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
        if (zone == Zone.STEER_LEFT || zone == Zone.STEER_RIGHT) tap(zone)
        refresh()
        return true
    }

    /** However short the touch, a press on a steering button winds the wheel for a moment. */
    private fun tap(zone: Zone) {
        tapSide = if (zone == Zone.STEER_RIGHT) 1 else -1
        tapLeft = MIN_TAP_SECONDS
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
        val zone = zones[slot]
        if (zone == Zone.STEER) {
            thumbX = x
            analog = ((x - anchorX) / steerRange).coerceIn(-1f, 1f)
        } else if (zone == Zone.STEER_LEFT || zone == Zone.STEER_RIGHT) {
            // A steering thumb rolls between Left and Right but never onto the pedals.
            val next = if (x < buttonSplit) Zone.STEER_LEFT else Zone.STEER_RIGHT
            if (next != zone) {
                zones[slot] = next
                tap(next)
            }
        } else if (zone != Zone.LEFT && zone != Zone.RIGHT) {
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
        wheel = 0f
        tapSide = 0
        tapLeft = 0f
        refresh()
    }

    /**
     * Moves the wheel on by [dt] seconds: towards the held steering button's full lock, or back
     * to the centre. Nothing to do when steering by slide or by keys alone.
     */
    fun update(dt: Float) {
        if (dt <= 0f) return
        if (tapLeft < 1e-4f) tapLeft = 0f
        val l = isPressed(Zone.STEER_LEFT)
        val r = isPressed(Zone.STEER_RIGHT)
        val side = when {
            l && r -> 0
            l -> -1
            r -> 1
            tapLeft > 0f -> tapSide
            else -> 0
        }
        tapLeft = (tapLeft - dt).coerceAtLeast(0f)
        if (tapLeft == 0f) tapSide = 0
        val target = side.toFloat()
        // Back towards the centre is always the quicker way: letting go, or turning the other way.
        val returning = side == 0 || wheel * side < 0f
        val rate = if (returning) sensitivity.returnPerSecond else sensitivity.windPerSecond
        val step = rate * dt
        wheel = if (returning && side != 0) {
            // Unwinds at the return rate to the centre, then winds on the other way.
            val toCentre = kotlin.math.abs(wheel)
            if (step <= toCentre) wheel + step * side
            else (side * (step - toCentre) * sensitivity.windPerSecond / sensitivity.returnPerSecond).coerceIn(-1f, 1f)
        } else if (wheel < target) {
            (wheel + step).coerceAtMost(target)
        } else {
            (wheel - step).coerceAtLeast(target)
        }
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
            steering == Steering.BUTTONS -> wheel
            else -> analog
        }
        input.brake = isPressed(Zone.BRAKE)
        input.handbrake = isPressed(Zone.HANDBRAKE)
        input.throttle = isPressed(Zone.GAS) && !input.brake
    }

    companion object {
        /** The shortest a tap on a steering button winds the wheel for. */
        const val MIN_TAP_SECONDS = 0.1f
        private const val MAX_POINTERS = 10
        private const val NONE = -1
    }
}
