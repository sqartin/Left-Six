package com.pacenote.render

import com.pacenote.core.game.Environment
import com.pacenote.core.track.Edge
import com.pacenote.core.track.Scenery
import com.pacenote.core.track.Track
import com.pacenote.core.track.TrackPos
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

enum class PropKind(
    /** Small enough to be left out of the distance: drawn only near the car. */
    val detail: Boolean = false,
) {
    TREE, PINE, TALL_TREE, BUSH(true), HEDGE, FENCE, HAY, HOUSE, BARN, CHURCH, STONE_WALL, TROUGH(true), BOULDER, SCREE(true), SHED,
    // Dressing drawn only from the model library.
    GRASS(true), STUMP(true), LOG_PILE(true), CLUTTER(true), CART, TRACTOR, PARKED_CAR, LAMP, SIGN(true), CAMP, CROPS(true),
}

/**
 * One piece of scenery. ([x], [y], [z]) is where it meets the ground; [yaw] turns its local +x
 * to that world direction, and for things that face the road, local +y points at the road.
 * [clear] is how far it reaches towards the road from its centre.
 */
class Prop(
    val kind: PropKind, val x: Float, val y: Float, val z: Float, val yaw: Float,
    val scale: Float, val clear: Float, val seed: Int,
    /** The centreline sample it was placed from; decides which chunk draws it. */
    val sample: Int,
    /** Far from the road: drawn with fewer triangles. */
    val far: Boolean,
)

/**
 * Dresses the land beside the road from `Track.sceneryAt`. Everything is decided by hashing the
 * centreline sample index, so two devices with the same track get the same world, prop for
 * prop. Nothing is ever placed on the road or the drivable verge of any stretch of road,
 * including one that happens to pass close by.
 *
 * [density] (0.5..1) thins out everything that is not right by the roadside.
 */
class SceneryPlacer(private val terrain: Terrain, private val density: Float = 1f) {
    private val track = terrain.track
    private val env = terrain.environment
    private val pos = TrackPos()
    private val out = ArrayList<Prop>()
    private var churchDone = false
    private var lastBuildingS = floatArrayOf(-100f, -100f)

    fun place(): List<Prop> {
        out.clear()
        churchDone = false
        lastBuildingS[0] = -100f; lastBuildingS[1] = -100f
        val n = terrain.samples
        for (i in 1 until n - 1) {
            val s = i * Track.STEP
            val scenery = track.sceneryAt(s)
            for (side in 0..1) {
                val rng = Rng(M.hash(i, side + 1000))
                val edge = terrain.edgeAt(i, side)
                // Where the first row of things can stand: on top of the bank or wall, or below a cliff.
                val near = when (edge) {
                    Edge.BANK -> 4.9f
                    Edge.WALL -> 4.6f
                    Edge.CLIFF -> 12f
                }
                when (scenery) {
                    Scenery.FIELDS -> fields(i, side, edge, near, rng)
                    Scenery.VILLAGE -> village(i, side, edge, near, rng)
                    Scenery.FARM -> farm(i, side, edge, near, rng)
                    Scenery.ROCK -> rock(i, side, near, rng)
                    Scenery.WOODS -> woods(i, side, edge, near, rng)
                }
            }
        }
        return ArrayList(out)
    }

    private fun thin(rng: Rng, p: Float): Boolean = rng.next() < p * density

