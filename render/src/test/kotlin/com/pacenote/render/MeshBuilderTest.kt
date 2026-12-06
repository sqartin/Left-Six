package com.pacenote.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class MeshBuilderTest {

    /** Every face of a convex solid must face away from its middle, or it is culled or lit inside out. */
    private fun assertFacesOutward(b: MeshBuilder, cx: Float, cy: Float, cz: Float, what: String) {
        assertTrue("$what: no triangles", b.count >= 3)
        assertEquals("$what: whole triangles", 0, b.count % 3)
        for (t in 0 until b.count / 3) {
            val o = t * 9
            val mx = (b.pos[o] + b.pos[o + 3] + b.pos[o + 6]) / 3f
            val my = (b.pos[o + 1] + b.pos[o + 4] + b.pos[o + 7]) / 3f
            val mz = (b.pos[o + 2] + b.pos[o + 5] + b.pos[o + 8]) / 3f
            val nx = b.nrm[o]; val ny = b.nrm[o + 1]; val nz = b.nrm[o + 2]
            assertEquals("$what: unit normal", 1f, sqrt(nx * nx + ny * ny + nz * nz), 1e-3f)
            val out = nx * (mx - cx) + ny * (my - cy) + nz * (mz - cz)
            assertTrue("$what: triangle $t faces inwards ($out)", out > 1e-4f)
            // The stored normal agrees with the winding.
            val ux = b.pos[o + 3] - b.pos[o]; val uy = b.pos[o + 4] - b.pos[o + 1]; val uz = b.pos[o + 5] - b.pos[o + 2]
            val vx = b.pos[o + 6] - b.pos[o]; val vy = b.pos[o + 7] - b.pos[o + 1]; val vz = b.pos[o + 8] - b.pos[o + 2]
            val wx = uy * vz - uz * vy; val wy = uz * vx - ux * vz; val wz = ux * vy - uy * vx
            assertTrue("$what: winding and normal disagree", wx * nx + wy * ny + wz * nz > 0f)
        }
    }

    @Test
    fun boxFacesOutward() {
        val b = MeshBuilder()
        b.box(1f, 2f, 3f, 0.5f, 1f, 2f)
        assertEquals(36, b.count)
        assertFacesOutward(b, 1f, 2f, 3f, "box")
    }

    @Test
    fun taperAndPrismAndConeFaceOutward() {
        var b = MeshBuilder()
        b.taper(0f, 0f, 0f, 2f, 1f, 0.5f, 0f, 3f, 1f, 0.5f)
        assertFacesOutward(b, 0.2f, 0f, 1.5f, "taper")
        b = MeshBuilder()
        b.prism(0f, 0f, -1f, 1f, 1f, 0.6f, 7)
        assertFacesOutward(b, 0f, 0f, 0f, "prism")
        b = MeshBuilder()
        b.prism(0f, 0f, 0f, 1f, 2f, 0f, 6)
        assertFacesOutward(b, 0f, 0f, 0.5f, "cone")
    }

    @Test
    fun blobFacesOutward() {
        val b = MeshBuilder()
        b.blob(1f, 1f, 1f, 2f, 1.5f, 1f, 0.25f, 42)
        assertEquals(60, b.count)
        assertFacesOutward(b, 1f, 1f, 1f, "blob")
    }

    @Test
    fun beamsFaceOutwardWhicheverWayTheyPoint() {
        val ends = arrayOf(
            floatArrayOf(0f, 0f, 0f, 3f, 0f, 0f), floatArrayOf(0f, 0f, 0f, 0f, -2f, 0f), floatArrayOf(0f, 0f, 0f, 0f, 0f, 4f),
            floatArrayOf(1f, 1f, 1f, -2f, 3f, 2f), floatArrayOf(0f, 0f, 2f, 0.1f, 0.2f, -1f),
        )
        for (e in ends) {
            val b = MeshBuilder()
            b.beam(e[0], e[1], e[2], e[3], e[4], e[5], 0.3f, 0.2f)
            assertEquals(36, b.count)
            assertFacesOutward(b, (e[0] + e[3]) / 2f, (e[1] + e[4]) / 2f, (e[2] + e[5]) / 2f, "beam ${e.toList()}")
        }
    }

    @Test
    fun transformMovesShapesAndKeepsThemOutward() {
        val b = MeshBuilder()
        b.translate(10f, 0f, 0f)
        b.rotateZ(M.PI / 2f)
        b.box(1f, 0f, 0f, 0.5f, 0.1f, 0.1f)   // 1 m along local x, which now points along world y
        assertFacesOutward(b, 10f, 1f, 0f, "moved box")
    }

    @Test
    fun packsPositionsColoursAndBounds() {
        val b = MeshBuilder()
        b.color = 0x102030
        b.variation = 0f
        b.material = Material.GLASS
        b.param = 77
        b.box(4f, 0f, 0f, 1f, 1f, 1f)
        val m = b.build()
        assertEquals(36, m.vertexCount)
        assertEquals(12, m.triangleCount)
        assertEquals(4f, m.centerX, 1e-5f)
        assertEquals(sqrt(3f), m.radius, 1e-4f)
        for (i in 0 until m.vertexCount) {
            assertTrue(abs(m.x(i) - 4f) <= 1.0001f)
            assertEquals(0x102030, m.rgb(i))
            assertEquals(Material.GLASS, m.material(i))
            assertEquals(77, m.param(i))
        }
    }

    @Test
    fun modelsAreClosedAndOutwardWhereTheyAreSimple() {
        // The wheel is a solid of revolution about its hub.
        val car = CarModel(com.pacenote.core.sim.CarSpec())
        assertFacesOutward(car.wheel, 0f, 0f, 0f, "wheel")
        assertTrue(car.body.count > 300)
        assertTrue(car.door.count > 30)
    }
}
