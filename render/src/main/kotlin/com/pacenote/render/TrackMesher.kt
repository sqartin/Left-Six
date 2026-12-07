package com.pacenote.render

import com.pacenote.core.game.Environment
import com.pacenote.core.track.Edge
import com.pacenote.core.track.HazardType
import com.pacenote.core.track.Scenery
import com.pacenote.core.track.Surface
import com.pacenote.core.track.Track
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Turns the track into triangles, one chunk of [CHUNK_SAMPLES] centreline samples (100 m) at a
 * time: the road surface, the verge, the bank / wall / cliff beyond it and an apron that meets
 * the open terrain, plus everything that is bolted to the road: fork medians, fords, guard
 * posts, the start line, checkpoint arches and the finish gantry.
 */
class TrackMesher(private val terrain: Terrain) {
    private val track = terrain.track
    private val env = terrain.environment

    val chunkCount: Int = (terrain.samples - 1 + CHUNK_SAMPLES - 1) / CHUNK_SAMPLES

    fun firstSample(chunk: Int): Int = chunk * CHUNK_SAMPLES
    fun lastSample(chunk: Int): Int = min((chunk + 1) * CHUNK_SAMPLES, terrain.samples - 1)

    fun buildChunk(chunk: Int, b: MeshBuilder) {
        val i0 = firstSample(chunk)
        val i1 = lastSample(chunk)
        b.identity()
        ribbon(b, i0, i1)
        medians(b, i0, i1)
        fords(b, i0, i1)
        guardPosts(b, i0, i1)
        furniture(b, i0, i1)
    }

    // --- the ribbon ---------------------------------------------------------------------------

    private val rowA = Row()
    private val rowB = Row()

    /** One cross-section of the ribbon: [Row.N] points from the far left to the far right. */
    private class Row {
        val x = FloatArray(N); val y = FloatArray(N); val z = FloatArray(N)
        val c = IntArray(N)
        companion object {
            /** Per side: tuck, apron end, 4 feature points, road edge; plus the centre. */
            const val SIDE = Terrain.POINTS + 2
            const val N = SIDE * 2 + 1
            const val CENTER = SIDE
        }
    }

    private fun fillRow(i: Int, r: Row) {
        val s = i * Track.STEP
        val h = track.headingAt(s)
        val rx = sin(h); val ry = -cos(h)
        val cx = terrain.sx[i]; val cy = terrain.sy[i]; val z = terrain.sz[i]
        val hw = terrain.halfWidth[i]
        val scenery = track.sceneryAt(s)
        r.x[Row.CENTER] = cx; r.y[Row.CENTER] = cy; r.z[Row.CENTER] = z
        for (side in 0..1) {
            val sign = if (side == 0) -1f else 1f
            val edge = terrain.edgeAt(i, side)
            val pd = terrain.profD[side]; val ph = terrain.profH[side]
            val vary = 0.9f + 0.2f * M.unit(M.hash(i, side + 40))
            for (k in 0 until Terrain.POINTS) {
                val lat = sign * (hw + pd[i * Terrain.POINTS + k])
                val idx = Row.CENTER + (if (side == 0) -(k + 1) else k + 1)
                r.x[idx] = cx + rx * lat; r.y[idx] = cy + ry * lat
                r.z[idx] = z + ph[i * Terrain.POINTS + k]
                r.c[idx] = M.shade(featureColor(edge, k, scenery, i, side), vary)
            }
            val end = terrain.apronEnd[side][i]
            for (extra in 0..1) {
                val lat = sign * (hw + end + extra * TUCK)
                val idx = Row.CENTER + (if (side == 0) -(Terrain.POINTS + 1 + extra) else Terrain.POINTS + 1 + extra)
                val x = cx + rx * lat; val y = cy + ry * lat
                val f = terrain.field(x, y)
                r.x[idx] = x; r.y[idx] = y
                r.z[idx] = f - extra * TUCK_DROP
                r.c[idx] = terrain.groundColor(x, y, f, z, scenery)
            }
            // The last feature point already sits in open ground: give it the ground's colour too.
            val last = Row.CENTER + (if (side == 0) -Terrain.POINTS else Terrain.POINTS)
            if (edge == Edge.BANK) r.c[last] = M.mixRgb(r.c[last], terrain.groundColor(r.x[last], r.y[last], r.z[last], z, scenery), 0.6f)
        }
    }

