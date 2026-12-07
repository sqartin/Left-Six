package com.pacenote.audio

/** One-shot sound effects, triggered with [Mixer.play]. */
enum class Shot {
    IMPACT, SCRAPE, CHECKPOINT, PENALTY, COUNT_TICK, GO, FINISH, FAIL, HORN, SPLASH,
    DOOR_OPEN, DOOR_SHUT, TABLET_DROP, PICKUP, CALLOUT, FLARE, UI_TAP, UI_BACK, ANIMAL,
    /** A crack from the exhaust as the gas comes off at high revs. */
    BACKFIRE,
    /** The gearbox clunking into the next gear on an upshift. */
    SHIFT,
}
