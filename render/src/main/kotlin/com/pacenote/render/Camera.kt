package com.pacenote.render

import com.pacenote.core.track.Edge
import com.pacenote.core.track.Track
import com.pacenote.core.track.TrackPos
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class CameraMode { CHASE, HOOD }

/**
 * Where the driver's eye is. CHASE trails the car on a spring: about 7 m back and 2.8 m up,
 * looking past the car down the road, and turning a little later than the car does so a slide
 * shows as the car going sideways on screen. HOOD sits on the bonnet and moves with the body.
 * After [update], the eye, the view basis and the field of view are ready to read.
 */
internal class Camera {
    var eyeX = 0f; private set
    var eyeY = 0f; private set
    var eyeZ = 0f; private set
    var fx = 1f; private set
    var fy = 0f; private set
    var fz = 0f; private set
    var ux = 0f; private set
    var uy = 0f; private set
    var uz = 1f; private set
    /** Vertical field of view in radians. */
    var fov = 1f; private set
    var near = 0.4f; private set

    private var yaw = 0f
    private var height = 0f
    private var lookZ = 0f
    private var primed = false
    private var lastX = 0f
    private var lastY = 0f
    private var shake = 0f
    private var clock = 0f
    private val pos = TrackPos()

    fun reset() {
        primed = false
        shake = 0f
    }

    fun kick(intensity: Float) {
        shake = min(1.5f, max(shake, intensity))
    }

    /**
     * [groundZ] is the ground under the car. [body] is the car body's world matrix, used by the
     * hood camera. [terrain] may be null when there is no world (then nothing is avoided).
     */
    fun update(mode: CameraMode, f: FrameState, groundZ: Float, grade: Float, body: FloatArray, terrain: Terrain?, dt: Float) {
        clock += dt
        // A reset to the road after going off a cliff is a cut, not a pan.
        val jump = (f.carX - lastX) * (f.carX - lastX) + (f.carY - lastY) * (f.carY - lastY) > 15f * 15f
        lastX = f.carX; lastY = f.carY
        val wantYaw = f.heading - 0.55f * f.driftAngle.coerceIn(-0.9f, 0.9f)
        val back = 6.6f + min(f.speed, 45f) * 0.035f
        // Sit lower behind the car on a climb and higher on a descent, so the road ahead stays in frame.
        val wantHeight = groundZ + CHASE_HEIGHT - grade * back * 0.6f
        val wantLook = groundZ + 1.0f + grade * LOOK_AHEAD
        if (!primed || jump) {
            yaw = wantYaw; height = wantHeight; lookZ = wantLook
            primed = true
        } else {
            yaw += M.angleDiff(wantYaw, yaw) * (1f - exp(-dt * 5.5f))
            height += (wantHeight - height) * (1f - exp(-dt * 7f))
            lookZ += (wantLook - lookZ) * (1f - exp(-dt * 7f))
        }
        shake *= exp(-dt * 5f)
        val sx = shake * 0.22f * sin(clock * 51f)
        val sy = shake * 0.22f * sin(clock * 67f + 1.3f)
        val sz = shake * 0.3f * sin(clock * 43f + 2.1f)

        if (mode == CameraMode.HOOD) {
            eyeX = Mat4.transformX(body, HOOD_X, 0f, HOOD_Z) + sx * 0.4f
            eyeY = Mat4.transformY(body, HOOD_X, 0f, HOOD_Z) + sy * 0.4f
            eyeZ = Mat4.transformZ(body, HOOD_X, 0f, HOOD_Z) + sz * 0.4f
            // Forward and up from the body, so the view rolls and pitches with the car.
            fx = body[0] - body[8] * 0.09f; fy = body[1] - body[9] * 0.09f; fz = body[2] - body[10] * 0.09f
            ux = body[8] * 0.6f; uy = body[9] * 0.6f; uz = body[10] * 0.6f + 0.4f
            fov = 1.13f
            near = 0.12f
            return
        }

        val cx = cos(yaw); val cy = sin(yaw)
        var ex = f.carX - cx * back
        var ey = f.carY - cy * back
        var ez = height
        if (terrain != null) {
            // Stay on the road side of walls, and above whatever ground is under the eye.
            val track = terrain.track
            track.project(ex, ey, f.carS, pos, 40f)
            val i = (pos.s / Track.STEP + 0.5f).toInt().coerceIn(0, terrain.samples - 1)
            val side = if (pos.lat >= 0f) 1 else 0
            if (terrain.edgeAt(i, side) == Edge.WALL) {
                val limit = track.halfWidthAt(pos.s) + Terrain.WALL_OFFSET - 0.7f
                val over = abs(pos.lat) - limit
                if (over > 0f) {
                    val h = track.headingAt(pos.s)
                    val sign = if (side == 1) -1f else 1f
                    ex += sin(h) * over * sign
                    ey += -cos(h) * over * sign
                }
            }
            ez = max(ez, terrain.height(ex, ey) + 1.3f)
        }
        eyeX = ex + sx; eyeY = ey + sy; eyeZ = ez + sz
        val tx = f.carX + cx * LOOK_AHEAD; val ty = f.carY + cy * LOOK_AHEAD
        fx = tx - eyeX; fy = ty - eyeY; fz = lookZ - eyeZ + sz * 0.5f
        val l = 1f / sqrt(fx * fx + fy * fy + fz * fz)
        fx *= l; fy *= l; fz *= l
        ux = shake * 0.03f * sin(clock * 39f); uy = 0f; uz = 1f
        fov = 1.0f + min(f.speed, 50f) * 0.0035f
        near = 0.4f
    }

    companion object {
        const val CHASE_HEIGHT = 2.8f
        const val LOOK_AHEAD = 7f
        const val HOOD_X = 0.5f
        const val HOOD_Z = 1.3f

        fun gradeAngle(grade: Float): Float = atan(grade)
    }
}