    private val rock = rockColors(env)
    private val dirt = dirtColor(env)

    private fun featureColor(edge: Edge, k: Int, scenery: Scenery, i: Int, side: Int): Int {
        val verge = vergeColor(env, scenery)
        val n = M.unit(M.hash(i * 31 + k, side + 7))
        val face = rock[0]; val light = rock[1]; val dark = rock[2]
        return when (edge) {
            Edge.BANK -> when (k) {
                0 -> M.mixRgb(verge, dirt, 0.7f)
                1 -> M.mixRgb(verge, dirt, 0.45f + 0.2f * n)
                2 -> M.mixRgb(verge, EARTH, 0.5f)
                3 -> M.mixRgb(bankColor(env), verge, 0.5f * n)
                else -> bankColor(env)
            }
            Edge.WALL -> when (k) {
                0 -> M.mixRgb(verge, dirt, 0.6f)
                1 -> M.mixRgb(dark, dirt, 0.3f)
                2 -> M.mixRgb(face, light, n)
                3 -> M.mixRgb(face, dark, n * 0.6f)
                else -> M.mixRgb(face, bankColor(env), 0.4f)
            }
            Edge.CLIFF -> when (k) {
                0 -> M.mixRgb(verge, dirt, 0.6f)
                1 -> M.mixRgb(verge, face, 0.5f)
                2 -> M.mixRgb(face, light, n * 0.7f)
                3 -> M.mixRgb(face, dark, n)
                else -> M.mixRgb(dark, face, n)
            }
        }
    }

    private fun ribbon(b: MeshBuilder, i0: Int, i1: Int) {
        b.derivedNormals = true
        var a = rowA; var c = rowB
        fillRow(i0, a)
        for (i in i0 until i1) {
            fillRow(i + 1, c)
            val surface = track.surfaceAt(i * Track.STEP)
            val nextSurface = track.surfaceAt((i + 1) * Track.STEP)
            // Road: two quads either side of the centreline, lateral offset in param for the shader.
            b.material = roadMaterial(surface)
            val ca = M.shade(roadColor(surface, env), 0.94f + 0.12f * M.unit(M.hash(i, 3)))
            val cc = M.shade(roadColor(nextSurface, env), 0.94f + 0.12f * M.unit(M.hash(i + 1, 3)))
            val hwA = terrain.halfWidth[i]; val hwC = terrain.halfWidth[i + 1]
            val l = Row.CENTER - 1; val m = Row.CENTER; val r = Row.CENTER + 1
            b.quad(
                a.x[l], a.y[l], a.z[l], ca, latParam(-hwA), a.x[m], a.y[m], a.z[m], ca, latParam(0f),
                c.x[m], c.y[m], c.z[m], cc, latParam(0f), c.x[l], c.y[l], c.z[l], cc, latParam(-hwC),
            )
            b.quad(
                a.x[m], a.y[m], a.z[m], ca, latParam(0f), a.x[r], a.y[r], a.z[r], ca, latParam(hwA),
                c.x[r], c.y[r], c.z[r], cc, latParam(hwC), c.x[m], c.y[m], c.z[m], cc, latParam(0f),
            )
            // Everything beyond the road edge, both sides.
            b.material = Material.PLAIN
            for (k in 0 until Row.SIDE - 1) {
                val li = Row.CENTER - 2 - k   // outer
                val lj = Row.CENTER - 1 - k   // inner
                b.quad(
                    a.x[li], a.y[li], a.z[li], a.c[li], 255, a.x[lj], a.y[lj], a.z[lj], a.c[lj], 255,
                    c.x[lj], c.y[lj], c.z[lj], c.c[lj], 255, c.x[li], c.y[li], c.z[li], c.c[li], 255,
                )
                val ri = Row.CENTER + 1 + k
                val rj = Row.CENTER + 2 + k
                b.quad(
                    a.x[ri], a.y[ri], a.z[ri], a.c[ri], 255, a.x[rj], a.y[rj], a.z[rj], a.c[rj], 255,
                    c.x[rj], c.y[rj], c.z[rj], c.c[rj], 255, c.x[ri], c.y[ri], c.z[ri], c.c[ri], 255,
                )
            }
            val t = a; a = c; c = t
        }
        b.derivedNormals = false
    }

