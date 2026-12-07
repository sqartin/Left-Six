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
    /**
     * 5: nine stages (a stage index means a different road to a phone with only four), jumps and
     * ice, and crest notes. Phones on different versions are told so in the room.
     */
    const val PROTOCOL_VERSION = 5
    const val MAX_NAME = 16
    private const val SNAP_FIELDS = 33

    fun encode(message: Message): String = when (message) {
        is Message.Hello -> "H|${message.version}|${clean(message.name)}"
        is Message.Lobby -> "L|${setup(message.setup)}|${bit(message.hostReady)}"
        is Message.ReadyState -> "Y|${bit(message.ready)}"
        is Message.Start -> "G|${setup(message.setup)}|${message.seed}"
        is Message.Request -> "Q|${message.what.ordinal}"
        is Message.Snap -> encode(message.snapshot)
        is Message.Event -> message.event.let { "E|${it.type.ordinal}|${milli(it.value)}|${it.arg}" }
        is Message.Call -> "C|${message.callout.ordinal}"
        is Message.Flare -> "F"
        is Message.CabinDo -> "K|${message.action.ordinal}"
        is Message.HoldDo -> "O|${message.what.ordinal}|${bit(message.on)}"
        is Message.Result -> encode(message.result)
        is Message.Ready -> "A"
        is Message.WorldReady -> "W|${message.seed}"
        is Message.Ping -> "P"
        is Message.Bye -> "B"
    }

    /** Returns null for anything that is not exactly a message this version understands. */
    fun decode(line: String): Message? {
        val f = line.split('|')
        return try {
            when (f[0]) {
                "H" -> f.exactly(3) { Message.Hello(f[1].toInt(), clean(f[2])) }
                "L" -> f.exactly(7) { Message.Lobby(setup(f, 1), f[6] == "1") }
                "Y" -> f.exactly(2) { Message.ReadyState(f[1] == "1") }
                "G" -> f.exactly(7) { Message.Start(setup(f, 1), f[6].toLong()) }
                "Q" -> f.exactly(2) { Message.Request(enumAt(f[1])) }
                "S" -> f.exactly(SNAP_FIELDS) { Message.Snap(decodeSnapshot(f)) }
                "E" -> f.exactly(4) { Message.Event(GameEvent(enumAt<EventType>(f[1]), f[2].toInt() / 1000f, f[3].toInt())) }
                "C" -> f.exactly(2) { Message.Call(enumAt(f[1])) }
                "F" -> f.exactly(1) { Message.Flare }
                "K" -> f.exactly(2) { Message.CabinDo(enumAt(f[1])) }
                "O" -> f.exactly(3) { if (f[2] == "0" || f[2] == "1") Message.HoldDo(enumAt(f[1]), f[2] == "1") else null }
                "R" -> f.exactly(9) { Message.Result(decodeResult(f)) }
                "A" -> f.exactly(1) { Message.Ready }
                "W" -> f.exactly(2) { Message.WorldReady(f[1].toLong()) }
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

    private fun setup(s: Setup) = "${s.stage}|${s.hostRole.ordinal}|${s.time.ordinal}|${s.weather.ordinal}|${s.car}"

    private fun setup(f: List<String>, at: Int) =
        Setup(f[at].toInt(), enumAt(f[at + 1]), enumAt(f[at + 2]), enumAt(f[at + 3]), f[at + 4].toInt())

    /** Names go on the wire as typed, minus anything that would break a line apart. */
    fun clean(name: String): String =
        name.filter { it != '|' && it != '@' && !it.isISOControl() }.trim().take(MAX_NAME).ifEmpty { "Player" }

    private fun bit(b: Boolean) = if (b) "1" else "0"

    private fun encode(s: Snapshot): String {
        val flags = (if (s.paused) 1 else 0) or (if (s.offroad) 2 else 0) or
            (if (s.inWater) 4 else 0) or (if (s.braking) 8 else 0) or (if (s.handbrake) 16 else 0) or
            (if (s.wipers) 32 else 0) or (if (s.doorOpen) 64 else 0) or (if (s.tabletDown) 128 else 0) or
            (if (s.animalFleeing) 256 else 0) or (if (s.animalHit) 512 else 0) or (if (s.tabletHeld) 1024 else 0)
        return "S|${s.tick}|${s.phase.ordinal}|$flags|${centi(s.countdown)}|${centi(s.x)}|${centi(s.y)}" +
            "|${milli(s.heading)}|${centi(s.vx)}|${centi(s.vy)}|${milli(s.yawRate)}|${centi(s.steer)}|${centi(s.slip)}" +
            "|${centi(s.damage)}|${centi(s.timeLeft)}|${centi(s.elapsed)}|${centi(s.penalty)}|${s.impacts}" +
            "|${s.checkpointsPassed}|${s.callout?.ordinal ?: -1}|${centi(s.flareLeft)}|${centi(s.flareCooldown)}" +
            "|${s.weather.ordinal}|${centi(s.mud)}|${centi(s.rain)}|${centi(s.tabletGrab)}|${s.clutter}" +
            "|${centi(s.hornLeft)}|${s.animalId}|${centi(s.animalLat)}" +
            "|${centi(s.tabletSlide)}|${centi(s.tabletShake)}|${centi(s.doorPull)}"
    }

    private fun decodeSnapshot(f: List<String>): Snapshot {
        val flags = f[3].toInt()
        val callout = f[19].toInt()
        return Snapshot(
            tick = f[1].toInt(),
            phase = enumAt(f[2]),
            paused = flags and 1 != 0,
            countdown = centi(f[4]),
            x = centi(f[5]),
            y = centi(f[6]),
            heading = f[7].toInt() / 1000f,
            vx = centi(f[8]),
            vy = centi(f[9]),
            yawRate = f[10].toInt() / 1000f,
            steer = centi(f[11]),
            slip = centi(f[12]),
            offroad = flags and 2 != 0,
            inWater = flags and 4 != 0,
            braking = flags and 8 != 0,
            handbrake = flags and 16 != 0,
            damage = centi(f[13]),
            timeLeft = centi(f[14]),
            elapsed = centi(f[15]),
            penalty = centi(f[16]),
            impacts = f[17].toInt(),
            checkpointsPassed = f[18].toInt(),
            callout = if (callout < 0) null else Callout.entries[callout],
            flareLeft = centi(f[20]),
            flareCooldown = centi(f[21]),
            weather = enumAt(f[22]),
            mud = centi(f[23]),
            rain = centi(f[24]),
            wipers = flags and 32 != 0,
            doorOpen = flags and 64 != 0,
            tabletDown = flags and 128 != 0,
            tabletGrab = centi(f[25]),
            clutter = f[26].toInt(),
            hornLeft = centi(f[27]),
            animalId = f[28].toInt(),
            animalLat = centi(f[29]),
            animalFleeing = flags and 256 != 0,
            animalHit = flags and 512 != 0,
            tabletHeld = flags and 1024 != 0,
            tabletSlide = centi(f[30]),
            tabletShake = centi(f[31]),
            doorPull = centi(f[32]),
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
