package com.pacenote.render

import com.pacenote.core.game.Environment
import com.pacenote.core.track.Edge
import com.pacenote.core.track.Scenery
import com.pacenote.core.track.Side
import com.pacenote.core.track.Track
import com.pacenote.core.track.TrackPos
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The shape of the ground everywhere, derived from the track alone so it is the same on every
 * device. It answers two questions for any point in the world: where is the nearest road
 * ([nearest]) and how high is the ground ([height]).
 *
 * Across the road the ground follows a cross-section that depends on the edge type:
 *
 * ```
 *  road | verge/shoulder | feature (bank, wall or cliff face) | apron | open country
 *  0    0 .. fixed         .. d0                                .. d1   beyond
 * ```
 *
 * Distances `d` are metres beyond the road edge. The cross-section is five points per side per
 * centreline sample ([profD], [profH]); the apron blends from the end of the feature to the open
 * country height [field], which is one continuous surface over the whole world. Where another
 * stretch of road is close (hairpins) or the road curls tightly towards a side, the feature and
 * apron are squeezed into the room there is ([roomAt]).
 */
class Terrain(val track: Track, val environment: Environment) {
    val samples: Int = track.sampleCount
    val sx = FloatArray(samples)
    val sy = FloatArray(samples)
    val sz = FloatArray(samples)
    val halfWidth = FloatArray(samples)
    private val dirX = FloatArray(samples)
    private val dirY = FloatArray(samples)
    private val edges = Array(2) { ByteArray(samples) }
    private val wallHeight = Array(2) { FloatArray(samples) }
    private val room = Array(2) { FloatArray(samples) }

    /** Cross-section points per side (0 left, 1 right): [POINTS] distances beyond the road edge per sample. */
    val profD = Array(2) { FloatArray(samples * POINTS) }
    /** Height of each cross-section point relative to the road at that sample. */
    val profH = Array(2) { FloatArray(samples * POINTS) }
    /** Where the apron ends and open country begins, metres beyond the road edge. */
    val apronEnd = Array(2) { FloatArray(samples) }

    private val seed = 17 + environment.ordinal * 101

    /**
     * On the coast, the sea: open ground never goes below this, and what sits at it is water.
     * Far below everything elsewhere.
     */
    var seaZ = -1e6f; private set

    // Uniform grid over the centreline samples for nearest-road queries.
    private val cell = 32f
    private val gridX0: Float
    private val gridY0: Float
    private val gridW: Int
    private val gridH: Int
    private val cellStart: IntArray
    private val cellItems: IntArray
    private val coarseStart: IntArray
    private val coarseItems: IntArray

    private val scratch = TrackPos()

    var minX = Float.MAX_VALUE; private set
    var minY = Float.MAX_VALUE; private set
    var maxX = -Float.MAX_VALUE; private set
    var maxY = -Float.MAX_VALUE; private set

    init {
        for (i in 0 until samples) {
            val s = i * Track.STEP
            sx[i] = track.centerX(s); sy[i] = track.centerY(s); sz[i] = track.elevationAt(s)
            halfWidth[i] = track.halfWidthAt(s)
            val h = track.headingAt(s)
            dirX[i] = cos(h); dirY[i] = sin(h)
            edges[0][i] = track.edgeAt(s, Side.LEFT).ordinal.toByte()
            edges[1][i] = track.edgeAt(s, Side.RIGHT).ordinal.toByte()
            minX = min(minX, sx[i]); maxX = max(maxX, sx[i])
            minY = min(minY, sy[i]); maxY = max(maxY, sy[i])
        }
        gridX0 = minX - GRID_MARGIN
        gridY0 = minY - GRID_MARGIN
        gridW = ((maxX - minX + 2 * GRID_MARGIN) / cell).toInt() + 1
        gridH = ((maxY - minY + 2 * GRID_MARGIN) / cell).toInt() + 1
        cellStart = IntArray(gridW * gridH + 1)
        cellItems = IntArray(samples)
        bucket(1, cellStart, cellItems)
        coarseStart = IntArray(gridW * gridH + 1)
        coarseItems = IntArray((samples + COARSE - 1) / COARSE)
        bucket(COARSE, coarseStart, coarseItems)

        if (environment == Environment.COAST) {
            var low = Float.MAX_VALUE
            for (i in 0 until samples) low = min(low, sz[i])
            seaZ = low - SEA_BELOW_ROAD
        }
        for (side in 0..1) for (i in 0 until samples) {
            // Wall height wanders between 3 and 6 m along the stage.
            wallHeight[side][i] = 3f + 3f * M.noise(i * Track.STEP / 23f, side * 9.5f, seed + 3)
        }
        computeRoom()
        computeProfiles()
    }

