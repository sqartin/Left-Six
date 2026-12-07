package com.pacenote.render

import com.pacenote.core.game.Environment

/** Low-poly models of the scenery, emitted into a [MeshBuilder] at a [Prop]'s place. */
internal object Props {

    fun emit(b: MeshBuilder, p: Prop, env: Environment, lib: ModelLibrary = ModelLibrary.EMPTY) {
        b.identity()
        b.translate(p.x, p.y, p.z)
        b.rotateZ(p.yaw)
        b.material = Material.PLAIN
        b.variation = 0.09f
        val rng = Rng(p.seed)
        val k = p.scale
        if (lib.size == 0 || !fromLibrary(b, p, env, lib, rng)) when (p.kind) {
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
            // Dressing that only exists as library models.
            else -> Unit
        }
        b.identity()
        b.variation = 0.07f
    }

    // --- library models ---------------------------------------------------------------------------

    /** Recolours a library model for where it stands: leaves, grass and stone take the stage's tones. */
    private class Style : ModelStyle() {
        var env = Environment.COUNTRYSIDE
        var shade = 1f
        var leaf = 0
        var leafMix = 0f
        var roof = 0x9a4a34
        var wall = 0xe2d8c0
        var snowy = true

        override fun color(cls: Int, rgb: Int): Int = when (cls) {
            ModelClass.FOLIAGE -> M.shade(M.mixRgb(rgb, leaf, leafMix), shade)
            ModelClass.GRASS -> M.shade(M.mixRgb(rgb, TrackMesher.vergeColor(env, com.pacenote.core.track.Scenery.FIELDS), 0.7f), shade)
            ModelClass.ROOF -> M.shade(roof, (rgb and 255) / 255f * 1.15f)
            ModelClass.WALL -> M.shade(wall, minOf(1.05f, (rgb and 255) / 255f * 1.35f))
            ModelClass.ROCK -> M.shade(M.mixRgb(rgb, rockTone(env), 0.55f), shade)
            ModelClass.BARK -> M.shade(rgb, shade * (if (env == Environment.FOREST) 0.85f else 1f))
            else -> M.shade(rgb, shade)
        }
    }

    private val style = Style()

    fun rockTone(env: Environment): Int = when (env) {
        Environment.MOUNTAIN -> 0x8a7f72
        Environment.FOREST -> 0x6f6f68
        Environment.COUNTRYSIDE -> 0x8d8a80
        Environment.MOOR -> 0x86847a
        Environment.GORGE -> 0xab623f
        Environment.SNOWFIELD -> 0x74797e
        Environment.COAST -> 0xbab4a4
    }

    private fun leafTone(env: Environment, rng: Rng): Int = when (env) {
        Environment.COUNTRYSIDE -> intArrayOf(0x4f8a34, 0x5d9438, 0x3f7a30, 0x6f9a3e, 0x4a8230)[rng.int(5)]
        Environment.MOUNTAIN -> intArrayOf(0x3c5f38, 0x47683e, 0x335532)[rng.int(3)]
        Environment.FOREST -> intArrayOf(0x2f5a2a, 0x386630, 0x2a4f28, 0x44703a)[rng.int(4)]
        // Gorse and wind-bitten scrub.
        Environment.MOOR -> intArrayOf(0x4c5a2c, 0x5a6330, 0x6b6a2e, 0x445228)[rng.int(4)]
        Environment.GORGE -> intArrayOf(0x5f6a34, 0x6e7238, 0x535e30)[rng.int(3)]
        // Frosted: grey-green under a crust of snow.
        Environment.SNOWFIELD -> intArrayOf(0xa9b8b4, 0xb9c6c4, 0x93a5a0)[rng.int(3)]
        Environment.COAST -> intArrayOf(0x55843c, 0x618c40, 0x4a7834)[rng.int(3)]
    }

    /** Pine needles for the stage: dark green, or frosted white-green in the snow. */
    private fun needles(env: Environment, rng: Rng): Int =
        if (env == Environment.SNOWFIELD) intArrayOf(0x9aaca6, 0xb0beba, 0x7f948e)[rng.int(3)]
        else intArrayOf(0x2a5230, 0x24482c, 0x315a34)[rng.int(3)]

