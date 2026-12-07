package com.pacenote.render

import com.pacenote.core.game.Conditions
import com.pacenote.core.game.Stage
import com.pacenote.core.game.Stages
import com.pacenote.core.track.Edge
import com.pacenote.core.track.HazardType
import com.pacenote.core.track.Side
import com.pacenote.core.track.Track
import com.pacenote.core.track.TrackPos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** The pure, GL-free half of the renderer: is the geometry it builds where the game says things are? */
class WorldGeometryTest {

    private class Built(val stage: Stage, val track: Track, val world: World)

    companion object {
        private const val SEED = 1L

        /** One world per stage, built once: they take a moment. */
        private val worlds: List<Built> by lazy {
            Stages.all.map { stage ->
                val track = stage.buildTrack(SEED)
                var reach = Conditions.sight(stage.conditions.time, stage.conditions.weather, stage.sightScale)
                stage.weatherTurn?.let { reach = max(reach, Conditions.sight(stage.conditions.time, it, stage.sightScale)) }
                Built(stage, track, World.build(track, stage.environment, reach))
            }
        }

        private fun isRoad(material: Int) = material in Material.TARMAC..Material.SNOW_ROAD || material == Material.ICE
    }

    /** Distance from a point to the centreline polyline, by checking every segment: slow and certainly right. */
    private fun bruteNearest(track: Track, x: Float, y: Float, out: TrackPos): Float {
        var best = Float.MAX_VALUE
        for (i in 0 until track.sampleCount - 1) {
            val ax = track.centerX(i * Track.STEP); val ay = track.centerY(i * Track.STEP)
            val dx = track.centerX((i + 1) * Track.STEP) - ax; val dy = track.centerY((i + 1) * Track.STEP) - ay
            val t = (((x - ax) * dx + (y - ay) * dy) / (dx * dx + dy * dy)).coerceIn(0f, 1f)
            val d = hypot(ax + dx * t - x, ay + dy * t - y)
            if (d < best) {
                best = d
                out.s = (i + t) * Track.STEP
                out.lat = if ((x - ax) * dy - (y - ay) * dx >= 0f) d else -d
            }
        }
        return best
    }

    @Test
    fun roadRibbonLiesOnTheTrack() {
        for (b in worlds) {
            val track = b.track
            val mesher = TrackMesher(b.world.terrain)
            assertEquals(mesher.chunkCount, b.world.chunks.size)
            val seen = BooleanArray(track.sampleCount)
            var roadVertices = 0
            for (c in b.world.chunks.indices) {
                val mesh = b.world.chunks[c]
                val i0 = mesher.firstSample(c); val i1 = mesher.lastSample(c)
                for (v in 0 until mesh.vertexCount) {
                    if (!isRoad(mesh.material(v))) continue
                    roadVertices++
                    // Each road vertex is the centre or an edge of one cross-section of this chunk.
                    var best = Float.MAX_VALUE; var bestI = -1
                    for (i in i0..i1) {
                        val s = i * Track.STEP
                        val hw = track.halfWidthAt(s)
                        for (k in -1..1) {
                            val d = hypot(track.worldX(s, k * hw) - mesh.x(v), track.worldY(s, k * hw) - mesh.y(v))
                            if (d < best) { best = d; bestI = i }
                        }
                    }
                    assertTrue("${track.name} chunk $c: road vertex ${best} m off the track", best < 2e-3f)
                    assertEquals("${track.name}: road height", track.elevationAt(bestI * Track.STEP), mesh.z(v), 1e-3f)
                    seen[bestI] = true
                }
            }
            assertTrue("${track.name}: every cross-section has road", seen.all { it })
            // Two quads (12 vertices) for every 2 m of stage.
            assertEquals(track.name, (track.sampleCount - 1) * 12, roadVertices)
        }
    }

