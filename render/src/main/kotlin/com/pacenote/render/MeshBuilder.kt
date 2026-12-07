package com.pacenote.render

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** How the opaque shader treats a face. Stored per vertex; the shader reads it flat. */
object Material {
    /** Plain lit vertex colour. */
    const val PLAIN = 0
    /** Road surfaces: procedural grain, ruts and a centre line from the lateral coordinate in `param`. */
    const val TARMAC = 1
    const val GRAVEL = 2
    const val MUD = 3
    const val WET_TARMAC = 4
    const val SNOW_ROAD = 5
    /** Standing water: reflects the sky. */
    const val WATER = 6
    /** Dark glass with a sky highlight. */
    const val GLASS = 7
    /** Glows by the amount in the `brake` / `head` light uniforms. */
    const val BRAKE_LIGHT = 8
    const val HEAD_LIGHT = 9
    /** Lit windows: glow when it is dark. */
    const val WINDOW = 10
    /** Never collects snow (cars, animals, signs). */
    const val NO_SNOW = 11
    /** Car paint: tinted by the body colour uniform and dulled by damage. */
    const val PAINT = 12
    /** A lamp: dark by day, lit when the sky is dark. */
    const val LAMP = 13
    /** An instrument face: backlit when the headlights are on. */
    const val GAUGE = 14
    /** A small display or warning lamp in the cabin: always faintly lit, bright at night. */
    const val DISPLAY = 15
    /** Sheet ice on the road: glassy, and never snowed over. */
    const val ICE = 16
}

/**
 * Finished triangles ready for a vertex buffer. Each vertex is [STRIDE] bytes: position
 * (3 floats), normal + material (4 signed bytes), colour + param (4 unsigned bytes). A zero
 * normal tells the shader to derive the face normal itself, which is how shared-vertex terrain
 * stays flat shaded.
 */
class MeshData(
    val vertices: ByteBuffer,
    val vertexCount: Int,
    /** 16-bit indices, or null for a plain triangle list. */
    val indices: ByteBuffer?,
    val indexCount: Int,
    val centerX: Float, val centerY: Float, val centerZ: Float,
    val radius: Float,
) {
    val triangleCount: Int get() = if (indices != null) indexCount / 3 else vertexCount / 3

    fun x(i: Int): Float = vertices.getFloat(i * STRIDE)
    fun y(i: Int): Float = vertices.getFloat(i * STRIDE + 4)
    fun z(i: Int): Float = vertices.getFloat(i * STRIDE + 8)
    fun material(i: Int): Int = vertices.get(i * STRIDE + 15).toInt()
    fun rgb(i: Int): Int {
        val o = i * STRIDE + 16
        return ((vertices.get(o).toInt() and 255) shl 16) or ((vertices.get(o + 1).toInt() and 255) shl 8) or (vertices.get(o + 2).toInt() and 255)
    }
    fun param(i: Int): Int = vertices.get(i * STRIDE + 19).toInt() and 255

    companion object {
        const val STRIDE = 20
    }
}

/** How a library model's vertices are coloured and what they are made of, by [ModelClass]. */
open class ModelStyle {
    open fun color(cls: Int, rgb: Int): Int = rgb
    open fun material(cls: Int, base: Int): Int = when (cls) {
        ModelClass.PAINT -> Material.PAINT
        ModelClass.GLASS -> Material.GLASS
        ModelClass.HEAD_LIGHT -> Material.HEAD_LIGHT
        ModelClass.TAIL_LIGHT -> Material.BRAKE_LIGHT
        ModelClass.WINDOW -> Material.WINDOW
        else -> base
    }

    companion object {
        val PLAIN = ModelStyle()
    }
}

/**
 * Accumulates flat-shaded triangles: positions, per-face normals and vertex colours. Shapes are
 * emitted through the current [transform], so a prop can be modelled around the origin and
 * dropped anywhere. Faces are counter-clockwise seen from outside.
 */
class MeshBuilder(initialVertices: Int = 1024) {
    var pos = FloatArray(initialVertices * 3); private set
    var nrm = FloatArray(initialVertices * 3); private set
    /** 0xPPRRGGBB: param in the top byte. */
    var col = IntArray(initialVertices); private set
    var mat = ByteArray(initialVertices); private set
    var count = 0; private set

