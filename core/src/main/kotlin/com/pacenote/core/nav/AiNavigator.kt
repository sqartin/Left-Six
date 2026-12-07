package com.pacenote.core.nav

import com.pacenote.core.game.CabinAction
import com.pacenote.core.game.Callout
import com.pacenote.core.game.Hold
import com.pacenote.core.game.Phase
import com.pacenote.core.game.StageRun
import com.pacenote.core.sim.Cabin
import com.pacenote.core.sim.EventType
import com.pacenote.core.sim.GameEvent
import com.pacenote.core.track.NoteKind
import com.pacenote.core.track.Side
import kotlin.math.max

/**
 * Who is in the other seat when you drive alone. They differ in how early they read a note,
 * how quickly they deal with the cabin, and how they talk.
 */
enum class Personality(
    val label: String,
    val blurb: String,
    /** Seconds of driving ahead of a note at which it is read. */
    val leadSeconds: Float,
    val minLead: Float,
    /** Seconds before they react to mud, an open door or an animal. */
    val reaction: Float,
    /** Voice pitch and speed, 1 is normal. */
    val pitch: Float,
    val rate: Float,
) {
    MARTA("Marta", "Calm and early. Reads every note the same way twice.", 3.4f, 55f, 0.8f, 1.0f, 1.05f),
    DEDE("Dede", "Late, loud and usually right. Hold on.", 2.1f, 35f, 1.6f, 1.25f, 1.35f),
    UNIT7("Unit 7", "A machine. Never late, never impressed.", 4.2f, 70f, 0.3f, 0.7f, 0.95f);

    /** How this navigator says [plain]. */
    fun say(plain: String, urgent: Boolean): String = when (this) {
        MARTA -> plain
        DEDE -> if (urgent) "${plain.substringBefore(',')}! ${plain.uppercase()}!" else "$plain!"
        UNIT7 -> plain.replace(", ", ". ") + "."
    }

    fun remark(cabinCode: Int): String? = when (cabinCode) {
        Cabin.TABLET_DROP -> when (this) {
            MARTA -> "I have dropped the notes. One moment."
            DEDE -> "The notes! I've lost the notes!"
            UNIT7 -> "Roadbook unavailable."
        }
        Cabin.TABLET_UP -> when (this) {
            MARTA -> "Notes are back."
            DEDE -> "Got them, got them!"
            UNIT7 -> "Roadbook restored."
        }
        Cabin.DOOR_OPEN -> when (this) {
            MARTA -> "Your door is open."
            DEDE -> "The door! The DOOR!"
            UNIT7 -> "Door fault."
        }
        Cabin.SPLASH -> when (this) {
            MARTA -> "Wipers."
            DEDE -> "I can't see a thing!"
            UNIT7 -> "Visibility zero. Wiping."
        }
        else -> null
    }
}

/**
 * The computer in the navigator's seat. It reads the same roadbook a human navigator would,
 * times each call from the car's real speed and distance to the note, and does the cabin jobs
 * a navigator does. It never touches the steering or the pedals.
 *
 * It plays by a human navigator's rules: it keeps a hand on the tablet, lets go of it to hold
 * the wipers or pull the door, and cannot read a tablet that is on the floor or sliding about.
 * With [grip] false it never holds the tablet at all, like a careless player: for tests and tuning.
 */
class AiNavigator(val personality: Personality, private val grip: Boolean = true) {
    private var next = 0
    private var wiperWait = 0f
    private var doorWait = 0f
    private var hornWait = 0f
    private var tabletWait = 0f
    private var wiping = false
    private var pulling = false
    /** Back on the tablet to save it; the chores wait until it has settled. */
    private var saving = false

    /** Whether the notes can be read right now: the tablet is up and held, or at least still. */
    var reading = true
        private set

