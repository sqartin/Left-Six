package com.pacenote.render.tools

import com.pacenote.render.ModelClass
import com.pacenote.render.ModelLibrary
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Turns the Kenney glTF packs under `third_party/kenney` into the one compact file the game
 * ships ([ModelLibrary.FILE]). Run it with `./gradlew :render:convertModels`.
 *
 * What it does to each model: flattens the node tree, turns glTF's Y-up frame into ours
 * (+x forwards, +y left, +z up), bakes the material colour or palette-texture sample into each
 * vertex, re-grades the candy colours into something that belongs beside a rally stage, tags
 * every vertex with what it is ([ModelClass]) so the renderer can recolour paint, roofs and
 * leaves, splits wheels and legs off as parts with pivots, welds duplicate vertices and
 * quantises the lot.
 */
object ModelConverter {

    /** Which models ship, by pack. Anything not listed here can be deleted from third_party. */
    val WANTED: Map<String, List<String>> = mapOf(
        "car" to listOf("hatchback-sports", "sedan-sports", "suv", "debris-door", "cone", "tractor", "van", "sedan", "box"),
        "nature" to listOf(
            "tree_oak", "tree_oak_fall", "tree_default", "tree_default_fall", "tree_detailed", "tree_fat", "tree_plateau", "tree_thin",
            "tree_simple", "tree_tall", "tree_small", "tree_cone",
            "tree_pineDefaultA", "tree_pineDefaultB", "tree_pineRoundA", "tree_pineRoundC", "tree_pineRoundE",
            "tree_pineTallA", "tree_pineTallB", "tree_pineTallC", "tree_pineTallD", "tree_pineSmallA", "tree_pineSmallC", "tree_pineGroundA",
            "plant_bush", "plant_bushDetailed", "plant_bushLarge", "plant_bushSmall", "plant_flatShort",
            "grass", "grass_large", "grass_leafs", "grass_leafsLarge",
            "stone_largeA", "stone_largeB", "stone_largeC", "stone_largeD", "stone_largeE", "stone_largeF",
            "stone_tallA", "stone_tallB", "stone_tallC", "stone_tallD", "stone_smallA", "stone_smallB", "stone_smallFlatA",
            "rock_largeA", "rock_largeC", "rock_tallA", "rock_tallC",
            "stump_old", "stump_round", "stump_roundDetailed", "stump_oldTall",
            "log", "log_large", "log_stack", "log_stackLarge",
            "fence_simple", "fence_planks", "fence_gate", "fence_simpleHigh",
            "crops_cornStageD", "crops_wheatStageB", "flower_redA", "flower_yellowA", "flower_purpleA", "mushroom_redGroup", "sign",
            "cliff_block_rock", "cliff_large_rock", "cliff_rock", "cliff_top_rock", "cliff_block_stone", "cliff_large_stone", "cliff_stone",
            "tent_detailedOpen", "campfire_stones",
        ),
        "city-suburban" to listOf(
            "building-type-a", "building-type-c", "building-type-g", "building-type-h", "building-type-i", "building-type-j",
            "building-type-m", "building-type-s", "fence", "fence-low", "planter", "tree-large",
        ),
        "survival" to listOf(
            "barrel", "box-large", "box", "bucket", "signpost", "signpost-single", "fence", "fence-fortified", "resource-wood",
            "resource-planks", "rock-a", "rock-b", "rock-c", "tree-log", "tree", "tree-tall", "tent", "campfire-pit", "workbench",
        ),
        "fantasy-town" to listOf(
            "cart", "cart-high", "hedge-large", "hedge", "fence", "fence-broken", "fence-gate", "lantern", "rock-large", "rock-small",
            "rock-wide", "tree", "tree-high", "tree-crooked", "tree-high-round", "stall-red", "stall", "windmill",
        ),
        "cube-pets" to listOf("animal-cow", "animal-deer"),
    )

