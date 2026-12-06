package com.pacenote.core.view

import com.pacenote.core.track.PaceNote
import com.pacenote.core.track.Track

/** Picks the lines of the roadbook the navigator should be looking at. */
object Roadbook {
    /** A note stays on top for this many metres after the car reaches it, so it can be read out as "now". */
    const val KEEP_BEHIND = 6f

    /** Index into [Track.notes] of the first note not yet behind the car; the list's size if none. */
    fun firstAhead(track: Track, carS: Float): Int {
        val notes = track.notes
        for (i in notes.indices) if (notes[i].s >= carS - KEEP_BEHIND) return i
        return notes.size
    }

    /** The next [max] notes from [carS], nearest first. */
    fun upcoming(track: Track, carS: Float, max: Int): List<PaceNote> {
        val first = firstAhead(track, carS)
        return track.notes.subList(first, minOf(track.notes.size, first + max))
    }
}