    private fun bucket(stride: Int, start: IntArray, items: IntArray) {
        var i = 0
        while (i < samples) { start[cellOf(sx[i], sy[i]) + 1]++; i += stride }
        for (c in 0 until gridW * gridH) start[c + 1] += start[c]
        val fill = start.copyOf()
        i = 0
        while (i < samples) { items[fill[cellOf(sx[i], sy[i])]++] = i; i += stride }
    }

    private fun cellX(x: Float): Int = ((x - gridX0) / cell).toInt().coerceIn(0, gridW - 1)
    private fun cellY(y: Float): Int = ((y - gridY0) / cell).toInt().coerceIn(0, gridH - 1)
    private fun cellOf(x: Float, y: Float): Int = cellY(y) * gridW + cellX(x)

    /**
     * Finds the closest point of the whole road to world point ([x], [y]): [out] gets its
     * distance along the stage and the signed offset from the centreline (right positive).
     * Unlike `Track.project` this needs no hint, so it also works far from the car.
     */
    fun nearest(x: Float, y: Float, out: TrackPos) {
        val cx = cellX(x); val cy = cellY(y)
        var best = Float.MAX_VALUE
        var bestI = 0
        var r = 0
        while (true) {
            val x0 = cx - r; val x1 = cx + r; val y0 = cy - r; val y1 = cy + r
            for (gy in max(y0, 0)..min(y1, gridH - 1)) {
                val edgeRow = gy == y0 || gy == y1
                var gx = max(x0, 0)
                val gxEnd = min(x1, gridW - 1)
                while (gx <= gxEnd) {
                    if (edgeRow || gx == x0 || gx == x1) {
                        val c = gy * gridW + gx
                        for (k in cellStart[c] until cellStart[c + 1]) {
                            val i = cellItems[k]
                            val dx = sx[i] - x; val dy = sy[i] - y
                            val d2 = dx * dx + dy * dy
                            if (d2 < best) { best = d2; bestI = i }
                        }
                        gx++
                    } else {
                        // Interior of the ring was covered by smaller rings: jump to its right edge.
                        gx = if (x1 <= gxEnd) x1 else gxEnd + 1
                    }
                }
            }
            // Everything within r cells of the point has been seen.
            val covered = r * cell
            if (best <= covered * covered) break
            if (x0 <= 0 && y0 <= 0 && x1 >= gridW - 1 && y1 >= gridH - 1) break
            r++
        }
        // Refine onto the two segments that meet at the best sample.
        var bestD = Float.MAX_VALUE
        for (i in max(bestI - 1, 0)..min(bestI, samples - 2)) {
            val ax = sx[i]; val ay = sy[i]
            val dx = sx[i + 1] - ax; val dy = sy[i + 1] - ay
            val len2 = dx * dx + dy * dy
            val t = (((x - ax) * dx + (y - ay) * dy) / len2).coerceIn(0f, 1f)
            val px = ax + dx * t - x; val py = ay + dy * t - y
            val d2 = px * px + py * py
            if (d2 < bestD) {
                bestD = d2
                out.s = (i + t) * Track.STEP
                // Signed by which side of the segment the point is on; magnitude is the true distance,
                // so points past the end of the road still get a sensible offset.
                val cross = (x - ax) * dy - (y - ay) * dx
                out.lat = if (cross >= 0f) sqrt(d2) else -sqrt(d2)
            }
        }
    }

