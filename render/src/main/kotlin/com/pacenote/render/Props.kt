package com.pacenote.render

import com.pacenote.core.game.Environment

/** Low-poly models of the scenery, emitted into a [MeshBuilder] at a [Prop]'s place. */
internal object Props {

    fun emit(b: MeshBuilder, p: Prop, env: Environment) {
        b.identity()
        b.translate(p.x, p.y, p.z)
        b.rotateZ(p.yaw)
        b.material = Material.PLAIN
        b.variation = 0.09f
        val rng = Rng(p.seed)
        val k = p.scale
        when (p.kind) {
            PropKind.TREE -> tree(b, k, rng, p.far, env)
            PropKind.PINE -> pine(b, k, rng, p.far)
            PropKind.TALL_TREE -> tallTree(b, k, rng, p.far)
            PropKind.BUSH -> bush(b, k, rng, env)
            PropKind.HEDGE -> hedge(b, rng)
            PropKind.FENCE -> fence(b)
            PropKind.HAY -> hay(b)
            PropKind.HOUSE -> house(b, k, rng)
            PropKind.BARN -> barn(b, k, rng)
            PropKind.SHED -> shed(b, k)
            PropKind.CHURCH -> church(b)
            PropKind.STONE_WALL -> stoneWall(b, rng)
            PropKind.TROUGH -> trough(b)
            PropKind.BOULDER -> boulder(b, k, rng)
            PropKind.SCREE -> scree(b, k, rng)
        }
        b.identity()
        b.variation = 0.07f
    }

    private fun leaf(rng: Rng, env: Environment): Int {
        val base = when (env) {
            Environment.COUNTRYSIDE -> intArrayOf(0x3f7a2e, 0x4c8a34, 0x356b2a, 0x5b8f38, 0x6f9440)
            Environment.MOUNTAIN -> intArrayOf(0x3c5f34, 0x47683a, 0x33552e)
            Environment.FOREST -> intArrayOf(0x2c5226, 0x35602c, 0x274a24, 0x3f6a30)
        }
        return base[rng.int(base.size)]
    }

    private fun tree(b: MeshBuilder, k: Float, rng: Rng, far: Boolean, env: Environment) {
        val h = 2.4f * k
        b.color = 0x5a4530
        b.prism(0f, 0f, -0.4f, 0.26f * k, h, 0.18f * k, if (far) 4 else 5, caps = false)
        b.color = leaf(rng, env)
        val r = 2.3f * k
        b.blob(0f, 0f, h + r * 0.75f, r, r, r * 0.9f, 0.22f, rng.int(9999))
        if (!far) {
            b.color = M.shade(b.color, 0.88f)
            b.blob(rng.range(-0.9f, 0.9f) * k, rng.range(-0.9f, 0.9f) * k, h + r * 0.35f, r * 0.7f, r * 0.7f, r * 0.55f, 0.25f, rng.int(9999))
        }
    }

    private fun pine(b: MeshBuilder, k: Float, rng: Rng, far: Boolean) {
        val trunk = 1.6f * k
        b.color = 0x4a3a2a
        b.prism(0f, 0f, -0.4f, 0.2f * k, trunk + 1f, 0.14f * k, 4, caps = false)
        val green = intArrayOf(0x2a5230, 0x24482c, 0x315a34)[rng.int(3)]
        val tiers = if (far) 2 else 3
        val total = 6.5f * k
        var z = trunk
        for (t in 0 until tiers) {
            val f = t.toFloat() / tiers
            val r = (2.1f - 1.3f * f) * k
            val hgt = total / tiers * 1.35f
            b.color = M.shade(green, 0.9f + 0.12f * t)
            b.prism(0f, 0f, z, r, z + hgt, 0f, if (far) 5 else 6, caps = false, twist = t * 0.5f)
            // Underside of the skirt, seen from the road below.
            b.color = M.shade(green, 0.6f)
            b.prism(0f, 0f, z, 0.1f, z + 0.01f, r, if (far) 5 else 6, caps = false, twist = t * 0.5f)
            z += total / tiers * 0.72f
        }
    }