    /** Names in the library are `<short pack>/<model>`. */
    val SHORT = mapOf("car" to "car", "nature" to "nature", "city-suburban" to "city", "survival" to "survival", "fantasy-town" to "town", "cube-pets" to "pets")

    private val NATURE = mapOf(
        "leafsGreen" to (0x6a9a3e to ModelClass.FOLIAGE), "leafsDark" to (0x3f7038 to ModelClass.FOLIAGE),
        "leafsFall" to (0xb8863a to ModelClass.FOLIAGE), "grass" to (0x5e8c3a to ModelClass.GRASS),
        "woodBark" to (0x6b5239 to ModelClass.BARK), "woodBarkDark" to (0x54412f to ModelClass.BARK),
        "woodBirch" to (0xd9d4c6 to ModelClass.BARK), "wood" to (0x8f7252 to ModelClass.WOOD), "woodDark" to (0x735a40 to ModelClass.WOOD),
        "woodInner" to (0xc9ad80 to ModelClass.WOOD), "stone" to (0x8f8d86 to ModelClass.ROCK), "stoneDark" to (0x73726d to ModelClass.ROCK),
        "dirt" to (0x7d6549 to ModelClass.DIRT), "dirtDark" to (0x66523c to ModelClass.DIRT),
        "colorRed" to (0xc8453c to ModelClass.OTHER), "colorRedDark" to (0xa83a34 to ModelClass.OTHER),
        "colorYellow" to (0xe0b83a to ModelClass.OTHER), "colorPurple" to (0x8a6cc0 to ModelClass.OTHER),
        "colorWhite" to (0xeeeeea to ModelClass.OTHER), "colorTan" to (0xd9b98c to ModelClass.OTHER),
        "corn" to (0xe0c060 to ModelClass.OTHER), "water" to (0x6f9ab0 to ModelClass.OTHER), "_defaultMat" to (0xdddddd to ModelClass.OTHER),
    )

    // --- a triangle soup in our frame, before welding ---

    private class Vtx(val x: Float, val y: Float, val z: Float, val nx: Float, val ny: Float, val nz: Float, var rgb: Int, var cls: Int, val u: Float, val v: Float)
    private class Soup(val name: String, val px: Float, val py: Float, val pz: Float) { val v = ArrayList<Vtx>() }

    @JvmStatic
    fun main(args: Array<String>) {
        val source = File(args.getOrElse(0) { "third_party/kenney" })
        val target = File(args.getOrElse(1) { "app/src/main/assets/models/" + ModelLibrary.FILE })
        val bytes = convert(source)
        target.parentFile.mkdirs()
        target.writeBytes(bytes)
        println("wrote ${target.path}: ${bytes.size} bytes")
    }

    fun convert(source: File, log: Boolean = true): ByteArray {
        val out = ByteArrayOutputStream()
        val head = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        head.putInt(ModelLibrary.MAGIC).putInt(WANTED.values.sumOf { it.size })
        out.write(head.array())
        var tris = 0
        for ((pack, names) in WANTED) for (name in names) {
            val parts = load(File(source, "$pack/$name.glb"), pack, name)
            val full = SHORT.getValue(pack) + "/" + name
            out.write(str(full))
            out.write(int(parts.size))
            for (p in parts) tris += writePart(out, p)
            if (log) println("  %-34s parts=%d tris=%d".format(full, parts.size, parts.sumOf { it.v.size / 3 }))
        }
        if (log) println("models=${WANTED.values.sumOf { it.size }} triangles=$tris")
        return out.toByteArray()
    }

    private fun str(s: String): ByteArray = ByteArray(s.length + 1).also { a -> a[0] = s.length.toByte(); for (i in s.indices) a[i + 1] = s[i].code.toByte() }
    private fun int(v: Int): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()