    private fun computeRoom() {
        val p = TrackPos()
        for (side in 0..1) {
            val sign = if (side == 0) -1f else 1f
            val raw = FloatArray(samples)
            for (i in 0 until samples) {
                val s = i * Track.STEP
                var limit = MAX_ROOM
                // Towards the inside of a bend the cross-sections converge on its centre.
                val k = track.curvatureAt(s) * sign
                if (k > 1e-4f) limit = min(limit, 0.8f / k)
                val rx = dirY[i] * sign; val ry = -dirX[i] * sign
                var lat = halfWidth[i] + 1f
                while (lat < limit) {
                    nearest(sx[i] + rx * lat, sy[i] + ry * lat, p)
                    // Another stretch of road is nearer to this point than we are: its ground, not ours.
                    if (abs(p.lat) < lat - 0.75f && abs(p.s - s) > 8f + lat) { limit = lat - 0.5f; break }
                    lat += 1f
                }
                raw[i] = limit
            }
            // Take the tightest nearby value, then soften, so the limit does not jump sample to sample.
            val tight = FloatArray(samples)
            for (i in 0 until samples) {
                var m = Float.MAX_VALUE
                for (j in max(0, i - 3)..min(samples - 1, i + 3)) m = min(m, raw[j])
                tight[i] = m
            }
            for (i in 0 until samples) {
                var sum = 0f; var n = 0
                for (j in max(0, i - 2)..min(samples - 1, i + 2)) { sum += tight[j]; n++ }
                room[side][i] = min(tight[i] + 1.5f, sum / n).coerceAtMost(raw[i])
            }
        }
    }

    private fun computeProfiles() {
        val d = FloatArray(POINTS); val h = FloatArray(POINTS)
        for (side in 0..1) {
            val rawD = FloatArray(samples * POINTS)
            val rawH = FloatArray(samples * POINTS)
            val rawFixed = FloatArray(samples)
            for (i in 0 until samples) {
                rawFixed[i] = baseProfile(EDGES[edges[side][i].toInt()], wallHeight[side][i], d, h)
                for (k in 0 until POINTS) { rawD[i * POINTS + k] = d[k]; rawH[i * POINTS + k] = h[k] }
            }
            for (i in 0 until samples) {
                // Blend over a few metres where the edge type changes, so a wall does not end in a step.
                var fixed = 0f; var n = 0
                for (k in 0 until POINTS) { d[k] = 0f; h[k] = 0f }
                for (j in max(0, i - EDGE_BLEND)..min(samples - 1, i + EDGE_BLEND)) {
                    for (k in 0 until POINTS) { d[k] += rawD[j * POINTS + k]; h[k] += rawH[j * POINTS + k] }
                    fixed += rawFixed[j]; n++
                }
                fixed /= n
                for (k in 0 until POINTS) { d[k] /= n; h[k] /= n }
                // Squeeze the part beyond the drivable verge into the room available.
                val avail = room[side][i] - halfWidth[i]
                val natural = d[POINTS - 1]
                val squeeze = ((avail - 1.5f - fixed) / (natural - fixed)).coerceIn(0.2f, 1f)
                for (k in 0 until POINTS) {
                    val dk = if (d[k] > fixed) fixed + (d[k] - fixed) * squeeze else d[k]
                    profD[side][i * POINTS + k] = dk
                    profH[side][i * POINTS + k] = h[k]
                }
                val end = profD[side][i * POINTS + POINTS - 1]
                apronEnd[side][i] = end + (avail - end).coerceIn(1.2f, APRON)
            }
        }
    }

    /** Fills the natural cross-section of an edge type; returns how far out the drivable verge runs. */
    private fun baseProfile(edge: Edge, wall: Float, d: FloatArray, h: FloatArray): Float {
        when (edge) {
            Edge.BANK -> {
                d[0] = 0f; h[0] = 0f
                d[1] = 1.5f; h[1] = -0.08f
                d[2] = Track.SHOULDER; h[2] = -0.04f
                d[3] = 4.6f; h[3] = BANK_HEIGHT
                d[4] = 6.6f; h[4] = BANK_HEIGHT + 0.15f
                return Track.SHOULDER
            }
            Edge.WALL -> {
                d[0] = 0f; h[0] = 0f
                d[1] = WALL_OFFSET; h[1] = -0.03f
                d[2] = WALL_OFFSET + 0.4f; h[2] = wall
                d[3] = 2.4f; h[3] = wall + 0.35f
                d[4] = 3.8f; h[4] = wall + 0.5f
                return WALL_OFFSET
            }
            Edge.CLIFF -> {
                d[0] = 0f; h[0] = 0f
                d[1] = CLIFF_OFFSET; h[1] = -0.05f
                d[2] = 2.4f; h[2] = -1.6f
                d[3] = 5f; h[3] = -6.5f
                d[4] = 8f; h[4] = -11f
                return CLIFF_OFFSET
            }
        }
    }