    /** A woodland tree: a long bare trunk with the crown high up, so the road runs under a roof of leaves. */
    private fun tallTree(b: MeshBuilder, k: Float, rng: Rng, far: Boolean) {
        val h = rng.range(6.5f, 9.5f) * k
        b.color = intArrayOf(0x4b3d2c, 0x574632, 0x3f3528)[rng.int(3)]
        b.prism(0f, 0f, -0.6f, 0.34f * k, h, 0.2f * k, if (far) 4 else 6, caps = false)
        b.color = intArrayOf(0x2c5226, 0x35602c, 0x274a24, 0x3f6a30)[rng.int(4)]
        val r = rng.range(2.8f, 3.8f) * k
        b.blob(0f, 0f, h + r * 0.45f, r, r, r * 0.7f, 0.25f, rng.int(9999))
        if (!far) {
            b.color = M.shade(b.color, 0.85f)
            b.blob(rng.range(-1.5f, 1.5f), rng.range(-1.5f, 1.5f), h - 0.4f, r * 0.6f, r * 0.6f, r * 0.4f, 0.25f, rng.int(9999))
        }
    }

    private fun bush(b: MeshBuilder, k: Float, rng: Rng, env: Environment) {
        b.color = M.shade(leaf(rng, env), 0.9f)
        b.blob(0f, 0f, 0.45f * k, 0.95f * k, 0.95f * k, 0.75f * k, 0.25f, rng.int(9999))
    }

    /** A 4 m run of hedge along the road. */
    private fun hedge(b: MeshBuilder, rng: Rng) {
        b.color = intArrayOf(0x3a6a2c, 0x33602a, 0x427232)[rng.int(3)]
        val h = rng.range(1.25f, 1.6f)
        b.taper(0f, 0f, -0.5f, 2.15f, 0.62f, 0f, 0f, h, 2.15f, 0.42f)
    }

    /** A post and two rails reaching 4 m on to the next post. */
    private fun fence(b: MeshBuilder) {
        b.color = 0x8a7458
        b.box(0f, 0f, 0.35f, 0.07f, 0.07f, 0.85f)
        b.color = 0x9a8466
        b.box(2f, 0f, 0.95f, 2.05f, 0.03f, 0.06f)
        b.box(2f, 0f, 0.55f, 2.05f, 0.03f, 0.06f)
    }

    /** A round bale lying on its side. */
    private fun hay(b: MeshBuilder) {
        b.color = 0xd2b45a
        b.push()
        b.translate(0f, 0f, 0.7f)
        b.rotateY(M.PI / 2f)
        b.prism(0f, 0f, -0.65f, 0.72f, 0.65f, 0.72f, 8)
        b.pop()
    }

    private fun window(b: MeshBuilder, x: Float, y: Float, z: Float, hx: Float, hy: Float, hz: Float) {
        val m = b.material; val c = b.color; val v = b.variation
        b.material = Material.WINDOW
        b.variation = 0f
        b.color = 0x2b3440
        b.box(x, y, z, hx, hy, hz)
        b.material = m; b.color = c; b.variation = v
    }

    /** Walls with a pitched roof: ridge along local x, front on +y. */
    private fun gabled(b: MeshBuilder, hx: Float, hy: Float, wallH: Float, roofH: Float, wall: Int, roof: Int) {
        b.color = wall
        // Walls run below ground so the house sits on uneven land.
        b.box(0f, 0f, (wallH - 2f) / 2f, hx, hy, (wallH + 2f) / 2f)
        // Gable ends.
        b.tri(hx, -hy, wallH, hx, hy, wallH, hx, 0f, wallH + roofH)
        b.tri(-hx, hy, wallH, -hx, -hy, wallH, -hx, 0f, wallH + roofH)
        b.color = roof
        val o = 0.35f
        val drop = o * roofH / hy
        b.quad(-hx - o, -hy - o, wallH - drop, hx + o, -hy - o, wallH - drop, hx + o, 0f, wallH + roofH, -hx - o, 0f, wallH + roofH)
        b.quad(hx + o, hy + o, wallH - drop, -hx - o, hy + o, wallH - drop, -hx - o, 0f, wallH + roofH, hx + o, 0f, wallH + roofH)
        // Undersides of the eaves.
        b.color = M.shade(roof, 0.6f)
        b.quad(-hx - o, -hy - o, wallH - drop, -hx - o, 0f, wallH + roofH - 0.05f, hx + o, 0f, wallH + roofH - 0.05f, hx + o, -hy - o, wallH - drop)
        b.quad(hx + o, hy + o, wallH - drop, hx + o, 0f, wallH + roofH - 0.05f, -hx - o, 0f, wallH + roofH - 0.05f, -hx - o, hy + o, wallH - drop)
    }

