package com.pacenote.render

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Opaque geometry that is rebuilt every frame: knocked-over hazards and the animal. Models are
 * appended already transformed into world space, in the same vertex layout as static meshes, so
 * the whole lot is one buffer upload and one draw call. Nothing here allocates per frame.
 */
internal class DynBatch(private val capacity: Int) {
    val buffer: ByteBuffer = ByteBuffer.allocateDirect(capacity * MeshData.STRIDE).order(ByteOrder.nativeOrder())
    var count = 0; private set

    fun reset() {
        buffer.clear()
        count = 0
    }

    fun append(mesh: MeshBuilder, m: FloatArray) {
        val n = mesh.count
        if (count + n > capacity) return
        val pos = mesh.pos; val nrm = mesh.nrm; val col = mesh.col; val mat = mesh.mat
        val buf = buffer
        for (i in 0 until n) {
            val o = i * 3
            val x = pos[o]; val y = pos[o + 1]; val z = pos[o + 2]
            buf.putFloat(m[0] * x + m[4] * y + m[8] * z + m[12])
            buf.putFloat(m[1] * x + m[5] * y + m[9] * z + m[13])
            buf.putFloat(m[2] * x + m[6] * y + m[10] * z + m[14])
            val nx = nrm[o]; val ny = nrm[o + 1]; val nz = nrm[o + 2]
            buf.put(((m[0] * nx + m[4] * ny + m[8] * nz) * 127f).toInt().toByte())
            buf.put(((m[1] * nx + m[5] * ny + m[9] * nz) * 127f).toInt().toByte())
            buf.put(((m[2] * nx + m[6] * ny + m[10] * nz) * 127f).toInt().toByte())
            buf.put(mat[i])
            val c = col[i]
            buf.put((c shr 16).toByte()).put((c shr 8).toByte()).put(c.toByte()).put((c ushr 24).toByte())
        }
        count += n
    }
}

/**
 * Blended quads for one frame: dust, rain, glows, shadows, flare beams. Positions are relative
 * to the camera. Each vertex is [STRIDE] bytes: position (3 floats), corner and kind (3 floats),
 * colour (4 bytes). Quads share a static index buffer.
 */
internal class FxBatch(val capacity: Int) {
    val buffer: ByteBuffer = ByteBuffer.allocateDirect(capacity * 4 * STRIDE).order(ByteOrder.nativeOrder())
    var quads = 0; private set

    // Camera basis for billboards, set once per frame.
    var rx = 1f; var ry = 0f; var rz = 0f
    var ux = 0f; var uy = 0f; var uz = 1f

    fun reset() {
        buffer.clear()
        quads = 0
    }

    private fun vertex(x: Float, y: Float, z: Float, u: Float, v: Float, kind: Float, r: Int, g: Int, b: Int, a: Int) {
        buffer.putFloat(x).putFloat(y).putFloat(z).putFloat(u).putFloat(v).putFloat(kind)
        buffer.put(r.toByte()).put(g.toByte()).put(b.toByte()).put(a.toByte())
    }

    private fun toByte(v: Float): Int = (v * 255f).toInt().coerceIn(0, 255)

    /** A quad from a centre and two half-axis vectors. */
    fun quad(
        cx: Float, cy: Float, cz: Float, ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float,
        kind: Int, r: Float, g: Float, b: Float, a: Float,
    ) {
        if (quads >= capacity) return
        val ri = toByte(r); val gi = toByte(g); val bi = toByte(b); val ai = toByte(a)
        val k = kind.toFloat()
        vertex(cx - ax - bx, cy - ay - by, cz - az - bz, -1f, -1f, k, ri, gi, bi, ai)
        vertex(cx + ax - bx, cy + ay - by, cz + az - bz, 1f, -1f, k, ri, gi, bi, ai)
        vertex(cx + ax + bx, cy + ay + by, cz + az + bz, 1f, 1f, k, ri, gi, bi, ai)
        vertex(cx - ax + bx, cy - ay + by, cz - az + bz, -1f, 1f, k, ri, gi, bi, ai)
        quads++
    }

    /** A quad from four corners, in order round it; the corners get (-1,-1), (1,-1), (1,1), (-1,1). */
    fun corners(
        x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float,
        x2: Float, y2: Float, z2: Float, x3: Float, y3: Float, z3: Float,
        kind: Int, r: Float, g: Float, b: Float, a: Float,
    ) {
        if (quads >= capacity) return
        val ri = toByte(r); val gi = toByte(g); val bi = toByte(b); val ai = toByte(a)
        val k = kind.toFloat()
        vertex(x0, y0, z0, -1f, -1f, k, ri, gi, bi, ai)
        vertex(x1, y1, z1, 1f, -1f, k, ri, gi, bi, ai)
        vertex(x2, y2, z2, 1f, 1f, k, ri, gi, bi, ai)
        vertex(x3, y3, z3, -1f, 1f, k, ri, gi, bi, ai)
        quads++
    }

    /** A quad facing the camera. */
    fun billboard(cx: Float, cy: Float, cz: Float, half: Float, kind: Int, r: Float, g: Float, b: Float, a: Float) {
        quad(cx, cy, cz, rx * half, ry * half, rz * half, ux * half, uy * half, uz * half, kind, r, g, b, a)
    }

    /**
     * A thin quad along the vector (dx, dy, dz) from its centre (that is half its length),
     * turned about that axis to face the camera at the origin.
     */
    fun streak(cx: Float, cy: Float, cz: Float, dx: Float, dy: Float, dz: Float, halfWidth: Float, kind: Int, r: Float, g: Float, b: Float, a: Float) {
        // side = d x toCamera
        var sx = dy * cz - dz * cy
        var sy = dz * cx - dx * cz
        var sz = dx * cy - dy * cx
        val l = sqrt(sx * sx + sy * sy + sz * sz)
        if (l < 1e-6f) return
        val k = halfWidth / l
        sx *= k; sy *= k; sz *= k
        quad(cx, cy, cz, sx, sy, sz, dx, dy, dz, kind, r, g, b, a)
    }

    companion object {
        const val STRIDE = 28
        const val PUFF = 0
        const val GLOW = 1
        const val STREAK = 2
        const val SHADOW = 3
        const val BEAM = 4
        const val SHADE = 5
        const val CONE = 6
    }
}
