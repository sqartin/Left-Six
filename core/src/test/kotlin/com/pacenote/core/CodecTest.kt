package com.pacenote.core

import com.pacenote.core.game.CabinAction
import com.pacenote.core.game.Callout
import com.pacenote.core.game.Hold
import com.pacenote.core.game.Medal
import com.pacenote.core.game.Outcome
import com.pacenote.core.game.Phase
import com.pacenote.core.game.Role
import com.pacenote.core.game.RunResult
import com.pacenote.core.game.Snapshot
import com.pacenote.core.game.StageRun
import com.pacenote.core.game.Stages
import com.pacenote.core.game.TimeOfDay
import com.pacenote.core.game.Weather
import com.pacenote.core.net.Codec
import com.pacenote.core.net.LocalLink
import com.pacenote.core.net.Message
import com.pacenote.core.net.Setup
import com.pacenote.core.sim.EventType
import com.pacenote.core.sim.GameEvent
import com.pacenote.core.support.CrewBot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodecTest {

    /** Every field set to something that is not its default, in whole centimetres and hundredths. */
    private val snapshot = Snapshot(
        tick = 4812, phase = Phase.RUNNING, paused = true, countdown = 0.25f,
        x = 1234.56f, y = -987.65f, heading = -2.875f, vx = 41.5f, vy = -12.25f, yawRate = 1.375f,
        steer = -0.75f, slip = 0.5f, offroad = true, inWater = true, braking = true, handbrake = true,
        damage = 37.25f, timeLeft = 18.75f, elapsed = 62.5f, penalty = 5f, impacts = 3, checkpointsPassed = 2,
        callout = Callout.BRAKE, flareLeft = 1.5f, flareCooldown = 11.5f, weather = Weather.SNOW,
        mud = 0.25f, rain = 0.75f, wipers = true, doorOpen = true, tabletDown = true, tabletGrab = 0.5f,
        clutter = 3, hornLeft = 0.5f, animalId = 2, animalLat = -3.25f, animalFleeing = true, animalHit = true,
        tabletHeld = true, tabletSlide = 0.37f, tabletShake = 0.82f, doorPull = 0.64f,
    )

    private val setup = Setup(stage = 2, hostRole = Role.NAVIGATOR, time = TimeOfDay.NIGHT, weather = Weather.FOG, car = 1)

    private fun roundTrip(message: Message): Message? = Codec.decode(Codec.encode(message))

    @Test
    fun `every control message survives the wire`() {
        val messages = listOf(
            Message.Hello(version = Codec.PROTOCOL_VERSION, name = "Marta"),
            Message.Hello(version = 99, name = "Player"),
            Message.Lobby(setup, hostReady = true),
            Message.Lobby(Setup(), hostReady = false),
            Message.ReadyState(true),
            Message.ReadyState(false),
            Message.Start(setup, seed = -8123456789012345L),
            Message.Start(Setup(), seed = Long.MAX_VALUE),
            Message.Call(Callout.LEFT),
            Message.Flare,
            Message.Ready,
            Message.WorldReady(seed = -8123456789012345L),
            Message.WorldReady(seed = 0L),
            Message.Ping,
            Message.Bye,
            Message.Event(GameEvent(EventType.IMPACT, value = 0.875f, arg = -2)),
            Message.Event(GameEvent(EventType.CHECKPOINT, value = 42f, arg = 1)),
            Message.Event(GameEvent(EventType.PACE, value = 123.5f, arg = 17)),
        )

        for (m in messages) assertEquals(m, roundTrip(m))
    }

    @Test
    fun `every choice in every menu survives the wire`() {
        for (ask in Message.Ask.entries) assertEquals(Message.Request(ask), roundTrip(Message.Request(ask)))
        for (c in Callout.entries) assertEquals(Message.Call(c), roundTrip(Message.Call(c)))
        for (a in CabinAction.entries) assertEquals(Message.CabinDo(a), roundTrip(Message.CabinDo(a)))
        for (h in Hold.entries) for (on in listOf(true, false)) assertEquals(Message.HoldDo(h, on), roundTrip(Message.HoldDo(h, on)))
        for (t in EventType.entries) assertEquals(Message.Event(GameEvent(t, 0.5f, 3)), roundTrip(Message.Event(GameEvent(t, 0.5f, 3))))
        for (role in Role.entries) for (time in TimeOfDay.entries) for (weather in Weather.entries) {
            val s = Setup(stage = 3, hostRole = role, time = time, weather = weather, car = 2)
            assertEquals(Message.Lobby(s, true), roundTrip(Message.Lobby(s, true)))
            assertEquals(Message.Start(s, 7L), roundTrip(Message.Start(s, 7L)))
        }
    }

    @Test
    fun `a hold travels as a short line and a mangled one is refused`() {
        assertEquals("O|1|1", Codec.encode(Message.HoldDo(Hold.WIPERS, true)))
        assertEquals("O|0|0", Codec.encode(Message.HoldDo(Hold.TABLET, false)))
        for (bad in listOf("O", "O|1", "O|1|2", "O|3|1", "O|-1|0", "O|x|1", "O|1|1|1")) assertNull(bad, Codec.decode(bad))
    }

    @Test
    fun `the tablet and the door handle travel in the snapshot`() {
        val got = (roundTrip(Message.Snap(snapshot)) as Message.Snap).snapshot
        assertTrue(got.tabletHeld)
        assertEquals(0.37f, got.tabletSlide, 0f)
        assertEquals(0.82f, got.tabletShake, 0f)
        assertEquals(0.64f, got.doorPull, 0f)
        // An older snapshot line, without them, is not this version's and is refused.
        val line = Codec.encode(Message.Snap(snapshot))
        assertNull(Codec.decode(line.substringBeforeLast('|').substringBeforeLast('|').substringBeforeLast('|')))
    }

    @Test
    fun `a fully loaded snapshot survives the wire to the centimetre`() {
        assertEquals(Message.Snap(snapshot), roundTrip(Message.Snap(snapshot)))
    }

    @Test
    fun `each flag in a snapshot travels on its own`() {
        val quiet = snapshot.copy(
            paused = false, offroad = false, inWater = false, braking = false, handbrake = false, wipers = false,
            doorOpen = false, tabletDown = false, animalFleeing = false, animalHit = false, tabletHeld = false,
        )
        val one = listOf<(Snapshot) -> Snapshot>(
            { it.copy(paused = true) }, { it.copy(offroad = true) }, { it.copy(inWater = true) },
            { it.copy(braking = true) }, { it.copy(handbrake = true) }, { it.copy(wipers = true) },
            { it.copy(doorOpen = true) }, { it.copy(tabletDown = true) }, { it.copy(animalFleeing = true) },
            { it.copy(animalHit = true) }, { it.copy(tabletHeld = true) },
        )

        assertEquals(Message.Snap(quiet), roundTrip(Message.Snap(quiet)))
        for (set in one) assertEquals(Message.Snap(set(quiet)), roundTrip(Message.Snap(set(quiet))))
    }

    @Test
    fun `a snapshot with no callout and no animal survives the wire`() {
        val quiet = snapshot.copy(callout = null, animalId = -1, phase = Phase.COUNTDOWN, countdown = 2.25f)

        assertEquals(Message.Snap(quiet), roundTrip(Message.Snap(quiet)))
        for (phase in Phase.entries) for (weather in Weather.entries) for (c in Callout.entries) {
            val s = quiet.copy(phase = phase, weather = weather, callout = c)
            assertEquals(Message.Snap(s), roundTrip(Message.Snap(s)))
        }
    }

    @Test
    fun `snapshots of a real run come through within a centimetre`() {
        val run = StageRun(Stages.all[2], 3)
        val bot = CrewBot(run)
        var checked = 0
        while (run.result == null && run.tick < 120 * 40) {
            run.step(bot.drive())
            run.events.clear()
            if (run.tick % 97 != 0) continue
            val sent = run.snapshot()
            val got = (roundTrip(Message.Snap(sent)) as Message.Snap).snapshot
            assertEquals(sent.x, got.x, 0.0051f)
            assertEquals(sent.y, got.y, 0.0051f)
            assertEquals(sent.heading, got.heading, 0.00051f)
            assertEquals(sent.vx, got.vx, 0.0051f)
            assertEquals(sent.timeLeft, got.timeLeft, 0.0051f)
            assertEquals(sent.steer, got.steer, 0.0051f)
            assertEquals(
                sent.copy(x = 0f, y = 0f, heading = 0f, vx = 0f, vy = 0f, yawRate = 0f, steer = 0f, slip = 0f, damage = 0f,
                    timeLeft = 0f, elapsed = 0f, countdown = 0f, flareLeft = 0f, flareCooldown = 0f, mud = 0f, rain = 0f,
                    tabletGrab = 0f, hornLeft = 0f, animalLat = 0f, penalty = 0f, tabletSlide = 0f, tabletShake = 0f, doorPull = 0f),
                got.copy(x = 0f, y = 0f, heading = 0f, vx = 0f, vy = 0f, yawRate = 0f, steer = 0f, slip = 0f, damage = 0f,
                    timeLeft = 0f, elapsed = 0f, countdown = 0f, flareLeft = 0f, flareCooldown = 0f, mud = 0f, rain = 0f,
                    tabletGrab = 0f, hornLeft = 0f, animalLat = 0f, penalty = 0f, tabletSlide = 0f, tabletShake = 0f, doorPull = 0f),
            )
            checked++
        }
        assertTrue(checked > 20)
    }

    @Test
    fun `a result survives the wire with its splits`() {
        val result = RunResult(
            Outcome.FINISHED, totalTime = 97.25f, penalty = 5f, impacts = 2, damage = 31.5f,
            medal = Medal.SILVER, splits = listOf(31.5f, 60.25f, 84f), progress = 1f,
        )
        val early = result.copy(outcome = Outcome.WRECKED, medal = Medal.NONE, splits = emptyList(), progress = 0.25f)
        val late = result.copy(outcome = Outcome.TIME_UP, medal = Medal.NONE, splits = listOf(44.5f), progress = 0.61f)

        assertEquals(Message.Result(result), roundTrip(Message.Result(result)))
        assertEquals(Message.Result(early), roundTrip(Message.Result(early)))
        assertEquals(Message.Result(late), roundTrip(Message.Result(late)))
        for (o in Outcome.entries) for (m in Medal.entries) {
            val r = result.copy(outcome = o, medal = m)
            assertEquals(Message.Result(r), roundTrip(Message.Result(r)))
        }
    }

    @Test
    fun `the result a run reports is exactly what the other device receives`() {
        val run = StageRun(Stages.all[0], 5)
        val result = CrewBot.attempt(run)

        assertEquals(Message.Result(result), roundTrip(Message.Result(result)))
    }

    @Test
    fun `an encoded message is a single short line of plain text`() {
        val lines = listOf(
            Codec.encode(Message.Snap(snapshot)), Codec.encode(Message.Hello(2, "Name")), Codec.encode(Message.Start(setup, 5L)),
            Codec.encode(Message.Result(RunResult(Outcome.FINISHED, 1f, 0f, 0, 0f, Medal.GOLD, listOf(1f, 2f), 1f))),
        )

        for (line in lines) {
            assertFalse(line.contains('\n') || line.contains('\r'))
            assertTrue(line.all { it.code in 32..126 })
            assertTrue("${line.length} characters", line.length < 250)
        }
    }

    @Test
    fun `anything that is not a well formed message is dropped`() {
        val junk = listOf(
            "", " ", "hello", "Z|1", "H", "H|one|Name", "H|2", "H|2|a|b", "L|0", "L|0|9", "L|0|0|0|0|0", "L|0|7|0|0|0|1",
            "L|0|0|9|0|0|1", "L|0|0|0|9|0|1", "L|x|0|0|0|0|1", "G|1|0|0|0|0|notaseed", "G|1|0|0|0|0", "Y", "Y|1|1",
            "Q|99", "Q|-1", "Q|", "Q", "S|1|2|3", "E|99|0|0", "E|0|0", "E|0|x|0", "C|7", "C|-1", "C", "K|9", "K|x",
            "R|0|1|2", "R|9|1|2|3|4|0|100|", "R|0|1|2|3|4|9|100|", "R|0|1|2|3|4|0|100|1;x", "F|1", "A|0", "P|", "B|B",
            "S|" + "9|".repeat(40), "h|2|Name", "\u0000",
        )

        for (line in junk) assertNull("should not decode: '$line'", Codec.decode(line))
    }

    @Test
    fun `a snapshot with a field missing, extra or mangled is dropped`() {
        val good = Codec.encode(Message.Snap(snapshot))
        val fields = good.split('|')

        assertNull(Codec.decode(fields.dropLast(1).joinToString("|")))
        assertNull(Codec.decode("$good|0"))
        for (i in 1 until fields.size) {
            val mangled = fields.toMutableList().also { it[i] = "x" }.joinToString("|")
            assertNull("field $i mangled", Codec.decode(mangled))
        }
        // Enumerations out of range.
        assertNull(Codec.decode(fields.toMutableList().also { it[2] = "7" }.joinToString("|")))
        assertNull(Codec.decode(fields.toMutableList().also { it[19] = "9" }.joinToString("|")))
        assertNull(Codec.decode(fields.toMutableList().also { it[22] = "-1" }.joinToString("|")))
    }

    @Test
    fun `names are cleaned of anything that would break a line or a room code`() {
        assertEquals("Marta", Codec.clean("  Marta  "))
        assertEquals("ab", Codec.clean("a|b"))
        assertEquals("ab", Codec.clean("a@b"))
        assertEquals("ab", Codec.clean("a\nb\r\t\u0000"))
        assertEquals("Player", Codec.clean(""))
        assertEquals("Player", Codec.clean("   "))
        assertEquals("Player", Codec.clean("||@|"))
        assertEquals(Codec.MAX_NAME, Codec.clean("x".repeat(60)).length)
        assertEquals("Zoë Ångström", Codec.clean("Zoë Ångström"))
    }

    @Test
    fun `a name is cleaned on its way out and again on its way in`() {
        val sent = roundTrip(Message.Hello(2, "Ra|lly\nQueen of the Whole Wide World")) as Message.Hello
        assertEquals("RallyQueen of th", sent.name)
        assertEquals(2, sent.version)

        val received = Codec.decode("H|2|" + "y".repeat(40)) as Message.Hello
        assertEquals("y".repeat(Codec.MAX_NAME), received.name)
        assertEquals(Message.Hello(2, "Player"), Codec.decode("H|2|"))
    }

    @Test
    fun `numbers are whole on the wire so no locale can mangle them`() {
        val line = Codec.encode(Message.Snap(snapshot))

        assertFalse(line.contains('.') || line.contains(','))
        assertTrue(line.startsWith("S|4812|"))
        assertEquals("E|0|875|-2", Codec.encode(Message.Event(GameEvent(EventType.IMPACT, 0.875f, -2))))
        assertEquals("H|2|Marta", Codec.encode(Message.Hello(2, "Marta")))
    }

    @Test
    fun `an in-memory link carries exactly what the codec would`() {
        val (a, b) = LocalLink.pair()

        a.send(Message.Hello(2, "A|nn"))
        a.send(Message.Snap(snapshot.copy(x = 1.004f)))
        b.send(Message.Flare)

        assertEquals(Message.Hello(2, "Ann"), b.poll())
        assertEquals(1f, (b.poll() as Message.Snap).snapshot.x, 0f)
        assertNull(b.poll())
        assertEquals(Message.Flare, a.poll())
    }

    @Test
    fun `closing either end of a link closes both and stops traffic`() {
        val (a, b) = LocalLink.pair()
        assertTrue(a.isOpen && b.isOpen && a.peerPresent && b.peerPresent)
        a.send(Message.Ping)

        b.close()
        a.send(Message.Flare)

        assertFalse(a.isOpen || b.isOpen)
        assertFalse(a.peerPresent)
        assertEquals("what was already delivered can still be read", Message.Ping, b.poll())
        assertNull(b.poll())
    }

    @Test
    fun `every stage, the new ones too, travels in the room setup and both phones build the same road from it`() {
        assertEquals("nine stages need a protocol newer than the four-stage one", 5, Codec.PROTOCOL_VERSION)
        for (stage in Stages.all) {
            val start = Message.Start(Setup(stage = stage.index, hostRole = Role.DRIVER, time = TimeOfDay.DAY, weather = Weather.CLEAR, car = 0), seed = 42L)
            val back = Codec.decode(Codec.encode(start)) as Message.Start
            assertEquals(stage.index, back.setup.stage)
            assertEquals(Stages.all[back.setup.stage].buildTrack(back.seed).notes, stage.buildTrack(42L).notes)
        }
    }
}