    @Test
    fun roadParamCarriesTheLateralOffset() {
        val b = worlds[0]
        val pos = TrackPos()
        val mesh = b.world.chunks[3]
        var checked = 0
        for (v in 0 until mesh.vertexCount) {
            if (!isRoad(mesh.material(v))) continue
            b.track.project(mesh.x(v), mesh.y(v), 3.5f * TrackMesher.CHUNK_SAMPLES * Track.STEP, pos, 80f)
            val decoded = (mesh.param(v) - 128) * 8f / 127f
            assertEquals(pos.lat, decoded, 0.06f)
            checked++
        }
        assertTrue(checked > 100)
    }

    @Test
    fun chunksAreAHundredMetresAndTheirBoundsHoldThem() {
        for (b in worlds) {
            val mesher = TrackMesher(b.world.terrain)
            assertEquals(50, TrackMesher.CHUNK_SAMPLES)
            assertEquals(0, mesher.firstSample(0))
            assertEquals(b.track.sampleCount - 1, mesher.lastSample(mesher.chunkCount - 1))
            for (c in 0 until mesher.chunkCount) {
                if (c > 0) assertEquals(mesher.lastSample(c - 1), mesher.firstSample(c))
                assertTrue(mesher.lastSample(c) - mesher.firstSample(c) <= TrackMesher.CHUNK_SAMPLES)
                val m = b.world.chunks[c]
                assertTrue(m.vertexCount > 0)
                for (v in 0 until m.vertexCount step 7) {
                    val d = sqrt((m.x(v) - m.centerX).let { it * it } + (m.y(v) - m.centerY).let { it * it } + (m.z(v) - m.centerZ).let { it * it })
                    assertTrue("vertex outside chunk bounds", d <= m.radius + 1e-2f)
                }
                // The road in a chunk is the 100 m of stage it is named for.
                val mid = (mesher.firstSample(c) + mesher.lastSample(c)) / 2 * Track.STEP
                val dx = b.track.centerX(mid) - m.centerX; val dy = b.track.centerY(mid) - m.centerY
                assertTrue("chunk $c is not around its road", hypot(dx, dy) < m.radius)
            }
            for (t in b.world.tiles) {
                assertTrue(t.indexCount % 3 == 0 && t.indexCount > 0)
                for (v in 0 until t.vertexCount step 5) {
                    val d = sqrt((t.x(v) - t.centerX).let { it * it } + (t.y(v) - t.centerY).let { it * it } + (t.z(v) - t.centerZ).let { it * it })
                    assertTrue("vertex outside tile bounds", d <= t.radius + 1e-2f)
                }
            }
        }
    }

    @Test
    fun nearestRoadMatchesBruteForce() {
        val a = TrackPos(); val e = TrackPos()
        for (b in worlds) {
            val t = b.world.terrain
            val rng = Rng(5 + b.stage.index)
            repeat(400) {
                val x = rng.range(t.minX - 200f, t.maxX + 200f); val y = rng.range(t.minY - 200f, t.maxY + 200f)
                t.nearest(x, y, a)
                val d = bruteNearest(b.track, x, y, e)
                assertEquals("${b.track.name}: distance at ($x, $y)", d, abs(a.lat), 0.02f)
                // Two stretches can be equally near; then either answer is right, but the distance must agree.
                if (abs(a.s - e.s) < 1f) assertEquals(e.lat, a.lat, 0.02f)
            }
        }
    }

