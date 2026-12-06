package com.pacenote.render

import com.pacenote.core.sim.CarSpec
import kotlin.math.max
import kotlin.math.min

/**
 * Fits a library car to a [CarSpec]: which model each garage car wears, how it is scaled to the
 * physics box, and the handful of measurements taken off the model (where the windscreen is,
 * where the wheels sit) that the cockpit, the cameras and the lamps are placed from.
 */
internal class CarKit(spec: CarSpec, library: ModelLibrary) {
    val model: Model? = library[modelFor(spec)]
    val doorModel: Model? = library["car/debris-door"]

    /** Model units to metres along the car, across it and up. */
    var sx = 1f; private set
    var sy = 1f; private set
    var sz = 1f; private set
    /** Added to scaled model x so the shell is centred on the physics box. */
    var shiftX = 0f; private set

    // The windscreen, measured from the glass that faces forwards: its foot and its head.
    var screenBaseX = 0.78f; private set
    var screenBaseZ = 0.97f; private set
    var screenBaseHalf = 0.8f; private set
    var screenTopX = 0.12f; private set
    var screenTopZ = 1.45f; private set
    var screenTopHalf = 0.66f; private set
    var roofZ = 1.48f; private set
    var roofBackX = -1.2f; private set
    /** Height of the bottom of the side windows. */
    var beltZ = 0.97f; private set
    /** Lamp centres: x, |y|, z. */
    val headLamp = floatArrayOf(spec.halfLength - 0.05f, 0.56f, 0.6f)
    val tailLamp = floatArrayOf(-spec.halfLength + 0.02f, 0.6f, 0.86f)

    init {
        val body = model?.part("body")
        if (model != null && body != null) {
            sx = spec.halfLength * 2f / (body.max[0] - body.min[0])
            sy = spec.halfWidth * 2f / (body.max[1] - body.min[1])
            sz = (sx + sy) / 2f
            shiftX = -(body.max[0] + body.min[0]) / 2f * sx
            measure(body)
        }
    }

    fun x(modelX: Float): Float = modelX * sx + shiftX

    private fun measure(body: ModelPart) {
        var lowZ = 9f; var highZ = -9f; var belt = 9f; var back = 9f; var top = 0f
        for (i in 0 until body.vertexCount) {
            val z = body.pos[i * 3 + 2] * sz
            top = max(top, z)
            if (body.cls[i].toInt() != ModelClass.GLASS) continue
            if (body.nrm[i * 3] / 127f > 0.3f) { lowZ = min(lowZ, z); highZ = max(highZ, z) }
            else if (kotlin.math.abs(body.nrm[i * 3 + 1] / 127f) > 0.5f) { belt = min(belt, z); back = min(back, x(body.pos[i * 3])) }
        }
        lamp(body, ModelClass.HEAD_LIGHT, headLamp)
        lamp(body, ModelClass.TAIL_LIGHT, tailLamp)
        if (highZ < lowZ + 0.1f) return
        var baseX = -9f; var topX = 9f; var baseHalf = 0f; var topHalf = 0f
        for (i in 0 until body.vertexCount) {
            if (body.cls[i].toInt() != ModelClass.GLASS || body.nrm[i * 3] / 127f <= 0.3f) continue
            val x = x(body.pos[i * 3]); val y = kotlin.math.abs(body.pos[i * 3 + 1] * sy); val z = body.pos[i * 3 + 2] * sz
            if (z < lowZ + 0.03f) { baseX = max(baseX, x); baseHalf = max(baseHalf, y) }
            if (z > highZ - 0.03f) { topX = min(topX, x); topHalf = max(topHalf, y) }
        }
        screenBaseX = baseX; screenBaseZ = lowZ; screenBaseHalf = baseHalf
        screenTopX = topX; screenTopZ = highZ; screenTopHalf = topHalf
        roofZ = top
        if (back < 8f) roofBackX = back
        if (belt < 8f) beltZ = belt
    }

    private fun lamp(body: ModelPart, cls: Int, out: FloatArray) {
        var n = 0; var ax = 0f; var ay = 0f; var az = 0f
        for (i in 0 until body.vertexCount) {
            if (body.cls[i].toInt() != cls) continue
            ax += x(body.pos[i * 3]); ay += kotlin.math.abs(body.pos[i * 3 + 1] * sy); az += body.pos[i * 3 + 2] * sz
            n++
        }
        if (n == 0) return
        out[0] = ax / n; out[1] = ay / n; out[2] = az / n
    }

    companion object {
        fun modelFor(spec: CarSpec): String = when (spec.name) {
            "Stoat" -> "car/sedan-sports"
            "Ox" -> "car/suv"
            else -> "car/hatchback-sports"
        }
    }
}