    // --- things on the road -------------------------------------------------------------------

    /** The raised strip that splits the road through a fork. */
    private fun medians(b: MeshBuilder, i0: Int, i1: Int) {
        b.material = Material.NO_SNOW
        val hw = Track.MEDIAN_HALF_WIDTH
        for (fork in track.forks) {
            val from = max(i0, (fork.start / Track.STEP).toInt())
            val to = min(i1, (fork.end / Track.STEP + 0.999f).toInt())
            for (i in from until to) {
                val s0 = max(i * Track.STEP, fork.start); val s1 = min((i + 1) * Track.STEP, fork.end)
                if (s1 <= s0) continue
                val h0 = medianHeight(s0, fork.start, fork.end); val h1 = medianHeight(s1, fork.start, fork.end)
                // Red and white on the nose, then plain concrete with a pale top.
                val nose = s0 - fork.start < 8f
                val side = if (nose) (if (((s0 - fork.start) / 2f).toInt() % 2 == 0) 0xc8362c else 0xe8e4dc) else 0x8f8d86
                val top = if (nose) side else 0xb5b2a8
                val z0 = track.elevationAt(s0); val z1 = track.elevationAt(s1)
                val lx0 = track.worldX(s0, -hw); val ly0 = track.worldY(s0, -hw)
                val rx0 = track.worldX(s0, hw); val ry0 = track.worldY(s0, hw)
                val lx1 = track.worldX(s1, -hw); val ly1 = track.worldY(s1, -hw)
                val rx1 = track.worldX(s1, hw); val ry1 = track.worldY(s1, hw)
                val inset = 0.12f
                val tlx0 = track.worldX(s0, -hw + inset); val tly0 = track.worldY(s0, -hw + inset)
                val trx0 = track.worldX(s0, hw - inset); val try0 = track.worldY(s0, hw - inset)
                val tlx1 = track.worldX(s1, -hw + inset); val tly1 = track.worldY(s1, -hw + inset)
                val trx1 = track.worldX(s1, hw - inset); val try1 = track.worldY(s1, hw - inset)
                b.color = top
                b.quad(tlx0, tly0, z0 + h0, trx0, try0, z0 + h0, trx1, try1, z1 + h1, tlx1, tly1, z1 + h1)
                b.color = side
                b.quad(lx0, ly0, z0, tlx0, tly0, z0 + h0, tlx1, tly1, z1 + h1, lx1, ly1, z1)
                b.quad(rx0, ry0, z0, rx1, ry1, z1, trx1, try1, z1 + h1, trx0, try0, z0 + h0)
            }
            // A chevron board on the nose so the split reads from a distance.
            val si = (fork.start / Track.STEP).toInt()
            if (si in i0 until i1) {
                val s = fork.start + 1.2f
                b.push()
                place(b, s, 0f)
                b.color = 0x2a2a2a
                b.box(0f, 0f, 0.7f, 0.05f, 0.05f, 0.7f)
                for (k in 0 until 4) {
                    b.color = if (k % 2 == 0) 0xf0c020 else 0x1c1c1c
                    b.box(-0.06f, -0.45f + k * 0.3f, 1.35f, 0.03f, 0.15f, 0.3f)
                }
                b.pop()
            }
        }
        b.material = Material.PLAIN
    }