    /** Call once per simulation tick, after the run has stepped. Adds [EventType.PACE] events to it. */
    fun update(run: StageRun, dt: Float) {
        if (run.phase == Phase.ENDED) return
        if (run.isHeld(Hold.TABLET) != grip) run.hold(Hold.TABLET, grip)
        if (run.phase != Phase.RUNNING) return
        chores(run, dt)
        // No reading with the notes on the floor, or sliding about on the knees.
        reading = !run.tabletDown && (run.tabletHeld || run.tabletSlide < READ_SLIDE)
        if (!reading) return

        val notes = run.track.notes
        while (next < notes.size && notes[next].s < run.carS + 4f) next++
        if (next >= notes.size) return
        val note = notes[next]
        val distance = note.s - run.carS
        val lead = max(personality.minLead, run.speed * personality.leadSeconds)
        if (distance > lead) return

        run.events += GameEvent(EventType.PACE, value = distance, arg = next)
        val tooFast = PaceNotes.isCorner(note) && run.speed > PaceNotes.safeSpeed(note, run.surface.grip) * 1.25f
        when {
            tooFast -> run.callout(Callout.BRAKE)
            PaceNotes.isCorner(note) && note.grade <= 4 ->
                run.callout(if (note.side == Side.LEFT) Callout.LEFT else Callout.RIGHT)
            note.kind == NoteKind.FORK || note.kind == NoteKind.LOG || note.kind == NoteKind.GATE ->
                if (note.side != Side.CENTER) run.callout(if (note.side == Side.LEFT) Callout.LEFT else Callout.RIGHT)
                else run.callout(Callout.CAUTION)
            note.kind == NoteKind.ROCK || note.kind == NoteKind.ANIMALS || note.kind == NoteKind.NARROW ->
                run.callout(Callout.CAUTION)
            else -> Unit
        }
        // A linked corner is read with this one, so do not read it again.
        val linked = PaceNotes.linked(run.track, next)
        next++
        if (linked != null) while (next < notes.size && notes[next] !== linked) next++
        if (linked != null) next++
    }

    private fun chores(run: StageRun, dt: Float) {
        val r = personality.reaction
        // Both hands rule: while a hand is on the dash the tablet is loose. If it starts to go,
        // the chore waits and the hand goes back to the tablet until it has settled.
        if (saving) {
            if (run.tabletDown || run.tabletSlide < SAFE_SLIDE) saving = false
        } else if (grip && !run.tabletDown && run.tabletSlide > LET_GO_SLIDE && (wiping || pulling)) {
            saving = true
        }

        if (!wiping) {
            if (run.blinded > 0.25f) {
                wiperWait += dt
                if (wiperWait >= r) wiping = true
            } else wiperWait = 0f
        } else if (run.blinded < 0.05f) {
            // Clear: let go, and the blades park at the end of the sweep.
            wiping = false
            wiperWait = 0f
        }
        val wipe = wiping && !saving
        if (run.isHeld(Hold.WIPERS) != wipe) run.hold(Hold.WIPERS, wipe)

        if (run.doorOpen) {
            doorWait += dt
            if (doorWait >= r) pulling = true
        } else {
            doorWait = 0f
            pulling = false
        }
        val pull = pulling && !saving
        if (run.isHeld(Hold.DOOR) != pull) run.hold(Hold.DOOR, pull)

        if (run.animalId >= 0 && !run.animalFleeing && !run.animalHit) {
            hornWait += dt
            if (hornWait >= r) run.cabin(CabinAction.HORN)
        } else hornWait = 0f

        if (run.tabletDown) {
            tabletWait += dt
            if (tabletWait >= r * 0.8f) {
                tabletWait = 0f
                run.cabin(CabinAction.TABLET)
            }
        } else tabletWait = 0f
        if (run.clutter > 0) run.cabin(CabinAction.CLUTTER)
    }

    private companion object {
        /** Slid further than this, a loose tablet cannot be read. */
        const val READ_SLIDE = 0.2f
        /** Slid this far during a chore, the chore waits: hand back on the tablet. */
        const val LET_GO_SLIDE = 0.55f
        /** Settled enough to let go again. */
        const val SAFE_SLIDE = 0.15f
    }
}