    private fun fields(i: Int, side: Int, edge: Edge, near: Float, rng: Rng) {
        when (env) {
            Environment.MOOR -> return moor(i, side, edge, near, rng)
            Environment.COAST -> return clifftop(i, side, edge, near, rng)
            Environment.SNOWFIELD -> return snowOpen(i, side, near, rng)
            else -> Unit
        }
        // Long runs of hedge, then fence, then open, changing every 60 m or so.
        val run = M.unit(M.hash(i / 30, side + 55))
        if (edge == Edge.BANK) {
            if (run < 0.42f) { if (i % 2 == 0) add(PropKind.HEDGE, i, side, near + 0.7f, 0f, 0f, 1f, 0.75f, rng) }
            else if (run < 0.75f) { if (i % 2 == 0) add(PropKind.FENCE, i, side, near + 0.5f, 0f, 0f, 1f, 0.15f, rng) }
        }
        if (thin(rng, 0.05f)) add(treeKind(rng), i, side, rng.range(near + 4f, 26f), rng.range(-1f, 1f), rng.range(0f, 6.28f), rng.range(0.8f, 1.35f), 1.6f, rng)
        if (thin(rng, 0.06f)) add(treeKind(rng), i, side, rng.range(26f, 95f), rng.range(-1f, 1f), rng.range(0f, 6.28f), rng.range(0.9f, 1.6f), 1.6f, rng, far = true)
        if (thin(rng, 0.018f)) {
            // A few bales left where they were rolled.
            val d = rng.range(near + 6f, 34f)
            val count = 1 + rng.int(3)
            for (k in 0 until count) add(PropKind.HAY, i, side, d + k * 2.1f, rng.range(-3f, 3f), rng.range(0f, 3.14f), 1f, 0.9f, rng)
        }
        if (thin(rng, 0.03f)) add(PropKind.BUSH, i, side, rng.range(near + 1.5f, 18f), 0f, rng.range(0f, 6.28f), rng.range(0.7f, 1.2f), 0.9f, rng)
        tufts(i, side, edge, rng, 0.25f)
        if (thin(rng, 0.004f)) add(PropKind.SIGN, i, side, near + 0.9f, 0f, 0f, 1f, 0.3f, rng)
        if (thin(rng, 0.003f)) add(PropKind.CAMP, i, side, near + rng.range(6f, 12f), 0f, 0f, 1f, 3.6f, rng)
    }

    /** Open moor: drystone walls that come and go, gorse, a few wind-bent trees, rocks in the heather. */
    private fun moor(i: Int, side: Int, edge: Edge, near: Float, rng: Rng) {
        val run = M.unit(M.hash(i / 45, side + 61))
        if (edge == Edge.BANK && run < 0.45f && i % 2 == 0) add(PropKind.STONE_WALL, i, side, near + 0.6f, 0f, 0f, 1f, 0.35f, rng)
        if (thin(rng, 0.035f)) add(PropKind.BUSH, i, side, rng.range(near + 1.2f, 20f), rng.range(-1f, 1f), rng.range(0f, 6.28f), rng.range(0.8f, 1.4f), 0.9f, rng)
        if (thin(rng, 0.03f)) add(PropKind.BOULDER, i, side, rng.range(near + 2f, 40f), rng.range(-1f, 1f), rng.range(0f, 6.28f), rng.range(0.5f, 1.3f), 1.5f, rng)
        if (thin(rng, 0.012f)) add(treeKind(rng), i, side, rng.range(near + 6f, 40f), 0f, rng.range(0f, 6.28f), rng.range(0.7f, 1.05f), 1.4f, rng)
        if (thin(rng, 0.02f)) add(if (rng.chance(0.5f)) PropKind.BOULDER else treeKind(rng), i, side, rng.range(40f, 110f), 0f, rng.range(0f, 6.28f), rng.range(1f, 2.2f), 2f, rng, far = true)
        if (thin(rng, 0.006f)) add(PropKind.SIGN, i, side, near + 0.9f, 0f, 0f, 1f, 0.3f, rng)
        tufts(i, side, edge, rng, 0.35f)
    }