    /** Colour of the faces emitted next, 0xRRGGBB. */
    var color = 0xffffff
    var material = Material.PLAIN
    /** Free per-vertex byte the material interprets; road surfaces keep the lateral offset here. */
    var param = 255
    /** Each face is lightened or darkened by up to this share, so big surfaces are not flat fills. */
    var variation = 0.07f
    /** Emit zero normals: the shader computes the face normal from the surface itself. */
    var derivedNormals = false

    val transform = FloatArray(16).also { Mat4.identity(it) }
    private val stack = FloatArray(16 * 8)
    private var depth = 0
    private var faceSeed = 1

    fun clear() {
        count = 0
        faceSeed = 1
        depth = 0
        Mat4.identity(transform)
    }

    fun push() {
        System.arraycopy(transform, 0, stack, depth * 16, 16)
        depth++
    }

    fun pop() {
        depth--
        System.arraycopy(stack, depth * 16, transform, 0, 16)
    }

    fun identity() = Mat4.identity(transform)
    fun translate(x: Float, y: Float, z: Float) = Mat4.translate(transform, x, y, z)
    fun rotateX(a: Float) = Mat4.rotateX(transform, a)
    fun rotateY(a: Float) = Mat4.rotateY(transform, a)
    fun rotateZ(a: Float) = Mat4.rotateZ(transform, a)
    fun scale(x: Float, y: Float, z: Float) = Mat4.scale(transform, x, y, z)

    private fun ensure(extra: Int) {
        if (count + extra <= col.size) return
        val size = maxOf(col.size * 2, count + extra)
        pos = pos.copyOf(size * 3)
        nrm = nrm.copyOf(size * 3)
        col = col.copyOf(size)
        mat = mat.copyOf(size)
    }

    /** A raw vertex in world space, bypassing the transform. Three of these make a triangle. */
    fun vertex(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float, rgb: Int, param: Int = this.param) {
        ensure(1)
        val o = count * 3
        pos[o] = x; pos[o + 1] = y; pos[o + 2] = z
        nrm[o] = nx; nrm[o + 1] = ny; nrm[o + 2] = nz
        col[count] = (param shl 24) or (rgb and 0xffffff)
        mat[count] = material.toByte()
        count++
    }

    /** A triangle through the transform with a colour and param per corner; flat normal. */
    fun tri(
        ax: Float, ay: Float, az: Float, ca: Int, pa: Int,
        bx: Float, by: Float, bz: Float, cb: Int, pb: Int,
        cx: Float, cy: Float, cz: Float, cc: Int, pc: Int,
    ) {
        val m = transform
        val x0 = Mat4.transformX(m, ax, ay, az); val y0 = Mat4.transformY(m, ax, ay, az); val z0 = Mat4.transformZ(m, ax, ay, az)
        val x1 = Mat4.transformX(m, bx, by, bz); val y1 = Mat4.transformY(m, bx, by, bz); val z1 = Mat4.transformZ(m, bx, by, bz)
        val x2 = Mat4.transformX(m, cx, cy, cz); val y2 = Mat4.transformY(m, cx, cy, cz); val z2 = Mat4.transformZ(m, cx, cy, cz)
        var nx = 0f; var ny = 0f; var nz = 0f
        if (!derivedNormals) {
            val ux = x1 - x0; val uy = y1 - y0; val uz = z1 - z0
            val vx = x2 - x0; val vy = y2 - y0; val vz = z2 - z0
            nx = uy * vz - uz * vy; ny = uz * vx - ux * vz; nz = ux * vy - uy * vx
            val l = sqrt(nx * nx + ny * ny + nz * nz)
            if (l < 1e-12f) return
            nx /= l; ny /= l; nz /= l
        }
        vertex(x0, y0, z0, nx, ny, nz, ca, pa)
        vertex(x1, y1, z1, nx, ny, nz, cb, pb)
        vertex(x2, y2, z2, nx, ny, nz, cc, pc)
    }

