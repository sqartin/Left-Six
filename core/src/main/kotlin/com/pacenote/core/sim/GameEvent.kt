package com.pacenote.core.sim

enum class EventType {
    /** value = severity 0..1, arg = hazard id or one of the RallySim.HIT_* codes. */
    IMPACT,
    /** Rubbing along a fork median. */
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
}

data class GameEvent(val type: EventType, val value: Float = 0f, val arg: Int = 0)