    private fun medianHeight(s: Float, start: Float, end: Float): Float =
        MEDIAN_HEIGHT * M.clamp01(min(s - start, end - s) / 3f).coerceAtLeast(0.02f)

    /** Standing water: a flat sheet just above the road over each WATER hazard's box. */
    private fun fords(b: MeshBuilder, i0: Int, i1: Int) {
        b.material = Material.WATER
        b.variation = 0f
        b.color = 0x3d5560
        for (hz in track.hazards) {
            if (hz.type != HazardType.WATER) continue
            val from = max(i0, (hz.startS / Track.STEP).toInt())
            val to = min(i1, (hz.endS / Track.STEP + 0.999f).toInt())
            for (i in from until to) {
                val s0 = max(i * Track.STEP, hz.startS); val s1 = min((i + 1) * Track.STEP, hz.endS)
                if (s1 <= s0) continue
                val l = hz.lat - hz.halfWidth; val r = hz.lat + hz.halfWidth
                val z0 = track.elevationAt(s0) + WATER_LIFT; val z1 = track.elevationAt(s1) + WATER_LIFT
                b.quad(
                    track.worldX(s0, l), track.worldY(s0, l), z0, track.worldX(s0, r), track.worldY(s0, r), z0,
                    track.worldX(s1, r), track.worldY(s1, r), z1, track.worldX(s1, l), track.worldY(s1, l), z1,
                )
            }
        }
        b.variation = 0.07f
        b.material = Material.PLAIN
    }

    /** White posts with a red band along the lip of every drop. */
    private fun guardPosts(b: MeshBuilder, i0: Int, i1: Int) {
        b.material = Material.NO_SNOW
        for (i in i0 until i1) {
            if (i % 3 != 0) continue
            for (side in 0..1) {
                if (terrain.edgeAt(i, side) != Edge.CLIFF || terrain.edgeAt(i + 2, side) != Edge.CLIFF || terrain.edgeAt(max(i - 2, 0), side) != Edge.CLIFF) continue
                val lat = (if (side == 0) -1f else 1f) * (terrain.halfWidth[i] + POST_OFFSET)
                b.push()
                place(b, i * Track.STEP, lat)
                b.color = 0xe6e4de
                b.box(0f, 0f, 0.3f, 0.06f, 0.06f, 0.4f)
                b.color = 0xc0302a
                b.box(0f, 0f, 0.78f, 0.065f, 0.065f, 0.09f)
                b.color = 0xe6e4de
                b.box(0f, 0f, 0.91f, 0.06f, 0.06f, 0.04f)
                b.pop()
            }
        }
        b.material = Material.PLAIN
    }

    /** Moves the builder to a point on the track: x along the road, y to the left, z up from the road. */
    private fun place(b: MeshBuilder, s: Float, lat: Float) {
        b.identity()
        b.translate(track.worldX(s, lat), track.worldY(s, lat), track.elevationAt(s))
        b.rotateZ(track.headingAt(s))
    }

    private fun inChunk(s: Float, i0: Int, i1: Int): Boolean {
        val i = (s / Track.STEP).toInt()
        return i >= i0 && (i < i1 || (i == i1 && i1 == terrain.samples - 1))
    }

    /** Where a gantry leg can stand on each side: just off the drivable ground. */
    fun legOffset(s: Float, side: Int): Float {
        val i = (s / Track.STEP + 0.5f).toInt().coerceIn(0, terrain.samples - 1)
        return track.halfWidthAt(s) + terrain.clearance(i, side) + 0.35f
    }