    fun edgeAt(i: Int, side: Int): Edge = EDGES[edges[side][i.coerceIn(0, samples - 1)].toInt()]
    fun roomAt(i: Int, side: Int): Float = room[side][i]

    /** How far beyond the road edge things must stay to be off the drivable ground on that side. */
    fun clearance(i: Int, side: Int): Float = when (edgeAt(i, side)) {
        Edge.BANK -> Track.SHOULDER
        Edge.WALL -> WALL_OFFSET
        Edge.CLIFF -> CLIFF_OFFSET
    }

    private fun lerpArr(a: FloatArray, i: Int, t: Float): Float {
        val j = min(i + 1, samples - 1)
        return a[i] + (a[j] - a[i]) * t
    }

    /** Height of the cross-section at [d] metres beyond the road edge, relative to the road, for d inside the feature. */
    private fun profileAt(side: Int, i: Int, t: Float, d: Float): Float {
        val pd = profD[side]; val ph = profH[side]
        val j = min(i + 1, samples - 1)
        var d0 = 0f; var h0 = 0f
        for (k in 1 until POINTS) {
            val d1 = pd[i * POINTS + k] + (pd[j * POINTS + k] - pd[i * POINTS + k]) * t
            val h1 = ph[i * POINTS + k] + (ph[j * POINTS + k] - ph[i * POINTS + k]) * t
            if (d <= d1 || k == POINTS - 1) {
                val u = if (d1 - d0 < 1e-4f) 1f else M.clamp01((d - d0) / (d1 - d0))
                return h0 + (h1 - h0) * u
            }
            d0 = d1; h0 = h1
        }
        return h0
    }

    /** Height of the ground at a world point: road, verge, bank/wall/cliff, or open country. */
    fun height(x: Float, y: Float): Float = heightImpl(x, y, false)

    /**
     * Height for the coarse terrain grid: the same surface out in the open, but pushed well
     * below it under the road and its features, which the road ribbon draws itself at full
     * detail. Keeps the two meshes from fighting.
     */
    fun gridHeight(x: Float, y: Float): Float = heightImpl(x, y, true)

    /** Set by the last [height] / [gridHeight] query: the road it was measured from. */
    var lastRoadZ = 0f; private set
    var lastS = 0f; private set
    /** True if the last query landed on the road or its bank / wall / cliff, which the ribbon draws. */
    var lastUnderRibbon = false; private set

    private fun heightImpl(x: Float, y: Float, grid: Boolean): Float {
        val p = scratch
        nearest(x, y, p)
        val f = (p.s / Track.STEP).coerceIn(0f, (samples - 1).toFloat())
        val i = f.toInt().coerceAtMost(samples - 2)
        val t = f - i
        val side = if (p.lat >= 0f) 1 else 0
        val z = lerpArr(sz, i, t)
        lastRoadZ = z
        lastS = p.s
        val d = abs(p.lat) - lerpArr(halfWidth, i, t)
        val j = i + 1
        val featureEnd = profD[side][i * POINTS + POINTS - 1] + (profD[side][j * POINTS + POINTS - 1] - profD[side][i * POINTS + POINTS - 1]) * t
        lastUnderRibbon = d <= featureEnd
        if (d <= featureEnd) {
            if (!grid) return if (d <= 0f) z else z + profileAt(side, i, t, d)
            var low = 0f
            for (k in 1 until POINTS) low = min(low, min(profH[side][i * POINTS + k], profH[side][j * POINTS + k]))
            return z + low - SINK_UNDER
        }
        val end = lerpArr(apronEnd[side], i, t)
        val far = max(field(x, y), seaZ)
        if (d >= end) return far
        val u = (d - featureEnd) / (end - featureEnd)
        val hEnd = profH[side][i * POINTS + POINTS - 1] + (profH[side][j * POINTS + POINTS - 1] - profH[side][i * POINTS + POINTS - 1]) * t
        val blended = max(z + hEnd + (far - z - hEnd) * u, seaZ)
        return if (grid) blended - SINK_APRON * (1f - u) else blended
    }