    private fun writePart(out: ByteArrayOutputStream, p: Soup): Int {
        val lo = FloatArray(3) { Float.MAX_VALUE }; val hi = FloatArray(3) { -Float.MAX_VALUE }
        for (v in p.v) {
            lo[0] = min(lo[0], v.x); lo[1] = min(lo[1], v.y); lo[2] = min(lo[2], v.z)
            hi[0] = max(hi[0], v.x); hi[1] = max(hi[1], v.y); hi[2] = max(hi[2], v.z)
        }
        for (k in 0..2) if (hi[k] - lo[k] < 1e-5f) hi[k] = lo[k] + 1e-5f
        // Weld: identical quantised vertices share an index.
        val index = HashMap<String, Int>()
        val verts = ByteArrayOutputStream()
        val indices = ArrayList<Int>()
        val rec = ByteBuffer.allocate(ModelLibrary.VERTEX_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        for (v in p.v) {
            rec.clear()
            rec.putShort(((v.x - lo[0]) / (hi[0] - lo[0]) * 65535f).roundToInt().toShort())
            rec.putShort(((v.y - lo[1]) / (hi[1] - lo[1]) * 65535f).roundToInt().toShort())
            rec.putShort(((v.z - lo[2]) / (hi[2] - lo[2]) * 65535f).roundToInt().toShort())
            rec.put((v.nx * 127f).roundToInt().toByte()).put((v.ny * 127f).roundToInt().toByte()).put((v.nz * 127f).roundToInt().toByte())
            rec.put(v.cls.toByte())
            rec.put((v.rgb shr 16).toByte()).put((v.rgb shr 8).toByte()).put(v.rgb.toByte())
            val key = String(rec.array(), Charsets.ISO_8859_1)
            indices += index.getOrPut(key) { verts.write(rec.array()); index.size }
        }
        require(index.size < 65536) { "${p.name}: too many vertices" }
        out.write(str(p.name))
        val b = ByteBuffer.allocate(9 * 4 + 8).order(ByteOrder.LITTLE_ENDIAN)
        b.putFloat(p.px).putFloat(p.py).putFloat(p.pz)
        for (k in 0..2) b.putFloat(lo[k])
        for (k in 0..2) b.putFloat(hi[k])
        b.putInt(index.size).putInt(indices.size)
        out.write(b.array())
        out.write(verts.toByteArray())
        val ib = ByteBuffer.allocate(indices.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in indices) ib.putShort(i.toShort())
        out.write(ib.array())
        return indices.size / 3
    }

    // --- glTF ---

    private val textures = HashMap<String, BufferedImage>()

    @Suppress("UNCHECKED_CAST")
    private fun load(file: File, pack: String, name: String): List<Soup> {
        val data = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        require(data.getInt(0) == 0x46546c67) { "$file is not a GLB" }
        val jsonLength = data.getInt(12)
        val json = Json.parse(String(data.array(), 20, jsonLength, Charsets.UTF_8)) as Map<String, Any?>
        val binStart = 20 + jsonLength + 8
        val nodes = json["nodes"] as List<Map<String, Any?>>
        val meshes = json["meshes"] as List<Map<String, Any?>>
        val accessors = json["accessors"] as List<Map<String, Any?>>
        val views = json["bufferViews"] as List<Map<String, Any?>>
        val materials = (json["materials"] as List<Map<String, Any?>>?) ?: emptyList()
        val image = (json["images"] as List<Map<String, Any?>>?)?.firstOrNull()?.get("uri") as String?
        val texture = image?.let { uri -> textures.getOrPut("$pack/$uri") { ImageIO.read(File(file.parentFile, uri)) } }

        fun num(m: Map<String, Any?>, k: String, d: Int = 0): Int = (m[k] as Number?)?.toInt() ?: d
        fun floats(m: Map<String, Any?>, k: String): FloatArray? = (m[k] as List<Number>?)?.let { l -> FloatArray(l.size) { l[it].toFloat() } }

        /** Reads accessor [a] as rows of floats (indices included). */
        fun read(a: Int): Array<FloatArray> {
            val acc = accessors[a]
            val view = views[num(acc, "bufferView")]
            val comps = when (acc["type"]) { "SCALAR" -> 1; "VEC2" -> 2; "VEC3" -> 3; "VEC4" -> 4; else -> error("type ${acc["type"]}") }
            val ct = num(acc, "componentType")
            val size = when (ct) { 5120, 5121 -> 1; 5122, 5123 -> 2; else -> 4 }
            val stride = num(view, "byteStride", size * comps)
            val start = binStart + num(view, "byteOffset") + num(acc, "byteOffset")
            return Array(num(acc, "count")) { i ->
                FloatArray(comps) { c ->
                    val o = start + i * stride + c * size
                    when (ct) {
                        5126 -> data.getFloat(o)
                        5125 -> data.getInt(o).toFloat()
                        5123 -> (data.getShort(o).toInt() and 0xffff).toFloat()
                        5121 -> (data.get(o).toInt() and 0xff).toFloat()
                        else -> error("component $ct")
                    }
                }
            }
        }

        val kind = when {
            pack == "car" && (name in setOf("hatchback-sports", "sedan-sports", "suv")) -> "car"
            pack == "cube-pets" -> "pet"
            else -> "prop"
        }
        val soups = LinkedHashMap<String, Soup>()
        val mainName = if (kind == "prop") "main" else "body"
        soups[mainName] = Soup(mainName, 0f, 0f, 0f)

        fun visit(n: Int, parent: FloatArray) {
            val node = nodes[n]
            val local = floats(node, "matrix") ?: trs(floats(node, "translation"), floats(node, "rotation"), floats(node, "scale"))
            val world = mul(parent, local)
            val nodeName = node["name"] as String? ?: ""
            val meshIndex = node["mesh"] as Number?
            if (meshIndex != null) {
                val separate = (kind == "car" && Regex("wheel-(front|back)-(left|right)").matches(nodeName)) || (kind == "pet" && nodeName.startsWith("leg-"))
                val soup = if (separate) {
                    // glTF (x, y, z) is our (y, z, x).
                    soups.getOrPut(nodeName) { Soup(nodeName, world[14], world[12], world[13]) }
                } else soups.getValue(mainName)
                val flip = det3(world) < 0f
                for (prim in meshes[meshIndex.toInt()]["primitives"] as List<Map<String, Any?>>) {
                    val attrs = prim["attributes"] as Map<String, Any?>
                    val pos = read(num(attrs, "POSITION"))
                    val nrm = if ("NORMAL" in attrs) read(num(attrs, "NORMAL")) else null
                    val uv = if ("TEXCOORD_0" in attrs) read(num(attrs, "TEXCOORD_0")) else null
                    val idx = if ("indices" in prim) read(num(prim, "indices")).map { it[0].toInt() } else pos.indices.toList()
                    val material = materials.getOrNull(num(prim, "material", -1))
                    val pbr = material?.get("pbrMetallicRoughness") as Map<String, Any?>?
                    val textured = pbr?.get("baseColorTexture") != null && texture != null && uv != null
                    val factor = pbr?.let { floats(it, "baseColorFactor") } ?: floatArrayOf(1f, 1f, 1f, 1f)
                    val matName = material?.get("name") as String? ?: ""
                    for (t in idx.indices step 3) {
                        val order = if (flip) intArrayOf(0, 2, 1) else intArrayOf(0, 1, 2)
                        for (k in order) {
                            val i = idx[t + k]
                            val p = pos[i]
                            val wx = world[0] * p[0] + world[4] * p[1] + world[8] * p[2] + world[12]
                            val wy = world[1] * p[0] + world[5] * p[1] + world[9] * p[2] + world[13]
                            val wz = world[2] * p[0] + world[6] * p[1] + world[10] * p[2] + world[14]
                            var nx = 0f; var ny = 0f; var nz = 1f
                            if (nrm != null) {
                                val q = nrm[i]
                                nx = world[0] * q[0] + world[4] * q[1] + world[8] * q[2]
                                ny = world[1] * q[0] + world[5] * q[1] + world[9] * q[2]
                                nz = world[2] * q[0] + world[6] * q[1] + world[10] * q[2]
                                val l = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f)
                                nx /= l; ny /= l; nz /= l
                            }
                            var rgb: Int; var cls = ModelClass.OTHER
                            var u = -1f; var v = -1f
                            if (textured) {
                                u = uv!![i][0]; v = uv[i][1]
                                val tx = ((u - kotlin.math.floor(u)) * texture!!.width).toInt().coerceIn(0, texture.width - 1)
                                val ty = ((v - kotlin.math.floor(v)) * texture.height).toInt().coerceIn(0, texture.height - 1)
                                rgb = texture.getRGB(tx, ty) and 0xffffff
                            } else {
                                val known = NATURE[matName]
                                if (known != null) { rgb = known.first; cls = known.second } else {
                                    rgb = rgb(srgb(factor[0]), srgb(factor[1]), srgb(factor[2]))
                                    System.err.println("  note: $name uses unmapped material '$matName'")
                                }
                            }
                            soup.v += Vtx(wz, wx, wy, nz, nx, ny, rgb, cls, u, v)
                        }
                    }
                }
            }
            for (c in (node["children"] as List<Number>?) ?: emptyList()) visit(c.toInt(), world)
        }
        val scene = (json["scenes"] as List<Map<String, Any?>>)[num(json, "scene")]
        for (r in scene["nodes"] as List<Number>) visit(r.toInt(), identity())

        if (pack != "nature") for (s in soups.values) classify(s, pack, kind, name)
        return soups.values.filter { it.v.isNotEmpty() }
    }