    private fun faceColor(): Int {
        if (variation <= 0f) return color
        faceSeed++
        return M.shade(color, 1f + variation * (M.unit(M.hash(faceSeed)) * 2f - 1f))
    }

    fun tri(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float, cx: Float, cy: Float, cz: Float) {
        val c = faceColor()
        tri(ax, ay, az, c, param, bx, by, bz, c, param, cx, cy, cz, c, param)
    }

    /** A four-sided face, corners counter-clockwise seen from outside. */
    fun quad(
        ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float,
        cx: Float, cy: Float, cz: Float, dx: Float, dy: Float, dz: Float,
    ) {
        val c = faceColor()
        tri(ax, ay, az, c, param, bx, by, bz, c, param, cx, cy, cz, c, param)
        tri(ax, ay, az, c, param, cx, cy, cz, c, param, dx, dy, dz, c, param)
    }

    /** A quad with a colour and param per corner (for ribbons whose colour runs across them). */
    fun quad(
        ax: Float, ay: Float, az: Float, ca: Int, pa: Int,
        bx: Float, by: Float, bz: Float, cb: Int, pb: Int,
        cx: Float, cy: Float, cz: Float, cc: Int, pc: Int,
        dx: Float, dy: Float, dz: Float, cd: Int, pd: Int,
    ) {
        tri(ax, ay, az, ca, pa, bx, by, bz, cb, pb, cx, cy, cz, cc, pc)
        tri(ax, ay, az, ca, pa, cx, cy, cz, cc, pc, dx, dy, dz, cd, pd)
    }

    private val h8 = FloatArray(24)

    /** An axis-aligned box given its centre and half sizes. */
    fun box(cx: Float, cy: Float, cz: Float, hx: Float, hy: Float, hz: Float) {
        taper(cx, cy, cz - hz, hx, hy, cx, cy, cz + hz, hx, hy)
    }

    /**
     * A box whose top rectangle can differ from its bottom one: bottom centre (x0,y0,z0) with
     * half sizes (hx0, hy0), top centre (x1,y1,z1) with (hx1, hy1). Makes wedges, roofs, tapers.
     */
    fun taper(
        x0: Float, y0: Float, z0: Float, hx0: Float, hy0: Float,
        x1: Float, y1: Float, z1: Float, hx1: Float, hy1: Float,
    ) {
        val p = h8
        p[0] = x0 - hx0; p[1] = y0 - hy0; p[2] = z0
        p[3] = x0 + hx0; p[4] = y0 - hy0; p[5] = z0
        p[6] = x0 + hx0; p[7] = y0 + hy0; p[8] = z0
        p[9] = x0 - hx0; p[10] = y0 + hy0; p[11] = z0
        p[12] = x1 - hx1; p[13] = y1 - hy1; p[14] = z1
        p[15] = x1 + hx1; p[16] = y1 - hy1; p[17] = z1
        p[18] = x1 + hx1; p[19] = y1 + hy1; p[20] = z1
        p[21] = x1 - hx1; p[22] = y1 + hy1; p[23] = z1
        hexa(p)
    }

    /**
     * Any six-faced solid from 8 corners (24 floats): the bottom four counter-clockwise seen
     * from above, then the top four in the same order. Degenerate faces are skipped.
     */
    fun hexa(p: FloatArray) {
        face(p, 0, 3, 2, 1)
        face(p, 4, 5, 6, 7)
        face(p, 0, 1, 5, 4)
        face(p, 1, 2, 6, 5)
        face(p, 2, 3, 7, 6)
        face(p, 3, 0, 4, 7)
    }

    /** One face of a corner list as used by [hexa]. */
    fun face(p: FloatArray, a: Int, b: Int, c: Int, d: Int) {
        quad(
            p[a * 3], p[a * 3 + 1], p[a * 3 + 2], p[b * 3], p[b * 3 + 1], p[b * 3 + 2],
            p[c * 3], p[c * 3 + 1], p[c * 3 + 2], p[d * 3], p[d * 3 + 1], p[d * 3 + 2],
        )
    }

