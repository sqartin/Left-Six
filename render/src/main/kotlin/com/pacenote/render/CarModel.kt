package com.pacenote.render

import com.pacenote.core.sim.CarSpec

/**
 * A low-poly rally hatchback sized from a [CarSpec], in pieces the renderer poses each frame:
 * the body shell, the driver's door (hinged at its front edge) and one wheel drawn four times.
 *
 * Car space: origin on the ground under the centre of gravity, +x forwards, +y to the LEFT,
 * +z up. Painted panels use [Material.PAINT] with a grey level as their colour; the shader
 * multiplies in the paint colour, so one mesh serves every livery.
 */
class CarModel(val spec: CarSpec) {
    val body = MeshBuilder(2048)
    val door = MeshBuilder(128)
    val wheel = MeshBuilder(512)

    val wheelRadius = 0.33f
    /** Wheel centres in car space: front-left, front-right, rear-left, rear-right (x, y). */
    val wheelXY = floatArrayOf(
        spec.frontAxle, spec.trackWidth / 2f, spec.frontAxle, -spec.trackWidth / 2f,
        -spec.rearAxle, spec.trackWidth / 2f, -spec.rearAxle, -spec.trackWidth / 2f,
    )
    /** The door's hinge line in car space. */
    val hingeX: Float
    val hingeY: Float

    private val len = spec.halfLength
    private val wid = spec.halfWidth - 0.04f

    init {
        hingeX = 0.66f
        hingeY = wid
        buildBody()
        buildDoor()
        buildWheel()
    }

    private val h8 = FloatArray(24)

    /** One slice of the shell between two stations: (x, bottom, top, half width) each. */
    private fun slice(b: MeshBuilder, x0: Float, zb0: Float, zt0: Float, w0: Float, x1: Float, zb1: Float, zt1: Float, w1: Float, back: Boolean, front: Boolean) {
        val p = h8
        p[0] = x0; p[1] = -w0; p[2] = zb0
        p[3] = x1; p[4] = -w1; p[5] = zb1
        p[6] = x1; p[7] = w1; p[8] = zb1
        p[9] = x0; p[10] = w0; p[11] = zb0
        p[12] = x0; p[13] = -w0; p[14] = zt0
        p[15] = x1; p[16] = -w1; p[17] = zt1
        p[18] = x1; p[19] = w1; p[20] = zt1
        p[21] = x0; p[22] = w0; p[23] = zt0
        b.face(p, 4, 5, 6, 7)
        b.face(p, 0, 1, 5, 4)
        b.face(p, 2, 3, 7, 6)
        if (front) b.face(p, 1, 2, 6, 5)
        if (back) b.face(p, 3, 0, 4, 7)
        val c = b.color; val m = b.material
        b.material = Material.NO_SNOW; b.color = 0x18181a
        b.face(p, 0, 3, 2, 1)
        b.color = c; b.material = m
    }

