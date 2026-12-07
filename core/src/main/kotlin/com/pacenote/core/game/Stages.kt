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
 * The clocks were set from that bot's times (141 s, 137 s and 185 s, and 133 to 173 s on the Wild
 * Card, 154 s on average): gold is 1.12x the bot, silver 1.3x, bronze 1.5x, and the clock allows
 * 1.75x between any two checkpoints. The Wild Card's gold is a little under 1.12x its average so a
 * good crew on an easy draw still has to work for it.
 */
object Stages {

    /** Open lanes between farms, joined at square junctions, with a chicane through the village. */
    private val ridgeRoad = Stage(
        index = 0,
        name = "Hollow Farm",
        summary = "Gravel lanes between farms. Fast, then square at every junction, and the sheep have right of way.",
        environment = Environment.COUNTRYSIDE,
        conditions = Conditions(TimeOfDay.DAY, Weather.CLEAR),
        startTime = 103f,
        goldTime = 158f,
        silverTime = 183f,
        bronzeTime = 212f,
    ) { _ ->
        TrackBuilder("Hollow Farm", halfWidth = 5f)
            .surface(Surface.GRAVEL).scenery(Scenery.FIELDS)
            .straight(200f)
            .slope(3f)
            .crest(ahead = 140f, length = 70f, height = 2.6f)
            .straight(200f)
            .right(90f, 40f)
            .rock(ahead = 90f, lat = 3.6f)
            .straight(150f)
            .scenery(Scenery.FARM)
            // Through the farmyard: square left, square right.
            .left(12f, 90f)
            .animal(ahead = 70f, kind = AnimalKind.SHEEP)
            .straight(120f)
            .right(12f, 90f)
            .straight(110f)
            .slope(-2f)
            .tightening(Side.LEFT, 60f, 35f, 24f, 60f)
            .scenery(Scenery.VILLAGE).surface(Surface.ASPHALT).width(4f)
            .straight(140f)
            .chicane(Side.RIGHT, 30f, 50f, gap = 10f)
            .straight(80f)
            .checkpoint(bonus = 67f)
            .left(13f, 90f)
            .surface(Surface.GRAVEL).width(5f).scenery(Scenery.FIELDS)
            .rock(ahead = 80f, lat = 3.4f)
            .straight(160f)
            .slope(4f)
            .chicane(Side.RIGHT, 45f, 45f)
            .scenery(Scenery.FARM)
            .animal(ahead = 110f, kind = AnimalKind.COW)
            .straight(180f)
            .slope(-4f)
            .crest(ahead = 110f, length = 60f, height = 2.2f)
            .straight(160f)
            .right(20f, 80f)
            .straight(140f)
            .checkpoint(bonus = 77f)
            .left(100f, 30f)
            .surface(Surface.MUD).scenery(Scenery.FIELDS)
            .rock(ahead = 70f, lat = 3.6f)
            .straight(150f)
            .surface(Surface.GRAVEL).slope(0f)
            .right(12f, 88f)
            .animal(ahead = 70f, kind = AnimalKind.SHEEP)
            .straight(120f)
            .left(35f, 70f)
            .straight(60f)
            .right(70f, 40f)
            .rock(ahead = 120f, lat = 3.4f)
            .straight(200f)
            .left(16f, 85f)
            .straight(180f)
            .finish()
    }

