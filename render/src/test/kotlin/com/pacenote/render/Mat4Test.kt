package com.pacenote.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Mat4Test {
    private val eps = 1e-4f

    private fun fresh() = FloatArray(16).also { Mat4.identity(it) }

    @Test
    fun identityLeavesPointsAlone() {
        val m = fresh()
        assertEquals(1f, Mat4.transformX(m, 1f, 2f, 3f), eps)
        assertEquals(2f, Mat4.transformY(m, 1f, 2f, 3f), eps)
        assertEquals(3f, Mat4.transformZ(m, 1f, 2f, 3f), eps)
    }

    @Test
    fun rotationsAreRightHanded() {
        // About z: east turns to north (counter-clockwise from above), the way track headings run.
        var m = fresh(); Mat4.rotateZ(m, M.PI / 2f)
        assertEquals(0f, Mat4.transformX(m, 1f, 0f, 0f), eps); assertEquals(1f, Mat4.transformY(m, 1f, 0f, 0f), eps)
        // About x: +y turns to +z.
        m = fresh(); Mat4.rotateX(m, M.PI / 2f)
        assertEquals(0f, Mat4.transformY(m, 0f, 1f, 0f), eps); assertEquals(1f, Mat4.transformZ(m, 0f, 1f, 0f), eps)
        // About y: +z turns to +x.
        m = fresh(); Mat4.rotateY(m, M.PI / 2f)
        assertEquals(1f, Mat4.transformX(m, 0f, 0f, 1f), eps); assertEquals(0f, Mat4.transformZ(m, 0f, 0f, 1f), eps)
    }

    @Test
    fun laterOperationsApplyFirst() {
        // translate then rotate in code = rotate the point, then move it.
        val m = fresh()
        Mat4.translate(m, 10f, 0f, 0f)
        Mat4.rotateZ(m, M.PI / 2f)
        assertEquals(10f, Mat4.transformX(m, 1f, 0f, 0f), eps)
        assertEquals(1f, Mat4.transformY(m, 1f, 0f, 0f), eps)
    }

    @Test
    fun multiplyMatchesApplyingInTurn() {
        val a = fresh(); Mat4.translate(a, 1f, 2f, 3f); Mat4.rotateZ(a, 0.7f)
        val b = fresh(); Mat4.rotateX(b, -0.4f); Mat4.scale(b, 2f, 3f, 4f); Mat4.translate(b, -5f, 1f, 0.5f)
        val ab = FloatArray(16); Mat4.multiply(ab, a, b)
        val px = Mat4.transformX(b, 0.3f, -0.6f, 0.9f); val py = Mat4.transformY(b, 0.3f, -0.6f, 0.9f); val pz = Mat4.transformZ(b, 0.3f, -0.6f, 0.9f)
        assertEquals(Mat4.transformX(a, px, py, pz), Mat4.transformX(ab, 0.3f, -0.6f, 0.9f), eps)
        assertEquals(Mat4.transformY(a, px, py, pz), Mat4.transformY(ab, 0.3f, -0.6f, 0.9f), eps)
        assertEquals(Mat4.transformZ(a, px, py, pz), Mat4.transformZ(ab, 0.3f, -0.6f, 0.9f), eps)
    }

    /** Projects a world point to normalised device coordinates. */
    private fun ndc(vp: FloatArray, x: Float, y: Float, z: Float): FloatArray {
        val w = Mat4.transformW(vp, x, y, z)
        return floatArrayOf(Mat4.transformX(vp, x, y, z) / w, Mat4.transformY(vp, x, y, z) / w, Mat4.transformZ(vp, x, y, z) / w, w)
    }

    @Test
    fun cameraLookingNorthPutsEastOnTheRightAndUpOnTop() {
        // The track's conventions: x east, y north, z up. A driver heading north has east on the right.
        val view = FloatArray(16); val proj = FloatArray(16); val vp = FloatArray(16)
        Mat4.lookAlong(view, 0f, 0f, 2f, 0f, 1f, 0f, 0f, 0f, 1f)
        Mat4.perspective(proj, 1f, 16f / 9f, 0.5f, 500f)
        Mat4.multiply(vp, proj, view)
        val centre = ndc(vp, 0f, 50f, 2f)
        assertEquals(0f, centre[0], eps); assertEquals(0f, centre[1], eps)
        assertTrue("in front has positive w", centre[3] > 0f)
        assertTrue("east is right", ndc(vp, 5f, 50f, 2f)[0] > 0.01f)
        assertTrue("west is left", ndc(vp, -5f, 50f, 2f)[0] < -0.01f)
        assertTrue("higher is up", ndc(vp, 0f, 50f, 6f)[1] > 0.01f)
        assertTrue("nearer has less depth", ndc(vp, 0f, 10f, 2f)[2] < ndc(vp, 0f, 100f, 2f)[2])
        assertEquals(-1f, ndc(vp, 0f, 0.5f, 2f)[2], 1e-3f)
        assertEquals(1f, ndc(vp, 0f, 500f, 2f)[2], 1e-3f)
        assertTrue("behind has negative w", ndc(vp, 0f, -10f, 2f)[3] < 0f)
    }

    @Test
    fun frustumKeepsWhatIsInViewAndDropsTheRest() {
        val view = FloatArray(16); val proj = FloatArray(16); val vp = FloatArray(16); val planes = FloatArray(24)
        Mat4.lookAlong(view, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
        Mat4.perspective(proj, 1f, 16f / 9f, 0.5f, 300f)
        Mat4.multiply(vp, proj, view)
        Mat4.frustumPlanes(planes, vp)
        assertTrue(Mat4.sphereVisible(planes, 50f, 0f, 0f, 1f))
        assertFalse("behind", Mat4.sphereVisible(planes, -50f, 0f, 0f, 10f))
        assertTrue("behind but huge", Mat4.sphereVisible(planes, -50f, 0f, 0f, 60f))
        assertFalse("beyond the far plane", Mat4.sphereVisible(planes, 400f, 0f, 0f, 10f))
        assertFalse("off to the side", Mat4.sphereVisible(planes, 50f, 200f, 0f, 10f))
        assertTrue("off to the side but overlapping", Mat4.sphereVisible(planes, 50f, 60f, 0f, 30f))
        assertFalse("far overhead", Mat4.sphereVisible(planes, 50f, 0f, 100f, 10f))
    }

    @Test
    fun helpers() {
        assertEquals(0.2f, M.angleDiff(0.1f, -0.1f), eps)
        assertEquals(-0.2f, M.angleDiff(-M.PI + 0.1f, M.PI - 0.1f) * -1f, eps)
        assertEquals(128, TrackMesher.latParam(0f))
        assertTrue(TrackMesher.latParam(4f) > 128 && TrackMesher.latParam(-4f) < 128)
        for (i in 0 until 200) {
            val n = M.noise(i * 0.37f, i * 0.11f, 3)
            assertTrue(n in 0f..1f)
        }
        assertEquals(M.noise(3.3f, 9.1f, 5), M.noise(3.3f, 9.1f, 5), 0f)
    }
}