    private fun furniture(b: MeshBuilder, i0: Int, i1: Int) {
        b.material = Material.NO_SNOW
        if (inChunk(track.startS, i0, i1)) startLine(b, track.startS)
        for (n in track.checkpoints.indices) {
            val cp = track.checkpoints[n]
            if (inChunk(cp.s, i0, i1)) arch(b, cp.s, 0xf2b414, 0x1e1e22, false)
        }
        if (inChunk(track.finishS, i0, i1)) {
            arch(b, track.finishS, 0xd8322c, 0xf2f0ea, true)
            chequer(b, track.finishS, 1.2f)
        }
        b.material = Material.PLAIN
        b.identity()
    }

    private fun chequer(b: MeshBuilder, s: Float, length: Float) {
        val hw = track.halfWidthAt(s)
        val cols = (hw * 2f / 0.6f).toInt()
        val w = hw * 2f / cols
        b.variation = 0f
        place(b, s, 0f)
        for (row in 0..1) for (c in 0 until cols) {
            b.color = if ((row + c) % 2 == 0) 0xf4f4f0 else 0x18181a
            val y0 = hw - c * w; val y1 = y0 - w
            val x0 = (row - 1) * length / 2f; val x1 = x0 + length / 2f
            b.quad(x0, y0, DECAL_LIFT, x0, y1, DECAL_LIFT, x1, y1, DECAL_LIFT, x1, y0, DECAL_LIFT)
        }
        b.variation = 0.07f
    }

    private fun startLine(b: MeshBuilder, s: Float) {
        val hw = track.halfWidthAt(s)
        b.variation = 0f
        place(b, s, 0f)
        b.color = 0xf4f4f0
        b.quad(-0.2f, hw, DECAL_LIFT, -0.2f, -hw, DECAL_LIFT, 0.2f, -hw, DECAL_LIFT, 0.2f, hw, DECAL_LIFT)
        b.variation = 0.07f
        // Two flag poles either side.
        for (side in 0..1) {
            val y = (if (side == 0) 1f else -1f) * legOffset(s, side)
            b.color = 0xdddad2
            b.box(0f, y, 1.6f, 0.05f, 0.05f, 1.7f)
            b.color = if (side == 0) 0x2c6fc0 else 0xd8322c
            b.box(0f, y - (if (side == 0) 0.45f else -0.45f), 2.9f, 0.02f, 0.42f, 0.3f)
        }
    }

    /** Two legs and a beam across the road. The beam is striped in the two colours. */
    private fun arch(b: MeshBuilder, s: Float, main: Int, second: Int, heavy: Boolean) {
        place(b, s, 0f)
        val left = legOffset(s, 0); val right = -legOffset(s, 1)
        val top = if (heavy) 5.4f else 4.8f
        val leg = if (heavy) 0.22f else 0.14f
        val beam = if (heavy) 0.55f else 0.32f
        b.color = if (heavy) 0x3a3c42 else main
        // Legs go well into the ground so they stand on a bank or a cliff lip alike.
        b.box(0f, left, top / 2f - 1.5f, leg, leg, top / 2f + 1.5f)
        b.box(0f, right, top / 2f - 1.5f, leg, leg, top / 2f + 1.5f)
        val span = left - right
        val stripes = max(4, (span / (if (heavy) 0.9f else 1.6f)).toInt())
        val w = span / stripes
        b.variation = 0.02f
        for (k in 0 until stripes) {
            val y0 = right + k * w
            if (heavy) {
                // Two rows of chequers.
                for (row in 0..1) {
                    b.color = if ((k + row) % 2 == 0) 0xf4f4f0 else 0x18181a
                    b.box(0f, y0 + w / 2f, top + beam * (row - 0.5f), 0.16f, w / 2f, beam / 2f)
                }
            } else {
                b.color = if (k % 2 == 0) main else second
                b.box(0f, y0 + w / 2f, top, 0.1f, w / 2f, beam)
            }
        }
        b.variation = 0.07f
        if (heavy) {
            b.color = main
            b.box(0f, (left + right) / 2f, top + beam + 0.25f, 0.18f, span / 2f + 0.3f, 0.25f)
        }
    }