    @Test
    fun groundFollowsTheEdgeTypes() {
        for (b in worlds) {
            val track = b.track
            val terrain = b.world.terrain
            var banks = 0; var walls = 0; var cliffs = 0
            var s = 20f
            while (s < track.length - 20f) {
                val i = (s / Track.STEP + 0.5f).toInt()
                val z = track.elevationAt(s)
                val hw = track.halfWidthAt(s)
                // On the road, everywhere across it.
                for (lat in floatArrayOf(-hw + 0.05f, 0f, hw - 0.05f)) {
                    assertEquals("${track.name}: road at s=$s", z, terrain.height(track.worldX(s, lat), track.worldY(s, lat)), 0.03f)
                }
                for (side in 0..1) {
                    val sign = if (side == 0) -1f else 1f
                    val edge = track.edgeAt(s, if (side == 0) Side.LEFT else Side.RIGHT)
                    // Only judge where the edge type is settled and there is room for its full shape.
                    val settled = (-4..4).all { terrain.edgeAt(i + it, side) == edge } && terrain.roomAt(i, side) - hw > 12f &&
                        abs(track.curvatureAt(s)) < 0.004f
                    if (!settled) continue
                    fun h(d: Float) = terrain.height(track.worldX(s, sign * (hw + d)), track.worldY(s, sign * (hw + d))) - z
                    when (edge) {
                        Edge.BANK -> {
                            // A near-level shoulder, then a bank 1.2 m high.
                            assertTrue("shoulder is drivable", abs(h(1.5f)) < 0.15f && abs(h(Track.SHOULDER - 0.1f)) < 0.2f)
                            assertEquals("bank height", Terrain.BANK_HEIGHT, h(4.6f), 0.1f)
                            banks++
                        }
                        Edge.WALL -> {
                            assertTrue("verge before the wall", abs(h(Terrain.WALL_OFFSET - 0.1f)) < 0.1f)
                            val top = h(Terrain.WALL_OFFSET + 0.5f)
                            assertTrue("wall is 3-6 m high, was $top", top in 2.9f..6.2f)
                            walls++
                        }
                        Edge.CLIFF -> {
                            assertTrue("lip before the drop", abs(h(Terrain.CLIFF_OFFSET - 0.1f)) < 0.1f)
                            assertTrue("${track.name} at s=$s: ground falls away (${h(5f)} m at 5 m, ${h(8f)} m at 8 m)", h(5f) < -5f && h(8f) < -9f)
                            cliffs++
                        }
                    }
                }
                s += 6f
            }
            when (b.stage.index) {
                // The pass and the gorge are all wall and drop.
                1, 5 -> assertTrue("${track.name} has walls and drops ($walls, $cliffs)", walls > 20 && cliffs > 20)
                else -> assertTrue("banks $banks", banks > 100)
            }
        }
    }

    /** Height of the terrain grid mesh at a point, interpolated the way its triangles are. */
    private fun gridMeshHeight(terrain: Terrain, x: Float, y: Float): Float {
        val c = TerrainMesher.CELL.toFloat()
        val gx = floor(x / c).toInt(); val gy = floor(y / c).toInt()
        val u = x / c - gx; val v = y / c - gy
        val h00 = terrain.gridHeight(gx * c, gy * c); val h10 = terrain.gridHeight((gx + 1) * c, gy * c)
        val h01 = terrain.gridHeight(gx * c, (gy + 1) * c); val h11 = terrain.gridHeight((gx + 1) * c, (gy + 1) * c)
        // Tiles start on multiples of the tile size, so the diagonal's parity is the world cell's parity.
        return if (Math.floorMod(gx + gy, 2) == 0) {
            if (u >= v) h00 + (h10 - h00) * u + (h11 - h10) * v else h00 + (h01 - h00) * v + (h11 - h01) * u
        } else {
            if (u + v <= 1f) h00 + (h10 - h00) * u + (h01 - h00) * v else h11 + (h01 - h11) * (1f - u) + (h10 - h11) * (1f - v)
        }
    }

    @Test
    fun terrainGridStaysUnderTheRoadAndItsVerges() {
        for (b in worlds) {
            val track = b.track
            val terrain = b.world.terrain
            var s = 4f
            var checked = 0
            while (s < track.length - 4f) {
                val hw = track.halfWidthAt(s)
                val i = (s / Track.STEP + 0.5f).toInt()
                val left = hw + terrain.clearance(i, 0); val right = hw + terrain.clearance(i, 1)
                var lat = -left
                while (lat <= right) {
                    val x = track.worldX(s, lat); val y = track.worldY(s, lat)
                    val surface = terrain.height(x, y)
                    val grid = gridMeshHeight(terrain, x, y)
                    assertTrue("${track.name}: terrain pokes through at s=$s lat=$lat ($grid vs $surface)", grid < surface - 0.25f)
                    checked++
                    lat += 0.7f
                }
                s += 1.7f
            }
            assertTrue(checked > 5000)
        }
    }