    /** Clifftop over the sea: post-and-wire fencing, thrift and thistle, nothing tall enough to catch the wind. */
    private fun clifftop(i: Int, side: Int, edge: Edge, near: Float, rng: Rng) {
        if (edge == Edge.BANK && i % 2 == 0 && M.unit(M.hash(i / 35, side + 83)) < 0.6f) add(PropKind.FENCE, i, side, near + 0.5f, 0f, 0f, 1f, 0.15f, rng)
        if (thin(rng, 0.03f)) add(PropKind.BUSH, i, side, rng.range(near + 1.5f, 16f), 0f, rng.range(0f, 6.28f), rng.range(0.6f, 1f), 0.9f, rng)
        if (thin(rng, 0.02f)) add(PropKind.BOULDER, i, side, rng.range(near + 2f, 30f), rng.range(-1f, 1f), rng.range(0f, 6.28f), rng.range(0.5f, 1.2f), 1.5f, rng)
        if (thin(rng, 0.008f)) add(PropKind.TREE, i, side, rng.range(near + 8f, 40f), 0f, rng.range(0f, 6.28f), rng.range(0.6f, 0.9f), 1.4f, rng)
        if (edge != Edge.CLIFF && thin(rng, 0.004f)) add(PropKind.CAMP, i, side, near + rng.range(6f, 12f), 0f, 0f, 1f, 3.6f, rng)
        if (thin(rng, 0.005f)) add(PropKind.SIGN, i, side, near + 0.9f, 0f, 0f, 1f, 0.3f, rng)
        tufts(i, side, edge, rng, 0.3f)
    }

    /** A frozen lake shore: open snow, a few pines standing alone, rocks showing through. */
    private fun snowOpen(i: Int, side: Int, near: Float, rng: Rng) {
        if (thin(rng, 0.03f)) add(PropKind.PINE, i, side, rng.range(near + 3f, 30f), rng.range(-1f, 1f), rng.range(0f, 6.28f), rng.range(0.7f, 1.2f), 1.3f, rng)
        if (thin(rng, 0.05f)) add(PropKind.PINE, i, side, rng.range(30f, 100f), 0f, rng.range(0f, 6.28f), rng.range(0.9f, 1.5f), 1.6f, rng, far = true)
        if (thin(rng, 0.025f)) add(PropKind.BOULDER, i, side, rng.range(near + 1.5f, 25f), rng.range(-1f, 1f), rng.range(0f, 6.28f), rng.range(0.5f, 1.2f), 1.5f, rng)
        if (thin(rng, 0.006f)) add(PropKind.SIGN, i, side, near + 0.9f, 0f, 0f, 1f, 0.3f, rng)
    }

    /** Rough grass and weeds where the mown verge ends. */
    private fun tufts(i: Int, side: Int, edge: Edge, rng: Rng, p: Float) {
        if (edge == Edge.WALL || env == Environment.SNOWFIELD) return
        val foot = terrain.clearance(i, side) + MARGIN + 0.35f
        if (thin(rng, p)) add(PropKind.GRASS, i, side, foot + rng.range(0f, 1.2f), rng.range(-1f, 1f), 0f, rng.range(0.8f, 1.3f), 0.3f, rng)
        if (thin(rng, p * 0.6f)) add(PropKind.GRASS, i, side, foot + rng.range(1.2f, 5f), rng.range(-1f, 1f), 0f, rng.range(0.9f, 1.6f), 0.3f, rng)
    }