    private fun house(b: MeshBuilder, k: Float, rng: Rng) {
        val wall = intArrayOf(0xe2d8c0, 0xd9c9a8, 0xc9b79a, 0xe8e2d4, 0xb9a488)[rng.int(5)]
        val roof = intArrayOf(0x9a4a34, 0x7c3f30, 0x5a5a62, 0x8a5a3a)[rng.int(4)]
        val hx = rng.range(3.6f, 5f) * k; val hy = rng.range(2.6f, 3.3f) * k
        val wallH = rng.range(2.7f, 3.3f) * k + (if (rng.chance(0.4f)) 2.3f else 0f)
        gabled(b, hx, hy, wallH, 2.2f * k, wall, roof)
        // Door and windows on the front, a chimney on the ridge.
        b.color = 0x5a3f2c
        b.box(0f, hy + 0.03f, 1.0f, 0.5f, 0.04f, 1.05f)
        window(b, -hx * 0.55f, hy + 0.03f, 1.55f, 0.55f, 0.04f, 0.5f)
        window(b, hx * 0.55f, hy + 0.03f, 1.55f, 0.55f, 0.04f, 0.5f)
        if (wallH > 4.5f) {
            window(b, -hx * 0.55f, hy + 0.03f, 4.0f, 0.5f, 0.04f, 0.45f)
            window(b, 0f, hy + 0.03f, 4.0f, 0.5f, 0.04f, 0.45f)
            window(b, hx * 0.55f, hy + 0.03f, 4.0f, 0.5f, 0.04f, 0.45f)
        }
        window(b, hx + 0.03f, 0f, 1.6f, 0.04f, 0.5f, 0.5f)
        window(b, -hx - 0.03f, 0f, 1.6f, 0.04f, 0.5f, 0.5f)
        b.color = 0x8a5a48
        b.box(hx * 0.5f, 0f, wallH + 2.2f * k, 0.3f, 0.3f, 0.9f)
    }

    private fun barn(b: MeshBuilder, k: Float, rng: Rng) {
        val wall = intArrayOf(0x8e3a2c, 0x7a4a34, 0x6e5a44)[rng.int(3)]
        val hx = 6.5f * k; val hy = 4.2f * k; val wallH = 4.2f * k
        gabled(b, hx, hy, wallH, 2.8f * k, wall, 0x55565c)
        // Big doors on the front.
        b.color = M.shade(wall, 0.62f)
        b.box(0f, hy + 0.04f, 1.7f, 1.9f, 0.05f, 1.75f)
        b.color = 0xd8d2c4
        b.box(0f, hy + 0.06f, 3.5f, 2.0f, 0.04f, 0.08f)
        b.box(-1.95f, hy + 0.06f, 1.7f, 0.08f, 0.04f, 1.8f)
        b.box(1.95f, hy + 0.06f, 1.7f, 0.08f, 0.04f, 1.8f)
    }

    private fun shed(b: MeshBuilder, k: Float) {
        // An open-fronted lean-to with a tin roof.
        val hx = 4.5f * k; val hy = 2.6f * k
        b.color = 0x6e6250
        b.box(0f, -hy, 0.6f, hx, 0.12f, 2.1f)
        b.box(-hx, 0f, 0.6f, 0.12f, hy, 2.1f)
        b.box(hx, 0f, 0.6f, 0.12f, hy, 2.1f)
        b.color = 0x7d8388
        b.quad(-hx - 0.3f, -hy - 0.3f, 2.6f, hx + 0.3f, -hy - 0.3f, 2.6f, hx + 0.3f, hy + 0.4f, 3.4f, -hx - 0.3f, hy + 0.4f, 3.4f)
        b.color = 0x565a5e
        b.quad(-hx - 0.3f, -hy - 0.3f, 2.55f, -hx - 0.3f, hy + 0.4f, 3.35f, hx + 0.3f, hy + 0.4f, 3.35f, hx + 0.3f, -hy - 0.3f, 2.55f)
        b.color = 0x6a5a44
        b.box(-hx + 0.2f, hy - 0.2f, 1.2f, 0.1f, 0.1f, 2.2f)
        b.box(hx - 0.2f, hy - 0.2f, 1.2f, 0.1f, 0.1f, 2.2f)
        b.color = 0xd2b45a
        b.box(0f, -0.6f, 0.4f, 2.2f, 1.2f, 1.0f)
    }

