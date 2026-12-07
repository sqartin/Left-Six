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
 *
 * The five later stages (index 4 to 8) were timed the same way, with the bot in every car
 * (`NewStagesTest` re-checks it), and the margins shrink with the [Difficulty]:
 *
 * | stage          | bot, fastest car | slowest car (Stoat) | gold          | silver | bronze |
 * | -------------- | ---------------- | ------------------- | ------------- | ------ | ------ |
 * | Skylark Moor   | 137.4 s          | 153.0 s             | 152 (1.10x)   | 176    | 204    |
 * | Rustwall Gorge | 149.0 s          | 158.9 s             | 154 (1.03x)   | 173    | 197    |
 * | Frostmere      | 224.1 s          | 253.9 s             | 238 (1.06x)   | 274    | 314    |
 * | Gullscar Point | 146.7 s          | 165.2 s             | 155 (1.06x)   | 179    | 205    |
 * | The Long Haul  | 314.2 s          | 375.5 s             | 323 (1.03x)   | 363    | 413    |
 *
 * Medium is 1.10x / 1.28x / 1.48x the fastest car's bot time, hard 1.06x / 1.22x / 1.40x, very
 * hard 1.03x / 1.16x / 1.32x: on a hard stage gold takes a run within a few percent of a crew
 * that never misses a note. Each leg of the clock is 1.7x the fastest car's time for it (never
 * less than 1.35x the slowest car's), so every car finishes, and a crew that loses a minute to
 * mistakes does not.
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
        difficulty = Difficulty.EASY,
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
        difficulty = Difficulty.MEDIUM,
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
        difficulty = Difficulty.HARD,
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
        difficulty = Difficulty.MEDIUM,
        sameRoadEveryRun = false,
    ) { seed -> RoadGenerator.layout(seed) }

    /**
     * Wide open moorland gravel: fast sweepers, blind crests and a ladder of jumps. Flat out pays
     * when the navigator says the road runs straight on over the brow, and costs dearly where a
     * crest hides a corner that closes up.
     */
    private val skylarkMoor = Stage(
        index = 4,
        name = "Skylark Moor",
        summary = "Fast moorland gravel over blind crests and a ladder of jumps. Commit when the notes say flat.",
        environment = Environment.MOOR,
        conditions = Conditions(TimeOfDay.DAY, Weather.CLEAR),
        difficulty = Difficulty.MEDIUM,
        startTime = 83f,
        goldTime = 152f,
        silverTime = 176f,
        bronzeTime = 204f,
    ) { _ ->
        TrackBuilder("Skylark Moor", halfWidth = 5.2f)
            .surface(Surface.GRAVEL).scenery(Scenery.FIELDS)
            .slope(2f)
            .crest(ahead = 110f, length = 70f, height = 2.8f)
            .straight(260f)
            .right(150f, 28f)
            .jump(ahead = 70f, length = 36f, height = 2.4f)
            .straight(200f)
            .left(85f, 40f)
            .straight(110f)
            // The Kettle: a fast right over a blind brow that closes up to a two.
            .crest(ahead = 40f, length = 60f, height = 2.6f)
            .straight(130f)
            .tightening(Side.RIGHT, 70f, 30f, 24f, 65f)
            .rock(ahead = 90f, lat = 3.8f)
            .straight(170f)
            .left(110f, 30f)
            .straight(90f)
            .checkpoint(bonus = 76f)
            .scenery(Scenery.ROCK).slope(-2f)
            .chicane(Side.LEFT, 38f, 42f)
            .straight(80f)
            // The Ladder: three jumps on the long drop off the tor, flat out if you trust it.
            .jump(ahead = 50f, length = 36f, height = 2.6f)
            .jump(ahead = 150f, length = 36f, height = 2.8f)
            .jump(ahead = 250f, length = 36f, height = 2.6f)
            .straight(340f)
            .right(13f, 88f)
            .scenery(Scenery.FARM).slope(0f)
            .animal(ahead = 80f, kind = AnimalKind.SHEEP)
            .straight(150f)
            .left(60f, 45f)
            .straight(120f)
            .crest(ahead = -35f, length = 50f, height = 2.2f)
            .right(32f, 70f)
            .straight(140f)
            .checkpoint(bonus = 75f)
            .scenery(Scenery.FIELDS).slope(3f)
            .crest(ahead = 60f, length = 60f, height = 2.4f)
            .straight(150f)
            .left(26f, 60f)
            .rock(ahead = 100f, lat = 3.6f)
            .straight(160f)
            .right(95f, 35f)
            .jump(ahead = 60f, length = 36f, height = 2.6f)
            .straight(170f)
            .chicane(Side.RIGHT, 30f, 45f, gap = 6f)
            .straight(80f)
            .left(14f, 150f)
            .straight(200f)
            .finish()
    }

    /**
     * A ledge cut into a red sandstone gorge, barely a car and a half wide, with a sheer wall on
     * one side and nothing on the other. Crests that hide hairpins, corners that close to a
     * hairpin, a chicane at the end of the only fast straight. No room for a mistake.
     */
    private val rustwallGorge = Stage(
        index = 5,
        name = "Rustwall Gorge",
        summary = "A narrow ledge up a red gorge. Corners close into hairpins over blind brows, and the drop is always there.",
        environment = Environment.GORGE,
        conditions = Conditions(TimeOfDay.DAY, Weather.CLEAR),
        // The walls close the view in: you see the next bend, rarely the one after.
        sightScale = 0.75f,
        difficulty = Difficulty.VERY_HARD,
        startTime = 101f,
        goldTime = 154f,
        silverTime = 173f,
        bronzeTime = 197f,
    ) { _ ->
        TrackBuilder("Rustwall Gorge", halfWidth = 3.7f)
            .surface(Surface.ASPHALT).scenery(Scenery.ROCK).edges(left = Edge.WALL, right = Edge.CLIFF)
            .slope(4f)
            .straight(190f)
            .right(46f, 40f)
            .straight(90f)
            .crest(ahead = 40f, length = 50f, height = 2.2f)
            .straight(110f)
            .left(28f, 55f)
            .straight(70f)
            // The Rust Steps: a three that closes into a hairpin, then the ladder, narrowing.
            .slope(7f)
            .tightening(Side.RIGHT, 34f, 40f, 11f, 140f)
            .straight(90f)
            .left(12f, 176f)
            .width(3.1f)
            .straight(80f)
            .right(11f, 178f)
            .straight(90f)
            .left(12f, 172f)
            .straight(110f)
            .checkpoint(bonus = 58f)
            .surface(Surface.GRAVEL).edges(left = Edge.CLIFF, right = Edge.WALL)
            .right(40f, 50f)
            .straight(60f)
            // The Blind Ledge: over the brow the road turns sharp and keeps on turning.
            .crest(ahead = -35f, length = 50f, height = 2.4f)
            .tightening(Side.RIGHT, 45f, 25f, 13f, 120f)
            .straight(160f)
            .chicane(Side.LEFT, 20f, 50f, gap = 4f)
            .straight(70f)
            .left(15f, 95f)
            .straight(110f)
            .checkpoint(bonus = 95f)
            // Down to the gorge floor: the one fast straight, and what waits at the end of it.
            .width(3.6f).slope(-6f).edges(left = Edge.WALL, right = Edge.CLIFF)
            .right(24f, 60f)
            .animal(ahead = 60f, kind = AnimalKind.DEER)
            .straight(120f)
            .left(70f, 30f)
            .surface(Surface.ASPHALT).slope(-1f)
            .crest(ahead = 110f, length = 60f, height = 2.2f)
            .straight(240f)
            .chicane(Side.RIGHT, 19f, 55f, gap = 3f)
            .straight(90f)
            .left(12f, 165f)
            .straight(80f)
            .surface(Surface.GRAVEL)
            .tightening(Side.RIGHT, 40f, 30f, 17f, 70f)
            .straight(120f)
            .crest(ahead = -40f, length = 60f, height = 1.8f)
            .left(13f, 100f)
            .straight(170f)
            .finish()
    }

    /**
     * Pine forest under snow. Packed snow everywhere, glassy ice where the road crosses the
     * frozen lake and on the apex of the corners that never see the sun. Slow in, slide, wait.
     */
    private val frostmere = Stage(
        index = 6,
        name = "Frostmere",
        summary = "Snow between the pines and sheet ice on the lake shore, often right where the corner is.",
        environment = Environment.SNOWFIELD,
        conditions = Conditions(TimeOfDay.DAY, Weather.SNOW),
        difficulty = Difficulty.HARD,
        startTime = 133f,
        goldTime = 238f,
        silverTime = 274f,
        bronzeTime = 314f,
    ) { _ ->
        TrackBuilder("Frostmere", halfWidth = 4.6f)
            .surface(Surface.SNOW).scenery(Scenery.WOODS)
            .straight(200f)
            .right(60f, 45f)
            .straight(120f)
            // Glass Bend: a long left that turns to ice half way round.
            .left(45f, 40f)
            .surface(Surface.ICE)
            .left(45f, 40f)
            .surface(Surface.SNOW)
            .straight(100f)
            .log(ahead = 70f, keep = Side.LEFT)
            .straight(150f)
            .tightening(Side.RIGHT, 50f, 30f, 20f, 70f)
            .straight(80f)
            .chicane(Side.LEFT, 30f, 45f, gap = 8f)
            .straight(110f)
            .left(14f, 90f)
            .straight(90f)
            .checkpoint(bonus = 124f)
            // The lake shore: the road runs out onto the ice for half a kilometre.
            .scenery(Scenery.FIELDS)
            .right(70f, 45f)
            .surface(Surface.ICE)
            .straight(160f)
            .left(70f, 40f)
            .straight(120f)
            .right(40f, 35f)
            .straight(100f)
            .surface(Surface.SNOW)
            .crest(ahead = 30f, length = 50f, height = 2f)
            .straight(100f)
            .left(14f, 160f)
            .straight(80f)
            .animal(ahead = 70f, kind = AnimalKind.DEER)
            .straight(130f)
            .right(16f, 150f)
            .straight(90f)
            .checkpoint(bonus = 125f)
            // Back into the pines, downhill: ice on the apex of the corners the sun never reaches.
            .scenery(Scenery.WOODS).slope(-3f)
            .left(28f, 50f)
            .surface(Surface.ICE)
            .tightening(Side.RIGHT, 28f, 20f, 16f, 50f)
            .surface(Surface.SNOW)
            .straight(140f)
            .rock(ahead = 90f, lat = 2.6f)
            .straight(150f)
            .chicane(Side.LEFT, 26f, 55f)
            .straight(60f)
            .left(12f, 150f)
            .straight(100f)
            .log(ahead = 50f, keep = Side.RIGHT)
            .straight(120f)
            .right(55f, 30f)
            .surface(Surface.ICE)
            .right(55f, 30f)
            .surface(Surface.SNOW)
            .straight(80f)
            .left(16f, 85f)
            .straight(170f)
            .finish()
    }

    /**
     * Along the clifftop from a harbour to a working quarry and back down over the beach. The
     * road changes under the car every few hundred metres: tarmac, gravel, wet slabs, quarry mud,
     * and three splashes through the creek on the sand.
     */
    private val gullscarPoint = Stage(
        index = 7,
        name = "Gullscar Point",
        summary = "Harbour tarmac, clifftop gravel, quarry mud and the creek over the sand. The road never stays the same.",
        environment = Environment.COAST,
        conditions = Conditions(TimeOfDay.DAY, Weather.CLEAR),
        difficulty = Difficulty.HARD,
        startTime = 114f,
        goldTime = 155f,
        silverTime = 179f,
        bronzeTime = 205f,
    ) { _ ->
        TrackBuilder("Gullscar Point", halfWidth = 4.6f)
            // The harbour: tarmac between the cottages, square at the quay.
            .surface(Surface.ASPHALT).scenery(Scenery.VILLAGE).width(4.2f)
            .straight(180f)
            .right(14f, 90f)
            .straight(90f)
            .chicane(Side.LEFT, 24f, 45f, gap = 6f)
            .straight(80f)
            .left(13f, 88f)
            // Up onto the clifftop: gravel, the sea a long way down on the right.
            .scenery(Scenery.FIELDS).width(4.6f).surface(Surface.GRAVEL).edges(left = Edge.BANK, right = Edge.BANK)
            .slope(4f)
            .straight(200f)
            // Now high enough for the drop to the sea to be a real one.
            .edges(left = Edge.BANK, right = Edge.CLIFF)
            .right(70f, 35f)
            .straight(150f)
            .crest(ahead = 50f, length = 50f, height = 2.2f)
            .straight(130f)
            // Back onto tarmac half way round a fast left: the grip comes back mid-corner.
            .left(55f, 35f)
            .surface(Surface.ASPHALT)
            .left(55f, 35f)
            .straight(150f)
            .right(26f, 55f)
            .straight(110f)
            .checkpoint(bonus = 58f)
            // The quarry: square bends between rock faces, mud on the floor.
            .scenery(Scenery.ROCK).surface(Surface.MUD).edges(left = Edge.WALL, right = Edge.WALL).slope(0f)
            .left(13f, 90f)
            .gate(ahead = 50f, keep = Side.LEFT)
            .straight(110f)
            .right(14f, 92f)
            .rock(ahead = 60f, lat = 2.4f)
            .straight(100f)
            .surface(Surface.GRAVEL)
            .tightening(Side.LEFT, 40f, 30f, 12f, 150f)
            .straight(90f)
            .right(40f, 40f)
            .edges(left = Edge.BANK, right = Edge.BANK)
            .straight(80f)
            .checkpoint(bonus = 78f)
            // Down to the beach: the creek three times, then back to the harbour.
            .scenery(Scenery.FIELDS).slope(-5f).edges(left = Edge.CLIFF, right = Edge.BANK)
            .right(24f, 60f)
            .straight(120f)
            .slope(0f).surface(Surface.MUD).edges(left = Edge.BANK, right = Edge.BANK)
            .water(ahead = 30f, length = 20f)
            .water(ahead = 120f, length = 22f)
            .straight(170f)
            .left(30f, 50f)
            .water(ahead = 50f, length = 24f)
            .straight(110f)
            .surface(Surface.GRAVEL)
            .chicane(Side.RIGHT, 28f, 40f)
            .straight(60f)
            .scenery(Scenery.VILLAGE).surface(Surface.ASPHALT).width(4.2f)
            .right(15f, 85f)
            .straight(80f)
            .left(13f, 90f)
            .straight(170f)
            .finish()
    }

    /**
     * The final exam: nearly six kilometres over moor, forest, a village and the rocks, at dusk,
     * with rain on the way. Every trick of the other stages, one after another, and no time to
     * spare for the damage.
     */
    private val longHaul = Stage(
        index = 8,
        name = "The Long Haul",
        summary = "Nearly six kilometres of everything, into the dusk and the rain. Bring the car home.",
        environment = Environment.MOOR,
        conditions = Conditions(TimeOfDay.DUSK, Weather.CLEAR),
        weatherTurn = Weather.RAIN,
        weatherTurnAt = 0.6f,
        difficulty = Difficulty.VERY_HARD,
        startTime = 111f,
        goldTime = 323f,
        silverTime = 363f,
        bronzeTime = 413f,
    ) { _ ->
        TrackBuilder("The Long Haul", halfWidth = 4.8f)
            // Over the moor: fast, blind crests and a jump.
            .surface(Surface.GRAVEL).scenery(Scenery.FIELDS).slope(2f)
            .straight(220f)
            .right(120f, 30f)
            .crest(ahead = 90f, length = 60f, height = 2.6f)
            .straight(240f)
            .left(70f, 40f)
            .jump(ahead = 70f, length = 36f, height = 2.6f)
            .straight(200f)
            .crest(ahead = 40f, length = 55f, height = 2.4f)
            .straight(130f)
            .tightening(Side.RIGHT, 60f, 30f, 20f, 70f)
            .rock(ahead = 90f, lat = 3.4f)
            .straight(180f)
            .left(13f, 90f)
            .straight(150f)
            .right(90f, 35f)
            .straight(160f)
            .checkpoint(bonus = 120f)
            // Into the trees: mud, a fork, a log, a ford and a gate.
            .scenery(Scenery.WOODS).surface(Surface.MUD).slope(-2f)
            .right(30f, 60f)
            .log(ahead = 70f, keep = Side.LEFT)
            .fork(ahead = 150f, length = 90f)
            .straight(280f)
            .chicane(Side.LEFT, 26f, 55f, gap = 6f)
            .straight(90f)
            .left(14f, 155f)
            .water(ahead = 70f, length = 24f)
            .straight(160f)
            .right(16f, 150f)
            .gate(ahead = 100f, keep = Side.RIGHT)
            .straight(200f)
            .left(45f, 40f)
            .straight(160f)
            .checkpoint(bonus = 51f)
            // The village: tarmac, square corners, a chicane by the church.
            .scenery(Scenery.VILLAGE).surface(Surface.ASPHALT).width(4.2f).slope(0f)
            .straight(120f)
            .right(13f, 90f)
            .straight(120f)
            .chicane(Side.RIGHT, 28f, 45f, gap = 8f)
            .straight(90f)
            .left(12f, 90f)
            .animal(ahead = 70f, kind = AnimalKind.COW)
            .straight(160f)
            .checkpoint(bonus = 113f)
            // Up through the rocks: a ladder of hairpins with a drop.
            .scenery(Scenery.ROCK).surface(Surface.GRAVEL).width(4f).slope(6f).edges(left = Edge.WALL, right = Edge.CLIFF)
            .right(50f, 40f)
            .straight(100f)
            .crest(ahead = -30f, length = 45f, height = 2f)
            .tightening(Side.LEFT, 36f, 30f, 12f, 145f)
            .straight(90f)
            .right(12f, 175f)
            .straight(90f)
            .left(13f, 172f)
            .straight(90f)
            .right(12f, 176f)
            .straight(110f)
            .chicane(Side.RIGHT, 22f, 45f)
            .straight(100f)
            .checkpoint(bonus = 139f)
            // Back over the top and down to the finish: fast again, and the last tricks.
            .scenery(Scenery.FIELDS).width(4.8f).slope(-3f).edges(left = Edge.BANK, right = Edge.BANK)
            .left(80f, 40f)
            .jump(ahead = 70f, length = 36f, height = 2.4f)
            .straight(260f)
            // A flat-out straight that ends in a chicane: brake on the note, not on sight.
            .chicane(Side.LEFT, 24f, 45f, gap = 5f)
            .straight(120f)
            .right(110f, 30f)
            .straight(160f)
            .crest(ahead = 60f, length = 60f, height = 2.6f)
            .straight(150f)
            .left(22f, 75f)
            .rock(ahead = 80f, lat = 3.4f)
            .straight(160f)
            .scenery(Scenery.FARM)
            .right(30f, 60f)
            .animal(ahead = 90f, kind = AnimalKind.SHEEP)
            .straight(200f)
            .left(14f, 90f)
            .straight(220f)
            .finish()
    }

    /** Every stage, by [Stage.index]: `all[i].index == i`. Saved best times and splits are keyed by that index. */
    val all: List<Stage> = listOf(ridgeRoad, switchbackPass, drownedWood, wildCard, skylarkMoor, rustwallGorge, frostmere, gullscarPoint, longHaul)

    /** The order the stage cards are shown in: easiest first, the Wild Card last. */
    val shown: List<Stage> = listOf(ridgeRoad, skylarkMoor, switchbackPass, drownedWood, gullscarPoint, frostmere, rustwallGorge, longHaul, wildCard)

    /** The stage after [index] in the order they are shown, round to the first again. */
    fun after(index: Int): Stage {
        val at = shown.indexOfFirst { it.index == index }
        return shown[(at + 1) % shown.size]
    }
}
