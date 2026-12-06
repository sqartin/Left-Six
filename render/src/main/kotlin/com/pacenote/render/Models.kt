package com.pacenote.render

import com.pacenote.core.track.AnimalKind
import com.pacenote.core.track.Hazard
import com.pacenote.core.track.HazardType
import com.pacenote.core.track.Track

/**
 * Meshes of the things that move or change during a run, modelled around their own origin and
 * placed each frame: hazards (which get knocked aside) and animals (which walk).
 *
 * Hazard space: origin at the centre of the hazard's box on the road, +x along the road,
 * +y to the LEFT (so track `lat` is -y), +z up. A hazard's mesh stays inside its box:
 * |x| <= halfLength and |y| <= halfWidth.
 */
object HazardModels {

    /**
     * Fills [m] with the matrix that takes hazard space to the world for a hazard standing
     * where the track puts it.
     */
    fun placement(track: Track, h: Hazard, m: FloatArray) {
        Mat4.identity(m)
        Mat4.translate(m, track.worldX(h.s, h.lat), track.worldY(h.s, h.lat), track.elevationAt(h.s))
        Mat4.rotateZ(m, track.headingAt(h.s))
    }

    fun build(h: Hazard): MeshBuilder {
        val b = MeshBuilder(256)
        b.material = Material.NO_SNOW
        when (h.type) {
            HazardType.ROCK -> rock(b, h)
            HazardType.LOG -> log(b, h)
            HazardType.BARRIER -> barrier(b, h)
            HazardType.ROADBLOCK -> roadblock(b, h)
            HazardType.WATER -> Unit // drawn as part of the road
        }
        return b
    }

    private fun rock(b: MeshBuilder, h: Hazard) {
        b.variation = 0.16f
        b.color = 0x6f6c66
        val r = minOf(h.halfLength, h.halfWidth)
        // The lumps reach at most 78% + 22% of the radius, so the boulder fills its box and no more.
        b.blob(0f, 0f, r * 0.45f, r * 0.8f, r * 0.8f, r * 0.95f, 0.2f, 77 + h.id)
        b.color = 0x85817a
        b.blob(r * 0.3f, -r * 0.25f, r * 0.2f, r * 0.45f, r * 0.5f, r * 0.4f, 0.2f, 31 + h.id)
    }

    /** A fallen trunk lying across the road, with its root plate at the verge end. */
    private fun log(b: MeshBuilder, h: Hazard) {
        val r = minOf(h.halfLength * 0.92f, 0.5f)
        b.variation = 0.12f
        b.push()
        b.translate(0f, 0f, r * 0.92f)
        b.rotateX(-M.PI / 2f)   // local z now runs along +y
        b.color = 0x5d4630
        // The root end is the one out in the verge: the box always reaches past the road edge on its blocked side.
        val rootSign = if (h.lat < 0f) 1f else -1f   // hazard on the left (lat < 0) has its far end at +y
        val a = -h.halfWidth; val c = h.halfWidth
        b.prism(0f, 0f, a + 0.03f, r * (if (rootSign < 0f) 1f else 0.72f), c - 0.03f, r * (if (rootSign > 0f) 1f else 0.72f), 8)
        // Pale cut/broken ends.
        b.color = 0xc9ad7a
        b.prism(0f, 0f, c - 0.03f, r * 0.55f, c, r * 0.5f, 6)
        b.prism(0f, 0f, a, r * 0.5f, a + 0.03f, r * 0.55f, 6)
        b.pop()
        // Stubs of branches, so it reads as a tree and not a pipe.
        b.color = 0x4f3c2a
        val n = (h.halfWidth / 1.1f).toInt()
        for (i in 0 until n) {
            val y = -h.halfWidth + (i + 0.6f) * (2f * h.halfWidth / n)
            val lean = if (i % 2 == 0) 1f else -1f
            b.beam(0f, y, r * 1.2f, lean * r * 0.5f, y + 0.25f, r * 2.2f + (i % 3) * 0.25f, 0.12f, 0.12f)
        }
        // A few leaves still on it.
        b.color = 0x3f6a30
        b.blob(0f, rootSign * -h.halfWidth * 0.55f, r * 2.1f, r * 0.78f, 0.9f, 0.55f, 0.25f, 5 + h.id)
    }