    private fun village(i: Int, side: Int, edge: Edge, near: Float, rng: Rng) {
        val s = i * Track.STEP
        if (edge != Edge.CLIFF && !churchDone && side == 1 && track.sceneryAt(s - 40f) == Scenery.VILLAGE && track.sceneryAt(s + 20f) == Scenery.VILLAGE) {
            if (add(PropKind.CHURCH, i, side, near + 15f, 0f, 0f, 1f, 7.5f, rng, facing = true)) {
                churchDone = true
                lastBuildingS[side] = s + 12f
            }
        }
        if (edge != Edge.CLIFF && s - lastBuildingS[side] > 14f && rng.chance(0.5f)) {
            val setback = rng.range(8.5f, 13f)
            if (add(PropKind.HOUSE, i, side, near + setback, 0f, rng.range(-0.12f, 0.12f), rng.range(0.9f, 1.15f), 5.2f, rng, facing = true)) lastBuildingS[side] = s
        }
        if (edge == Edge.BANK && i % 2 == 0 && M.unit(M.hash(i / 14, side + 77)) < 0.7f) add(PropKind.STONE_WALL, i, side, near + 0.4f, 0f, 0f, 1f, 0.35f, rng)
        if (thin(rng, 0.04f)) add(PropKind.TREE, i, side, rng.range(near + 14f, 40f), 0f, rng.range(0f, 6.28f), rng.range(0.9f, 1.3f), 1.6f, rng)
        if (thin(rng, 0.05f)) add(treeKind(rng), i, side, rng.range(34f, 90f), 0f, rng.range(0f, 6.28f), rng.range(0.9f, 1.5f), 1.6f, rng, far = true)
        if (thin(rng, 0.04f)) add(PropKind.BUSH, i, side, rng.range(near + 1.6f, 7f), 0f, rng.range(0f, 6.28f), rng.range(0.6f, 1f), 0.9f, rng)
        // Street lamps down one side, the odd parked car and a market cart.
        if (side == 0 && i % 12 == 5 && edge != Edge.CLIFF) add(PropKind.LAMP, i, side, near + 1.6f, 0f, 0f, 1f, 0.3f, rng)
        if (edge == Edge.BANK && rng.chance(0.015f)) add(PropKind.PARKED_CAR, i, side, near + 4.2f, 0f, rng.range(-0.15f, 0.15f), 1f, 2.3f, rng)
        if (edge == Edge.BANK && rng.chance(0.02f)) add(PropKind.CLUTTER, i, side, near + 3.2f, 0f, 0f, 1f, 1.9f, rng)
        tufts(i, side, edge, rng, 0.2f)
    }

    private fun farm(i: Int, side: Int, edge: Edge, near: Float, rng: Rng) {
        val s = i * Track.STEP
        if (edge != Edge.CLIFF && s - lastBuildingS[side] > 46f && rng.chance(0.12f)) {
            val kind = if (rng.chance(0.7f)) PropKind.BARN else PropKind.SHED
            if (add(kind, i, side, near + rng.range(13f, 22f), 0f, rng.range(-0.3f, 0.3f), rng.range(0.9f, 1.2f), 7f, rng, facing = true)) lastBuildingS[side] = s
        }
        if (edge == Edge.BANK && i % 2 == 0 && M.unit(M.hash(i / 40, side + 91)) < 0.8f) add(PropKind.FENCE, i, side, near + 0.5f, 0f, 0f, 1f, 0.15f, rng)
        if (rng.chance(0.012f)) add(PropKind.TROUGH, i, side, near + 2.2f, 0f, 0f, 1f, 0.5f, rng)
        if (thin(rng, 0.03f)) {
            val d = rng.range(near + 4f, 22f)
            for (k in 0 until 2 + rng.int(3)) add(PropKind.HAY, i, side, d + (k % 2) * 1.7f, k * 1.2f, rng.range(-0.2f, 0.2f), 1f, 0.9f, rng)
        }
        if (thin(rng, 0.035f)) add(PropKind.TREE, i, side, rng.range(near + 5f, 30f), 0f, rng.range(0f, 6.28f), rng.range(0.9f, 1.4f), 1.6f, rng)
        if (thin(rng, 0.05f)) add(treeKind(rng), i, side, rng.range(30f, 95f), 0f, rng.range(0f, 6.28f), rng.range(0.9f, 1.5f), 1.6f, rng, far = true)
        if (edge != Edge.CLIFF && rng.chance(0.004f)) add(PropKind.TRACTOR, i, side, near + rng.range(4f, 9f), 0f, 0f, 1f, 2.4f, rng)
        if (edge != Edge.CLIFF && rng.chance(0.006f)) add(PropKind.CART, i, side, near + rng.range(3f, 8f), 0f, 0f, 1f, 2.2f, rng)
        if (rng.chance(0.02f)) add(PropKind.CLUTTER, i, side, near + rng.range(2.5f, 6f), 0f, 0f, 1f, 1.9f, rng)
        if (thin(rng, 0.02f)) add(PropKind.LOG_PILE, i, side, near + rng.range(2f, 7f), 0f, 0f, rng.range(0.8f, 1.2f), 1.5f, rng)
        if (thin(rng, 0.012f)) {
            // A strip of standing crop.
            val d = rng.range(near + 5f, 20f)
            for (k in 0 until 2) add(PropKind.CROPS, i, side, d + k * 1.6f, rng.range(-0.6f, 0.6f), 0f, 1f, 0.8f, rng)
        }
        tufts(i, side, edge, rng, 0.22f)
    }