    /** How far the nearest road edge is from the last [field] query; lets callers colour by it. */
    var lastEdgeDistance = 0f; private set

    /**
     * Open-country height: every nearby piece of road pulls the ground towards its own level
     * plus what its edge wants out there (up behind a wall, down below a cliff), weighted so the
     * nearest wins, with rolling noise on top that grows with distance from the road. Continuous
     * everywhere, which is what lets two hairpin legs share the slope between them.
     */
    fun field(x: Float, y: Float): Float {
        val gx0 = cellX(x - FIELD_RADIUS); val gx1 = cellX(x + FIELD_RADIUS)
        val gy0 = cellY(y - FIELD_RADIUS); val gy1 = cellY(y + FIELD_RADIUS)
        var sum = 0f; var weight = 0f
        var dmin = Float.MAX_VALUE
        val r2 = FIELD_RADIUS * FIELD_RADIUS
        for (gy in gy0..gy1) for (gx in gx0..gx1) {
            val c = gy * gridW + gx
            for (k in coarseStart[c] until coarseStart[c + 1]) {
                val i = coarseItems[k]
                val dx = x - sx[i]; val dy = y - sy[i]
                val d2 = dx * dx + dy * dy
                if (d2 >= r2) continue
                val dist = sqrt(d2)
                val beyond = dist - halfWidth[i]
                if (beyond < dmin) dmin = beyond
                val lat = dx * dirY[i] - dy * dirX[i]
                val right = M.smooth(-8f, 8f, lat)
                val trend = trend(0, i, beyond) * (1f - right) + trend(1, i, beyond) * right
                val fade = 1f - d2 / r2
                val q = d2 + 9f
                val w = fade * fade / (q * q)
                sum += (sz[i] + trend) * w
                weight += w
            }
        }
        val base: Float
        if (weight < 1e-20f) {
            val p = scratch2
            nearest(x, y, p)
            val i = (p.s / Track.STEP).toInt().coerceIn(0, samples - 1)
            dmin = abs(p.lat) - halfWidth[i]
            base = sz[i] + trend(if (p.lat >= 0f) 1 else 0, i, dmin)
        } else {
            base = sum / weight
        }
        lastEdgeDistance = dmin
        return base + relief(x, y) * M.smooth(5f, 70f, dmin) + (M.noise(x / 9f, y / 9f, seed + 5) - 0.5f) * 0.7f * M.smooth(2f, 9f, dmin)
    }

    private val scratch2 = TrackPos()

    /** True at a point of open ground that is the sea. */
    fun isSea(z: Float): Boolean = z <= seaZ + 0.02f

    /** Where the ground heads far beyond the road on one side, relative to the road. */
    private fun trend(side: Int, i: Int, beyond: Float): Float {
        val mountain = environment == Environment.MOUNTAIN || environment == Environment.GORGE
        return when (EDGES[edges[side][i].toInt()]) {
            Edge.BANK -> BANK_HEIGHT + 0.15f
            Edge.WALL -> wallHeight[side][i] + 0.5f + min(max(beyond - 3.8f, 0f) * (if (mountain) 0.85f else 0.2f), if (mountain) 42f else 5f)
            Edge.CLIFF -> -11f - min(max(beyond - 8f, 0f) * 1.5f, if (mountain) 28f else 7f)
        }
    }