    // --- colour: what is each palette swatch on this model, and what should it look like ---

    private fun classify(s: Soup, pack: String, kind: String, name: String) {
        val hsv = FloatArray(3)
        fun key(v: Vtx) = (v.u * 16f).toInt() * 16 + (v.v * 8f).toInt()
        fun hsvOf(c: Int) { java.awt.Color.RGBtoHSB((c shr 16) and 255, (c shr 8) and 255, c and 255, hsv) }
        // Area of each swatch, to find the dominant paint or roof colour.
        val area = HashMap<Int, Float>()
        var total = 0f
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        for (t in 0 until s.v.size step 3) {
            val a = s.v[t]; val b = s.v[t + 1]; val c = s.v[t + 2]
            val ux = b.x - a.x; val uy = b.y - a.y; val uz = b.z - a.z
            val vx = c.x - a.x; val vy = c.y - a.y; val vz = c.z - a.z
            val cx = uy * vz - uz * vy; val cy = uz * vx - ux * vz; val cz = ux * vy - uy * vx
            val ar = 0.5f * sqrt(cx * cx + cy * cy + cz * cz)
            area[key(a)] = (area[key(a)] ?: 0f) + ar
            total += ar
            minX = min(minX, min(a.x, min(b.x, c.x))); maxX = max(maxX, max(a.x, max(b.x, c.x)))
        }
        val sample = HashMap<Int, Int>()
        for (v in s.v) sample.putIfAbsent(key(v), v.rgb)
        fun dominant(share: Float = 0.1f, test: () -> Boolean): Int {
            var best = -1; var bestArea = 0f
            for ((k, a) in area) {
                hsvOf(sample.getValue(k))
                if (test() && a > bestArea) { best = k; bestArea = a }
            }
            return if (bestArea > total * share) best else -1
        }
        val isVehicle = pack == "car" && name !in setOf("cone", "box")
        val paintKey = if (kind == "car" || name == "debris-door") dominant { hsv[1] > 0.45f && hsv[2] > 0.4f } else -1
        val roofKey = if (pack == "city-suburban" && name.startsWith("building")) dominant { hsv[0] in 0.33f..0.5f && hsv[1] > 0.4f } else -1
        // Windows are the big pale swatch; the small pale bits lower down are plates and skid guards.
        val glassKey = if (isVehicle) dominant(0.02f) { hsv[1] < 0.3f && hsv[2] > 0.72f } else -1
        var paintMax = 0f
        if (paintKey >= 0) for (v in s.v) if (key(v) == paintKey) { hsvOf(v.rgb); paintMax = max(paintMax, hsv[2]) }
        val mid = (minX + maxX) / 2f; val half = (maxX - minX) / 2f

        for (v in s.v) {
            hsvOf(v.rgb)
            val h = hsv[0] * 360f; val sat = hsv[1]; val value = hsv[2]
            val k = key(v)
            val blueGrey = sat < 0.3f && (v.rgb and 255) >= ((v.rgb shr 16) and 255)
            when {
                k == paintKey -> { v.cls = ModelClass.PAINT; v.rgb = grey(0.72f + 0.28f * value / paintMax) }
                k == glassKey -> { v.cls = ModelClass.GLASS; v.rgb = M3.scale(0x1d2731, 0.75f + 0.5f * value) }
                kind == "car" && h in 35f..62f && sat > 0.5f && v.x > mid + half * 0.4f -> { v.cls = ModelClass.HEAD_LIGHT; v.rgb = 0xf2e2a0 }
                kind == "car" && (h < 18f || h > 342f) && sat > 0.5f && v.x < mid - half * 0.4f -> { v.cls = ModelClass.TAIL_LIGHT; v.rgb = 0x8a1a16 }
                isVehicle && sat < 0.3f -> v.rgb = java.awt.Color.HSBtoRGB(hsv[0], sat * 0.6f, value * 0.82f) and 0xffffff
                k == roofKey -> { v.cls = ModelClass.ROOF; v.rgb = grey(0.55f + 0.45f * value) }
                pack == "city-suburban" && h in 185f..260f && sat > 0.22f && roofKey >= 0 -> { v.cls = ModelClass.WINDOW; v.rgb = 0x2b3440 }
                pack == "city-suburban" && sat < 0.25f && value > 0.42f && roofKey >= 0 -> { v.cls = ModelClass.WALL; v.rgb = grey(min(1f, 0.35f + 0.8f * value)) }
                h in 75f..185f && sat > 0.3f -> { v.cls = ModelClass.FOLIAGE; v.rgb = M3.scale(0x4f8236, value / 0.62f) }
                pack == "fantasy-town" && blueGrey && sat > 0.04f -> { v.cls = ModelClass.ROCK; v.rgb = M3.scale(0x8c8a84, value / 0.62f) }
                pack == "survival" && sat < 0.22f && name.startsWith("rock") -> { v.cls = ModelClass.ROCK; v.rgb = M3.scale(0x8c8a84, value / 0.5f) }
                pack != "car" && pack != "cube-pets" && h in 8f..45f && sat > 0.3f -> {
                    // Kenney's wood is orange; pull it towards weathered timber.
                    v.cls = ModelClass.WOOD
                    v.rgb = java.awt.Color.HSBtoRGB((h + 6f) / 360f, sat * 0.62f, value * 0.78f) and 0xffffff
                }
                else -> v.rgb = java.awt.Color.HSBtoRGB(hsv[0], sat * 0.85f, value * (if (pack == "cube-pets") 1f else 0.95f)) and 0xffffff
            }
        }
    }

