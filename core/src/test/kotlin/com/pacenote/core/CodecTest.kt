package com.pacenote.core

import com.pacenote.core.game.Callout
import com.pacenote.core.game.Medal
import com.pacenote.core.game.Outcome
import com.pacenote.core.game.Phase
import com.pacenote.core.game.Role
import com.pacenote.core.game.RunResult
import com.pacenote.core.game.Snapshot
import com.pacenote.core.net.Codec
import com.pacenote.core.net.Message
import com.pacenote.core.sim.EventType
import com.pacenote.core.sim.GameEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class CodecTest {

    private val snapshot = Snapshot(
        tick = 4812, phase = Phase.RUNNING, paused = false, countdown = 0f,
        carS = 1234.56f, carLat = -3.25f, speed = 41.5f, steer = -0.75f, slip = 0.5f,
        offroad = true, inWater = false, braking = true, damage = 37.25f,
        timeLeft = 18.75f, elapsed = 62.5f, penalty = 5f, impacts = 3, checkpointsPassed = 2,
        callout = Callout.BRAKE, flareLeft = 1.5f, flareCooldown = 11.5f,
    )

    private fun roundTrip(message: Message): Message? = Codec.decode(Codec.encode(message))

    @Test
    fun `every control message survives the wire`() {
        val messages = listOf(
            Message.Hello(version = 1),
            Message.Lobby(stage = 2, hostRole = Role.NAVIGATOR),
            Message.Start(stage = 1, seed = -8123456789012345L, hostRole = Role.DRIVER),
            Message.Request(Message.Ask.RETRY),
            Message.Request(Message.Ask.RESUME),
            Message.Call(Callout.LEFT),
            Message.Flare,
            Message.Ready,
            Message.Ping,
            Message.Bye,
            Message.Event(GameEvent(EventType.IMPACT, value = 0.875f, arg = -2)),
            Message.Event(GameEvent(EventType.CHECKPOINT, value = 42f, arg = 1)),
        )

        for (m in messages) assertEquals(m, roundTrip(m))
    }

    @Test
    fun `a snapshot survives the wire to the centimetre`() {
        assertEquals(Message.Snap(snapshot), roundTrip(Message.Snap(snapshot)))
    }

    @Test
    fun `a snapshot with no callout showing survives the wire`() {
        val quiet = snapshot.copy(callout = null, paused = true, phase = Phase.COUNTDOWN, countdown = 2.25f)

        assertEquals(Message.Snap(quiet), roundTrip(Message.Snap(quiet)))
    }

    @Test
    fun `a result survives the wire with its splits`() {
        val result = RunResult(
            Outcome.FINISHED, totalTime = 97.25f, penalty = 5f, impacts = 2, damage = 31.5f,
            medal = Medal.SILVER, splits = listOf(31.5f, 60.25f, 84f), progress = 1f,
        )
        val early = result.copy(outcome = Outcome.WRECKED, medal = Medal.NONE, splits = emptyList(), progress = 0.25f)

        assertEquals(Message.Result(result), roundTrip(Message.Result(result)))
        assertEquals(Message.Result(early), roundTrip(Message.Result(early)))
    }

    @Test
    fun `an encoded message is a single line`() {
        assertFalse(Codec.encode(Message.Snap(snapshot)).contains('\n'))
    }

    @Test
    fun `anything that is not a well formed message is dropped`() {
        val junk = listOf(
            "", "hello", "Z|1", "H", "H|one", "L|0", "L|0|9", "G|1|notaseed|0", "Q|99",
            "S|1|2|3", "E|99|0|0", "C|7", "R|0|1|2", "S|" + "9|".repeat(40),
        )

        for (line in junk) assertNull("should not decode: '$line'", Codec.decode(line))
    }
}