    @Test
    fun sceneryKeepsOffTheRoadAndTheDrivableVerge() {
        val p = TrackPos()
        for (b in worlds) {
            val track = b.track
            val terrain = b.world.terrain
            assertTrue("${track.name} has scenery", b.world.props.size > 200)
            for (prop in b.world.props) {
                val d = bruteNearest(track, prop.x, prop.y, p)
                val beyond = d - track.halfWidthAt(p.s)
                val i = (p.s / Track.STEP + 0.5f).toInt().coerceIn(0, terrain.samples - 1)
                val clearance = terrain.clearance(i, if (p.lat >= 0f) 1 else 0)
                assertTrue(
                    "${track.name}: ${prop.kind} at s=${p.s} reaches ${beyond - prop.clear} m from the road edge, inside the $clearance m verge",
                    beyond - prop.clear >= clearance,
                )
                assertTrue("on the road", beyond > 0f)
                // And it stands on the ground, not in the air or buried.
                assertEquals("${prop.kind} height", terrain.height(prop.x, prop.y), prop.z, 1e-3f)
            }
        }
    }

    @Test
    fun eachSceneryTypeGetsItsOwnDressing() {
        fun count(b: Built, kind: PropKind) = b.world.props.count { it.kind == kind }
        val farm = worlds[0]
        assertEquals("one church", 1, count(farm, PropKind.CHURCH))
        assertTrue("houses", count(farm, PropKind.HOUSE) >= 6)
        assertTrue("barns", count(farm, PropKind.BARN) + count(farm, PropKind.SHED) >= 2)
        for (k in listOf(PropKind.HEDGE, PropKind.FENCE, PropKind.HAY, PropKind.TREE, PropKind.STONE_WALL)) assertTrue("$k", count(farm, k) > 3)
        // Houses stand back from the road.
        val p = TrackPos()
        for (prop in farm.world.props) if (prop.kind == PropKind.HOUSE) {
            val d = bruteNearest(farm.track, prop.x, prop.y, p) - farm.track.halfWidthAt(p.s)
            assertTrue("house set back, was $d", d > 11f)
        }
        val pass = worlds[1]
        assertTrue(count(pass, PropKind.BOULDER) > 10 && count(pass, PropKind.PINE) > 10)
        assertEquals(0, count(pass, PropKind.HOUSE))
        val wood = worlds[2]
        assertTrue("woods are dense", count(wood, PropKind.TALL_TREE) + count(wood, PropKind.PINE) > 2000)
    }

    @Test
    fun wildCardSceneryIsClearForOtherSeedsToo() {
        val p = TrackPos()
        for (seed in longArrayOf(2, 3, 11)) {
            val track = Stages.all[3].buildTrack(seed)
            val terrain = Terrain(track, Stages.all[3].environment)
            for (prop in SceneryPlacer(terrain).place()) {
                val beyond = bruteNearest(track, prop.x, prop.y, p) - track.halfWidthAt(p.s)
                val i = (p.s / Track.STEP + 0.5f).toInt().coerceIn(0, terrain.samples - 1)
                assertTrue("seed $seed: ${prop.kind} in the verge", beyond - prop.clear >= terrain.clearance(i, if (p.lat >= 0f) 1 else 0))
            }
        }
    }

