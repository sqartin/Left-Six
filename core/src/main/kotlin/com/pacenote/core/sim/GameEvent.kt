package com.pacenote.core.sim

enum class EventType {
    /** value = severity 0..1, arg = hazard id or one of the [Hit] codes. */
    IMPACT,
    /** Rubbing along a wall, bank or fork median. */
    SCRAPE,
    /** value = seconds added to the clock, arg = zero-based checkpoint index. */
    CHECKPOINT,
    /** value = seconds taken off the clock. */
    PENALTY,
    /** arg = Callout ordinal. */
    CALLOUT,
    FLARE,
    /** arg = seconds left on the start countdown. */
    COUNT_TICK,
    GO,
    /** arg = Outcome ordinal. */
    STAGE_END,
    /** Something happened in the cabin; arg = [Cabin] code. */
    CABIN,
    /** The car went over the edge and was put back on the road. */
    RESET,
    /** The AI navigator reads a note; arg = index into the track's notes, value = metres to it. */
    PACE,
}

/** [GameEvent.arg] of an impact that was not a numbered hazard. */
object Hit {
    const val BANK = -1
    const val MEDIAN = -2
    const val ANIMAL = -3
}

/** [GameEvent.arg] of a [EventType.CABIN] event. */
object Cabin {
    const val DOOR_OPEN = 0
    const val DOOR_SHUT = 1
    const val TABLET_DROP = 2
    const val TABLET_UP = 3
    const val CLUTTER = 4
    const val CLUTTER_CLEARED = 5
    const val SPLASH = 6
    const val WIPERS_ON = 7
    const val WIPERS_OFF = 8
    const val HORN = 9
}

data class GameEvent(val type: EventType, val value: Float = 0f, val arg: Int = 0)