    /** Rolling relief of the open country, zero-centred, in metres. */
    private fun relief(x: Float, y: Float): Float = when (environment) {
        Environment.COUNTRYSIDE ->
            (M.noise(x / 110f, y / 110f, seed) - 0.5f) * 11f + (M.noise(x / 37f, y / 37f, seed + 1) - 0.5f) * 3f
        Environment.MOUNTAIN -> {
            val ridge = 1f - abs(M.noise(x / 140f, y / 140f, seed) * 2f - 1f)
            (ridge - 0.5f) * 38f + (M.noise(x / 45f, y / 45f, seed + 1) - 0.5f) * 12f + (M.noise(x / 14f, y / 14f, seed + 2) - 0.5f) * 3f
        }
        Environment.FOREST ->
            (M.noise(x / 80f, y / 80f, seed) - 0.5f) * 6f + (M.noise(x / 24f, y / 24f, seed + 1) - 0.5f) * 2f
        // Long, bare swells, with the odd knoll.
        Environment.MOOR ->
            (M.noise(x / 170f, y / 170f, seed) - 0.5f) * 20f + (M.noise(x / 55f, y / 55f, seed + 1) - 0.5f) * 5f
        // Sharp red buttes and fins.
        Environment.GORGE -> {
            val ridge = 1f - abs(M.noise(x / 110f, y / 110f, seed) * 2f - 1f)
            (ridge - 0.45f) * 46f + (M.noise(x / 38f, y / 38f, seed + 1) - 0.5f) * 14f + (M.noise(x / 11f, y / 11f, seed + 2) - 0.5f) * 3f
        }
        Environment.SNOWFIELD ->
            (M.noise(x / 95f, y / 95f, seed) - 0.5f) * 14f + (M.noise(x / 30f, y / 30f, seed + 1) - 0.5f) * 3f
        Environment.COAST ->
            (M.noise(x / 140f, y / 140f, seed) - 0.5f) * 12f + (M.noise(x / 40f, y / 40f, seed + 1) - 0.5f) * 3f
    }