    @Test
    fun hazardModelsFillTheirBoxes() {
        var solids = 0
        for (b in worlds) for (h in b.track.hazards) {
            val m = b.world.hazards[h.id]
            if (h.type == HazardType.WATER) { assertEquals(0, m.count); continue }
            solids++
            assertTrue("${h.type} has a model", m.count >= 36)
            var minX = 9f; var maxX = -9f; var minY = 99f; var maxY = -99f; var minZ = 9f; var maxZ = -9f
            for (v in 0 until m.count) {
                minX = min(minX, m.pos[v * 3]); maxX = max(maxX, m.pos[v * 3])
                minY = min(minY, m.pos[v * 3 + 1]); maxY = max(maxY, m.pos[v * 3 + 1])
                minZ = min(minZ, m.pos[v * 3 + 2]); maxZ = max(maxZ, m.pos[v * 3 + 2])
            }
            val what = "${b.track.name} ${h.type} #${h.id}"
            assertTrue("$what sticks out along the road: $minX..$maxX of ${h.halfLength}", minX >= -h.halfLength - 0.02f && maxX <= h.halfLength + 0.02f)
            assertTrue("$what sticks out across the road: $minY..$maxY of ${h.halfWidth}", minY >= -h.halfWidth - 0.02f && maxY <= h.halfWidth + 0.02f)
            assertTrue("$what spans its box: $minY..$maxY of ${h.halfWidth}", minY <= -h.halfWidth * 0.6f && maxY >= h.halfWidth * 0.6f)
            // Boulders are part buried; nothing floats and everything is tall enough to see.
            assertTrue("$what stands on the road: $minZ..$maxZ", minZ > -1.2f && minZ < 0.2f && maxZ > 0.6f)
        }
        assertTrue(solids > 15)
    }

    @Test
    fun hazardsAreStoodWhereTheTrackPutsThem() {
        val m = FloatArray(16)
        for (b in worlds) for (h in b.track.hazards) {
            HazardModels.placement(b.track, h, m)
            val z = b.track.elevationAt(h.s)
            // Hazard-space y is to the left, so one metre of +y is one metre less lat.
            for (dy in floatArrayOf(-h.halfWidth, 0f, h.halfWidth)) {
                assertEquals(b.track.worldX(h.s, h.lat - dy), Mat4.transformX(m, 0f, dy, 0f), 0.05f)
                assertEquals(b.track.worldY(h.s, h.lat - dy), Mat4.transformY(m, 0f, dy, 0f), 0.05f)
                assertEquals(z, Mat4.transformZ(m, 0f, dy, 0f), 1e-3f)
            }
            // +x is down the road.
            val ahead = hypot(Mat4.transformX(m, 1f, 0f, 0f) - b.track.worldX(h.s + 1f, h.lat), Mat4.transformY(m, 1f, 0f, 0f) - b.track.worldY(h.s + 1f, h.lat))
            assertTrue("pointing down the road ($ahead)", ahead < 0.15f)
        }
    }

    @Test
    fun fordsAndMediansSitOnTheirStretchOfRoad() {
        val wood = worlds[2]
        val track = wood.track
        val pos = TrackPos()
        var water = 0; var median = 0
        for (c in wood.world.chunks.indices) {
            val mesh = wood.world.chunks[c]
            val hint = (c + 0.5f) * TrackMesher.CHUNK_SAMPLES * Track.STEP
            for (v in 0 until mesh.vertexCount) {
                if (mesh.material(v) == Material.WATER) {
                    track.project(mesh.x(v), mesh.y(v), hint, pos, 80f)
                    val h = track.hazards.first { it.type == HazardType.WATER && pos.s >= it.startS - 0.05f && pos.s <= it.endS + 0.05f }
                    assertTrue(abs(pos.lat - h.lat) <= h.halfWidth + 0.05f)
                    assertEquals(track.elevationAt(pos.s) + TrackMesher.WATER_LIFT, mesh.z(v), 0.02f)
                    water++
                }
            }
        }
        assertTrue("fords drawn", water >= 3 * 6 * 10)
        // The median: something half a metre high on the centreline inside each fork, nothing like it outside.
        for (fork in track.forks) {
            val mid = (fork.start + fork.end) / 2f
            val mesh = wood.world.chunks[(mid / Track.STEP / TrackMesher.CHUNK_SAMPLES).toInt()]
            for (v in 0 until mesh.vertexCount) {
                if (mesh.material(v) != Material.NO_SNOW) continue
                track.project(mesh.x(v), mesh.y(v), mid, pos, 60f)
                if (abs(pos.lat) <= Track.MEDIAN_HALF_WIDTH + 0.01f && pos.s > fork.start + 4f && pos.s < fork.end - 4f &&
                    abs(mesh.z(v) - track.elevationAt(pos.s) - TrackMesher.MEDIAN_HEIGHT) < 0.02f
                ) median++
            }
        }
        assertTrue("medians drawn ($median)", median > 100)
    }

