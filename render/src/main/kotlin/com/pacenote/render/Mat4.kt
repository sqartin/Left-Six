package com.pacenote.render

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * 4x4 matrices as 16 floats in column-major order (the layout GL wants): element (row, col) is
 * at `col * 4 + row`. Points are column vectors, so `multiply(out, a, b)` applies `b` first.
 * Nothing here allocates.
 */
object Mat4 {
    fun identity(m: FloatArray) {
        m.fill(0f, 0, 16)
        m[0] = 1f; m[5] = 1f; m[10] = 1f; m[15] = 1f
    }

    fun copy(out: FloatArray, m: FloatArray) {
        System.arraycopy(m, 0, out, 0, 16)
    }

    /** out = a * b. [out] must not be [a] or [b]. */
    fun multiply(out: FloatArray, a: FloatArray, b: FloatArray) {
        for (c in 0 until 4) {
            val b0 = b[c * 4]; val b1 = b[c * 4 + 1]; val b2 = b[c * 4 + 2]; val b3 = b[c * 4 + 3]
            out[c * 4] = a[0] * b0 + a[4] * b1 + a[8] * b2 + a[12] * b3
            out[c * 4 + 1] = a[1] * b0 + a[5] * b1 + a[9] * b2 + a[13] * b3
            out[c * 4 + 2] = a[2] * b0 + a[6] * b1 + a[10] * b2 + a[14] * b3
            out[c * 4 + 3] = a[3] * b0 + a[7] * b1 + a[11] * b2 + a[15] * b3
        }
    }

    /** m = m * translate(x, y, z): the translation happens before whatever [m] already did. */
    fun translate(m: FloatArray, x: Float, y: Float, z: Float) {
        m[12] += m[0] * x + m[4] * y + m[8] * z
        m[13] += m[1] * x + m[5] * y + m[9] * z
        m[14] += m[2] * x + m[6] * y + m[10] * z
        m[15] += m[3] * x + m[7] * y + m[11] * z
    }

    fun scale(m: FloatArray, x: Float, y: Float, z: Float) {
        for (r in 0 until 4) {
            m[r] *= x; m[4 + r] *= y; m[8 + r] *= z
        }
    }

    /** m = m * rotation about +x by [a] radians (right-handed: +y turns towards +z). */
    fun rotateX(m: FloatArray, a: Float) {
        val c = cos(a); val s = sin(a)
        for (r in 0 until 4) {
            val y = m[4 + r]; val z = m[8 + r]
            m[4 + r] = y * c + z * s
            m[8 + r] = z * c - y * s
        }
    }

    /** m = m * rotation about +y by [a] radians (+z turns towards +x). */
    fun rotateY(m: FloatArray, a: Float) {
        val c = cos(a); val s = sin(a)
        for (r in 0 until 4) {
            val x = m[r]; val z = m[8 + r]
            m[r] = x * c - z * s
            m[8 + r] = z * c + x * s
        }
    }

    /** m = m * rotation about +z by [a] radians (+x turns towards +y, counter-clockwise from above). */
    fun rotateZ(m: FloatArray, a: Float) {
        val c = cos(a); val s = sin(a)
        for (r in 0 until 4) {
            val x = m[r]; val y = m[4 + r]
            m[r] = x * c + y * s
            m[4 + r] = y * c - x * s
        }
    }

    /** Right-handed perspective looking down -z, depth to -1..1. [fovY] in radians. */
    fun perspective(m: FloatArray, fovY: Float, aspect: Float, near: Float, far: Float) {
        val f = 1f / tan(fovY / 2f)
        m.fill(0f, 0, 16)
        m[0] = f / aspect
        m[5] = f
        m[10] = (far + near) / (near - far)
        m[11] = -1f
        m[14] = 2f * far * near / (near - far)
    }

    /** View matrix for an eye at (ex,ey,ez) looking along the direction (fx,fy,fz), with up (ux,uy,uz). */
    fun lookAlong(
        m: FloatArray, ex: Float, ey: Float, ez: Float,
        fx: Float, fy: Float, fz: Float, ux: Float, uy: Float, uz: Float,
    ) {
        val fl = 1f / sqrt(fx * fx + fy * fy + fz * fz)
        val dx = fx * fl; val dy = fy * fl; val dz = fz * fl
        // side = forward x up
        var sx = dy * uz - dz * uy
        var sy = dz * ux - dx * uz
        var sz = dx * uy - dy * ux
        val sl = 1f / sqrt(sx * sx + sy * sy + sz * sz)
        sx *= sl; sy *= sl; sz *= sl
        // true up = side x forward
        val tx = sy * dz - sz * dy
        val ty = sz * dx - sx * dz
        val tz = sx * dy - sy * dx
        m[0] = sx; m[4] = sy; m[8] = sz; m[12] = -(sx * ex + sy * ey + sz * ez)
        m[1] = tx; m[5] = ty; m[9] = tz; m[13] = -(tx * ex + ty * ey + tz * ez)
        m[2] = -dx; m[6] = -dy; m[10] = -dz; m[14] = dx * ex + dy * ey + dz * ez
        m[3] = 0f; m[7] = 0f; m[11] = 0f; m[15] = 1f
    }

    fun transformX(m: FloatArray, x: Float, y: Float, z: Float): Float = m[0] * x + m[4] * y + m[8] * z + m[12]
    fun transformY(m: FloatArray, x: Float, y: Float, z: Float): Float = m[1] * x + m[5] * y + m[9] * z + m[13]
    fun transformZ(m: FloatArray, x: Float, y: Float, z: Float): Float = m[2] * x + m[6] * y + m[10] * z + m[14]
    fun transformW(m: FloatArray, x: Float, y: Float, z: Float): Float = m[3] * x + m[7] * y + m[11] * z + m[15]