    private fun buildBody() {
        val b = body
        b.variation = 0.035f
        b.material = Material.PAINT
        b.color = 0xf0f0f0
        // The shell, tail to nose.
        slice(b, -len, 0.44f, 0.90f, wid - 0.10f, -len + 0.2f, 0.30f, 1.0f, wid, back = true, front = false)
        slice(b, -len + 0.2f, 0.30f, 1.0f, wid, 0.72f, 0.26f, 0.98f, wid, back = false, front = false)
        slice(b, 0.72f, 0.26f, 0.98f, wid, len - 0.38f, 0.28f, 0.80f, wid - 0.02f, back = false, front = false)
        slice(b, len - 0.38f, 0.28f, 0.80f, wid - 0.02f, len, 0.38f, 0.64f, wid - 0.16f, back = false, front = true)
        // Bonnet bulge and roof.
        b.color = 0xe2e2e2
        b.taper(1.22f, 0f, 0.88f, 0.42f, 0.3f, 1.18f, 0f, 0.94f, 0.34f, 0.24f)
        val roofX = -0.575f
        b.color = 0xf6f6f6
        b.box(roofX, 0f, 1.46f, 0.70f, 0.68f, 0.022f)
        // Pillars: the corners of the glasshouse.
        b.color = 0xdcdcdc
        for (side in -1..1 step 2) {
            val s = side.toFloat()
            b.beam(0.74f, s * 0.83f, 0.97f, 0.12f, s * 0.67f, 1.45f, 0.08f, 0.07f)       // A
            b.beam(-0.42f, s * 0.835f, 0.97f, -0.42f, s * 0.675f, 1.45f, 0.09f, 0.06f)   // B
            b.beam(-1.72f, s * 0.82f, 0.99f, -1.27f, s * 0.66f, 1.45f, 0.2f, 0.07f)      // C
            // Arch flares over the wheels.
            b.color = 0xcfcfcf
            b.taper(spec.frontAxle, s * (wid + 0.02f), 0.66f, 0.46f, 0.035f, spec.frontAxle, s * (wid + 0.02f), 0.75f, 0.36f, 0.035f)
            b.taper(-spec.rearAxle, s * (wid + 0.02f), 0.66f, 0.46f, 0.035f, -spec.rearAxle, s * (wid + 0.02f), 0.75f, 0.36f, 0.035f)
            b.color = 0xdcdcdc
        }
        // Scoop on the roof, spoiler over the hatch.
        b.color = 0xe6e6e6
        b.taper(-0.05f, 0f, 1.48f, 0.2f, 0.17f, -0.1f, 0f, 1.57f, 0.14f, 0.15f)
        b.box(-1.42f, 0f, 1.56f, 0.15f, 0.72f, 0.018f)
        b.box(-1.42f, 0.7f, 1.5f, 0.15f, 0.02f, 0.07f)
        b.box(-1.42f, -0.7f, 1.5f, 0.15f, 0.02f, 0.07f)

        // Glass.
        b.material = Material.GLASS
        b.variation = 0f
        b.color = 0x1b2530
        b.taper(-0.49f, 0f, 0.975f, 1.2f, 0.815f, roofX, 0f, 1.44f, 0.68f, 0.655f)

        // Everything that is not paint.
        b.material = Material.NO_SNOW
        b.variation = 0.04f
        b.color = 0x101012
        b.box(0.17f, 0f, 1.5f, 0.03f, 0.13f, 0.04f)                       // scoop mouth
        for (side in -1..1 step 2) {
            val s = side.toFloat()
            // Dark wheel housings so each wheel sits in a shadowed arch.
            b.color = 0x131314
            b.box(spec.frontAxle, s * (wid - 0.02f), 0.47f, 0.43f, 0.03f, 0.2f)
            b.box(-spec.rearAxle, s * (wid - 0.02f), 0.47f, 0.43f, 0.03f, 0.2f)
            // Mud flaps.
            b.color = 0xc22a22
            b.box(spec.frontAxle - 0.45f, s * (spec.trackWidth / 2f), 0.3f, 0.015f, 0.13f, 0.15f)
            b.box(-spec.rearAxle - 0.45f, s * (spec.trackWidth / 2f), 0.3f, 0.015f, 0.13f, 0.15f)
            // Mirrors.
            b.color = 0x1c1c1e
            b.box(0.62f, s * (wid + 0.1f), 1.03f, 0.05f, 0.09f, 0.05f)
            // Sill.
            b.color = 0x2a2a2c
            b.box(-0.1f, s * (wid - 0.005f), 0.31f, 0.8f, 0.02f, 0.05f)
        }
        // Dark opening behind the driver's door, seen when it swings open.
        b.color = 0x0c0c0d
        b.box(0.14f, wid + 0.002f, 0.66f, 0.5f, 0.004f, 0.3f)
        // Bumpers, grille, splitter, exhaust, plates.
        b.color = 0x1e1e20
        b.box(len - 0.02f, 0f, 0.5f, 0.03f, 0.42f, 0.09f)
        b.box(len - 0.12f, 0f, 0.33f, 0.16f, wid - 0.14f, 0.035f)
        b.box(-len + 0.02f, 0f, 0.47f, 0.05f, wid - 0.12f, 0.06f)
        b.color = 0x3a3a3c
        b.box(-len - 0.02f, -0.45f, 0.38f, 0.06f, 0.05f, 0.05f)
        b.color = 0xe8e8e4
        b.box(-len - 0.012f, 0f, 0.68f, 0.012f, 0.26f, 0.06f)
        b.box(len + 0.012f, 0f, 0.42f, 0.012f, 0.24f, 0.05f)

        // Lights.
        b.variation = 0f
        b.material = Material.HEAD_LIGHT
        b.color = 0xe6e2d2
        for (side in -1..1 step 2) {
            b.box(len - 0.07f, side * 0.56f, 0.6f, 0.06f, 0.15f, 0.06f)
            // Rally lamps on the bumper.
            b.prism3(len + 0.03f, side * 0.24f, 0.56f, 0.085f)
        }
        b.material = Material.BRAKE_LIGHT
        b.color = 0x8a1a16
        for (side in -1..1 step 2) b.box(-len + 0.03f, side * 0.6f, 0.86f, 0.06f, 0.16f, 0.05f)
        b.box(-1.27f, 0f, 1.485f, 0.03f, 0.2f, 0.012f)   // high-level strip under the spoiler
        b.material = Material.PLAIN
    }