    @Test
    fun theSameTrackAlwaysBuildsTheSameWorld() {
        val stage = Stages.all[3]
        val a = World.build(stage.buildTrack(7L), stage.environment, 150f)
        val b = World.build(stage.buildTrack(7L), stage.environment, 150f)
        assertEquals(a.props.size, b.props.size)
        for (i in a.props.indices) {
            val p = a.props[i]; val q = b.props[i]
            assertTrue(p.kind == q.kind && p.x == q.x && p.y == q.y && p.z == q.z && p.yaw == q.yaw && p.scale == q.scale && p.seed == q.seed)
        }
        assertEquals(a.chunks.size, b.chunks.size)
        for (i in a.chunks.indices) {
            assertEquals(a.chunks[i].vertexCount, b.chunks[i].vertexCount)
            assertEquals("chunk $i bytes", a.chunks[i].vertices.duplicate().position(0), b.chunks[i].vertices.duplicate().position(0))
        }
        assertEquals(a.tiles.size, b.tiles.size)
        for (i in a.tiles.indices) assertEquals(a.tiles[i].vertices.duplicate().position(0), b.tiles[i].vertices.duplicate().position(0))
        // A different seed is a different road, so a different world.
        val c = World.build(stage.buildTrack(8L), stage.environment, 150f)
        assertFalse(a.props.size == c.props.size && a.props.indices.all { a.props[it].x == c.props[it].x })
    }

    @Test
    fun staticWorldSizes() {
        for (b in worlds) {
            val w = b.world
            var chunkTris = 0; var worst = 0
            for (c in w.chunks) { chunkTris += c.triangleCount; worst = max(worst, c.triangleCount) }
            var tileTris = 0
            for (t in w.tiles) tileTris += t.triangleCount
            println(
                "WORLD %-16s %4.0f m  chunks=%2d (%6d tris, worst %5d)  tiles=%3d (%6d tris)  props=%5d  hazards=%2d".format(
                    b.track.name, b.track.length, w.chunks.size, chunkTris, worst, w.tiles.size, tileTris, w.props.size, w.hazards.size,
                ),
            )
            assertTrue("a chunk is small enough to draw several of", worst < 30_000)
            assertTrue(w.tiles.isNotEmpty())
        }
    }
}

/** Where the triangles go, with the real model library: run by hand when tuning scenery density. */
class SceneryBudgetTest {
    @Test
    fun trianglesByKind() {
        val lib = ModelLibrary.read(java.io.File(System.getProperty("models.dir", "../app/src/main/assets/models"), ModelLibrary.FILE).takeIf { it.isFile }?.inputStream())
        assertTrue("the model library is checked in", lib.size > 50)
        for (stage in Stages.all) {
            val track = stage.buildTrack(1L)
            val terrain = Terrain(track, stage.environment)
            val props = SceneryPlacer(terrain).place()
            val b = MeshBuilder(4096)
            val tris = IntArray(PropKind.entries.size); val count = IntArray(PropKind.entries.size)
            for (p in props) {
                b.clear()
                Props.emit(b, p, stage.environment, lib)
                tris[p.kind.ordinal] += b.count / 3; count[p.kind.ordinal]++
            }
            println("PROPS ${track.name}: " + PropKind.entries.filter { count[it.ordinal] > 0 }.sortedByDescending { tris[it.ordinal] }
                .joinToString("  ") { "${it.name} ${count[it.ordinal]}x=${tris[it.ordinal]}" } + "  per 100 m: ${tris.sum() * 100 / track.length.toInt()}")
        }
    }
}