    /**
     * A prism or cone standing on z: an n-sided ring of radius [r0] at height [z0] joined to one
     * of radius [r1] at [z1], centred on (cx, cy). A zero radius gives a point.
     */
    fun prism(cx: Float, cy: Float, z0: Float, r0: Float, z1: Float, r1: Float, sides: Int, caps: Boolean = true, twist: Float = 0f) {
        val step = M.TAU / sides
        for (i in 0 until sides) {
            val a0 = i * step + twist; val a1 = (i + 1) * step + twist
            val c0 = cos(a0); val s0 = sin(a0); val c1 = cos(a1); val s1 = sin(a1)
            val c = faceColor()
            if (r0 > 0f) tri(cx + c0 * r0, cy + s0 * r0, z0, c, param, cx + c1 * r0, cy + s1 * r0, z0, c, param, cx + c1 * r1, cy + s1 * r1, z1, c, param)
            if (r1 > 0f) tri(cx + c0 * r0, cy + s0 * r0, z0, c, param, cx + c1 * r1, cy + s1 * r1, z1, c, param, cx + c0 * r1, cy + s0 * r1, z1, c, param)
            if (caps) {
                if (r1 > 0f) tri(cx, cy, z1, cx + c0 * r1, cy + s0 * r1, z1, cx + c1 * r1, cy + s1 * r1, z1)
                if (r0 > 0f) tri(cx, cy, z0, cx + c1 * r0, cy + s1 * r0, z0, cx + c0 * r0, cy + s0 * r0, z0)
            }
        }
    }

    /**
     * A lumpy 20-faced ball (a jittered icosahedron) with radii (rx, ry, rz): boulders, tree
     * crowns, bushes. [seed] picks the lumps; [jitter] is their size as a share of the radius.
     */
    fun blob(cx: Float, cy: Float, cz: Float, rx: Float, ry: Float, rz: Float, jitter: Float, seed: Int) {
        val v = blobV
        for (i in 0 until 12) {
            val k = 1f + jitter * (M.unit(M.hash(seed, i)) * 2f - 1f)
            v[i * 3] = cx + ICO[i * 3] * rx * k
            v[i * 3 + 1] = cy + ICO[i * 3 + 1] * ry * k
            v[i * 3 + 2] = cz + ICO[i * 3 + 2] * rz * k
        }
        for (f in 0 until 20) {
            val a = ICO_FACES[f * 3] * 3; val b = ICO_FACES[f * 3 + 1] * 3; val c = ICO_FACES[f * 3 + 2] * 3
            // The y/z swap above mirrors the solid, so the faces are wound the other way round.
            tri(v[a], v[a + 1], v[a + 2], v[c], v[c + 1], v[c + 2], v[b], v[b + 1], v[b + 2])
        }
    }

    private val blobV = FloatArray(36)

    /** A box running from one point to another, [w] wide and [h] tall about that line. */
    fun beam(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float, w: Float, h: Float) {
        val dx = x1 - x0; val dy = y1 - y0; val dz = z1 - z0
        val len = sqrt(dx * dx + dy * dy + dz * dz)
        if (len < 1e-5f) return
        // Side vector: horizontal and square to the beam; for a vertical beam any horizontal will do.
        var sx = -dy; var sy = dx
        val sl = sqrt(sx * sx + sy * sy)
        if (sl < 1e-5f) { sx = 1f; sy = 0f } else { sx /= sl; sy /= sl }
        val fx = dx / len; val fy = dy / len; val fz = dz / len
        // up = forward x side... chosen so (side, up) is right-handed about forward
        val ux = fy * 0f - fz * sy
        val uy = fz * sx - fx * 0f
        val uz = fx * sy - fy * sx
        val hw = w / 2f; val hh = h / 2f
        val p = h8
        var i = 0
        for (end in 0..1) {
            val bx = if (end == 0) x0 else x1; val by = if (end == 0) y0 else y1; val bz = if (end == 0) z0 else z1
            // counter-clockwise looking back along the beam from its far end
            p[i++] = bx - sx * hw - ux * hh; p[i++] = by - sy * hw - uy * hh; p[i++] = bz - uz * hh
            p[i++] = bx + sx * hw - ux * hh; p[i++] = by + sy * hw - uy * hh; p[i++] = bz - uz * hh
            p[i++] = bx + sx * hw + ux * hh; p[i++] = by + sy * hw + uy * hh; p[i++] = bz + uz * hh
            p[i++] = bx - sx * hw + ux * hh; p[i++] = by - sy * hw + uy * hh; p[i++] = bz + uz * hh
        }
        // The first ring is the "bottom" of a hexa whose axis is the beam; fix the handedness.
        val nx = (p[4] - p[1]) * (p[11] - p[2]) - (p[5] - p[2]) * (p[10] - p[1])
        val ny = (p[5] - p[2]) * (p[9] - p[0]) - (p[3] - p[0]) * (p[11] - p[2])
        val nz = (p[3] - p[0]) * (p[10] - p[1]) - (p[4] - p[1]) * (p[9] - p[0])
        if (nx * fx + ny * fy + nz * fz < 0f) {
            // swap corners 1 and 3 of both rings
            for (ring in 0..1) {
                val a = ring * 12 + 3; val b = ring * 12 + 9
                for (k in 0 until 3) { val t = p[a + k]; p[a + k] = p[b + k]; p[b + k] = t }
            }
        }
        hexa(p)
    }

