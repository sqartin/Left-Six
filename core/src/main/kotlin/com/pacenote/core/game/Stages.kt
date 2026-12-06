package com.pacenote.core.game

import com.pacenote.core.track.Side
import com.pacenote.core.track.TrackBuilder

/**
 * The stage list. Each layout reads in driving order: hazards are declared just before the
 * stretch of road they sit on, as a distance into it.
 *
 * To retune a stage, change its `visibility` (how much the driver sees), its clock
 * (`startTime` plus the checkpoint bonuses), or the road itself. `StagesTest` drives every stage
 * with a bot crew and fails if a change makes one unfinishable or lets it be driven on sight.
 *
 * The clocks were set from that bot's times (78 s, 98 s and 91 s): gold is 1.12x the bot, silver
 * 1.3x, bronze 1.5x, and the clock allows 1.75x between any two checkpoints.
 */
object Stages {

    /** Open road: long straights and sweepers, a few rocks near the verge to learn on. */
    private val ridgeRoad = Stage(
        index = 0,
        name = "Ridge Road",
        summary = "Fast sweepers at dusk. Learn to call the turns.",
        light = Light.DUSK,
        visibility = 120f,
        startTime = 51f,
        goldTime = 87f,
        silverTime = 101f,
        bronzeTime = 117f,
    ) {
        TrackBuilder("Ridge Road", halfWidth = 5f)
            .straight(260f)
            .right(140f, 35f)
            .rock(ahead = 90f, lat = 3.6f)
            .straight(170f)
            .left(90f, 50f)
            .straight(130f)
            .right(70f, 60f)
            .straight(200f)
            .checkpoint(bonus = 42f)
            .left(55f, 70f)
            .rock(ahead = 80f, lat = 3.4f)
            .straight(150f)
            .right(110f, 40f)
            .left(110f, 40f)
            .straight(190f)
            .right(45f, 80f)
            .straight(170f)
            .checkpoint(bonus = 44f)
            .left(34f, 75f)
            .rock(ahead = 70f, lat = 3.6f)
            .straight(150f)
            .right(80f, 55f)
            .straight(230f)
            .left(60f, 60f)
            .rock(ahead = 120f, lat = 3.4f)
            .straight(250f)
            .finish()
    }

    /** Narrow, dark, and one hairpin after another: all about braking on the call. */
    private val switchbackPass = Stage(
        index = 1,
        name = "Switchback Pass",
        summary = "Hairpins in the dark. Brake when you are told to.",
        light = Light.NIGHT,
        visibility = 52f,
        startTime = 60f,
        goldTime = 110f,
        silverTime = 128f,
        bronzeTime = 147f,
    ) {
        TrackBuilder("Switchback Pass", halfWidth = 4f)
            .straight(190f)
            .right(13f, 170f)
            .straight(120f)
            .left(13f, 170f)
            .straight(100f)
            .right(30f, 70f)
            .straight(80f)
            .left(22f, 95f)
            .straight(150f)
            .checkpoint(bonus = 52f)
            .right(12f, 180f)
            .straight(90f)
            .left(12f, 180f)
            .straight(90f)
            .right(12f, 175f)
            .straight(140f)
            .left(34f, 60f)
            .right(34f, 60f)
            .straight(130f)
            .checkpoint(bonus = 35f)
            .left(18f, 115f)
            .straight(110f)
            .right(14f, 160f)
            .straight(100f)
            .left(44f, 50f)
            .straight(170f)
            .checkpoint(bonus = 25f)
            .right(24f, 90f)
            .straight(90f)
            .left(13f, 170f)
            .straight(150f)
            .finish()
    }

    /** Thick fog and a road full of things to hit; the forks cannot be read from the car. */
    private val drownedWood = Stage(
        index = 2,
        name = "Drowned Wood",
        summary = "Fog, fallen trees and forks. Trust the roadbook.",
        light = Light.FOG,
        visibility = 44f,
        startTime = 49f,
        goldTime = 101f,
        silverTime = 118f,
        bronzeTime = 136f,
    ) {
        TrackBuilder("Drowned Wood", halfWidth = 4.5f)
            .rock(ahead = 150f, lat = 2.2f)
            .straight(230f)
            .right(60f, 50f)
            .log(ahead = 90f, keep = Side.LEFT)
            .rock(ahead = 200f, lat = 0f)
            .straight(270f)
            .left(45f, 70f)
            .water(ahead = 30f, length = 26f)
            .fork(ahead = 110f, length = 90f)
            .straight(250f)
            .checkpoint(bonus = 47f)
            .right(40f, 80f)
            .gate(ahead = 80f, keep = Side.LEFT)
            .rock(ahead = 160f, lat = 2.4f)
            .straight(210f)
            .left(70f, 45f)
            .log(ahead = 60f, keep = Side.RIGHT)
            .water(ahead = 115f, length = 30f)
            .rock(ahead = 190f, lat = -2.4f)
            .straight(230f)
            .right(30f, 90f)
            .fork(ahead = 70f, length = 90f)
            .straight(220f)
            .checkpoint(bonus = 46f)
            .left(50f, 60f)
            .gate(ahead = 60f, keep = Side.CENTER)
            .rock(ahead = 130f, lat = -2.3f)
            .rock(ahead = 165f, lat = 2.3f)
            .straight(240f)
            .right(55f, 70f)
            .log(ahead = 70f, keep = Side.LEFT)
            .water(ahead = 115f, length = 22f)
            .straight(190f)
            .left(36f, 85f)
            .fork(ahead = 60f, length = 90f)
            .straight(210f)
            .checkpoint(bonus = 17f)
            .right(80f, 40f)
            .gate(ahead = 70f, keep = Side.RIGHT)
            .rock(ahead = 140f, lat = 0f)
            .log(ahead = 200f, keep = Side.RIGHT)
            .straight(270f)
            .finish()
    }

    val all: List<Stage> = listOf(ridgeRoad, switchbackPass, drownedWood)
}