    private val BROADLEAF = arrayOf("nature/tree_oak", "nature/tree_default", "nature/tree_detailed", "nature/tree_plateau", "nature/tree_thin", "nature/tree_cone", "nature/tree_oak")
    private val BROADLEAF_FAR = arrayOf("nature/tree_fat", "nature/tree_simple", "nature/tree_small", "nature/tree_default")
    private val AUTUMN = arrayOf("nature/tree_oak_fall", "nature/tree_default_fall")
    private val PINES = arrayOf("nature/tree_pineDefaultA", "nature/tree_pineDefaultB", "nature/tree_pineRoundA", "nature/tree_pineRoundC", "nature/tree_pineRoundE", "town/tree", "town/tree-high", "survival/tree-tall")
    private val PINES_FAR = arrayOf("nature/tree_pineSmallC", "nature/tree_pineSmallC", "nature/tree_pineGroundA", "nature/tree_pineTallA")
    private val WOODLAND = arrayOf("nature/tree_pineTallA", "nature/tree_pineTallB", "nature/tree_pineTallC", "nature/tree_pineTallD", "nature/tree_tall", "nature/tree_default", "nature/tree_simple", "nature/tree_fat")
    private val WOODLAND_FAR = arrayOf("nature/tree_fat", "nature/tree_simple", "nature/tree_small", "nature/tree_pineSmallC", "nature/tree_fat")
    private val UNDERGROWTH = arrayOf("nature/plant_bush", "nature/plant_bushDetailed", "nature/plant_bushLarge", "nature/plant_flatShort")
    private val BOULDERS = arrayOf("nature/stone_largeA", "nature/stone_largeB", "nature/stone_largeC", "nature/stone_largeD", "nature/stone_largeE", "nature/stone_largeF", "survival/rock-a", "survival/rock-b", "survival/rock-c")
    private val CRAGS = arrayOf("nature/stone_tallA", "nature/stone_tallB", "nature/stone_tallC", "nature/stone_tallD", "town/rock-large", "town/rock-small", "town/rock-wide")
    private val PEBBLES = arrayOf("nature/stone_smallA", "nature/stone_smallB", "nature/stone_smallFlatA", "nature/stone_largeC")
    private val HOUSES = arrayOf("city/building-type-h", "city/building-type-i", "city/building-type-g", "city/building-type-a", "city/building-type-h", "city/building-type-i", "city/building-type-m", "city/building-type-c", "city/building-type-j", "city/building-type-s")
    private val TUFTS = arrayOf("nature/grass_leafs", "nature/plant_bushSmall", "nature/grass_leafs")
    private val FLOWERS = arrayOf("nature/flower_redA", "nature/flower_yellowA", "nature/flower_purpleA")
    private val STUMPS = arrayOf("nature/stump_old", "nature/stump_round", "nature/stump_roundDetailed", "nature/stump_oldTall")
    private val LOGS = arrayOf("nature/log_stack", "nature/log_stackLarge", "nature/log", "survival/tree-log", "survival/resource-wood")
    private val CLUTTER = arrayOf("survival/box-large", "survival/box", "survival/bucket", "survival/resource-planks", "survival/barrel", "survival/box")
    private val PARKED = arrayOf("car/van", "car/sedan")

    /**
     * Drops [m] at the builder's origin: turned by [turn], centred, its foot [sink] below the
     * ground, scaled by ([sx], [sy], [sz]) along the model's own axes.
     */
    fun place(b: MeshBuilder, m: Model, st: ModelStyle, turn: Float, sx: Float, sy: Float, sz: Float, sink: Float = 0f) {
        b.push()
        b.translate(0f, 0f, -sink)
        b.rotateZ(turn)
        b.scale(sx, sy, sz)
        b.model(m.main, st, (m.min[0] + m.max[0]) / 2f, (m.min[1] + m.max[1]) / 2f, m.min[2])
        b.pop()
    }

    /** A model stood upright at a given height, a little wider or narrower by [girth]. */
    private fun standing(b: MeshBuilder, lib: ModelLibrary, name: String, height: Float, girth: Float, turn: Float, sink: Float = 0.15f): Boolean {
        val m = lib[name] ?: return false
        val s = height / m.sizeZ
        place(b, m, style, turn, s * girth, s * girth, s, sink)
        return true
    }

    private fun pick(names: Array<String>, rng: Rng): String = names[rng.int(names.size)]