    private fun grey(v: Float): Int { val g = (v.coerceIn(0f, 1f) * 255f).roundToInt(); return rgb(g, g, g) }
    private fun rgb(r: Int, g: Int, b: Int) = (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
    private fun srgb(linear: Float): Int = (linear.coerceIn(0f, 1f).pow(1f / 2.2f) * 255f).roundToInt()

    private object M3 {
        fun scale(c: Int, k: Float): Int = rgb((((c shr 16) and 255) * k).roundToInt(), (((c shr 8) and 255) * k).roundToInt(), ((c and 255) * k).roundToInt())
    }

    // --- 4x4, column-major like glTF ---

    private fun identity() = FloatArray(16).also { it[0] = 1f; it[5] = 1f; it[10] = 1f; it[15] = 1f }

    private fun mul(a: FloatArray, b: FloatArray): FloatArray {
        val o = FloatArray(16)
        for (c in 0..3) for (r in 0..3) {
            var s = 0f
            for (k in 0..3) s += a[k * 4 + r] * b[c * 4 + k]
            o[c * 4 + r] = s
        }
        return o
    }

    private fun trs(t: FloatArray?, q: FloatArray?, s: FloatArray?): FloatArray {
        val m = identity()
        val x = q?.get(0) ?: 0f; val y = q?.get(1) ?: 0f; val z = q?.get(2) ?: 0f; val w = q?.get(3) ?: 1f
        val sx = s?.get(0) ?: 1f; val sy = s?.get(1) ?: 1f; val sz = s?.get(2) ?: 1f
        m[0] = (1 - 2 * (y * y + z * z)) * sx; m[1] = 2 * (x * y + z * w) * sx; m[2] = 2 * (x * z - y * w) * sx
        m[4] = 2 * (x * y - z * w) * sy; m[5] = (1 - 2 * (x * x + z * z)) * sy; m[6] = 2 * (y * z + x * w) * sy
        m[8] = 2 * (x * z + y * w) * sz; m[9] = 2 * (y * z - x * w) * sz; m[10] = (1 - 2 * (x * x + y * y)) * sz
        if (t != null) { m[12] = t[0]; m[13] = t[1]; m[14] = t[2] }
        return m
    }

    private fun det3(m: FloatArray): Float =
        m[0] * (m[5] * m[10] - m[6] * m[9]) - m[4] * (m[1] * m[10] - m[2] * m[9]) + m[8] * (m[1] * m[6] - m[2] * m[5])
}

/** Just enough JSON for a glTF header: objects become maps, arrays lists, numbers doubles. */
internal object Json {
    fun parse(text: String): Any? = Parser(text).value()