    companion object {
        const val CHUNK_SAMPLES = 50
        const val MEDIAN_HEIGHT = 0.5f
        const val WATER_LIFT = 0.05f
        const val POST_OFFSET = 0.95f
        private const val DECAL_LIFT = 0.03f
        private const val TUCK = 2.5f
        private const val TUCK_DROP = 1.3f

        private const val EARTH = 0x6e5a3e

        /** Rock faces of walls and cliffs: base, light and dark. */
        fun rockColors(env: Environment): IntArray = when (env) {
            Environment.GORGE -> intArrayOf(0xa4583a, 0xc47e56, 0x6e3a28)
            // Pale limestone, almost white in the sun.
            Environment.COAST -> intArrayOf(0xb9b3a2, 0xdbd4c2, 0x8a8476)
            Environment.SNOWFIELD -> intArrayOf(0x6f7478, 0x9aa0a6, 0x4a4f54)
            else -> intArrayOf(0x7d7a73, 0x9c978b, 0x5c5a56)
        }

        fun dirtColor(env: Environment): Int = when (env) {
            Environment.GORGE -> 0xa06a46
            Environment.SNOWFIELD -> 0xaeb6bd
            Environment.MOOR -> 0x6e5c44
            else -> 0x8c7b5a
        }

        /** Encodes a lateral offset in metres into the vertex param byte (and back in the shader). */
        fun latParam(lat: Float): Int = (128f + lat / 8f * 127f + 0.5f).toInt().coerceIn(0, 255)

        fun roadMaterial(surface: Surface): Int = when (surface) {
            Surface.ASPHALT -> Material.TARMAC
            Surface.GRAVEL -> Material.GRAVEL
            Surface.MUD -> Material.MUD
            Surface.WET -> Material.WET_TARMAC
            Surface.SNOW -> Material.SNOW_ROAD
            Surface.ICE -> Material.ICE
            else -> Material.GRAVEL
        }

        fun roadColor(surface: Surface, env: Environment): Int = when (surface) {
            Surface.ASPHALT -> 0x4b4c52
            Surface.WET -> 0x34353b
            Surface.GRAVEL -> when (env) {
                Environment.MOUNTAIN -> 0xa39b8c
                Environment.GORGE -> 0xb98358
                Environment.MOOR -> 0xa8957a
                Environment.COAST -> 0xbdb08e
                else -> 0xb0a184
            }
            Surface.MUD -> if (env == Environment.COAST) 0x7a6a55 else 0x73502f
            Surface.SNOW -> 0xd2d6de
            Surface.ICE -> 0x9fb8c8
            else -> 0xb5a583
        }

        fun vergeColor(env: Environment, scenery: Scenery): Int = when (env) {
            Environment.COUNTRYSIDE -> if (scenery == Scenery.ROCK) 0x7a7c5a else 0x5f8a3c
            Environment.MOUNTAIN -> 0x7f7a66
            Environment.FOREST -> 0x3a5028
            Environment.MOOR -> if (scenery == Scenery.FARM || scenery == Scenery.VILLAGE) 0x648a3c else 0x77734a
            Environment.GORGE -> 0x9a6a48
            Environment.SNOWFIELD -> 0xdde4ea
            Environment.COAST -> if (scenery == Scenery.ROCK) 0x9a968a else 0x76984f
        }

        fun bankColor(env: Environment): Int = when (env) {
            Environment.COUNTRYSIDE -> 0x4f7d34
            Environment.MOUNTAIN -> 0x77725f
            Environment.FOREST -> 0x33472a
            Environment.MOOR -> 0x5f5540
            Environment.GORGE -> 0x8e5a3e
            Environment.SNOWFIELD -> 0xe8edf2
            Environment.COAST -> 0x6a8c48
        }
    }
}
