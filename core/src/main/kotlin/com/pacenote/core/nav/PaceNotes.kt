package com.pacenote.core.nav

import com.pacenote.core.sim.CarPhysics
import com.pacenote.core.track.NoteKind
import com.pacenote.core.track.PaceNote
import com.pacenote.core.track.Side
import com.pacenote.core.track.Surface
import com.pacenote.core.track.Track
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Turns the road's notes into what a co-driver would say. Everything here is worked out from
 * the road as built: the radius and length of each turn and how far the car is from it.
 */
object PaceNotes {
    private val GRADE_WORDS = arrayOf("", "Square", "Sharp", "Medium", "Easy", "Fast", "Flat")

    /** "Sharp right", "Left hairpin", "Rock left", ... with no distance. */
    fun name(note: PaceNote): String = when (note.kind) {
        NoteKind.TURN -> (if (note.long) "Long " else "") + GRADE_WORDS[note.grade].let {
            if (note.long) it.lowercase() else it
        } + " " + note.side.name.lowercase() + note.modifiers
        NoteKind.HAIRPIN -> "${note.side.name.lowercase().replaceFirstChar { it.uppercase() }} hairpin" + note.modifiers
        else -> note.text
    }

    /** Distances are read to the nearest ten, or fifty once they are long. */
    fun roundDistance(metres: Float): Int = when {
        metres >= 150f -> (metres / 50f).roundToInt() * 50
        metres >= 15f -> (metres / 10f).roundToInt() * 10
        else -> 0
    }

    /**
     * The full call for the note at [index] with the car [distance] metres short of it at
     * [speed]: the note, how far, what it runs into, and a warning if the car is too fast for it.
     */
    fun call(track: Track, index: Int, distance: Float, speed: Float, grip: Float = 0.8f): String {
        val note = track.notes[index]
        val sb = StringBuilder(name(note))
        val d = roundDistance(distance)
        if (d > 0) sb.append(", ").append(d).append(" metres")
        val follow = linked(track, index)
        if (follow != null) sb.append(", into ").append(name(follow).lowercase())
        onto(track, index)?.let { sb.append(", onto ").append(it.label) }
        if (isCorner(note) && speed > safeSpeed(note, grip) * 1.25f) sb.append(", prepare to brake")
        return sb.toString()
    }

    /**
     * The next corner if it starts so soon after this one ends that they must be read together.
     * A crest or jump is read with the corner beyond it the same way: "Crest, into sharp left".
     */
    fun linked(track: Track, index: Int): PaceNote? {
        val note = track.notes[index]
        if (!isCorner(note) && !isBrow(note)) return null
        val end = note.s + note.length
        for (i in index + 1 until track.notes.size) {
            val n = track.notes[i]
            if (n.s - end > LINK_GAP) return null
            if (isCorner(n)) return n
        }
        return null
    }

    /** The surface the road turns to part way round the corner at [index], if it does. */
    fun onto(track: Track, index: Int): Surface? {
        val note = track.notes[index]
        if (!isCorner(note)) return null
        for (i in index + 1 until track.notes.size) {
            val n = track.notes[i]
            if (n.s >= note.s + note.length - 1f) break
            if (n.kind == NoteKind.SURFACE && n.s > note.s + 1f) return Surface.entries[n.number]
        }
        return null
    }

    fun isCorner(note: PaceNote) = note.kind == NoteKind.TURN || note.kind == NoteKind.HAIRPIN

    /** A crest or jump: blind over the top, with whatever comes next read with it. */
    fun isBrow(note: PaceNote) = note.kind == NoteKind.CREST || note.kind == NoteKind.JUMP

    fun radius(note: PaceNote): Float =
        if (note.angleDeg <= 0f) Float.MAX_VALUE else note.length / Math.toRadians(note.angleDeg.toDouble()).toFloat()

    /** The speed a corner can be taken at on a surface with this much grip, in m/s. */
    fun safeSpeed(note: PaceNote, grip: Float): Float = sqrt(grip * CarPhysics.G * radius(note)) * 0.82f

    /** Which way to point the driver for this note, or CENTER when it has no side. */
    fun side(note: PaceNote): Side = note.side

    private const val LINK_GAP = 45f
}