    /**
     * Colour of open ground at a world point at height [z]. [roadZ] is the height of the nearest
     * road, used for things like the snow line. The ribbon's outer edge and the terrain grid
     * both use this, so they meet without a seam.
     */
    fun groundColor(x: Float, y: Float, z: Float, roadZ: Float, scenery: Scenery): Int {
        val n1 = M.noise(x / 13f, y / 13f, seed + 11)
        val n2 = M.noise(x / 4.3f, y / 4.3f, seed + 12)
        val tone = 0.86f + 0.2f * n1 + 0.1f * n2
        val c = when (environment) {
            Environment.COUNTRYSIDE -> {
                // A patchwork of fields: skewed cells about 60 m across, each one crop.
                val u = (x * 0.9f + y * 0.44f) / 62f; val v = (y * 0.9f - x * 0.44f) / 48f
                val id = M.hash(floor(u).toInt(), floor(v).toInt() + seed)
                val fu = u - floor(u); val fv = v - floor(v)
                val border = min(min(fu, 1f - fu) * 62f, min(fv, 1f - fv) * 48f)
                var col = FIELD_COLOURS[(id ushr 4) % FIELD_COLOURS.size]
                if (scenery == Scenery.ROCK) col = M.mixRgb(col, 0x7c7a6e, 0.6f)
                if (scenery == Scenery.WOODS) col = M.mixRgb(col, 0x35502a, 0.7f)
                // Darker headlands between fields.
                if (border < 2.5f) col = M.mixRgb(col, 0x3f5f2c, 0.6f)
                col
            }
            Environment.MOUNTAIN -> {
                val rock = M.mixRgb(0x77746d, 0x8d8779, n1)
                val scree = M.mixRgb(rock, 0xa39c8a, M.smooth(0.55f, 0.8f, M.noise(x / 31f, y / 31f, seed + 13)))
                val grass = M.mixRgb(scree, 0x66704a, M.smooth(0.5f, 0.75f, M.noise(x / 52f, y / 52f, seed + 14)) * M.smooth(6f, -10f, z - roadZ))
                M.mixRgb(grass, 0xe9edf2, M.smooth(26f, 40f, z - roadZ + 8f * n1))
            }
            Environment.FOREST -> {
                val floorCol = M.mixRgb(0x2f3d22, 0x47412a, M.noise(x / 17f, y / 17f, seed + 13))
                M.mixRgb(floorCol, 0x3d5a2c, M.smooth(0.6f, 0.85f, M.noise(x / 40f, y / 40f, seed + 14)))
            }
            Environment.MOOR -> {
                // Heather, bracken and rough grass in big drifts; in-bye fields round the farms.
                val heather = M.mixRgb(0x5e4a52, 0x77606a, n1)
                val bracken = M.mixRgb(0x8a6a38, 0x9c7c44, n2)
                val drift = M.noise(x / 46f, y / 46f, seed + 13)
                var col = M.mixRgb(M.mixRgb(0x6f7442, 0x7d7c4a, n2), heather, M.smooth(0.45f, 0.62f, drift))
                col = M.mixRgb(col, bracken, M.smooth(0.62f, 0.78f, M.noise(x / 33f, y / 33f, seed + 14)))
                if (scenery == Scenery.ROCK) col = M.mixRgb(col, 0x8a877c, 0.45f * M.smooth(0.4f, 0.7f, n1))
                if (scenery == Scenery.FARM || scenery == Scenery.VILLAGE) col = M.mixRgb(col, 0x6c9440, 0.65f)
                if (scenery == Scenery.WOODS) col = M.mixRgb(col, 0x3a4a2a, 0.6f)
                col
            }
            Environment.GORGE -> {
                val rock = M.mixRgb(0x9c5536, 0xbd7a52, n1)
                val pale = M.mixRgb(rock, 0xd2a27a, M.smooth(0.6f, 0.82f, M.noise(x / 27f, y / 27f, seed + 13)))
                // Dry scrub on the benches, near the road's own level.
                M.mixRgb(pale, 0x7a7442, 0.55f * M.smooth(0.5f, 0.72f, M.noise(x / 44f, y / 44f, seed + 14)) * M.smooth(10f, -4f, z - roadZ))
            }
            Environment.SNOWFIELD -> {
                val snow = M.mixRgb(0xdfe6ee, 0xf1f4f8, n1)
                // Bare rock and needles only where the wind keeps it clear.
                val bare = M.smooth(0.7f, 0.85f, M.noise(x / 36f, y / 36f, seed + 13))
                val col = M.mixRgb(snow, 0x6c6e70, 0.5f * bare)
                if (scenery == Scenery.WOODS) M.mixRgb(col, 0xb8c2c8, 0.35f) else col
            }
            Environment.COAST -> {
                if (z <= seaZ + 0.02f) {
                    M.mixRgb(0x1f4a5e, 0x2c6276, n1)
                } else {
                    val turf = M.mixRgb(0x6f9150, 0x88a35c, n1)
                    // Sand and shingle down by the water, quarry spoil round the workings.
                    var col = M.mixRgb(turf, M.mixRgb(0xcdb98a, 0xdccb9e, n2), M.smooth(3.5f, 0.8f, z - seaZ))
                    if (scenery == Scenery.ROCK) col = M.mixRgb(col, M.mixRgb(0x9d998e, 0xb7b2a4, n2), 0.7f)
                    col
                }
            }
        }
        return M.shade(c, tone)
    }

    companion object {
        const val POINTS = 5
        const val BANK_HEIGHT = 1.2f
        const val WALL_OFFSET = 0.8f
        const val CLIFF_OFFSET = 1.2f
        /** Widest apron between a road feature and open country. */
        const val APRON = 8f
        private const val MAX_ROOM = 40f
        private const val EDGE_BLEND = 2
        private const val SINK_UNDER = 4f
        private const val SINK_APRON = 2.5f
        private const val FIELD_RADIUS = 150f
        /** The sea lies this far below the lowest point of a coast road. */
        private const val SEA_BELOW_ROAD = 5f
        private const val GRID_MARGIN = 420f
        private const val COARSE = 4
        private val EDGES = Edge.entries
        private val FIELD_COLOURS = intArrayOf(
            0x6c9440, 0x5d8a3a, 0x7fa048, 0x94a44c, 0xb5a85a, 0x6a9a48, 0x8a7a4c, 0x58863c, 0xa9b060, 0x74984a,
        )
    }
}