    private fun rock(i: Int, side: Int, near: Float, rng: Rng) {
        if (env == Environment.COAST) return quarry(i, side, near, rng)
        if (env == Environment.GORGE) return gorge(i, side, near, rng)
        if (thin(rng, 0.09f)) add(PropKind.BOULDER, i, side, rng.range(near + 0.8f, 16f), rng.range(-1f, 1f), rng.range(0f, 6.28f), rng.range(0.6f, 1.9f), 1.7f, rng)
        if (thin(rng, 0.08f)) add(PropKind.SCREE, i, side, rng.range(near + 0.5f, 22f), rng.range(-1f, 1f), rng.range(0f, 6.28f), rng.range(0.7f, 1.3f), 1.6f, rng)
        if (thin(rng, 0.035f)) add(PropKind.PINE, i, side, rng.range(near + 2f, 34f), 0f, rng.range(0f, 6.28f), rng.range(0.7f, 1.25f), 1.3f, rng)
        if (thin(rng, 0.05f)) add(if (rng.chance(0.5f)) PropKind.PINE else PropKind.BOULDER, i, side, rng.range(34f, 100f), 0f, rng.range(0f, 6.28f), rng.range(1f, 2.4f), 2.2f, rng, far = true)
        tufts(i, side, terrain.edgeAt(i, side), rng, 0.18f)
        if (thin(rng, 0.012f)) add(PropKind.STUMP, i, side, rng.range(near + 1f, 10f), 0f, 0f, 1f, 0.6f, rng)
    }

    /** A working quarry: spoil heaps, cut blocks, timber and crates, crags behind. */
    private fun quarry(i: Int, side: Int, near: Float, rng: Rng) {
        if (thin(rng, 0.1f)) add(PropKind.BOULDER, i, side, rng.range(near + 0.8f, 14f), rng.range(-1f, 1f), rng.range(0f, 6.28f), rng.range(0.6f, 1.6f), 1.7f, rng)
        if (thin(rng, 0.09f)) add(PropKind.SCREE, i, side, rng.range(near + 0.5f, 18f), rng.range(-1f, 1f), rng.range(0f, 6.28f), rng.range(0.7f, 1.3f), 1.6f, rng)
        if (thin(rng, 0.05f)) add(PropKind.BOULDER, i, side, rng.range(20f, 80f), 0f, rng.range(0f, 6.28f), rng.range(1.6f, 2.6f), 2.2f, rng, far = true)
        if (rng.chance(0.02f)) add(PropKind.LOG_PILE, i, side, near + rng.range(2f, 6f), 0f, 0f, rng.range(0.9f, 1.2f), 1.5f, rng)
        if (rng.chance(0.02f)) add(PropKind.CLUTTER, i, side, near + rng.range(2.5f, 6f), 0f, 0f, 1f, 1.9f, rng)
        if (rng.chance(0.004f)) add(PropKind.TRACTOR, i, side, near + rng.range(5f, 9f), 0f, 0f, 1f, 2.4f, rng)
        if (rng.chance(0.004f)) add(PropKind.SHED, i, side, near + rng.range(10f, 16f), 0f, rng.range(-0.3f, 0.3f), 1f, 7f, rng, facing = true)
    }