    private fun church(b: MeshBuilder) {
        val stone = 0xb9b2a2
        gabled(b, 8f, 4f, 5.5f, 3.4f, stone, 0x5a5c66)
        for (i in -2..2) window(b, i * 2.6f, 4.03f, 3f, 0.4f, 0.04f, 1.2f)
        // The tower stands at one end, with a short spire.
        b.push()
        b.translate(10.2f, 0f, 0f)
        b.color = M.shade(stone, 0.95f)
        b.box(0f, 0f, 5.5f, 2.6f, 2.6f, 7.5f)
        b.color = M.shade(stone, 0.8f)
        b.box(0f, 0f, 13.2f, 2.8f, 2.8f, 0.25f)
        window(b, 0f, 2.63f, 10.5f, 0.5f, 0.04f, 1.1f)
        window(b, 2.63f, 0f, 10.5f, 0.04f, 0.5f, 1.1f)
        window(b, -2.63f, 0f, 10.5f, 0.04f, 0.5f, 1.1f)
        b.color = 0x4f525c
        b.prism(0f, 0f, 13.45f, 3.2f, 20f, 0f, 4, caps = false, twist = M.PI / 4f)
        b.color = 0x5a3f2c
        b.box(0f, 2.63f, 1.3f, 0.8f, 0.04f, 1.4f)
        b.pop()
    }

    /** A 4 m run of low dry-stone wall. */
    private fun stoneWall(b: MeshBuilder, rng: Rng) {
        b.color = intArrayOf(0x8e8a80, 0x9a9488, 0x847f74)[rng.int(3)]
        b.variation = 0.14f
        for (i in 0 until 4) {
            val h = rng.range(0.75f, 0.95f)
            b.taper(-1.5f + i, 0f, -0.5f, 0.52f, 0.36f, -1.5f + i, 0f, h, 0.52f, 0.26f)
        }
    }

    private fun trough(b: MeshBuilder) {
        b.color = 0x6a6e72
        b.taper(0f, 0f, 0.1f, 1.1f, 0.3f, 0f, 0f, 0.6f, 1.25f, 0.4f)
        b.color = 0x4a5a66
        b.box(0f, 0f, 0.57f, 1.1f, 0.28f, 0.04f)
        b.color = 0x4e4e50
        b.box(-0.9f, 0f, 0f, 0.08f, 0.35f, 0.35f)
        b.box(0.9f, 0f, 0f, 0.08f, 0.35f, 0.35f)
    }

    private fun boulder(b: MeshBuilder, k: Float, rng: Rng) {
        b.color = intArrayOf(0x7f7c75, 0x8d897d, 0x6c6a66, 0x97917f)[rng.int(4)]
        b.variation = 0.13f
        b.blob(0f, 0f, 0.35f * k, 1.25f * k, 1.0f * k, 0.9f * k, 0.3f, rng.int(9999))
    }

    private fun scree(b: MeshBuilder, k: Float, rng: Rng) {
        b.variation = 0.13f
        for (i in 0 until 4) {
            b.color = intArrayOf(0x8a867a, 0x9a9588, 0x74716a)[rng.int(3)]
            val r = rng.range(0.25f, 0.55f) * k
            b.blob(rng.range(-1.2f, 1.2f) * k, rng.range(-1.2f, 1.2f) * k, r * 0.3f, r * 1.3f, r, r * 0.8f, 0.3f, rng.int(9999))
        }
    }
}
