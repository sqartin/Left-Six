package com.pacenote.core.track

enum class NoteKind { TURN, HAIRPIN, ROCK, LOG, WATER, GATE, FORK, CHECKPOINT, FINISH, NARROW, SURFACE, ANIMALS, CREST, JUMP }

/**
 * One line of the navigator's roadbook.
 *
 * [side] means: the direction of a turn, where a rock sits, or which side to keep
 * for a log, gate or fork.
 */
data class PaceNote(
    val s: Float,
    val kind: NoteKind,
    val side: Side = Side.CENTER,
    /** Turn severity, 1 (tightest) to 6 (flat out). Zero for non-turns. */
    val grade: Int = 0,
    val angleDeg: Float = 0f,
    val long: Boolean = false,
    /** One-based checkpoint number. */
    val number: Int = 0,
    /** Metres of road a turn, crest or jump takes up; zero for everything else. */
    val length: Float = 0f,
    /** The turn runs straight on into a tighter one the same way. */
    val tightens: Boolean = false,
    /** The turn starts on, or just over, a crest: blind until the car is over the top. */
    val crest: Boolean = false,
) {
    val text: String
        get() = when (kind) {
            NoteKind.TURN -> "${sideWord()} $grade${if (long) " long" else ""}$modifiers"
            NoteKind.HAIRPIN -> "Hairpin ${side.name.lowercase()}$modifiers"
            NoteKind.ROCK -> "Rock ${if (side == Side.CENTER) "middle" else side.name.lowercase()}"
            NoteKind.LOG -> "Log, keep ${side.name.lowercase()}"
            NoteKind.WATER -> "Water"
            NoteKind.GATE -> if (side == Side.CENTER) "Gate, middle" else "Gate, keep ${side.name.lowercase()}"
            NoteKind.FORK -> "Fork, take ${side.name.lowercase()}"
            NoteKind.NARROW -> "Narrows"
            NoteKind.SURFACE -> "Onto ${Surface.entries[number].label}"
            NoteKind.ANIMALS -> "Caution, animals"
            NoteKind.CHECKPOINT -> "Checkpoint $number"
            NoteKind.FINISH -> "Finish"
            NoteKind.CREST -> "Crest"
            NoteKind.JUMP -> "Jump"
        }

    /** Notes the driver has to slow down or pick a side for. */
    val demandsAction: Boolean
        get() = when (kind) {
            NoteKind.TURN -> grade <= 3
            NoteKind.CHECKPOINT, NoteKind.FINISH, NoteKind.SURFACE, NoteKind.CREST -> false
            else -> true
        }

    /** " tightens", " over crest", or both, as said after the corner. */
    val modifiers: String
        get() = (if (tightens) " tightens" else "") + (if (crest) " over crest" else "")

    private fun sideWord() = if (side == Side.LEFT) "Left" else "Right"

    companion object {
        /** Grades by radius in metres: under 16 is a 1, 160 and over is a 6. */
        private val GRADE_RADII = floatArrayOf(16f, 26f, 40f, 62f, 100f)

        fun gradeFor(radius: Float): Int {
            for (i in GRADE_RADII.indices) if (radius < GRADE_RADII[i]) return i + 1
            return 6
        }

        fun forTurn(s: Float, dir: Side, radius: Float, angleDeg: Float): PaceNote {
            val grade = gradeFor(radius)
            val length = radius * Math.toRadians(angleDeg.toDouble()).toFloat()
            return if (grade == 1 && angleDeg >= 140f) {
                PaceNote(s, NoteKind.HAIRPIN, dir, grade, angleDeg, length = length)
            } else {
                PaceNote(s, NoteKind.TURN, dir, grade, angleDeg, long = angleDeg >= 110f, length = length)
            }
        }
    }
}