    /**
     * Emits one part of a library model through the current transform. [style] decides each
     * vertex's colour and material from what it is; positions are taken relative to
     * ([ox], [oy], [oz]) in model space, so a wheel can be emitted about its own hub.
     */
    fun model(part: ModelPart, style: ModelStyle = ModelStyle.PLAIN, ox: Float = 0f, oy: Float = 0f, oz: Float = 0f) {
        val n = part.indices.size
        ensure(n)
        val m = transform
        // Normals go through the cofactor matrix so a squashed model is still lit correctly.
        val c00 = m[5] * m[10] - m[6] * m[9]; val c01 = m[6] * m[8] - m[4] * m[10]; val c02 = m[4] * m[9] - m[5] * m[8]
        val c10 = m[2] * m[9] - m[1] * m[10]; val c11 = m[0] * m[10] - m[2] * m[8]; val c12 = m[1] * m[8] - m[0] * m[9]
        val c20 = m[1] * m[6] - m[2] * m[5]; val c21 = m[2] * m[4] - m[0] * m[6]; val c22 = m[0] * m[5] - m[1] * m[4]
        val keep = material
        // A mirroring transform turns triangles inside out: wind them the other way.
        val mirrored = m[0] * c00 + m[4] * c01 + m[8] * c02 < 0f
        val sign = if (mirrored) -1f else 1f
        for (k0 in 0 until n) {
            val k = if (mirrored) k0 - k0 % 3 + (2 - k0 % 3) else k0
            val i = part.indices[k].toInt() and 0xffff
            val x = part.pos[i * 3] - ox; val y = part.pos[i * 3 + 1] - oy; val z = part.pos[i * 3 + 2] - oz
            val ax = part.nrm[i * 3].toFloat(); val ay = part.nrm[i * 3 + 1].toFloat(); val az = part.nrm[i * 3 + 2].toFloat()
            var nx = (c00 * ax + c01 * ay + c02 * az) * sign
            var ny = (c10 * ax + c11 * ay + c12 * az) * sign
            var nz = (c20 * ax + c21 * ay + c22 * az) * sign
            val l = sqrt(nx * nx + ny * ny + nz * nz)
            if (l > 1e-9f) { nx /= l; ny /= l; nz /= l } else { nx = 0f; ny = 0f; nz = 1f }
            val cls = part.cls[i].toInt()
            material = style.material(cls, keep)
            vertex(
                Mat4.transformX(m, x, y, z), Mat4.transformY(m, x, y, z), Mat4.transformZ(m, x, y, z),
                nx, ny, nz, style.color(cls, part.rgb[i]), param,
            )
        }
        material = keep
    }