    /**
     * The six planes of the view volume of [viewProj], as (a, b, c, d) with the inside where
     * a*x + b*y + c*z + d >= 0, normalised so the result is a distance in world units.
     * [planes] holds 24 floats: left, right, bottom, top, near, far.
     */
    fun frustumPlanes(planes: FloatArray, viewProj: FloatArray) {
        val m = viewProj
        for (i in 0 until 6) {
            val row = i / 2
            val sign = if (i % 2 == 0) 1f else -1f
            var a = m[3] + sign * m[row]
            var b = m[7] + sign * m[4 + row]
            var c = m[11] + sign * m[8 + row]
            var d = m[15] + sign * m[12 + row]
            val l = 1f / sqrt(a * a + b * b + c * c)
            a *= l; b *= l; c *= l; d *= l
            planes[i * 4] = a; planes[i * 4 + 1] = b; planes[i * 4 + 2] = c; planes[i * 4 + 3] = d
        }
    }

    /** True if a sphere is at least partly inside the volume described by [planes]. */
    fun sphereVisible(planes: FloatArray, x: Float, y: Float, z: Float, radius: Float): Boolean {
        for (i in 0 until 6) {
            if (planes[i * 4] * x + planes[i * 4 + 1] * y + planes[i * 4 + 2] * z + planes[i * 4 + 3] < -radius) return false
        }
        return true
    }
}

/** Small helpers shared by the mesh generators. */
internal object M {
    const val PI = Math.PI.toFloat()
    const val TAU = (Math.PI * 2.0).toFloat()

    fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
    fun clamp01(x: Float): Float = if (x < 0f) 0f else if (x > 1f) 1f else x
    fun smooth(e0: Float, e1: Float, x: Float): Float {
        val t = clamp01((x - e0) / (e1 - e0))
        return t * t * (3f - 2f * t)
    }

    /** Smallest signed difference a - b between two angles, in -PI..PI. */
    fun angleDiff(a: Float, b: Float): Float {
        var d = (a - b) % TAU
        if (d > PI) d -= TAU
        if (d < -PI) d += TAU
        return d
    }

    /** A well mixed 32-bit hash of an int. */
    fun hash(x: Int): Int {
        var h = x
        h = h xor (h ushr 16); h *= 0x7feb352d
        h = h xor (h ushr 15); h *= 0x846ca68b.toInt()
        h = h xor (h ushr 16)
        return h
    }

    fun hash(a: Int, b: Int): Int = hash(a * 0x9E3779B1.toInt() + hash(b))

    /** 0..1 from a hash. */
    fun unit(h: Int): Float = (h ushr 8) * (1f / 16777216f)

    /** Smooth value noise in 0..1 over the plane; features are about one unit across. */
    fun noise(x: Float, y: Float, seed: Int): Float {
        val xf = kotlin.math.floor(x); val yf = kotlin.math.floor(y)
        val xi = xf.toInt(); val yi = yf.toInt()
        val tx = x - xf; val ty = y - yf
        val sx = tx * tx * (3f - 2f * tx); val sy = ty * ty * (3f - 2f * ty)
        val a = unit(hash(xi + seed * 7919, yi))
        val b = unit(hash(xi + 1 + seed * 7919, yi))
        val c = unit(hash(xi + seed * 7919, yi + 1))
        val d = unit(hash(xi + 1 + seed * 7919, yi + 1))
        return lerp(lerp(a, b, sx), lerp(c, d, sx), sy)
    }

    /** Packs 0..1 channels as 0xRRGGBB. */
    fun rgb(r: Float, g: Float, b: Float): Int =
        ((clamp01(r) * 255f + 0.5f).toInt() shl 16) or ((clamp01(g) * 255f + 0.5f).toInt() shl 8) or (clamp01(b) * 255f + 0.5f).toInt()

    fun mixRgb(a: Int, b: Int, t: Float): Int {
        val u = clamp01(t)
        val r = lerp(((a shr 16) and 255).toFloat(), ((b shr 16) and 255).toFloat(), u)
        val g = lerp(((a shr 8) and 255).toFloat(), ((b shr 8) and 255).toFloat(), u)
        val bl = lerp((a and 255).toFloat(), (b and 255).toFloat(), u)
        return ((r + 0.5f).toInt() shl 16) or ((g + 0.5f).toInt() shl 8) or (bl + 0.5f).toInt()
    }

    /** Scales a colour's brightness. */
    fun shade(c: Int, k: Float): Int {
        val r = (((c shr 16) and 255) * k).coerceIn(0f, 255f).toInt()
        val g = (((c shr 8) and 255) * k).coerceIn(0f, 255f).toInt()
        val b = ((c and 255) * k).coerceIn(0f, 255f).toInt()
        return (r shl 16) or (g shl 8) or b
    }
}

/** A tiny deterministic generator for placing things: same seed, same sequence, on every device. */
internal class Rng(seed: Int) {
    private var state = seed
    fun next(): Float {
        state += 0x6D2B79F5
        return M.unit(M.hash(state))
    }
    fun range(a: Float, b: Float): Float = a + (b - a) * next()
    fun int(n: Int): Int = (next() * n).toInt().coerceAtMost(n - 1)
    fun chance(p: Float): Boolean = next() < p
}
