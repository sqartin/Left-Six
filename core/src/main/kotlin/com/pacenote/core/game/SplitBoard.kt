package com.pacenote.core.game

/**
 * The crew's fastest finished run on a stage, checkpoint by checkpoint, so a run can be told at
 * each checkpoint and at the line whether it is up or down on it. Immutable; [record] gives a new
 * board when a run beats it. [encode] and [decode] keep it in a plain string on the device.
 */
class SplitBoard(
    /** Stage time of the best finished run, or null when there is none yet. */
    val total: Float?,
    /** Its time at each checkpoint. */
    val splits: FloatArray,
) {
    /** Seconds up (negative) or down (positive) on the best run at checkpoint [index]; null with nothing to compare. */
    fun delta(index: Int, split: Float): Float? =
        if (total != null && index in splits.indices) split - splits[index] else null

    /** Seconds up (negative) or down (positive) on the best run at the finish; null with nothing to compare. */
    fun finishDelta(time: Float): Float? = total?.let { time - it }

    /** This board, or a new one if [result] is a finished run faster than the best. */
    fun record(result: RunResult): SplitBoard {
        if (result.outcome != Outcome.FINISHED) return this
        if (total != null && result.totalTime >= total) return this
        return SplitBoard(result.totalTime, result.splits.toFloatArray())
    }

    fun encode(): String = if (total == null) "" else total.toString() + ";" + splits.joinToString(",")

    companion object {
        val EMPTY = SplitBoard(null, FloatArray(0))

        fun decode(text: String?): SplitBoard {
            if (text.isNullOrEmpty()) return EMPTY
            val parts = text.split(';')
            if (parts.size != 2) return EMPTY
            val total = parts[0].toFloatOrNull()?.takeIf { it.isFinite() && it > 0f } ?: return EMPTY
            val splits = if (parts[1].isEmpty()) FloatArray(0) else {
                val list = parts[1].split(',').map { it.toFloatOrNull()?.takeIf { v -> v.isFinite() } ?: return EMPTY }
                list.toFloatArray()
            }
            return SplitBoard(total, splits)
        }
    }
}
