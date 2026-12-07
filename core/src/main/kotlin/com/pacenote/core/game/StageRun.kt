package com.pacenote.core.game

import com.pacenote.core.sim.Cabin
import com.pacenote.core.sim.CarPhysics
import com.pacenote.core.sim.CarSpec
import com.pacenote.core.sim.EventType
import com.pacenote.core.sim.GameEvent
import com.pacenote.core.sim.Hit
import com.pacenote.core.track.AnimalSpec
import com.pacenote.core.track.Edge
import com.pacenote.core.track.Fork
import com.pacenote.core.track.Hazard
import com.pacenote.core.track.HazardType
import com.pacenote.core.track.Side
import com.pacenote.core.track.Surface
import com.pacenote.core.track.Track
import com.pacenote.core.track.TrackPos
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

/**
 * One attempt at a stage, on the device that owns it. Puts the car ([CarPhysics]) on the road
 * ([Track]) and adds the rules: what it hits, the start countdown, the clock, checkpoints,
 * penalties, the weather, everything that goes wrong in the cabin, and how it ends.
 *
 * Call [step] once per [TICK]; read and clear [events] afterwards.
 */
class StageRun(
    override val stage: Stage,
    val seed: Long,
    val conditions: Conditions = stage.conditions,
    override val car: CarSpec = Garage.cars[0],
) : RunView {

    override val track: Track = stage.buildTrack(seed)
    private val body = CarPhysics(car)
    private val tuning = stage.tuning
    private val pos = TrackPos(track.startS, 0f)

    override var phase = Phase.COUNTDOWN
        private set
    override var paused = false
    override var countdown = COUNTDOWN_SECONDS
        private set
    override var timeLeft = stage.startTime
        private set
    override var elapsed = 0f
        private set
    override var penalty = 0f
        private set
    override var impacts = 0
        private set
    override var checkpointsPassed = 0
        private set
    override var callout: Callout? = null
        private set
    override var flareLeft = 0f
        private set
    override var flareCooldown = 0f
        private set
    override var result: RunResult? = null
        private set

    override val time: TimeOfDay get() = conditions.time
    override var weather = conditions.weather
        private set
    override var mud = 0f
        private set
    override var rain = 0f
        private set
    override var wipers = false
        private set
    override var doorOpen = false
        private set
    override var tabletDown = false
        private set
    override var tabletGrab = 0f
        private set
    override var tabletSlide = 0f
        private set
    override var tabletShake = 0f
        private set
    override var doorPull = 0f
        private set
    override var clutter = 0
        private set
    override var hornLeft = 0f
        private set
    override var animalId = -1
        private set
    override var animalLat = 0f
        private set
    override var animalFleeing = false
        private set
    override var animalHit = false
        private set

    override var surface = Surface.GRAVEL
        private set
    override var offroad = false
        private set
    override var inWater = false
        private set
    override var braking = false
        private set
    override var handbrake = false
        private set
    private var hurt = 0f

    // What the navigator has a hand on. A one-shot chore asked for through [cabin] holds for a moment.
    private val holding = BooleanArray(Hold.entries.size)
    private var doorPulse = 0f
    private var wiperCycle = 0f
    /** The last knock the cabin took, fading: impacts, scrapes, kerbs. */
    private var jolt = 0f
    private var bumpClock = 0f

    /** Stage time at each checkpoint; entries beyond [checkpointsPassed] are zero. */
    val splits = FloatArray(track.checkpoints.size)

    val events = ArrayList<GameEvent>()

    var tick = 0
        private set

    private val hazards = track.hazards
    private val hit = BooleanArray(hazards.size)
    private var firstLive = 0
    private var fork: Fork? = null
    private var forkLane = 0
    private var scrapeCooldown = 0f
    private var bankCooldown = 0f
    private var calloutLeft = 0f
    private var hitstop = 0f
    private var countdownAnnounced = false
    private var wasInWater = false
    private var nextAnimal = 0
    private var animalDir = 0f
    private var animalDone = BooleanArray(track.animals.size)

    init {
        body.place(track.centerX(track.startS), track.centerY(track.startS), track.headingAt(track.startS), 0f)
    }

    override val carX get() = body.x
    override val carY get() = body.y
    override val heading get() = body.heading
    override val carS get() = pos.s
    override val carLat get() = pos.lat
    override val speed get() = body.speed
    override val driftAngle get() = body.driftAngle
    override val yawRate get() = body.yawRate
    override val steer get() = body.steer
    override val slip get() = body.slip
    override val roll get() = body.roll
    override val pitch get() = body.pitch
    override val heave get() = body.heave
    override val gear get() = body.gear
    override val rpm get() = body.rpm
    override val damage get() = min(hurt, WRECK_DAMAGE)
    override fun isHazardHit(id: Int) = hit[id]

    private val wipersHeld get() = holding[Hold.WIPERS.ordinal]
    private val doorHeld get() = holding[Hold.DOOR.ordinal] || doorPulse > 0f

    /** Whether the navigator has their hand on [what] right now, as asked through [hold]. */
    fun isHeld(what: Hold): Boolean = holding[what.ordinal]

    /** Both hands rule: reaching for the wipers or the door means letting go of the tablet. */
    override val tabletHeld: Boolean
        get() = holding[Hold.TABLET.ordinal] && !wipersHeld && !doorHeld && !tabletDown

    /** In the air over a jump: the tyres have next to nothing to work with. */
    var airborne = false
        private set

    val forwardSpeed get() = body.forwardSpeed
    val steerAngle get() = body.steerAngle
    val wheelspin get() = body.wheelspin
    fun wheelTravel(out: FloatArray) = body.wheelTravel(out)

    /** Drops the car somewhere else, pointing down the road. For tests and tuning sessions. */
    fun placeAt(s: Float, lat: Float, speed: Float) {
        body.place(track.worldX(s, lat), track.worldY(s, lat), track.headingAt(s), speed)
        pos.s = s
        pos.lat = lat
        firstLive = 0
        fork = null
        forkLane = 0
    }

    /** Makes a mess of the cabin without having to crash for it. For tests and tuning sessions. */
    fun mess(mud: Float = this.mud, door: Boolean = doorOpen, tablet: Boolean = tabletDown, clutter: Int = this.clutter) {
        this.mud = mud.coerceIn(0f, 1f)
        doorOpen = door
        if (!door) doorPull = 0f
        tabletDown = tablet
        if (tablet) tabletSlide = 0f
        this.clutter = clutter.coerceAtLeast(0)
    }

    /** Puts extra seconds on the clock. For tuning sessions. */
    fun addTime(seconds: Float) {
        timeLeft += seconds
    }

    /** Skips the countdown. For tests. */
    fun startNow() {
        countdown = 0f
        phase = Phase.RUNNING
    }

    fun step(input: DriverInput) {
        if (paused) return
        tick++
        val dt = TICK

        if (calloutLeft > 0f) {
            calloutLeft -= dt
            if (calloutLeft <= 0f) callout = null
        }
        flareLeft = max(0f, flareLeft - dt)
        flareCooldown = max(0f, flareCooldown - dt)
        hornLeft = max(0f, hornLeft - dt)
        scrapeCooldown -= dt
        bankCooldown -= dt

        when (phase) {
            Phase.COUNTDOWN -> stepCountdown(dt)
            Phase.RUNNING -> stepRunning(dt, input)
            // Stage over: the car pulls itself up on the run-off.
            Phase.ENDED -> {
                drive(dt, 0f, throttle = false, brake = true, handbrake = true)
                contact(counts = false)
            }
        }
    }

    // --- what the navigator can do ----------------------------------------------------------

    /** The navigator flashes an instruction onto the driver's screen. */
    fun callout(what: Callout) {
        if (phase != Phase.RUNNING) return
        callout = what
        calloutLeft = CALLOUT_SECONDS
        events += GameEvent(EventType.CALLOUT, arg = what.ordinal)
    }

    /** The navigator lights up the hazards ahead for the driver. False while recharging. */
    fun flare(): Boolean {
        if (phase != Phase.RUNNING || flareCooldown > 0f) return false
        flareLeft = FLARE_SECONDS
        flareCooldown = FLARE_SECONDS + FLARE_RECHARGE
        events += GameEvent(EventType.FLARE)
        return true
    }

    /**
     * The navigator puts a hand on [what] ([on]) or takes it off. The tablet only stays put while
     * held; the wipers run while their switch is held; the door shuts once it has been pulled for
     * [DOOR_HOLD_SECONDS]. Holding the wipers or the door lets go of the tablet.
     */
    fun hold(what: Hold, on: Boolean) {
        if (on && phase == Phase.ENDED) return
        holding[what.ordinal] = on
        when (what) {
            Hold.WIPERS -> if (on) startWipers()
            Hold.DOOR -> if (!on) doorPull = 0f
            Hold.TABLET -> Unit
        }
    }

    /** Takes every hand off: the navigator has gone, or the run is over. */
    fun releaseHolds() {
        for (what in Hold.entries) hold(what, false)
        doorPulse = 0f
    }

    private fun startWipers() {
        if (wipers) return
        wipers = true
        wiperCycle = 0f
        cabinEvent(Cabin.WIPERS_ON)
    }

    /**
     * One-shot cabin chores. WIPERS and DOOR are held switches ([hold]); asked for here they are
     * a short hold: one sweep of the wipers, or one full pull on the door.
     */
    fun cabin(action: CabinAction) {
        if (phase == Phase.ENDED) return
        when (action) {
            CabinAction.WIPERS -> startWipers()
            CabinAction.DOOR -> if (doorOpen) doorPulse = DOOR_HOLD_SECONDS + TICK * 2f
            CabinAction.TABLET -> if (tabletDown) {
                tabletGrab += TABLET_GRAB_STEP
                if (tabletGrab >= 1f) {
                    tabletDown = false
                    tabletGrab = 0f
                    cabinEvent(Cabin.TABLET_UP)
                }
            }
            CabinAction.CLUTTER -> if (clutter > 0) {
                clutter--
                cabinEvent(Cabin.CLUTTER_CLEARED)
            }
            CabinAction.HORN -> {
                hornLeft = HORN_SECONDS
                cabinEvent(Cabin.HORN)
                if (animalId >= 0 && !animalHit) animalFleeing = true
            }
        }
    }

    fun snapshot() = Snapshot(
        tick, phase, paused, countdown, body.x, body.y, body.heading, body.velocityX, body.velocityY,
        body.yawRate, body.steer, body.slip, offroad, inWater, braking, handbrake, damage, timeLeft,
        elapsed, penalty, impacts, checkpointsPassed, callout, flareLeft, flareCooldown, weather, mud,
        rain, wipers, doorOpen, tabletDown, tabletGrab, clutter, hornLeft, animalId, animalLat,
        animalFleeing, animalHit, tabletHeld, tabletSlide, tabletShake, doorPull,
    )

    // --- the run ----------------------------------------------------------------------------

    private fun stepCountdown(dt: Float) {
        val before = ceil(countdown).toInt()
        if (!countdownAnnounced) {
            countdownAnnounced = true
            events += GameEvent(EventType.COUNT_TICK, arg = before)
        }
        countdown -= dt
        if (countdown <= 0f) {
            countdown = 0f
            phase = Phase.RUNNING
            events += GameEvent(EventType.GO)
        } else {
            val after = ceil(countdown).toInt()
            if (after < before) events += GameEvent(EventType.COUNT_TICK, arg = after)
        }
    }

    private fun stepRunning(dt: Float, input: DriverInput) {
        elapsed += dt
        timeLeft -= dt

        // A hit freezes the car for a few frames so it lands; the clock does not wait.
        if (hitstop > 0f) {
            hitstop -= dt
        } else {
            drive(dt, input.steer, input.throttle, input.brake, input.handbrake)
            contact(counts = true)
        }
        stepWeather()
        stepCabin(dt)
        stepAnimals(dt)

        val checkpoints = track.checkpoints
        while (checkpointsPassed < checkpoints.size && pos.s >= checkpoints[checkpointsPassed].s) {
            val cp = checkpoints[checkpointsPassed]
            splits[checkpointsPassed] = elapsed + penalty
            timeLeft += cp.bonus
            events += GameEvent(EventType.CHECKPOINT, value = cp.bonus, arg = checkpointsPassed)
            checkpointsPassed++
        }

        when {
            pos.s >= track.finishS -> end(Outcome.FINISHED)
            hurt >= WRECK_DAMAGE -> end(Outcome.WRECKED)
            timeLeft <= 0f -> end(Outcome.TIME_UP)
        }
    }

    private fun drive(dt: Float, steer: Float, throttle: Boolean, brake: Boolean, handbrake: Boolean) {
        braking = brake
        this.handbrake = handbrake
        val halfWidth = track.halfWidthAt(pos.s)
        offroad = abs(pos.lat) > halfWidth
        inWater = overWater()
        surface = when {
            offroad -> if (weather == Weather.SNOW) Surface.SNOW else Surface.GRASS
            inWater -> Surface.FORD
            else -> Conditions.surface(track.surfaceAt(pos.s), weather)
        }
        // The slope the car feels is the road's, less whatever angle it sits across it.
        val grade = track.gradeAt(pos.s) * cos(body.heading - track.headingAt(pos.s))
        val power = 1f - tuning.powerLostWhenWrecked * damage / WRECK_DAMAGE
        // Over the brow of a jump at speed the tyres leave the road: nothing to steer or brake with.
        val load = if (offroad) 1f else track.loadAt(pos.s, body.forwardSpeed)
        airborne = load < AIRBORNE_BELOW
        body.step(
            dt, steer, if (throttle) 1f else 0f, if (brake) 1f else 0f, handbrake, surface, grade,
            power, if (doorOpen) DOOR_DRAG else 0f, load,
        )
        // An open door catches the wind and pulls the car to its side.
        if (doorOpen) body.kick(-DOOR_PULL * body.forwardSpeed * dt)
        track.project(body.x, body.y, pos.s, pos)
    }

    private fun overWater(): Boolean {
        var i = firstLive
        while (i < hazards.size) {
            val h = hazards[i]
            if (h.startS > pos.s) break
            if (h.type == HazardType.WATER && h.endS >= pos.s && abs(pos.lat - h.lat) < h.halfWidth) return true
            i++
        }
        return false
    }

    // --- what the car runs into ---------------------------------------------------------------

    private fun contact(counts: Boolean) {
        val before = events.size
        hazards()
        lane()
        edges()
        backstop()
        if (!counts) {
            while (events.size > before) events.removeAt(events.size - 1)
            return
        }
        for (i in before until events.size) {
            val e = events[i]
            if (e.type != EventType.IMPACT) continue
            impacts++
            // Never cut short a longer hold already set, such as being put back on the road.
            hitstop = max(hitstop, HITSTOP_BASE + HITSTOP_PER_SEVERITY * e.value)
            shakeCabin(e.value)
            if (e.arg >= 0 && hazards[e.arg].type == HazardType.ROADBLOCK) penalise(stage.wrongWayPenalty)
        }
    }

    private fun hazards() {
        val rear = pos.s - car.halfLength
        val nose = pos.s + car.halfLength
        while (firstLive < hazards.size && hazards[firstLive].endS < rear - 30f) firstLive++
        var i = firstLive
        while (i < hazards.size) {
            val h = hazards[i]
            if (h.startS > nose) break
            if (h.type.solid && !hit[i] && h.endS >= rear && abs(pos.lat - h.lat) < h.halfWidth + car.halfWidth) {
                hit[i] = true
                strike(h)
            }
            i++
        }
    }

    private fun strike(h: Hazard) {
        val t = tuning
        // Clipping something off-centre swings the car round it.
        val swing = sign(pos.lat - h.lat) * -1.1f
        when (h.type) {
            HazardType.ROCK -> impact(t.rockDamage, t.rockSpeedKept, h.id, swing)
            HazardType.LOG -> impact(t.logDamage, t.logSpeedKept, h.id, swing * 0.5f)
            HazardType.BARRIER -> impact(t.barrierDamage, t.barrierSpeedKept, h.id, swing * 0.5f)
            HazardType.ROADBLOCK -> impact(t.roadblockDamage, t.roadblockSpeedKept, h.id, 0f)
            HazardType.WATER -> Unit
        }
    }

    private fun impact(baseDamage: Float, speedKept: Float, what: Int, swing: Float, carried: Float = body.speed) {
        val force = (carried / tuning.damageRefSpeed).coerceIn(MIN_FORCE, MAX_FORCE)
        hurt += baseDamage * force
        body.scaleSpeed(speedKept)
        body.kick(swing * force)
        events += GameEvent(EventType.IMPACT, value = force / MAX_FORCE, arg = what)
    }

    /** Inside a fork the median is a wall: pick a branch on the way in and stay in it. */
    private fun lane() {
        val here = track.forkAt(pos.s)
        if (here == null) {
            fork = null
            forkLane = 0
            return
        }
        val inner = Track.MEDIAN_HALF_WIDTH + car.halfWidth
        if (here !== fork) {
            fork = here
            forkLane = if (pos.lat >= 0f) 1 else -1
            if (abs(pos.lat) < inner) impact(tuning.medianDamage, tuning.medianSpeedKept, Hit.MEDIAN, 0f)
        }
        if (pos.lat * forkLane < inner) pushAcross(forkLane * inner - pos.lat, forkLane.toFloat(), 0f, 0.02f)
    }

    private fun edges() {
        val side = if (pos.lat >= 0f) Side.RIGHT else Side.LEFT
        val halfWidth = track.halfWidthAt(pos.s)
        val over = abs(pos.lat)
        when (track.edgeAt(pos.s, side)) {
            Edge.CLIFF -> if (over > halfWidth + CLIFF_MARGIN) fallOff()
            Edge.BANK, Edge.WALL -> {
                val limit = halfWidth + (if (track.edgeAt(pos.s, side) == Edge.WALL) WALL_MARGIN else Track.SHOULDER)
                if (over <= limit) return
                val into = pushAcross(-side.sign * (over - limit + 0.05f), -side.sign.toFloat(), BANK_BOUNCE, BANK_RUB)
                if (into >= BANK_MIN_IMPACT && bankCooldown <= 0f) {
                    bankCooldown = BANK_INTERVAL
                    // A glancing blow at speed still hurts: count some of the forward speed too.
                    impact(tuning.bankDamage, 1f, Hit.BANK, side.sign * 0.6f, carried = into * 2.2f + body.speed * 0.25f)
                }
            }
        }
    }

    /**
     * The road starts a little behind the start line and nothing is built behind that: backing or
     * rolling down it, the car stops there as against a bank instead of carrying on into the void.
     */
    private fun backstop() {
        if (pos.s >= BACKSTOP) return
        val h = track.headingAt(BACKSTOP)
        val nx = cos(h)
        val ny = sin(h)
        val distance = BACKSTOP - pos.s
        body.shift(nx * distance, ny * distance)
        pos.s = BACKSTOP
        body.bounce(nx, ny, 0f, BANK_RUB)
    }

    /**
     * Moves the car [distance] metres to the right across the road and takes away its speed
     * into the thing it touched, whose face points [normalSign] (+1 right, -1 left) across the road.
     * Returns the speed it was carrying into it.
     */
    private fun pushAcross(distance: Float, normalSign: Float, restitution: Float, friction: Float): Float {
        val h = track.headingAt(pos.s)
        val rx = sin(h)
        val ry = -cos(h)
        body.shift(rx * distance, ry * distance)
        pos.lat += distance
        val into = body.bounce(rx * normalSign, ry * normalSign, restitution, friction)
        if (into > 0.2f && scrapeCooldown <= 0f && body.speed > 1f) {
            scrapeCooldown = SCRAPE_INTERVAL
            jolt = max(jolt, SCRAPE_JOLT)
            events += GameEvent(EventType.SCRAPE)
        }
        return into
    }

    private fun fallOff() {
        hurt += tuning.cliffDamage
        val back = max(track.startS, pos.s - RESET_BACK)
        body.place(track.centerX(back), track.centerY(back), track.headingAt(back), 0f)
        pos.s = back
        pos.lat = 0f
        firstLive = 0
        hitstop = RESET_PAUSE
        events += GameEvent(EventType.RESET)
        events += GameEvent(EventType.IMPACT, value = 1f, arg = Hit.BANK)
        penalise(tuning.resetPenalty)
    }

    // --- weather, cabin, animals --------------------------------------------------------------

    private fun stepWeather() {
        val turn = stage.weatherTurn ?: return
        // A stage chosen to run in something other than its usual weather keeps that all the way.
        if (conditions.weather == stage.conditions.weather && progress >= stage.weatherTurnAt) weather = turn
    }

    private fun stepCabin(dt: Float) {
        val v = body.speed
        if (inWater && !wasInWater && v > 6f) {
            mud = min(1f, mud + SPLASH_MUD)
            cabinEvent(Cabin.SPLASH)
        }
        wasInWater = inWater
        if (surface == Surface.MUD) mud = min(1f, mud + MUD_PER_METRE * v * dt)
        if (surface == Surface.GRASS) mud = min(1f, mud + MUD_PER_METRE * 0.3f * v * dt)
        if (weather == Weather.RAIN || weather == Weather.SNOW) rain = min(1f, rain + RAIN_RATE * dt)
        if (wipers) {
            mud = max(0f, mud - WIPE_MUD * dt)
            rain = max(0f, rain - WIPE_RAIN * dt)
            // Let go, and the blades finish the sweep they are on before they park.
            wiperCycle += dt / WIPER_STROKE
            if (wiperCycle >= 1f) {
                wiperCycle -= 1f
                if (!wipersHeld) {
                    wipers = false
                    wiperCycle = 0f
                    cabinEvent(Cabin.WIPERS_OFF)
                }
            }
        } else if (weather == Weather.CLEAR || weather == Weather.FOG) {
            rain = max(0f, rain - DRY_RATE * dt)
        }
        stepDoor(dt)
        if (tabletDown) tabletGrab = max(0f, tabletGrab - TABLET_SLIP * dt)
        stepTablet(dt)
    }

    private fun stepDoor(dt: Float) {
        val held = doorHeld
        doorPulse = max(0f, doorPulse - dt)
        if (!doorOpen || !held) {
            doorPull = 0f
            return
        }
        doorPull += dt / DOOR_HOLD_SECONDS
        if (doorPull >= 1f - 1e-4f) {
            doorPull = 0f
            doorPulse = 0f
            doorOpen = false
            cabinEvent(Cabin.DOOR_SHUT)
        }
    }

    /**
     * The tablet on the navigator's knees. Cornering, braking, accelerating and a rough road all
     * work it loose; held, it only shakes. Let go long enough and it ends up on the floor.
     */
    private fun stepTablet(dt: Float) {
        val v = body.speed
        jolt = max(0f, jolt - JOLT_FADE * dt)
        val rough = surface.rough * min(1f, v / ROUGH_SPEED)
        // A rough road is felt as a run of small knocks, not a steady push.
        bumpClock += v * dt
        val bump = rough * (0.5f + 0.5f * sin(bumpClock * 0.9f) * sin(bumpClock * 2.3f + 1f))
        val lateral = abs(body.lateralAccel) / CarPhysics.G
        val longitudinal = abs(body.forwardAccel) / CarPhysics.G
        tabletShake = min(1f, bump * SHAKE_PER_ROUGH + jolt + (lateral + longitudinal) * SHAKE_PER_G)

        if (tabletDown) {
            tabletSlide = 0f
            return
        }
        if (tabletHeld) {
            tabletSlide = max(0f, tabletSlide - HELD_SETTLE * dt)
            return
        }
        val push = SLIDE_PER_G * (max(0f, lateral - LATERAL_GRIP) + max(0f, longitudinal - LONGITUDINAL_GRIP)) +
            SLIDE_PER_ROUGH * bump + SLIDE_PER_JOLT * jolt
        tabletSlide = (tabletSlide + (push - SETTLE) * dt).coerceIn(0f, 1f)
        if (tabletSlide >= 1f) dropTablet()
    }

    private fun dropTablet() {
        if (tabletDown) return
        tabletDown = true
        tabletGrab = 0f
        tabletSlide = 0f
        cabinEvent(Cabin.TABLET_DROP)
    }

    /** A hit throws the cabin about: the harder it is, the more comes loose. */
    private fun shakeCabin(severity: Float) {
        if (severity >= CLUTTER_SEVERITY && clutter < MAX_CLUTTER) {
            clutter++
            cabinEvent(Cabin.CLUTTER)
        }
        jolt = max(jolt, min(1f, JOLT_PER_SEVERITY * severity))
        if (!tabletDown) {
            if (severity >= (if (tabletHeld) TABLET_HELD_SEVERITY else TABLET_SEVERITY)) {
                dropTablet()
            } else if (!tabletHeld) {
                tabletSlide = min(1f, tabletSlide + SLIDE_PER_SEVERITY * severity)
            }
        }
        if (severity >= DOOR_SEVERITY && !doorOpen) {
            doorOpen = true
            cabinEvent(Cabin.DOOR_OPEN)
        }
    }

    private fun stepAnimals(dt: Float) {
        val animals = track.animals
        if (animalId < 0) {
            while (nextAnimal < animals.size && animals[nextAnimal].s < pos.s) nextAnimal++
            if (nextAnimal >= animals.size) return
            val a = animals[nextAnimal]
            // It sets off so that it is in the road as the car arrives.
            if (a.s - pos.s > ANIMAL_TRIGGER) return
            animalId = nextAnimal++
            animalDir = -a.from.sign.toFloat()
            animalLat = a.from.sign * (track.halfWidthAt(a.s) + 1.5f)
            animalFleeing = false
            animalHit = false
        }
        val a: AnimalSpec = animals[animalId]
        if (!animalHit) {
            animalLat += animalDir * a.kind.walk * (if (animalFleeing) FLEE_SPEEDUP else 1f) * dt
            if (abs(pos.s - a.s) < car.halfLength + a.kind.halfSize && abs(pos.lat - animalLat) < car.halfWidth + a.kind.halfSize) {
                animalHit = true
                impact(tuning.animalDamage, tuning.animalSpeedKept, Hit.ANIMAL, 0f)
                impacts++
                hitstop = HITSTOP_BASE
                shakeCabin(0.3f)
            }
        }
        val gone = abs(animalLat) > track.halfWidthAt(a.s) + Track.SHOULDER + 2f
        if (pos.s > a.s + 25f || (gone && pos.s > a.s)) {
            animalDone[animalId] = true
            animalId = -1
        }
    }

    private fun cabinEvent(code: Int) {
        events += GameEvent(EventType.CABIN, arg = code)
    }

    private fun penalise(seconds: Float) {
        penalty += seconds
        timeLeft -= seconds
        events += GameEvent(EventType.PENALTY, value = seconds)
    }

    private fun end(outcome: Outcome) {
        phase = Phase.ENDED
        timeLeft = max(0f, timeLeft)
        callout = null
        calloutLeft = 0f
        flareLeft = 0f
        // Official figures are to the hundredth, the same on both devices.
        val total = hundredths(elapsed + penalty)
        result = RunResult(
            outcome = outcome,
            totalTime = total,
            penalty = hundredths(penalty),
            impacts = impacts,
            damage = hundredths(damage),
            medal = if (outcome == Outcome.FINISHED) stage.medalFor(total) else Medal.NONE,
            splits = splits.take(checkpointsPassed).map { hundredths(it) },
            progress = if (outcome == Outcome.FINISHED) 1f else hundredths(progress),
        )
        events += GameEvent(EventType.STAGE_END, arg = outcome.ordinal)
        releaseHolds()
    }

    private fun hundredths(value: Float): Float = (value * 100f).roundToInt() / 100f

    companion object {
        /** The simulation always advances in steps of this size, whatever the frame rate. */
        const val TICK = 1f / 120f

        /** Tyre load below which the car counts as in the air. */
        const val AIRBORNE_BELOW = 0.5f

        const val COUNTDOWN_SECONDS = 3f
        const val CALLOUT_SECONDS = 1.6f
        const val FLARE_SECONDS = 4f
        const val FLARE_RECHARGE = 10f
        const val WRECK_DAMAGE = 100f
        const val HORN_SECONDS = 0.7f

        // The cabin. Severity is 0..1 as carried by an IMPACT event.
        const val CLUTTER_SEVERITY = 0.3f
        const val TABLET_SEVERITY = 0.45f
        const val DOOR_SEVERITY = 0.62f
        const val MAX_CLUTTER = 3
        /** A knock this hard throws the tablet even out of a hand holding it. */
        const val TABLET_HELD_SEVERITY = 0.8f
        /** Seconds the door has to be pulled, without letting go, to shut it. */
        const val DOOR_HOLD_SECONDS = 0.8f
        /** Seconds for one sweep of the wipers, there and back. */
        const val WIPER_STROKE = 0.9f
        /** Taps it takes to pick the tablet up are one over this. */
        const val TABLET_GRAB_STEP = 0.34f
        private const val TABLET_SLIP = 0.15f

        // The tablet on the navigator's knees. Slide is 0 (where it should be) to 1 (gone).
        /** G the tablet sits through without moving, sideways and fore-and-aft. */
        private const val LATERAL_GRIP = 0.35f
        private const val LONGITUDINAL_GRIP = 0.4f
        /** Slide per second per g beyond the grip. */
        private const val SLIDE_PER_G = 0.3f
        /** Slide per second on the roughest road at speed. */
        private const val SLIDE_PER_ROUGH = 0.5f
        private const val SLIDE_PER_JOLT = 0.6f
        /** Slide added by a knock too light to throw it outright, per unit of severity. */
        private const val SLIDE_PER_SEVERITY = 0.9f
        /** How fast it settles back when nothing pushes it, per second; held, much faster. */
        private const val SETTLE = 0.08f
        private const val HELD_SETTLE = 1.5f
        /** Speed at which a rough road is felt in full, m/s. */
        private const val ROUGH_SPEED = 22f
        private const val SHAKE_PER_ROUGH = 0.7f
        private const val SHAKE_PER_G = 0.25f
        private const val JOLT_PER_SEVERITY = 1.4f
        private const val SCRAPE_JOLT = 0.35f
        private const val JOLT_FADE = 2.5f
        private const val DOOR_DRAG = 0.045f
        private const val DOOR_PULL = 0.004f
        private const val SPLASH_MUD = 0.45f
        /** Windscreen covered per metre driven on mud: blind after roughly 250 m. */
        private const val MUD_PER_METRE = 0.004f
        private const val RAIN_RATE = 0.18f
        private const val DRY_RATE = 0.25f
        private const val WIPE_MUD = 0.5f
        private const val WIPE_RAIN = 1.4f

        private const val ANIMAL_TRIGGER = 75f
        private const val FLEE_SPEEDUP = 3.5f

        private const val MIN_FORCE = 0.3f
        private const val MAX_FORCE = 1.25f
        private const val HITSTOP_BASE = 0.05f
        private const val HITSTOP_PER_SEVERITY = 0.09f
        private const val BANK_BOUNCE = 0.25f
        private const val BANK_RUB = 0.03f
        private const val BANK_INTERVAL = 0.6f
        /** Sideways speed into a bank below which it only rubs. */
        private const val BANK_MIN_IMPACT = 2.2f
        private const val WALL_MARGIN = 0.8f
        private const val CLIFF_MARGIN = 1.4f
        private const val RESET_BACK = 12f
        /** Distance along the road behind which the car cannot go: the near end of the road as built. */
        private const val BACKSTOP = Track.STEP
        private const val RESET_PAUSE = 0.7f
        private const val SCRAPE_INTERVAL = 0.25f
    }
}