    /** A striped boom on posts: one half of a gate. */
    private fun barrier(b: MeshBuilder, h: Hazard) {
        b.variation = 0.03f
        val hw = h.halfWidth
        val x = minOf(h.halfLength * 0.5f, 0.2f)
        b.color = 0x3a3c40
        val posts = maxOf(2, (hw * 2f / 2.6f).toInt() + 1)
        for (i in 0 until posts) {
            val y = -hw + 0.12f + i * (2f * hw - 0.24f) / (posts - 1)
            b.box(0f, y, 0.5f, 0.07f, 0.07f, 0.55f)
            b.box(0f, y, 0.04f, x, 0.1f, 0.04f)
        }
        stripes(b, hw, 0.95f, 0.11f, 0.05f, 0xd8322c, 0xf2f0ea)
        stripes(b, hw, 0.52f, 0.07f, 0.04f, 0xf2f0ea, 0xd8322c)
    }

    /** Concrete blocks with a red and white board on top: the closed branch of a fork. */
    private fun roadblock(b: MeshBuilder, h: Hazard) {
        val hw = h.halfWidth
        val x = h.halfLength
        b.variation = 0.06f
        val blocks = maxOf(1, (hw * 2f / 2.2f).toInt())
        val w = 2f * hw / blocks
        for (i in 0 until blocks) {
            val y = -hw + (i + 0.5f) * w
            b.color = 0xa9a69c
            b.taper(0f, y, 0f, x, w / 2f - 0.06f, 0f, y, 0.75f, x * 0.45f, w / 2f - 0.1f)
        }
        b.variation = 0.03f
        b.color = 0x3a3c40
        b.box(0f, -hw + 0.3f, 1.1f, 0.05f, 0.05f, 0.4f)
        b.box(0f, hw - 0.3f, 1.1f, 0.05f, 0.05f, 0.4f)
        stripes(b, hw, 1.45f, 0.24f, 0.05f, 0xd8322c, 0xf2f0ea)
    }

    private fun stripes(b: MeshBuilder, hw: Float, z: Float, hz: Float, hx: Float, c0: Int, c1: Int) {
        val n = maxOf(2, (hw * 2f / 0.55f).toInt())
        val w = 2f * hw / n
        for (i in 0 until n) {
            b.color = if (i % 2 == 0) c0 else c1
            b.box(0f, -hw + (i + 0.5f) * w, z, hx, w / 2f, hz)
        }
    }
}

/**
 * A four-legged animal in pieces: the body (with neck, head and any trimmings) and one leg,
 * which the renderer draws four times swinging about the hip. Animal space: +x is the way it
 * faces, +z up, origin on the ground under its middle.
 */
class AnimalModel(val kind: AnimalKind) {
    val body = MeshBuilder(256)
    val leg = MeshBuilder(64)
    /** Hip positions: front-left, front-right, rear-left, rear-right (x, y); z is [hipZ]. */
    val hips = FloatArray(8)
    var hipZ = 0f; private set
    /** Rough half length, for the shadow. */
    var halfLength = 0f; private set

    init {
        body.material = Material.NO_SNOW
        leg.material = Material.NO_SNOW
        when (kind) {
            AnimalKind.SHEEP -> sheep()
            AnimalKind.COW -> cow()
            AnimalKind.DEER -> deer()
        }
    }

    private fun hipsAt(front: Float, rear: Float, half: Float, z: Float) {
        hips[0] = front; hips[1] = half
        hips[2] = front; hips[3] = -half
        hips[4] = rear; hips[5] = half
        hips[6] = rear; hips[7] = -half
        hipZ = z
    }

    private fun sheep() {
        halfLength = 0.6f
        val b = body
        b.variation = 0.1f
        b.color = 0xe9e4d6
        b.blob(0f, 0f, 0.62f, 0.62f, 0.4f, 0.36f, 0.14f, 3)
        b.blob(-0.2f, 0f, 0.68f, 0.4f, 0.38f, 0.3f, 0.14f, 4)
        b.color = 0x2a2622
        b.box(0.6f, 0f, 0.74f, 0.15f, 0.11f, 0.12f)          // head
        b.box(0.57f, 0.14f, 0.8f, 0.04f, 0.07f, 0.03f)       // ears
        b.box(0.57f, -0.14f, 0.8f, 0.04f, 0.07f, 0.03f)
        leg.color = 0x2a2622
        leg.box(0f, 0f, -0.2f, 0.045f, 0.045f, 0.2f)
        hipsAt(0.3f, -0.32f, 0.17f, 0.4f)
    }

