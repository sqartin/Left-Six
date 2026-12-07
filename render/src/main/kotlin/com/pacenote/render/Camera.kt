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
 * only the two seats; the outside cameras are kept for tests and tools. SHOWCASE is the menu's
 * cinematic camera round the parked car ([WorldRenderer.showcase]).
 */
enum class CameraMode { CHASE, HOOD, COCKPIT, PASSENGER, SHOWCASE }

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
    /** The head's bob from crests and dips, metres up; and the vertical g it follows. */
    private var heave = 0f
    private var heaveRate = 0f
    private var lastLift = 0f
    /** Turns the head in a seat by this much on top of the drive's own glance, right positive. */
    var headTurn = 0f
    /** Seconds into the showcase: the intro runs over the first [SHOWCASE_INTRO], then the orbit. */
    var showcaseTime = 0f

    fun reset() {
        primed = false
        primedHead = false
        shake = 0f
        heave = 0f
        heaveRate = 0f
        lastLift = 0f
    }

    /**
     * Vertical acceleration the road gives the car at [s] and [speed], m/s², positive pressing
     * down (the bottom of a dip), negative lifting (over a crest): speed squared times the
     * curvature of the road's profile, measured over a few metres so the 2 m elevation steps do
     * not show.
     */
    internal fun lift(track: Track, s: Float, speed: Float): Float {
        val l = PROFILE_SPAN
        val a = track.elevationAt(s - l)
        val b = track.elevationAt(s)
        val c = track.elevationAt(s + l)
        return speed * speed * (a - 2f * b + c) / (l * l)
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

        if (mode == CameraMode.SHOWCASE) {
            showcase(body, terrain, car)
            return
        }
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
            // Crests and dips: the head sinks into the seat at the bottom of a dip and floats over
            // a crest, on a soft spring so it overshoots a little; landing hard after a crest jolts.
            val g = if (terrain != null && !jump) lift(terrain.track, f.carS, f.speed) else 0f
            val wantHeave = (-g * HEAVE_PER_G).coerceIn(-0.06f, 0.05f)
            heaveRate += ((wantHeave - heave) * HEAVE_SPRING - heaveRate * HEAVE_DAMP) * dt
            heave += heaveRate * dt
            if (g > JOLT_FROM && lastLift <= JOLT_FROM && f.speed > 8f) kick(min(0.55f, 0.18f + (g - JOLT_FROM) * 0.05f))
            lastLift = g
            // Road buzz: a tremor that grows with speed and with how rough the ground is
            // (tarmac hums, gravel chatters, grass and the verge shake), plus any impact.
            val rough = if (f.offroad) max(f.surface.rough, 0.8f) else f.surface.rough
            val buzz = min(f.speed, 40f) * 0.00022f * (0.45f + 1.5f * rough)
            val chatter = buzz * (0.6f * sin(clock * 33f) + 0.4f * sin(clock * 71f + 0.4f))
            val hx = e[0] + headNod + shake * 0.03f * sin(clock * 47f)
            val hy = e[1] - headSway + shake * 0.035f * sin(clock * 61f + 1f) + chatter * 0.7f
            val hz = e[2] - abs(headNod) * 0.3f + heave + shake * 0.04f * sin(clock * 53f + 2f) +
                buzz * (0.6f * sin(clock * 41f + 0.7f) + 0.4f * sin(clock * 89f + 2.3f))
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
            // A little wider with speed: the sense of it, without bending the cabin.
            fov = (if (driving) 1.2f else 1.15f) + min(f.speed, 50f) * 0.0016f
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

    /**
     * The showcase: opens tight on the right-hand headlamp, pulls back to a low three-quarter
     * view over [SHOWCASE_INTRO] seconds, then circles the car slowly, rising and falling a little.
     */
    private fun showcase(body: FloatArray, terrain: Terrain?, car: CarModel) {
        val t = showcaseTime
        val len = car.spec.halfLength
        val lamp = car.headLamp
        // Where the orbit is at time t (car space): it is defined for t < 0 too, so the intro can blend into it.
        val tau = t - SHOWCASE_INTRO
        val ang = -0.62f + tau * 0.11f
        val radius = 7.2f + 0.8f * sin(tau * 0.05f)
        val oz = 1.45f + 0.45f * sin(tau * 0.17f + 0.6f)
        val ox = cos(ang) * radius; val oy = sin(ang) * radius
        // The close shot: just off the right lamp, low, looking back along the flank.
        val cx = len + 1.05f; val cy = -lamp[1] - 0.55f; val cz = lamp[2] + 0.05f
        val k = M.smooth(0f, 1f, M.clamp01(t / SHOWCASE_INTRO))
        val e = k * k * (3f - 2f * k)
        val px = cx + (ox - cx) * e; val py = cy + (oy - cy) * e; val pz = cz + (oz - cz) * e
        // Looking at the lamp first, then at the middle of the car (a little ahead of it).
        val lx = lamp[0] + (0.25f - lamp[0]) * e; val ly = -lamp[1] * (1f - e); val lz = lamp[2] + (0.62f - lamp[2]) * e
        eyeX = Mat4.transformX(body, px, py, pz); eyeY = Mat4.transformY(body, px, py, pz); eyeZ = Mat4.transformZ(body, px, py, pz)
        if (terrain != null) eyeZ = max(eyeZ, terrain.height(eyeX, eyeY) + 0.35f)
        // A slow handheld drift, so it never looks frozen.
        val sway = 0.02f * sin(clock * 0.7f)
        fx = Mat4.transformX(body, lx, ly, lz) - eyeX; fy = Mat4.transformY(body, lx, ly, lz) - eyeY
        fz = Mat4.transformZ(body, lx, ly, lz) - eyeZ + sway
        val l = 1f / sqrt(fx * fx + fy * fy + fz * fz)
        fx *= l; fy *= l; fz *= l
        ux = 0f; uy = 0f; uz = 1f
        fov = 0.55f + (0.78f - 0.55f) * e
        near = 0.1f
    }

    companion object {
        /** Seconds the showcase's opening move takes, from the headlamp to the wide view. */
        const val SHOWCASE_INTRO = 4.5f
        const val CHASE_HEIGHT = 2.8f
        const val LOOK_AHEAD = 7f
        /** Near plane for the world when the car itself is drawn in a second pass with its own. */
        const val WORLD_NEAR = 0.5f
        const val CABIN_NEAR = 0.04f
        const val CABIN_FAR = 30f
        /** Metres either side over which the road's profile is measured for crests and dips. */
        const val PROFILE_SPAN = 6f
        /** Head travel per m/s² of vertical acceleration. */
        const val HEAVE_PER_G = 0.007f
        const val HEAVE_SPRING = 60f
        const val HEAVE_DAMP = 9f
        /** A dip pressing harder than this (m/s²) lands with a jolt. */
        const val JOLT_FROM = 5.5f

        fun gradeAngle(grade: Float): Float = atan(grade)
    }
}
