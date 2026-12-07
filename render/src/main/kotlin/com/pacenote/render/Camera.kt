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

/**
 * CHASE follows the car from behind, HOOD rides on the bonnet, COCKPIT is the driver's own eyes
 * behind the wheel, PASSENGER the navigator's from the other front seat. The game itself uses
 * only the two seats; the outside cameras are kept for tests and tools.
 */
enum class CameraMode { CHASE, HOOD, COCKPIT, PASSENGER }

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
    private var headSway = 0f
    private var headNod = 0f
    private var glance = 0f
    private var primedHead = false
    /** Turns the head in a seat by this much on top of the drive's own glance, right positive. */
    var headTurn = 0f

    fun reset() {
        primed = false
        primedHead = false
        shake = 0f
    }

    fun kick(intensity: Float) {
        shake = min(1.5f, max(shake, intensity))
    }

    /**
     * [groundZ] is the ground under the car. [body] is the car body's world matrix, used by the
     * hood camera. [terrain] may be null when there is no world (then nothing is avoided).
     */
    fun update(mode: CameraMode, f: FrameState, groundZ: Float, grade: Float, body: FloatArray, terrain: Terrain?, car: CarModel, dt: Float) {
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
            val e = car.hoodEye
            eyeX = Mat4.transformX(body, e[0], e[1], e[2]) + sx * 0.4f
            eyeY = Mat4.transformY(body, e[0], e[1], e[2]) + sy * 0.4f
            eyeZ = Mat4.transformZ(body, e[0], e[1], e[2]) + sz * 0.4f
            // Forward and up from the body, so the view rolls and pitches with the car.
            fx = body[0] - body[8] * 0.09f; fy = body[1] - body[9] * 0.09f; fz = body[2] - body[10] * 0.09f
            ux = body[8] * 0.6f; uy = body[9] * 0.6f; uz = body[10] * 0.6f + 0.4f
            fov = 1.13f
            near = WORLD_NEAR
            return
        }
        if (mode == CameraMode.COCKPIT || mode == CameraMode.PASSENGER) {
            // The head lags the shell: thrown outwards in a corner, forwards under braking, and it
            // turns a little towards where the car is being pointed. The driver looks into the
            // turn; the navigator, with no wheel to aim, much less, and a little down at the road.
            val k = 1f - exp(-dt * 6f)
            val driving = mode == CameraMode.COCKPIT
            val wantSway = (f.roll * 0.35f).coerceIn(-0.05f, 0.05f)
            val wantNod = (f.pitch * 0.5f).coerceIn(-0.05f, 0.06f)
            val wantGlance = if (driving) {
                (f.steerAngle * 0.32f + f.driftAngle * 0.25f).coerceIn(-0.3f, 0.3f)
            } else {
                (f.steerAngle * 0.12f + f.driftAngle * 0.1f).coerceIn(-0.12f, 0.12f)
            }
            if (!primedHead || jump) { headSway = wantSway; headNod = wantNod; glance = wantGlance; primedHead = true }
            headSway += (wantSway - headSway) * k
            headNod += (wantNod - headNod) * k
            glance += (wantGlance - glance) * (1f - exp(-dt * 3.5f))
            val e = if (driving) car.eye else car.passengerEye
            // Road buzz: a small tremor that grows with speed, plus any impact.
            val buzz = min(f.speed, 40f) * 0.00022f
            val hx = e[0] + headNod + shake * 0.03f * sin(clock * 47f)
            val hy = e[1] - headSway + shake * 0.035f * sin(clock * 61f + 1f) + buzz * sin(clock * 33f)
            val hz = e[2] - abs(headNod) * 0.3f + shake * 0.04f * sin(clock * 53f + 2f) + buzz * sin(clock * 41f + 0.7f)
            eyeX = Mat4.transformX(body, hx, hy, hz)
            eyeY = Mat4.transformY(body, hx, hy, hz)
            eyeZ = Mat4.transformZ(body, hx, hy, hz)
            // Looking down the bonnet, turned by the glance (to the right for a right-hand turn: -y).
            val cg = cos(glance + headTurn); val sg = sin(glance + headTurn)
            val lx = cg; val ly = -sg; val lz = if (driving) -0.07f else -0.04f
            fx = body[0] * lx + body[4] * ly + body[8] * lz
            fy = body[1] * lx + body[5] * ly + body[9] * lz
            fz = body[2] * lx + body[6] * ly + body[10] * lz
            // Mostly the car's own up, a little of the world's: the horizon tilts less than the dash does.
            ux = body[8] * 0.75f; uy = body[9] * 0.75f; uz = body[10] * 0.75f + 0.25f
            fov = if (driving) 1.2f else 1.15f
            near = WORLD_NEAR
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
        /** Near plane for the world when the car itself is drawn in a second pass with its own. */
        const val WORLD_NEAR = 0.5f
        const val CABIN_NEAR = 0.04f
        const val CABIN_FAR = 30f

        fun gradeAngle(grade: Float): Float = atan(grade)
    }
}