    /** Red rock: crags and boulders, scree fans, dry scrub, the odd stunted pine on a ledge. */
    private fun gorge(i: Int, side: Int, near: Float, rng: Rng) {
        if (thin(rng, 0.09f)) add(PropKind.BOULDER, i, side, rng.range(near + 0.8f, 16f), rng.range(-1f, 1f), rng.range(0f, 6.28f), rng.range(0.6f, 2.0f), 1.7f, rng)
        if (thin(rng, 0.09f)) add(PropKind.SCREE, i, side, rng.range(near + 0.5f, 22f), rng.range(-1f, 1f), rng.range(0f, 6.28f), rng.range(0.7f, 1.3f), 1.6f, rng)
        if (thin(rng, 0.06f)) add(PropKind.BUSH, i, side, rng.range(near + 0.8f, 18f), rng.range(-1f, 1f), rng.range(0f, 6.28f), rng.range(0.6f, 1.1f), 0.9f, rng)
        if (thin(rng, 0.015f)) add(PropKind.PINE, i, side, rng.range(near + 3f, 30f), 0f, rng.range(0f, 6.28f), rng.range(0.6f, 0.9f), 1.3f, rng)
        if (thin(rng, 0.05f)) add(PropKind.BOULDER, i, side, rng.range(34f, 100f), 0f, rng.range(0f, 6.28f), rng.range(1.6f, 2.8f), 2.4f, rng, far = true)
        tufts(i, side, terrain.edgeAt(i, side), rng, 0.12f)
    }

    private fun woods(i: Int, side: Int, edge: Edge, near: Float, rng: Rng) {
        if (env == Environment.SNOWFIELD) return snowWoods(i, side, edge, near, rng)
        // Front row hard against the road: tall trunks on the bank with the canopy overhead.
        val front = if (edge == Edge.BANK) 3.7f else near
        if (rng.chance(0.42f)) add(PropKind.TALL_TREE, i, side, front + rng.range(0f, 2.2f), rng.range(-0.8f, 0.8f), rng.range(0f, 6.28f), rng.range(0.85f, 1.3f), 0.42f, rng)
        if (rng.chance(0.5f)) add(if (rng.chance(0.3f)) PropKind.PINE else PropKind.TALL_TREE, i, side, front + rng.range(3f, 10f), rng.range(-0.9f, 0.9f), rng.range(0f, 6.28f), rng.range(0.9f, 1.4f), 0.5f, rng)
        if (thin(rng, 0.55f)) add(if (rng.chance(0.4f)) PropKind.PINE else PropKind.TALL_TREE, i, side, front + rng.range(10f, 24f), rng.range(-1f, 1f), rng.range(0f, 6.28f), rng.range(1.0f, 1.5f), 0.6f, rng, far = true)
        if (thin(rng, 0.5f)) add(if (rng.chance(0.5f)) PropKind.PINE else PropKind.TALL_TREE, i, side, front + rng.range(24f, 60f), rng.range(-1f, 1f), rng.range(0f, 6.28f), rng.range(1.2f, 1.7f), 0.6f, rng, far = true)
        if (thin(rng, 0.14f)) add(PropKind.BUSH, i, side, front + rng.range(0.9f, 6f), rng.range(-1f, 1f), rng.range(0f, 6.28f), rng.range(0.5f, 0.9f), 0.8f, rng)
        if (thin(rng, 0.02f)) add(PropKind.BOULDER, i, side, front + rng.range(1.5f, 9f), 0f, rng.range(0f, 6.28f), rng.range(0.5f, 0.9f), 1.2f, rng)
        if (thin(rng, 0.03f)) add(PropKind.STUMP, i, side, front + rng.range(0.5f, 7f), rng.range(-1f, 1f), 0f, rng.range(0.8f, 1.3f), 0.6f, rng)
        if (thin(rng, 0.015f)) add(PropKind.LOG_PILE, i, side, front + rng.range(1.5f, 6f), 0f, 0f, rng.range(0.8f, 1.2f), 1.5f, rng)
        tufts(i, side, edge, rng, 0.15f)
    }

