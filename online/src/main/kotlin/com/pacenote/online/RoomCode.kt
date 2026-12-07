package com.pacenote.online

import java.security.SecureRandom

/**
 * Room codes: five characters from an alphabet without look-alikes (no I, O, 0 or 1). The first
 * character also says which room service ([MqttLink.BROKERS]) the room is on, so the joining phone
 * goes straight to the right one: the 32 letters fall in four groups of eight, one per service.
 */
object RoomCode {
    const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    const val LENGTH = 5

    /** How many room services a code can point at. */
    const val SLOTS = 4
    private const val PER_SLOT = ALPHABET.length / SLOTS

    private val random = SecureRandom()

    /** A new code for a room on service [slot]. */
    fun random(slot: Int): String {
        require(slot in 0 until SLOTS)
        val sb = StringBuilder(LENGTH)
        sb.append(ALPHABET[slot * PER_SLOT + random.nextInt(PER_SLOT)])
        repeat(LENGTH - 1) { sb.append(ALPHABET[random.nextInt(ALPHABET.length)]) }
        return sb.toString()
    }

    /** Which service a valid code's room is on. */
    fun slot(code: String): Int = ALPHABET.indexOf(code[0]) / PER_SLOT

    fun isValid(code: String): Boolean = code.length == LENGTH && code.all { it in ALPHABET }

    /** "Pacenote Rally room code: K7QPZ": what tapping the code in the room shares. */
    fun shareText(code: String): String = "Pacenote Rally room code: ${code.uppercase()}"

    private val AFTER_WORD = Regex("(?i)\\b(?:room|code|oda|kod|kodu)\\s*(?:code|kodu)?\\s*[:#]?\\s*([a-z0-9]{5})\\b")
    private val WORD = Regex("\\b[A-Za-z0-9]{5}\\b")

    /**
     * The code in what was typed or pasted: the code alone (any case, stray spaces), or a whole
     * message such as [shareText]. Case and spaces are forgiven. Null when no code is there; a
     * five-character answer may still not be [isValid] (a mistyped code), which joining reports
     * as no such room.
     */
    fun parse(text: String): String? {
        val trimmed = text.trim()
        val squeezed = trimmed.filterNot { it.isWhitespace() }.uppercase()
        if (squeezed.length == LENGTH) return squeezed
        AFTER_WORD.find(trimmed)?.groupValues?.get(1)?.uppercase()?.let { if (isValid(it)) return it }
        // A message in other words: the one five-character word that can be a code.
        val words = WORD.findAll(trimmed).map { it.value.uppercase() }.filter { isValid(it) && it.any(Char::isDigit) }.toList()
        return words.singleOrNull()
    }
}
