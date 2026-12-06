package com.pacenote.render

import com.pacenote.core.game.Environment
import com.pacenote.core.game.TimeOfDay
import com.pacenote.core.track.AnimalKind
import com.pacenote.core.track.Track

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
    val tiles: List<MeshData>,
    val props: List<Prop>,
    /** Indexed by hazard id; empty for hazards that are part of the road (water). */
    val hazards: List<MeshBuilder>,
    val animals: Array<AnimalModel>,
) {
    val triangleCount: Int
        get() {
            var n = 0
            for (c in chunks) n += c.triangleCount
            for (t in tiles) n += t.triangleCount
            return n
        }

    companion object {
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
            for (c in 0 until mesher.chunkCount) {
                b.clear()
                mesher.buildChunk(c, b)
                for (p in byChunk[c]) Props.emit(b, p, environment)
                chunks += b.build()
            }
            val tiles = TerrainMesher(terrain, reach + 24f).build()
            val hazards = track.hazards.map { HazardModels.build(it) }
            val animals = Array(AnimalKind.entries.size) { AnimalModel(AnimalKind.entries[it]) }
            return World(track, environment, terrain, chunks, tiles, props, hazards, animals)
        }
    }
}