    /** Appends another builder's triangles, moved by the current transform. */
    fun append(other: MeshBuilder) {
        ensure(other.count)
        val m = transform
        for (i in 0 until other.count) {
            val o = i * 3
            val x = other.pos[o]; val y = other.pos[o + 1]; val z = other.pos[o + 2]
            val nx = other.nrm[o]; val ny = other.nrm[o + 1]; val nz = other.nrm[o + 2]
            val d = count * 3
            pos[d] = Mat4.transformX(m, x, y, z); pos[d + 1] = Mat4.transformY(m, x, y, z); pos[d + 2] = Mat4.transformZ(m, x, y, z)
            nrm[d] = m[0] * nx + m[4] * ny + m[8] * nz
            nrm[d + 1] = m[1] * nx + m[5] * ny + m[9] * nz
            nrm[d + 2] = m[2] * nx + m[6] * ny + m[10] * nz
            col[count] = other.col[i]
            mat[count] = other.mat[i]
            count++
        }
    }

    /** Appends, unmoved, those of another builder's triangles that lie wholly at or ahead of [x]. */
    fun appendAhead(other: MeshBuilder, x: Float) {
        ensure(other.count)
        var i = 0
        while (i + 2 < other.count) {
            if (other.pos[i * 3] >= x && other.pos[i * 3 + 3] >= x && other.pos[i * 3 + 6] >= x) {
                for (j in i until i + 3) {
                    System.arraycopy(other.pos, j * 3, pos, count * 3, 3)
                    System.arraycopy(other.nrm, j * 3, nrm, count * 3, 3)
                    col[count] = other.col[j]
                    mat[count] = other.mat[j]
                    count++
                }
            }
            i += 3
        }
    }

    /** Packs everything emitted so far into a vertex buffer. */
    fun build(): MeshData {
        val buf = ByteBuffer.allocateDirect(maxOf(count, 1) * MeshData.STRIDE).order(ByteOrder.nativeOrder())
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        for (i in 0 until count) {
            val o = i * 3
            val x = pos[o]; val y = pos[o + 1]; val z = pos[o + 2]
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y; if (y > maxY) maxY = y
            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
            buf.putFloat(x).putFloat(y).putFloat(z)
            buf.put((nrm[o] * 127f).toInt().toByte()).put((nrm[o + 1] * 127f).toInt().toByte()).put((nrm[o + 2] * 127f).toInt().toByte())
            buf.put(mat[i])
            val c = col[i]
            buf.put((c shr 16).toByte()).put((c shr 8).toByte()).put(c.toByte()).put((c ushr 24).toByte())
        }
        buf.position(0)
        if (count == 0) return MeshData(buf, 0, null, 0, 0f, 0f, 0f, 0f)
        val cx = (minX + maxX) / 2f; val cy = (minY + maxY) / 2f; val cz = (minZ + maxZ) / 2f
        val rx = maxX - cx; val ry = maxY - cy; val rz = maxZ - cz
        return MeshData(buf, count, null, 0, cx, cy, cz, sqrt(rx * rx + ry * ry + rz * rz))
    }

    companion object {
        private val ICO: FloatArray
        private val ICO_FACES = intArrayOf(
            0, 11, 5, 0, 5, 1, 0, 1, 7, 0, 7, 10, 0, 10, 11,
            1, 5, 9, 5, 11, 4, 11, 10, 2, 10, 7, 6, 7, 1, 8,
            3, 9, 4, 3, 4, 2, 3, 2, 6, 3, 6, 8, 3, 8, 9,
            4, 9, 5, 2, 4, 11, 6, 2, 10, 8, 6, 7, 9, 8, 1,
        )

        init {
            val t = (1f + sqrt(5f)) / 2f
            val raw = floatArrayOf(
                -1f, t, 0f, 1f, t, 0f, -1f, -t, 0f, 1f, -t, 0f,
                0f, -1f, t, 0f, 1f, t, 0f, -1f, -t, 0f, 1f, -t,
                t, 0f, -1f, t, 0f, 1f, -t, 0f, -1f, -t, 0f, 1f,
            )
            val l = sqrt(1f + t * t)
            // Stand it on a vertex pair along z so a blob has a clear top: swap y and z.
            ICO = FloatArray(36)
            for (i in 0 until 12) {
                ICO[i * 3] = raw[i * 3] / l
                ICO[i * 3 + 1] = raw[i * 3 + 2] / l
                ICO[i * 3 + 2] = raw[i * 3 + 1] / l
            }
        }
    }
}
