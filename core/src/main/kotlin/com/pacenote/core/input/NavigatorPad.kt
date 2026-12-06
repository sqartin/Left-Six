package com.pacenote.core.input

/**
 * The navigator's row of buttons: four callouts and the flare. Like the driver's pad, the
 * buttons tile their row edge to edge, so a hurried thumb always lands on one of them.
 */
class NavigatorPad {
    enum class Action { LEFT, RIGHT, CAUTION, BRAKE, FLARE }

    var left = 0f
        private set
    var top = 0f
        private set
    var right = 0f
        private set
    var bottom = 0f
        private set

    private val count = Action.entries.size

    fun setRegion(left: Float, top: Float, right: Float, bottom: Float) {
        this.left = left
        this.top = top
        this.right = right
        this.bottom = bottom
    }

    fun actionAt(x: Float, y: Float): Action? {
        if (x < left || x > right || y < top || y > bottom || right <= left) return null
        val index = ((x - left) / (right - left) * count).toInt().coerceIn(0, count - 1)
        return Action.entries[index]
    }

    fun leftOf(action: Action): Float = left + (right - left) * action.ordinal / count

    fun rightOf(action: Action): Float = left + (right - left) * (action.ordinal + 1) / count
}