    /** A small forward-facing lamp: an eight-sided disc. */
    private fun MeshBuilder.prism3(x: Float, y: Float, z: Float, r: Float) {
        push()
        translate(x, y, z)
        rotateY(M.PI / 2f)   // local z now points along +x
        prism(0f, 0f, -0.05f, r, 0f, r, 8)
        pop()
    }

    private fun buildDoor() {
        // Door space: origin on the hinge line at ground level, the panel reaching back along -x.
        val b = door
        b.variation = 0.03f
        b.material = Material.PAINT
        b.color = 0xf0f0f0
        b.box(-0.52f, 0.012f, 0.66f, 0.52f, 0.018f, 0.31f)
        // Rally number panel.
        b.material = Material.NO_SNOW
        b.color = 0xf4f4f0
        b.box(-0.55f, 0.034f, 0.68f, 0.26f, 0.004f, 0.2f)
        b.color = 0x18181a
        b.box(-0.55f, 0.04f, 0.68f, 0.035f, 0.003f, 0.13f)
        // Window frame and glass leaning in with the glasshouse.
        b.material = Material.GLASS
        b.color = 0x1b2530
        b.variation = 0f
        b.taper(-0.56f, 0.0f, 0.975f, 0.46f, 0.014f, -0.62f, -0.15f, 1.42f, 0.36f, 0.014f)
        // Inside trim, visible once it is open.
        b.material = Material.NO_SNOW
        b.color = 0x2c2c30
        b.box(-0.52f, -0.012f, 0.66f, 0.5f, 0.006f, 0.29f)
        b.material = Material.PLAIN
    }

    private fun buildWheel() {
        // Wheel space: axle along y, origin at the hub centre.
        val b = wheel
        b.material = Material.NO_SNOW
        b.variation = 0.05f
        val r = wheelRadius
        val hw = 0.115f
        b.push()
        b.rotateX(-M.PI / 2f)   // prism axis z -> world y
        b.color = 0x1a1a1c
        b.prism(0f, 0f, -hw, r, hw, r, 12, caps = false)
        // Tyre walls and rims on both faces: alternating spokes so the spin shows.
        for (side in -1..1 step 2) {
            val z = side * hw
            val rim = r * 0.66f
            val step = M.TAU / 12f
            for (i in 0 until 12) {
                val a0 = i * step; val a1 = (i + 1) * step
                val c0 = kotlin.math.cos(a0); val s0 = kotlin.math.sin(a0); val c1 = kotlin.math.cos(a1); val s1 = kotlin.math.sin(a1)
                b.color = 0x1a1a1c
                if (side > 0) b.quad(c0 * rim, s0 * rim, z, c0 * r, s0 * r, z, c1 * r, s1 * r, z, c1 * rim, s1 * rim, z)
                else b.quad(c0 * rim, s0 * rim, z, c1 * rim, s1 * rim, z, c1 * r, s1 * r, z, c0 * r, s0 * r, z)
                b.color = if (i % 3 == 0) 0x3c3c40 else 0xd9d9d6
                val zz = z + side * 0.004f
                if (side > 0) b.tri(0f, 0f, zz, c0 * rim, s0 * rim, zz, c1 * rim, s1 * rim, zz)
                else b.tri(0f, 0f, zz, c1 * rim, s1 * rim, zz, c0 * rim, s0 * rim, zz)
            }
        }
        b.pop()
        b.material = Material.PLAIN
    }
}