    /** Pines under snow, close and dark on both sides, thinning further back. */
    private fun snowWoods(i: Int, side: Int, edge: Edge, near: Float, rng: Rng) {
        val front = if (edge == Edge.BANK) 3.9f else near
        if (rng.chance(0.36f)) add(PropKind.PINE, i, side, front + rng.range(0f, 2.5f), rng.range(-0.8f, 0.8f), rng.range(0f, 6.28f), rng.range(0.9f, 1.35f), 0.5f, rng)
        if (rng.chance(0.42f)) add(PropKind.PINE, i, side, front + rng.range(3f, 11f), rng.range(-0.9f, 0.9f), rng.range(0f, 6.28f), rng.range(1.0f, 1.5f), 0.6f, rng)
        if (thin(rng, 0.45f)) add(PropKind.PINE, i, side, front + rng.range(11f, 26f), rng.range(-1f, 1f), rng.range(0f, 6.28f), rng.range(1.1f, 1.6f), 0.6f, rng, far = true)
        if (thin(rng, 0.35f)) add(PropKind.PINE, i, side, front + rng.range(26f, 60f), rng.range(-1f, 1f), rng.range(0f, 6.28f), rng.range(1.2f, 1.7f), 0.6f, rng, far = true)
        if (thin(rng, 0.03f)) add(PropKind.BOULDER, i, side, front + rng.range(1.5f, 9f), 0f, rng.range(0f, 6.28f), rng.range(0.5f, 1f), 1.2f, rng)
        if (thin(rng, 0.02f)) add(PropKind.STUMP, i, side, front + rng.range(0.5f, 7f), rng.range(-1f, 1f), 0f, rng.range(0.8f, 1.3f), 0.6f, rng)
        if (thin(rng, 0.012f)) add(PropKind.LOG_PILE, i, side, front + rng.range(1.5f, 6f), 0f, 0f, rng.range(0.8f, 1.2f), 1.5f, rng)
    }

    private fun treeKind(rng: Rng): PropKind = when (env) {
        Environment.MOUNTAIN, Environment.GORGE, Environment.SNOWFIELD -> PropKind.PINE
        Environment.FOREST -> if (rng.chance(0.5f)) PropKind.PINE else PropKind.TALL_TREE
        Environment.COUNTRYSIDE, Environment.COAST -> if (rng.chance(0.12f)) PropKind.PINE else PropKind.TREE
        Environment.MOOR -> if (rng.chance(0.55f)) PropKind.PINE else PropKind.TREE
    }

    /**
     * Tries to place a prop [d] metres beyond the road edge on [side] of sample [i], shifted
     * [along] metres down the road. [turn] is added to the road heading; [facing] props are
     * turned so their front looks at the road. Returns false if it would intrude on drivable
     * ground anywhere, or sits where the ground is not this stretch of road's.
     */
    private fun add(
        kind: PropKind, i: Int, side: Int, d: Float, along: Float, turn: Float,
        scale: Float, clear: Float, rng: Rng, facing: Boolean = false, far: Boolean = false,
    ): Boolean {
        val s = (i * Track.STEP + along).coerceIn(0f, track.length)
        val sign = if (side == 0) -1f else 1f
        val lat = sign * (track.halfWidthAt(s) + d)
        val x = track.worldX(s, lat); val y = track.worldY(s, lat)
        val reach = clear * scale
        if (!isClear(x, y, reach)) return false
        val z = terrain.height(x, y)
        // Nothing stands in the sea.
        if (terrain.isSea(z + 0.3f)) return false
        // Keep clear of the start, the checkpoints and the finish.
        if (d < 9f) {
            if (abs(s - track.startS) < 5f || abs(s - track.finishS) < 5f) return false
            for (k in track.checkpoints.indices) if (abs(s - track.checkpoints[k].s) < 5f) return false
        }
        val heading = track.headingAt(s)
        val yaw = if (facing) heading + (if (side == 1) 0f else M.PI) + turn else heading + turn
        out += Prop(kind, x, y, z, yaw, scale, reach, rng.int(1 shl 20), i, far)
        return true
    }

    /** True if a circle of radius [reach] at the point is off the road and drivable verge of every stretch of road. */
    fun isClear(x: Float, y: Float, reach: Float): Boolean {
        terrain.nearest(x, y, pos)
        val j = (pos.s / Track.STEP + 0.5f).toInt().coerceIn(0, terrain.samples - 1)
        val side = if (pos.lat >= 0f) 1 else 0
        val beyond = abs(pos.lat) - track.halfWidthAt(pos.s)
        return beyond - reach >= terrain.clearance(j, side) + MARGIN
    }

    companion object {
        const val MARGIN = 0.15f
    }
}