    /** Narrow, dark, and one hairpin after another up a ladder of switchbacks: all about braking on the call. */
    private val switchbackPass = Stage(
        index = 1,
        name = "Switchback Pass",
        summary = "Tarmac hairpins with a wall on one side and nothing on the other.",
        environment = Environment.MOUNTAIN,
        conditions = Conditions(TimeOfDay.DUSK, Weather.CLEAR),
        startTime = 70f,
        goldTime = 154f,
        silverTime = 179f,
        bronzeTime = 206f,
    ) { _ ->
        // Every hairpin turns the same way as the climb, so the legs stack side by side.
        TrackBuilder("Switchback Pass", halfWidth = 4f)
            .surface(Surface.ASPHALT).scenery(Scenery.ROCK).edges(left = Edge.WALL, right = Edge.CLIFF)
            .slope(6f)
            .straight(170f)
            .right(13f, 180f)
            .straight(110f)
            .left(13f, 180f)
            .straight(50f)
            .chicane(Side.RIGHT, 30f, 35f, gap = 8f)
            .straight(40f)
            .tightening(Side.RIGHT, 45f, 30f, 13f, 150f)
            .straight(110f)
            .checkpoint(bonus = 72f)
            .width(3.4f).slope(9f)
            .left(12f, 180f)
            .straight(80f)
            .right(12f, 178f)
            .straight(60f)
            .left(11f, 90f)
            .straight(30f)
            .right(11f, 90f)
            .straight(60f)
            .left(12f, 178f)
            .straight(100f)
            .chicane(Side.RIGHT, 34f, 40f)
            .straight(90f)
            .checkpoint(bonus = 58f)
            .width(4f).slope(-7f).edges(left = Edge.CLIFF, right = Edge.WALL)
            .right(18f, 100f)
            .animal(ahead = 60f, kind = AnimalKind.DEER)
            .crest(ahead = 50f, length = 60f, height = 2f)
            .straight(100f)
            .tightening(Side.LEFT, 60f, 35f, 20f, 70f)
            .straight(110f)
            .right(14f, 150f)
            .straight(90f)
            .left(40f, 60f)
            .straight(130f)
            .checkpoint(bonus = 41f)
            .surface(Surface.GRAVEL).slope(-3f)
            .right(24f, 70f)
            .straight(80f)
            .left(13f, 160f)
            .straight(70f)
            .right(12f, 90f)
            .straight(140f)
            .finish()
    }

    /** Thick fog and a road full of things to hit, twisting between the trees; the forks cannot be read from the car. */
    private val drownedWood = Stage(
        index = 2,
        name = "Drowned Wood",
        summary = "Mud, fog, fallen trees and forks. Then it starts to rain.",
        environment = Environment.FOREST,
        conditions = Conditions(TimeOfDay.DAY, Weather.FOG),
        sightScale = 0.7f,
        weatherTurn = Weather.RAIN,
        weatherTurnAt = 0.55f,
        startTime = 89f,
        goldTime = 208f,
        silverTime = 241f,
        bronzeTime = 278f,
    ) { _ ->
        TrackBuilder("Drowned Wood", halfWidth = 4.5f)
            .surface(Surface.GRAVEL).scenery(Scenery.WOODS)
            .rock(ahead = 150f, lat = 2.2f)
            .straight(230f)
            .chicane(Side.RIGHT, 26f, 60f)
            .straight(60f)
            .tightening(Side.LEFT, 55f, 30f, 22f, 60f)
            .log(ahead = 90f, keep = Side.LEFT)
            .rock(ahead = 200f, lat = 0f)
            .straight(270f)
            .right(14f, 90f)
            .water(ahead = 30f, length = 26f)
            .fork(ahead = 110f, length = 90f)
            .straight(250f)
            .checkpoint(bonus = 103f)
            .surface(Surface.MUD).slope(-2f)
            .chicane(Side.LEFT, 30f, 50f, gap = 10f)
            .straight(30f)
            .right(40f, 60f)
            .gate(ahead = 80f, keep = Side.LEFT)
            .rock(ahead = 160f, lat = 2.4f)
            .straight(210f)
            .left(14f, 160f)
            .log(ahead = 60f, keep = Side.RIGHT)
            .water(ahead = 115f, length = 30f)
            .rock(ahead = 190f, lat = -2.4f)
            .straight(230f)
            .right(30f, 90f)
            .fork(ahead = 70f, length = 90f)
            .straight(220f)
            .checkpoint(bonus = 102f)
            .surface(Surface.GRAVEL).slope(2f)
            .animal(ahead = 40f, kind = AnimalKind.DEER)
            .crest(ahead = -40f, length = 60f, height = 2f)
            .left(40f, 60f)
            .gate(ahead = 60f, keep = Side.CENTER)
            .rock(ahead = 130f, lat = -2.3f)
            .rock(ahead = 165f, lat = 2.3f)
            .straight(240f)
            .tightening(Side.RIGHT, 50f, 35f, 20f, 70f)
            .log(ahead = 70f, keep = Side.LEFT)
            .water(ahead = 115f, length = 22f)
            .straight(190f)
            .chicane(Side.LEFT, 25f, 55f)
            .straight(40f)
            .left(36f, 60f)
            .fork(ahead = 60f, length = 90f)
            .straight(210f)
            .checkpoint(bonus = 31f)
            .surface(Surface.MUD).slope(0f)
            .right(13f, 90f)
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
        goldTime = 170f,
        silverTime = 200f,
        bronzeTime = 232f,
        sameRoadEveryRun = false,
    ) { seed -> RoadGenerator.layout(seed) }

    val all: List<Stage> = listOf(ridgeRoad, switchbackPass, drownedWood, wildCard)
}