    private fun cow() {
        halfLength = 1.0f
        val b = body
        b.variation = 0.05f
        b.color = 0xe6e2da
        b.taper(0f, 0f, 0.72f, 0.95f, 0.36f, 0f, 0f, 1.38f, 0.92f, 0.3f)   // barrel
        // Black patches, slightly proud of the hide.
        b.color = 0x23211f
        b.box(-0.45f, 0f, 1.12f, 0.36f, 0.365f, 0.27f)
        b.box(0.5f, 0.1f, 0.98f, 0.25f, 0.33f, 0.2f)
        b.box(0.1f, -0.2f, 1.36f, 0.3f, 0.16f, 0.04f)
        b.color = 0xe6e2da
        b.beam(0.85f, 0f, 1.2f, 1.2f, 0f, 1.32f, 0.3f, 0.34f)             // neck
        b.color = 0x23211f
        b.box(1.36f, 0f, 1.26f, 0.22f, 0.15f, 0.16f)                      // head
        b.color = 0xd9a9a0
        b.box(1.57f, 0f, 1.2f, 0.06f, 0.12f, 0.1f)                        // muzzle
        b.color = 0xd8d0b8
        b.box(1.26f, 0.2f, 1.42f, 0.03f, 0.08f, 0.03f)                    // horns
        b.box(1.26f, -0.2f, 1.42f, 0.03f, 0.08f, 0.03f)
        b.color = 0xe0b4aa
        b.box(-0.35f, 0f, 0.66f, 0.2f, 0.14f, 0.08f)                      // udder
        b.color = 0x23211f
        b.beam(-0.95f, 0f, 1.3f, -1.05f, 0f, 0.7f, 0.05f, 0.05f)          // tail
        leg.color = 0xe6e2da
        leg.box(0f, 0f, -0.38f, 0.075f, 0.075f, 0.38f)
        leg.color = 0x23211f
        leg.box(0f, 0f, -0.72f, 0.08f, 0.08f, 0.05f)
        hipsAt(0.68f, -0.7f, 0.24f, 0.78f)
    }

    private fun deer() {
        halfLength = 0.7f
        val b = body
        b.variation = 0.06f
        b.color = 0x9a6a40
        b.taper(0f, 0f, 0.82f, 0.62f, 0.2f, 0f, 0f, 1.2f, 0.6f, 0.17f)     // body
        b.color = 0xe8dcc4
        b.box(-0.62f, 0f, 1.08f, 0.04f, 0.14f, 0.12f)                     // white rump
        b.color = 0x9a6a40
        b.beam(0.5f, 0f, 1.1f, 0.78f, 0f, 1.62f, 0.16f, 0.2f)             // neck, held high
        b.color = 0x8a5c36
        b.box(0.9f, 0f, 1.68f, 0.17f, 0.09f, 0.09f)                       // head
        b.color = 0x2a2420
        b.box(1.07f, 0f, 1.65f, 0.03f, 0.05f, 0.04f)                      // nose
        b.color = 0x8a5c36
        b.box(0.76f, 0.13f, 1.8f, 0.03f, 0.06f, 0.05f)                    // ears
        b.box(0.76f, -0.13f, 1.8f, 0.03f, 0.06f, 0.05f)
        // Antlers: a main beam and two tines each side.
        b.color = 0xd8ccb0
        for (side in -1..1 step 2) {
            val y = side * 0.07f
            b.beam(0.8f, y, 1.76f, 0.7f, side * 0.26f, 2.1f, 0.035f, 0.035f)
            b.beam(0.7f, side * 0.26f, 2.1f, 0.84f, side * 0.34f, 2.32f, 0.03f, 0.03f)
            b.beam(0.75f, side * 0.17f, 1.93f, 0.92f, side * 0.24f, 2.08f, 0.03f, 0.03f)
        }
        leg.color = 0x8a5c36
        leg.box(0f, 0f, -0.42f, 0.04f, 0.04f, 0.42f)
        leg.color = 0x2a2420
        leg.box(0f, 0f, -0.8f, 0.045f, 0.045f, 0.04f)
        hipsAt(0.45f, -0.48f, 0.13f, 0.86f)
    }
}
