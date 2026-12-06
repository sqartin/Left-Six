package com.pacenote.core.net

import com.pacenote.core.game.Callout
import com.pacenote.core.game.Medal
import com.pacenote.core.game.Outcome
import com.pacenote.core.game.RunResult
import com.pacenote.core.game.Snapshot
import com.pacenote.core.sim.EventType
import com.pacenote.core.sim.GameEvent
import kotlin.math.roundToInt

/**
 * Turns messages into single lines of `|`-separated fields and back. Numbers travel as integers
 * (centimetres, hundredths of a second) so the format is compact, exact enough, and the same in
 * every locale. Plain text on purpose: `nc <host> 47800` shows a live game scrolling past.
 */
object Codec {
    const val PROTOCOL_VERSION = 1

    fun encode(message: Message): String = when (message) {
        is Message.Hello -> "H|${message.version}"
        is Message.Lobby -> "L|${message.stage}|${message.hostRole.ordinal}"
        is Message.Start -> "G|${message.stage}|${message.seed}|${message.hostRole.ordinal}"
        is Message.Request -> "Q|${message.what.ordinal}"
        is Message.Snap -> encode(message.snapshot)
        is Message.Event -> message.event.let { "E|${it.type.ordinal}|${milli(it.value)}|${it.arg}" }
        is Message.Call -> "C|${message.callout.ordinal}"
        is Message.Flare -> "F"
        is Message.Result -> encode(message.result)
        is Message.Ready -> "A"
        is Message.Ping -> "P"
        is Message.Bye -> "B"
    }

    /** Returns null for anything that is not exactly a message this version understands. */
    fun decode(line: String): Message? {
        val f = line.split('|')
        return try {
            when (f[0]) {
                "H" -> f.exactly(2) { Message.Hello(f[1].toInt()) }
                "L" -> f.exactly(3) { Message.Lobby(f[1].toInt(), enumAt(f[2])) }
                "G" -> f.exactly(4) { Message.Start(f[1].toInt(), f[2].toLong(), enumAt(f[3])) }
                "Q" -> f.exactly(2) { Message.Request(enumAt(f[1])) }
                "S" -> f.exactly(19) { Message.Snap(decodeSnapshot(f)) }
                "E" -> f.exactly(4) { Message.Event(GameEvent(enumAt<EventType>(f[1]), f[2].toInt() / 1000f, f[3].toInt())) }
                "C" -> f.exactly(2) { Message.Call(enumAt(f[1])) }
                "F" -> f.exactly(1) { Message.Flare }
                "R" -> f.exactly(9) { Message.Result(decodeResult(f)) }
                "A" -> f.exactly(1) { Message.Ready }
                "P" -> f.exactly(1) { Message.Ping }
                "B" -> f.exactly(1) { Message.Bye }
                else -> null
            }
        } catch (_: NumberFormatException) {
            null
        } catch (_: IndexOutOfBoundsException) {
            null
        }
    }

    private fun encode(s: Snapshot): String {
        val flags = (if (s.paused) 1 else 0) or (if (s.offroad) 2 else 0) or
            (if (s.inWater) 4 else 0) or (if (s.braking) 8 else 0)
        return "S|${s.tick}|${s.phase.ordinal}|$flags|${centi(s.countdown)}|${centi(s.carS)}|${centi(s.carLat)}" +
            "|${centi(s.speed)}|${centi(s.steer)}|${centi(s.slip)}|${centi(s.damage)}|${centi(s.timeLeft)}" +
            "|${centi(s.elapsed)}|${centi(s.penalty)}|${s.impacts}|${s.checkpointsPassed}" +
            "|${s.callout?.ordinal ?: -1}|${centi(s.flareLeft)}|${centi(s.flareCooldown)}"
    }

    private fun decodeSnapshot(f: List<String>): Snapshot {
        val flags = f[3].toInt()
        val callout = f[16].toInt()
        return Snapshot(
            tick = f[1].toInt(),
            phase = enumAt(f[2]),
            paused = flags and 1 != 0,
            countdown = centi(f[4]),
            carS = centi(f[5]),
            carLat = centi(f[6]),
            speed = centi(f[7]),
            steer = centi(f[8]),
            slip = centi(f[9]),
            offroad = flags and 2 != 0,
            inWater = flags and 4 != 0,
            braking = flags and 8 != 0,
            damage = centi(f[10]),
            timeLeft = centi(f[11]),
            elapsed = centi(f[12]),
            penalty = centi(f[13]),
            impacts = f[14].toInt(),
            checkpointsPassed = f[15].toInt(),
            callout = if (callout < 0) null else Callout.entries[callout],
            flareLeft = centi(f[17]),
            flareCooldown = centi(f[18]),
        )
    }

    private fun encode(r: RunResult): String =
        "R|${r.outcome.ordinal}|${centi(r.totalTime)}|${centi(r.penalty)}|${r.impacts}|${centi(r.damage)}" +
            "|${r.medal.ordinal}|${centi(r.progress)}|${r.splits.joinToString(";") { centi(it).toString() }}"

    private fun decodeResult(f: List<String>) = RunResult(
        outcome = enumAt<Outcome>(f[1]),
        totalTime = centi(f[2]),
        penalty = centi(f[3]),
        impacts = f[4].toInt(),
        damage = centi(f[5]),
        medal = enumAt<Medal>(f[6]),
        progress = centi(f[7]),
        splits = if (f[8].isEmpty()) emptyList() else f[8].split(';').map { centi(it) },
    )

    private inline fun <T> List<String>.exactly(count: Int, build: () -> T): T? = if (size == count) build() else null

    /** Throws IndexOutOfBounds, which [decode] treats as a malformed line, for an unknown ordinal. */
    private inline fun <reified E : Enum<E>> enumAt(field: String): E = enumValues<E>()[field.toInt()]

    private fun centi(value: Float): Int = (value * 100f).roundToInt()
    private fun centi(field: String): Float = field.toInt() / 100f
    private fun milli(value: Float): Int = (value * 1000f).roundToInt()
}