    private fun fromLibrary(b: MeshBuilder, p: Prop, env: Environment, lib: ModelLibrary, rng: Rng): Boolean {
        val k = p.scale
        val st = style
        st.env = env
        st.shade = rng.range(0.9f, 1.08f)
        st.leaf = leafTone(env, rng)
        st.leafMix = 0.55f
        val turn = rng.range(0f, M.TAU)
        return when (p.kind) {
            PropKind.TREE -> {
                val autumn = env == Environment.COUNTRYSIDE && !p.far && rng.chance(0.06f)
                if (autumn) st.leafMix = 0.1f
                val name = if (autumn) pick(AUTUMN, rng) else pick(if (p.far) BROADLEAF_FAR else BROADLEAF, rng)
                standing(b, lib, name, rng.range(6.5f, 9f) * k, rng.range(1.15f, 1.4f), turn, 0.3f)
            }
            PropKind.PINE -> {
                if (p.far && env == Environment.FOREST && rng.chance(0.65f)) return false
                st.leaf = needles(env, rng)
                st.leafMix = 0.7f
                standing(b, lib, pick(if (p.far) PINES_FAR else PINES, rng), rng.range(8f, 11f) * k, rng.range(1.0f, 1.25f), turn, 0.3f)
            }
            PropKind.TALL_TREE -> {
                // Deep in a wood only silhouettes show between the nearer trunks: half stay the plainest kind.
                if (p.far && env == Environment.FOREST && rng.chance(0.65f)) return false
                val name = pick(if (p.far) WOODLAND_FAR else WOODLAND, rng)
                if (name.contains("pine")) { st.leaf = needles(env, rng); st.leafMix = 0.7f }
                standing(b, lib, name, rng.range(11f, 15.5f) * k, rng.range(1.2f, 1.5f), turn, 0.4f)
            }
            PropKind.BUSH -> {
                if (env == Environment.FOREST || rng.chance(0.35f)) standing(b, lib, pick(UNDERGROWTH, rng), rng.range(0.8f, 1.3f) * k, 1.25f, turn, 0.05f)
                else false
            }
            PropKind.HEDGE -> {
                val m = lib["town/hedge-large"] ?: return false
                st.leaf = intArrayOf(0x3a6a2c, 0x33602a, 0x427232)[rng.int(3)]
                st.leafMix = 0.75f
                place(b, m, st, 0f, 4.35f / m.sizeX, 1.15f / m.sizeY, rng.range(1.35f, 1.7f) / m.sizeZ, 0.35f)
                true
            }
            PropKind.FENCE -> {
                val m = lib[if (rng.chance(0.75f)) "nature/fence_simple" else "nature/fence_planks"] ?: return false
                // The model runs along its own y; ours run 4 m along x from the post at the origin.
                b.push()
                b.translate(2f, 0f, 0f)
                place(b, m, st, M.PI / 2f, 1.15f / m.sizeZ * 0.7f, 4.08f / m.sizeY, 1.15f / m.sizeZ, 0.1f)
                b.pop()
                true
            }
            PropKind.HOUSE -> {
                val m = lib[pick(HOUSES, rng)] ?: return false
                st.shade = 1f
                st.roof = intArrayOf(0x9a4a34, 0x7c3f30, 0x5a5a62, 0x8a5a3a, 0x6a4a3a)[rng.int(5)]
                st.wall = intArrayOf(0xe2d8c0, 0xd9c9a8, 0xc9b79a, 0xe8e2d4, 0xcfc4b0)[rng.int(5)]
                // Fronts face the model's +x; ours face +y, the road.
                val s = rng.range(5.6f, 6.4f) * k
                place(b, m, st, M.PI / 2f, s, s, s * 1.08f, 0.25f)
                // A plinth, so the house sits on uneven ground.
                b.color = 0x8a867c
                b.box(0f, 0f, -1.2f, m.sizeY * s / 2f * 0.96f, m.sizeX * s / 2f * 0.96f, 1.05f)
                true
            }
            PropKind.BOULDER -> {
                val big = k > 1.5f && (env == Environment.MOUNTAIN || env == Environment.GORGE || env == Environment.COAST)
                val m = lib[pick(if (big && rng.chance(0.6f)) CRAGS else BOULDERS, rng)] ?: return false
                val w = 2.4f * k / maxOf(m.sizeX, m.sizeY)
                place(b, m, st, turn, w, w, w * rng.range(0.9f, 1.3f), 0.12f * k)
                true
            }
            PropKind.SCREE -> {
                for (i in 0 until 4) {
                    val m = lib[pick(PEBBLES, rng)] ?: return false
                    val w = rng.range(0.5f, 1.1f) * k / maxOf(m.sizeX, m.sizeY)
                    b.push()
                    b.translate(rng.range(-1.2f, 1.2f) * k, rng.range(-1.2f, 1.2f) * k, 0f)
                    place(b, m, st, rng.range(0f, M.TAU), w, w, w, 0.04f)
                    b.pop()
                }
                true
            }
            PropKind.GRASS -> {
                st.leaf = M.mixRgb(TrackMesher.vergeColor(env, com.pacenote.core.track.Scenery.FIELDS), 0xb8c070, rng.range(0.1f, 0.4f))
                st.leafMix = 0.92f
                st.shade = rng.range(1.0f, 1.15f)
                val flower = env == Environment.COUNTRYSIDE && rng.chance(0.1f)
                if (flower) standing(b, lib, pick(FLOWERS, rng), rng.range(0.35f, 0.5f), 1.3f, turn, 0.02f)
                else standing(b, lib, pick(TUFTS, rng), rng.range(0.28f, 0.5f) * k, rng.range(1.0f, 1.4f), turn, 0.04f)
            }
            PropKind.STUMP -> standing(b, lib, pick(STUMPS, rng), rng.range(0.5f, 0.9f) * k, 1.2f, turn, 0.05f)
            PropKind.LOG_PILE -> {
                val m = lib[pick(LOGS, rng)] ?: return false
                val s = 2.6f * k / maxOf(m.sizeX, m.sizeY)
                place(b, m, st, turn, s, s, s, 0.05f)
                true
            }
            PropKind.CLUTTER -> {
                val n = 2 + rng.int(3)
                for (i in 0 until n) {
                    val m = lib[pick(CLUTTER, rng)] ?: return false
                    val s = rng.range(0.9f, 1.25f) / m.sizeZ.coerceAtLeast(0.2f) * 0.9f
                    b.push()
                    b.translate(rng.range(-1.3f, 1.3f), rng.range(-1.3f, 1.3f), 0f)
                    place(b, m, st, rng.range(0f, M.TAU), s, s, s, 0.02f)
                    b.pop()
                }
                true
            }
            PropKind.CART -> {
                val m = lib[if (rng.chance(0.5f)) "town/cart" else "town/cart-high"] ?: return false
                val s = 3.4f / maxOf(m.sizeX, m.sizeY)
                place(b, m, st, turn, s, s, s, 0.03f)
                true
            }
            PropKind.TRACTOR -> {
                val m = lib["car/tractor"] ?: return false
                val s = 3.6f / m.sizeX
                st.shade = 0.95f
                place(b, m, st, turn, s, s, s, 0.03f)
                true
            }
            PropKind.PARKED_CAR -> {
                val m = lib[pick(PARKED, rng)] ?: return false
                val s = 4.2f / m.sizeX
                st.shade = 0.92f
                place(b, m, st, 0f, s, s, s, 0.02f)
                true
            }
            PropKind.LAMP -> {
                val m = lib["town/lantern"] ?: return false
                val s = 3.6f / m.sizeZ
                place(b, m, st, 0f, s * 1.2f, s * 1.2f, s, 0.1f)
                // The lit pane, glowing after dark.
                b.material = Material.LAMP
                b.variation = 0f
                b.color = 0xf2d9a0
                b.box(0f, 0f, 3.6f * 0.88f - 0.1f, 0.13f, 0.13f, 0.16f)
                b.material = Material.PLAIN
                true
            }
            PropKind.SIGN -> {
                val m = lib[if (rng.chance(0.5f)) "survival/signpost" else "nature/sign"] ?: return false
                val s = 1.9f / m.sizeZ
                place(b, m, st, turn, s, s, s, 0.1f)
                true
            }
            PropKind.CAMP -> {
                val tent = lib[if (rng.chance(0.5f)) "nature/tent_detailedOpen" else "survival/tent"] ?: return false
                val s = 2.0f / tent.sizeZ
                place(b, tent, st, turn, s, s, s, 0.03f)
                val fire = lib["nature/campfire_stones"]
                if (fire != null) {
                    b.push()
                    b.translate(kotlin.math.cos(turn) * 3.2f, kotlin.math.sin(turn) * 3.2f, 0f)
                    val f = 1.3f / maxOf(fire.sizeX, fire.sizeY)
                    place(b, fire, st, 0f, f, f, f, 0.02f)
                    b.pop()
                }
                true
            }
            PropKind.CROPS -> {
                val m = lib["nature/crops_cornStageD"] ?: return false
                st.leafMix = 0.3f
                val s = rng.range(1.3f, 1.8f) / m.sizeZ
                place(b, m, st, turn, s * 1.5f, s * 1.5f, s, 0.02f)
                true
            }
            else -> false
        }
    }

    private fun leaf(rng: Rng, env: Environment): Int {
        val base = when (env) {
            Environment.COUNTRYSIDE -> intArrayOf(0x3f7a2e, 0x4c8a34, 0x356b2a, 0x5b8f38, 0x6f9440)
            Environment.MOUNTAIN -> intArrayOf(0x3c5f34, 0x47683a, 0x33552e)
            Environment.FOREST -> intArrayOf(0x2c5226, 0x35602c, 0x274a24, 0x3f6a30)
            Environment.MOOR -> intArrayOf(0x4c5a2c, 0x5a6330, 0x445228)
            Environment.GORGE -> intArrayOf(0x5f6a34, 0x6e7238, 0x535e30)
            Environment.SNOWFIELD -> intArrayOf(0xa9b8b4, 0xb9c6c4, 0x93a5a0)
            Environment.COAST -> intArrayOf(0x55843c, 0x618c40, 0x4a7834)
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
