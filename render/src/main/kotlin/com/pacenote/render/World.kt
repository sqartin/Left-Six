package com.pacenote.render

import com.pacenote.core.game.Environment
import com.pacenote.core.game.TimeOfDay
import com.pacenote.core.track.AnimalKind
import com.pacenote.core.track.Track
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * Everything static about one stage, built on the CPU and ready to upload: the road and its
 * scenery in 100 m chunks, the open terrain in tiles, and the models of its hazards. Building
 * one is pure (no GL), so tests can inspect it.
 */
class World(
    val track: Track,
    val environment: Environment,
    val terrain: Terrain,
    /** Road ribbon, roadside furniture and scenery, one mesh per [TrackMesher.CHUNK_SAMPLES] samples. */
    val chunks: List<MeshData>,
    /** Small roadside dressing for each chunk, drawn only when the chunk is near ([DETAIL_RANGE]). */
    val details: List<MeshData>,
    val tiles: List<MeshData>,
    val props: List<Prop>,
    /** Indexed by hazard id; empty for hazards that are part of the road (water). */
    val hazards: List<MeshBuilder>,
    val animals: Array<AnimalModel>,
    /**
     * Shade lying on the ground under trees and beside buildings: triangles in the effects vertex
     * layout ([FxBatch.STRIDE] bytes a vertex, world coordinates), chunk after chunk.
     */
    val shades: ByteBuffer = ByteBuffer.allocateDirect(0),
    /** First shade vertex of each chunk, and one more entry for the end. */
    val shadeStart: IntArray = IntArray(chunks.size + 1),
) {
    val triangleCount: Int
        get() {
            var n = 0
            for (c in chunks) n += c.triangleCount
            for (t in tiles) n += t.triangleCount
            return n
        }

    companion object {
        /** How close the car must be to a chunk for its small dressing to be drawn. */
        const val DETAIL_RANGE = 105f

        /**
         * [reach] is the furthest the driver will ever see on this run, in metres; ground
         * further than that from every road is not built. [density] (0.5..1) thins the scenery.
         */
        fun build(
            track: Track, environment: Environment, reach: Float, density: Float = 1f,
            library: ModelLibrary = ModelLibrary.EMPTY, time: TimeOfDay = TimeOfDay.DAY,
        ): World {
            val terrain = Terrain(track, environment)
            val mesher = TrackMesher(terrain)
            val props = SceneryPlacer(terrain, density).place().filter { p ->
                // Scenery further out than can ever be seen from the road is wasted.
                val dx = p.x - terrain.sx[p.sample]; val dy = p.y - terrain.sy[p.sample]
                dx * dx + dy * dy < (reach + 10f) * (reach + 10f)
            }
            val byChunk = Array(mesher.chunkCount) { ArrayList<Prop>() }
            for (p in props) byChunk[(p.sample / TrackMesher.CHUNK_SAMPLES).coerceAtMost(mesher.chunkCount - 1)] += p
            val b = MeshBuilder(16384)
            val chunks = ArrayList<MeshData>(mesher.chunkCount)
            val details = ArrayList<MeshData>(mesher.chunkCount)
            for (c in 0 until mesher.chunkCount) {
                b.clear()
                mesher.buildChunk(c, b)
                for (p in byChunk[c]) if (!p.kind.detail) Props.emit(b, p, environment, library)
                chunks += b.build()
                b.clear()
                for (p in byChunk[c]) if (p.kind.detail) Props.emit(b, p, environment, library)
                details += b.build()
            }
            val tiles = TerrainMesher(terrain, reach + 24f).build()
            val hazards = track.hazards.map { HazardModels.build(it, library) }
            val animals = Array(AnimalKind.entries.size) { AnimalModel(AnimalKind.entries[it], library) }
            val shadeStart = IntArray(mesher.chunkCount + 1)
            val shades = shades(terrain, byChunk, time, shadeStart)
            return World(track, environment, terrain, chunks, details, tiles, props, hazards, animals, shades, shadeStart)
        }

        /** How far the shade of a prop reaches from its foot, or 0 for things too slight to cast any. */
        private fun shadeRadius(p: Prop): Float = when (p.kind) {
            PropKind.TREE -> 3.0f * p.scale
            PropKind.TALL_TREE -> 2.5f * p.scale
            PropKind.PINE -> 1.9f * p.scale
            PropKind.HOUSE -> 6.2f
            PropKind.BARN -> 7f
            PropKind.CHURCH -> 7f
            PropKind.SHED -> 3f
            PropKind.BOULDER -> 1.3f * p.scale
            PropKind.HAY -> 1.1f
            PropKind.CART, PropKind.TRACTOR -> 2f
            PropKind.PARKED_CAR -> 2.5f
            PropKind.CAMP -> 2.2f
            else -> 0f
        }

        private fun shades(terrain: Terrain, byChunk: Array<ArrayList<Prop>>, time: TimeOfDay, start: IntArray): ByteBuffer {
            val sun = FloatArray(3)
            Atmosphere().sunFor(time, sun)
            // Low sun, long shade; but never so long that it reads as a stripe.
            val stretch = (0.35f / tan(sun[2].coerceIn(0.12f, 1.4f))).coerceIn(0.15f, 1.1f)
            var count = 0
            for (c in byChunk) for (p in c) if (casts(p)) count++
            val buf = ByteBuffer.allocateDirect(count * SHADE_VERTICES * FxBatch.STRIDE).order(ByteOrder.nativeOrder())
            val gx = FloatArray(9); val gy = FloatArray(9); val gz = FloatArray(9)
            var n = 0
            for (c in byChunk.indices) {
                start[c] = n
                for (p in byChunk[c]) {
                    if (!casts(p)) continue
                    val r = shadeRadius(p)
                    val along = r * (1f + stretch); val across = r
                    val building = p.kind == PropKind.HOUSE || p.kind == PropKind.BARN || p.kind == PropKind.CHURCH
                    // Buildings sit in the middle of their shade (it shows all round the foot); trees throw theirs.
                    val shift = if (building) r * stretch * 0.5f else r * stretch * 0.9f
                    val cx = p.x + sun[0] * shift; val cy = p.y + sun[1] * shift
                    val alpha = if (building) 150 else if (p.kind == PropKind.BOULDER || p.kind == PropKind.HAY) 190 else 215
                    for (j in 0..2) for (i in 0..2) {
                        val u = i - 1f; val v = j - 1f
                        val x = cx + sun[0] * along * u - sun[1] * across * v
                        val y = cy + sun[1] * along * u + sun[0] * across * v
                        gx[j * 3 + i] = x; gy[j * 3 + i] = y
                        gz[j * 3 + i] = maxOf(terrain.height(x, y), terrain.gridHeight(x, y)) + 0.09f
                    }
                    for (j in 0..1) for (i in 0..1) {
                        val a = j * 3 + i; val b = a + 1; val d = a + 3; val e = a + 4
                        for (k in QUAD) {
                            val q = when (k) { 0 -> a; 1 -> b; 2 -> e; else -> d }
                            buf.putFloat(gx[q]).putFloat(gy[q]).putFloat(gz[q])
                            buf.putFloat(q % 3 - 1f).putFloat(q / 3 - 1f).putFloat(FxBatch.SHADE.toFloat())
                            buf.put(0).put(0).put(0).put(alpha.toByte())
                        }
                    }
                    n += SHADE_VERTICES
                }
            }
            start[byChunk.size] = n
            buf.position(0)
            return buf
        }

        private fun casts(p: Prop): Boolean = shadeRadius(p) > 0f && (!p.far || p.kind == PropKind.HOUSE || p.kind == PropKind.BARN || p.kind == PropKind.CHURCH)

        private val QUAD = intArrayOf(0, 1, 2, 0, 2, 3)
        private const val SHADE_VERTICES = 24
    }
}
