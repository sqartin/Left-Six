package com.pacenote.core.game

import com.pacenote.core.track.AnimalKind
import com.pacenote.core.track.Edge
import com.pacenote.core.track.Scenery
import com.pacenote.core.track.Side
import com.pacenote.core.track.Surface
import com.pacenote.core.track.TrackBuilder

/**
 * The stage list. Each layout reads in driving order: hazards are declared just before the
 * stretch of road they sit on, as a distance into it.
 *
 * To retune a stage, change its `visibility` (how much the driver sees), its clock
 * (`startTime` plus the checkpoint bonuses), or the road itself. `StagesTest` drives every stage
 * with a bot crew and fails if a change makes one unfinishable or lets it be driven on sight.
 *
 * The clocks were set from that bot's times (113 s, 129 s and 157 s): gold is 1.12x the bot, silver
 * 1.3x, bronze 1.5x, and the clock allows 1.75x between any two checkpoints.
 */
object Stages {

    /** Open road: long straights and sweepers, a few rocks near the verge to learn on. */
    private val ridgeRoad = Stage(
        index = 0,
        name = "Hollow Farm",
        summary = "Gravel lanes between farms. Fast, open, and the sheep have right of way.",
        environment = Environment.COUNTRYSIDE,
        conditions = Conditions(TimeOfDay.DAY, Weather.CLEAR),
        startTime = 71f,
        goldTime = 127f,
        silverTime = 147f,
        bronzeTime = 170f,
    ) { _ ->
        TrackBuilder("Hollow Farm", halfWidth = 5f)
            .surface(Surface.GRAVEL).scenery(Scenery.FIELDS)
            .straight(260f)
            .slope(3f)
            .right(140f, 35f)
            .rock(ahead = 90f, lat = 3.6f)
            .straight(170f)
            .scenery(Scenery.FARM)
            .left(90f, 50f)
            .animal(ahead = 85f, kind = AnimalKind.SHEEP)
            .straight(130f)
            .slope(-2f)
            .right(70f, 60f)
            .scenery(Scenery.VILLAGE).surface(Surface.ASPHALT).width(4f)
            .straight(200f)
            .checkpoint(bonus = 65f)
            .left(55f, 70f)
            .surface(Surface.GRAVEL).width(5f).scenery(Scenery.FIELDS)
            .rock(ahead = 80f, lat = 3.4f)
            .straight(150f)
            .slope(4f)
            .right(110f, 40f)
            .left(110f, 40f)
            .scenery(Scenery.FARM)
            .animal(ahead = 120f, kind = AnimalKind.COW)
            .straight(190f)
            .slope(-4f)
            .right(45f, 80f)
            .straight(170f)
            .checkpoint(bonus = 62f)
            .left(34f, 75f)
            .surface(Surface.MUD).scenery(Scenery.FIELDS)
            .rock(ahead = 70f, lat = 3.6f)
            .straight(150f)
            .surface(Surface.GRAVEL).slope(0f)
            .right(80f, 55f)
            .animal(ahead = 150f, kind = AnimalKind.SHEEP)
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
        summary = "Tarmac hairpins with a wall on one side and nothing on the other.",
        environment = Environment.MOUNTAIN,
        conditions = Conditions(TimeOfDay.DUSK, Weather.CLEAR),
        startTime = 78f,
        goldTime = 145f,
        silverTime = 168f,
        bronzeTime = 194f,
    ) { _ ->
        TrackBuilder("Switchback Pass", halfWidth = 4f)
            .surface(Surface.ASPHALT).scenery(Scenery.ROCK).edges(left = Edge.WALL, right = Edge.CLIFF)
            .slope(6f)
            .straight(190f)
            .right(13f, 170f)
            .straight(120f)
            .left(13f, 170f)
            .straight(100f)
            .right(30f, 70f)
            .straight(80f)
            .left(22f, 95f)
            .straight(150f)
            .checkpoint(bonus = 67f)
            .width(3.4f).slope(9f)
            .right(12f, 180f)
            .straight(90f)
            .left(12f, 180f)
            .straight(90f)
            .right(12f, 175f)
            .straight(140f)
            .left(34f, 60f)
            .right(34f, 60f)
            .straight(130f)
            .checkpoint(bonus = 47f)
            .width(4f).slope(-7f).edges(left = Edge.CLIFF, right = Edge.WALL)
            .animal(ahead = 60f, kind = AnimalKind.DEER)
            .left(18f, 115f)
            .straight(110f)
            .right(14f, 160f)
            .straight(100f)
            .left(44f, 50f)
            .straight(170f)
            .checkpoint(bonus = 34f)
            .surface(Surface.GRAVEL).slope(-3f)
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
        summary = "Mud, fog, fallen trees and forks. Then it starts to rain.",
        environment = Environment.FOREST,
        conditions = Conditions(TimeOfDay.DAY, Weather.FOG),
        sightScale = 0.8f,
        weatherTurn = Weather.RAIN,
        weatherTurnAt = 0.55f,
        startTime = 71f,
        goldTime = 176f,
        silverTime = 204f,
        bronzeTime = 236f,
    ) { _ ->
        TrackBuilder("Drowned Wood", halfWidth = 4.5f)
            .surface(Surface.GRAVEL).scenery(Scenery.WOODS)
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
            .checkpoint(bonus = 87f)
            .surface(Surface.MUD).slope(-2f)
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
            .checkpoint(bonus = 85f)
            .surface(Surface.GRAVEL).slope(2f)
            .animal(ahead = 40f, kind = AnimalKind.DEER)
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
            .checkpoint(bonus = 32f)
            .surface(Surface.MUD).slope(0f)
            .right(80f, 40f)
            .gate(ahead = 70f, keep = Side.RIGHT)
            .rock(ahead = 140f, lat = 0f)
            .log(ahead = 200f, keep = Side.RIGHT)
            .straight(270f)
            .finish()
    }

    /** A different road every run, laid out by [RoadGenerator] from the seed. */
    private val wildCard = Stage(
        index = 3,
        name = "Wild Card",
        summary = "A road nobody has driven. Generated new every run.",
        environment = Environment.COUNTRYSIDE,
        conditions = Conditions(TimeOfDay.DUSK, Weather.CLEAR),
        startTime = 95f,
        goldTime = 140f,
        silverTime = 160f,
        bronzeTime = 185f,
    ) { seed -> RoadGenerator.layout(seed) }

    val all: List<Stage> = listOf(ridgeRoad, switchbackPass, drownedWood, wildCard)
}
