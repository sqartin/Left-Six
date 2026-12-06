package com.pacenote.render

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** What a model vertex is made of, so the renderer can recolour by meaning rather than by guesswork. */
object ModelClass {
    const val OTHER = 0
    const val FOLIAGE = 1
    const val BARK = 2
    const val ROCK = 3
    const val GRASS = 4
    /** Car paint: the stored colour is a grey level that the livery colour is multiplied into. */
    const val PAINT = 5
    const val GLASS = 6
    const val HEAD_LIGHT = 7
    const val TAIL_LIGHT = 8
    const val ROOF = 9
    const val WALL = 10
    const val WINDOW = 11
    const val DIRT = 12
    const val WOOD = 13
}

/**
 * One rigid piece of a model, in model space (+x forwards, +y left, +z up, raw pack units).
 * [pivotX]..[pivotZ] is the point it turns about: a wheel's hub, a leg's hip.
 */
class ModelPart(
    val name: String,
    val pivotX: Float, val pivotY: Float, val pivotZ: Float,
    val vertexCount: Int,
    /** x, y, z per vertex. */
    val pos: FloatArray,
    /** Unit normal per vertex as three signed bytes. */
    val nrm: ByteArray,
    /** [ModelClass] per vertex. */
    val cls: ByteArray,
    /** 0xRRGGBB per vertex. */
    val rgb: IntArray,
    /** Triangle list. */
    val indices: ShortArray,
) {
    val triangleCount: Int get() = indices.size / 3
    val min = FloatArray(3)
    val max = FloatArray(3)

    init {
        for (k in 0..2) { min[k] = Float.MAX_VALUE; max[k] = -Float.MAX_VALUE }
        for (i in 0 until vertexCount) for (k in 0..2) {
            val v = pos[i * 3 + k]
            if (v < min[k]) min[k] = v
            if (v > max[k]) max[k] = v
        }
    }
}

class Model(val name: String, val parts: List<ModelPart>) {
    val min = FloatArray(3) { k -> parts.minOf { it.min[k] } }
    val max = FloatArray(3) { k -> parts.maxOf { it.max[k] } }
    val triangleCount: Int get() = parts.sumOf { it.triangleCount }
    val sizeX: Float get() = max[0] - min[0]
    val sizeY: Float get() = max[1] - min[1]
    val sizeZ: Float get() = max[2] - min[2]

    fun part(name: String): ModelPart? = parts.firstOrNull { it.name == name }
    val main: ModelPart get() = parts[0]
}

/**
 * The game's 3D models, read from the single compact file the build converts them into
 * ([FILE]; see `ModelConverter`). Nothing here knows about glTF or images.
 *
 * File layout, little-endian: "RRM1", model count, then per model: name, part count, and per
 * part: name, pivot (3 floats), bounds min and max (6 floats), vertex count, index count,
 * vertices of 13 bytes (position as three unsigned shorts across the bounds, normal as three
 * signed bytes, class byte, r, g, b), then unsigned short indices. Names are a length byte
 * followed by ASCII.
 */
class ModelLibrary private constructor(private val models: Map<String, Model>) {
    val size: Int get() = models.size
    val names: Set<String> get() = models.keys
    operator fun get(name: String): Model? = models[name]

    companion object {
        const val FILE = "models.bin"
        const val MAGIC = 0x314d5252   // "RRM1"
        const val VERTEX_BYTES = 13
        val EMPTY = ModelLibrary(emptyMap())

        /** Reads a library and closes the stream. Anything malformed gives [EMPTY], never a crash. */
        fun read(stream: InputStream?): ModelLibrary {
            if (stream == null) return EMPTY
            return try {
                val bytes = stream.use { s ->
                    val out = ByteArrayOutputStream(1 shl 20)
                    val chunk = ByteArray(1 shl 16)
                    while (true) {
                        val n = s.read(chunk)
                        if (n < 0) break
                        out.write(chunk, 0, n)
                    }
                    out.toByteArray()
                }
                parse(ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN))
            } catch (e: Exception) {
                EMPTY
            }
        }

        private fun name(b: ByteBuffer): String {
            val n = b.get().toInt() and 255
            val chars = CharArray(n) { (b.get().toInt() and 255).toChar() }
            return String(chars)
        }

        private fun parse(b: ByteBuffer): ModelLibrary {
            if (b.int != MAGIC) return EMPTY
            val count = b.int
            val models = LinkedHashMap<String, Model>(count * 2)
            repeat(count) {
                val modelName = name(b)
                val partCount = b.int
                val parts = ArrayList<ModelPart>(partCount)
                repeat(partCount) {
                    val partName = name(b)
                    val px = b.float; val py = b.float; val pz = b.float
                    val lo = FloatArray(3) { b.float }
                    val hi = FloatArray(3) { b.float }
                    val vc = b.int
                    val ic = b.int
                    val pos = FloatArray(vc * 3); val nrm = ByteArray(vc * 3); val cls = ByteArray(vc); val rgb = IntArray(vc)
                    for (i in 0 until vc) {
                        for (k in 0..2) pos[i * 3 + k] = lo[k] + (hi[k] - lo[k]) * ((b.short.toInt() and 0xffff) / 65535f)
                        nrm[i * 3] = b.get(); nrm[i * 3 + 1] = b.get(); nrm[i * 3 + 2] = b.get()
                        cls[i] = b.get()
                        rgb[i] = ((b.get().toInt() and 255) shl 16) or ((b.get().toInt() and 255) shl 8) or (b.get().toInt() and 255)
                    }
                    val idx = ShortArray(ic) { b.short }
                    parts += ModelPart(partName, px, py, pz, vc, pos, nrm, cls, rgb, idx)
                }
                models[modelName] = Model(modelName, parts)
            }
            return ModelLibrary(models)
        }
    }
}