    private class Parser(val s: String) {
        var i = 0
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun value(): Any? {
            ws()
            return when (val c = s[i]) {
                '{' -> {
                    i++
                    val m = LinkedHashMap<String, Any?>()
                    ws()
                    if (s[i] == '}') { i++; return m }
                    while (true) {
                        ws(); val k = string(); ws(); require(s[i] == ':'); i++
                        m[k] = value(); ws()
                        if (s[i] == ',') { i++; continue }
                        require(s[i] == '}'); i++; return m
                    }
                    @Suppress("UNREACHABLE_CODE") m
                }
                '[' -> {
                    i++
                    val l = ArrayList<Any?>()
                    ws()
                    if (s[i] == ']') { i++; return l }
                    while (true) {
                        l += value(); ws()
                        if (s[i] == ',') { i++; continue }
                        require(s[i] == ']'); i++; return l
                    }
                    @Suppress("UNREACHABLE_CODE") l
                }
                '"' -> string()
                't' -> { i += 4; true }
                'f' -> { i += 5; false }
                'n' -> { i += 4; null }
                else -> {
                    val start = i
                    while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
                    require(i > start) { "unexpected '$c' at $i" }
                    s.substring(start, i).toDouble()
                }
            }
        }
        fun string(): String {
            require(s[i] == '"'); i++
            val b = StringBuilder()
            while (s[i] != '"') {
                if (s[i] == '\\') {
                    i++
                    when (s[i]) { 'n' -> b.append('\n'); 't' -> b.append('\t'); 'u' -> { b.append(s.substring(i + 1, i + 5).toInt(16).toChar()); i += 4 }; else -> b.append(s[i]) }
                } else b.append(s[i])
                i++
            }
            i++
            return b.toString()
        }
    }
}
