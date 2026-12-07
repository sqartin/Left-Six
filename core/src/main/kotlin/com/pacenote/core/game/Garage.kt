package com.pacenote.core.game

import com.pacenote.core.sim.CarSpec

/** The cars a crew can pick. Each is the same model of physics with different numbers. */
object Garage {
    val cars: List<CarSpec> = listOf(
        CarSpec(name = "Kestrel"),
        // Lighter and rear-driven: quicker to turn, quicker to bite.
        CarSpec(
            name = "Stoat", mass = 1050f, yawInertia = 1350f, power = 150_000f, maxDrive = 8_200f,
            driveRear = 1f, catchAssist = 0.25f, lockSlow = 0.66f,
        ),
        // Heavy four-wheel drive: slower to change direction, hard to upset.
        CarSpec(
            name = "Ox", mass = 1500f, yawInertia = 2400f, power = 215_000f, maxDrive = 11_500f,
            driveRear = 0.5f, catchAssist = 0.55f, brakeG = 1.05f,
        ),
    )

    val blurbs: List<String> = listOf(
        "Four-wheel drive, even-tempered. The one to learn in.",
        "Light, rear-driven and eager to slide. Fast in good hands.",
        "Heavy and planted. Slow to turn, hard to upset.",
    )

    fun car(index: Int): CarSpec = cars[index.coerceIn(0, cars.lastIndex)]
}
