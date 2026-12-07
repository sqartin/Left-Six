package com.pacenote.render

import com.pacenote.core.game.Phase
import com.pacenote.core.game.RunView
import com.pacenote.core.game.StageRun
import com.pacenote.core.game.TimeOfDay
import com.pacenote.core.game.Weather
import com.pacenote.core.track.Surface

/**
 * A plain copy of everything one frame of the world needs from a run, so the game thread can
 * fill one ([capture]) while the GL thread draws from another ([copyFrom]). Capturing does not
 * allocate once the hazard list has been sized.
 */
class FrameState {
    var carX = 0f
    var carY = 0f
    var carZ = 0f
    var heading = 0f
    var carS = 0f
    var carLat = 0f
    var speed = 0f
    var steer = 0f
    /** Front wheel angle in radians, right positive. */
    var steerAngle = 0f
    var slip = 0f
    var wheelspin = 0f
    var roll = 0f
    var pitch = 0f
    var heave = 0f
    var driftAngle = 0f
    var surface = Surface.GRAVEL
    var offroad = false
    var inWater = false
    var braking = false
    var handbrake = false
    var damage = 0f
    var doorOpen = false
    var flareLeft = 0f
    var weather = Weather.CLEAR
    var time = TimeOfDay.DAY
    var sight = 240f
    var animalId = -1
    var animalLat = 0f
    var animalFleeing = false
    var animalHit = false
    var phase = Phase.COUNTDOWN
    /** How far each wheel is pushed up into its arch, metres: front-left, front-right, rear-left, rear-right. */
    val wheelTravel = FloatArray(4)
    /** Indexed by hazard id. */
    var hazardHit = BooleanArray(0); private set
    var hazardCount = 0; private set

    fun capture(run: RunView) {
        carX = run.carX; carY = run.carY; carZ = run.carZ
        heading = run.heading
        carS = run.carS; carLat = run.carLat
        speed = run.speed
        steer = run.steer
        slip = run.slip
        roll = run.roll; pitch = run.pitch; heave = run.heave
        driftAngle = run.driftAngle
        surface = run.surface
        offroad = run.offroad; inWater = run.inWater
        braking = run.braking; handbrake = run.handbrake
        damage = run.damage
        doorOpen = run.doorOpen
        flareLeft = run.flareLeft
        weather = run.weather; time = run.time
        sight = run.sight
        animalId = run.animalId; animalLat = run.animalLat
        animalFleeing = run.animalFleeing; animalHit = run.animalHit
        phase = run.phase

        val n = run.track.hazards.size
        if (hazardHit.size < n) hazardHit = BooleanArray(n)
        hazardCount = n
        for (i in 0 until n) hazardHit[i] = run.isHazardHit(i)

        val car = run.car
        if (run is StageRun) {
            run.wheelTravel(wheelTravel)
            steerAngle = run.steerAngle
            wheelspin = run.wheelspin
        } else {
            // A run mirrored over the network only carries the body's attitude: work the rest out from it.
            val r = roll * car.trackWidth / 2f
            val f = pitch * car.frontAxle
            val b = pitch * car.rearAxle
            wheelTravel[0] = -heave - r - f
            wheelTravel[1] = -heave + r - f
            wheelTravel[2] = -heave - r + b
            wheelTravel[3] = -heave + r + b
            // The same lock the driver's phone gives the car, from the same steer, speed and surface.
            steerAngle = car.roadWheelAngle(steer, speed, surface)
            wheelspin = if (handbrake) 0f else slip * 0.5f
        }
    }

    fun copyFrom(other: FrameState) {
        carX = other.carX; carY = other.carY; carZ = other.carZ
        heading = other.heading
        carS = other.carS; carLat = other.carLat
        speed = other.speed
        steer = other.steer; steerAngle = other.steerAngle
        slip = other.slip; wheelspin = other.wheelspin
        roll = other.roll; pitch = other.pitch; heave = other.heave
        driftAngle = other.driftAngle
        surface = other.surface
        offroad = other.offroad; inWater = other.inWater
        braking = other.braking; handbrake = other.handbrake
        damage = other.damage
        doorOpen = other.doorOpen
        flareLeft = other.flareLeft
        weather = other.weather; time = other.time
        sight = other.sight
        animalId = other.animalId; animalLat = other.animalLat
        animalFleeing = other.animalFleeing; animalHit = other.animalHit
        phase = other.phase
        System.arraycopy(other.wheelTravel, 0, wheelTravel, 0, 4)
        if (hazardHit.size < other.hazardCount) hazardHit = BooleanArray(other.hazardCount)
        hazardCount = other.hazardCount
        System.arraycopy(other.hazardHit, 0, hazardHit, 0, other.hazardCount)
    }

    fun isHazardHit(id: Int): Boolean = id < hazardCount && hazardHit[id]
}
