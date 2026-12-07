package com.pacenote.render

import com.pacenote.core.sim.CarSpec
import kotlin.math.min

/** Tyres and rims straight from the model, a touch darker. */
private val TYRE = object : ModelStyle() {
    override fun color(cls: Int, rgb: Int): Int = M.shade(rgb, 0.85f)
}

/**
 * The player's car, sized from a [CarSpec], in pieces the renderer poses each frame: the body
 * shell, the driver's door (hinged at its front edge), a left and a right wheel, and the cabin
 * seen from the driver's seat (dash, pillars, mirror, steering wheel). With a [ModelLibrary] the
 * shell, wheels and door come from the car model chosen for the spec ([CarKit.modelFor]) and
 * the cabin is fitted to its windscreen; without one, everything is built here.
 *
 * Car space: origin on the ground under the centre of gravity, +x forwards, +y to the LEFT,
 * +z up. Painted panels use [Material.PAINT] with a grey level as their colour; the shader
 * multiplies in the paint colour, so one mesh serves every livery.
 */
class CarModel(val spec: CarSpec, val library: ModelLibrary = ModelLibrary.EMPTY) {
    val body = MeshBuilder(2048)
    /** The part of [body] ahead of the windscreen, drawn instead of it from the driver's seat; empty when there is no library. */
    val bodyAhead = MeshBuilder(1024)
    /** The driver's door in door space: origin on the hinge line at ground level, reaching back along -x. */
    val door = MeshBuilder(128)
    /** The dark opening the door leaves in the shell, in car space; drawn only while it is open. */
    val doorHole = MeshBuilder(16)
    /** The inside of the driver's door, in door space; drawn from the cockpit. */
    val doorTrim = MeshBuilder(64)
    /** A left-hand wheel about its hub, axle along y; [wheelRight] is its mirror image. */
    val wheel = MeshBuilder(512)
    val wheelRight = MeshBuilder(512)
    /** Everything the driver sees of the cabin, in car space. */
    val interior = MeshBuilder(1024)
    /** The steering wheel about its hub, turning about its own +x. */
    val steering = MeshBuilder(512)
    /** The driver's gloves on the rim, about the same hub; they turn with the wheel only so far ([SteeringWheel.handAngle]). */
    val hands = MeshBuilder(256)
    /** A sleeve one metre long along +x from the origin: posed each frame from a glove to its elbow. */
    val forearm = MeshBuilder(64)
    /** Where each glove grips the rim in the wheel's own frame (left then right: x, y, z), and the elbows in car space. */
    val gloveAt = FloatArray(6)
    val elbowAt = FloatArray(6)
    /**
     * The navigator in the right-hand seat, in car space: seat, body, helmet, arms and the
     * tablet held in the lap. Drawn from the driver's seat.
     */
    val passenger = MeshBuilder(1024)
    /**
     * The driver in the left-hand seat, in car space, without the hands (they are on the
     * [steering] wheel and turn with it). Drawn from the navigator's seat.
     */
    val driver = MeshBuilder(1024)

    internal val kit = CarKit(spec, library)
    /** True when the shell comes from the model library rather than being built here. */
    val fromLibrary: Boolean get() = kit.model != null

    var wheelRadius = 0.33f; private set
    /** Wheel centres in car space: front-left, front-right, rear-left, rear-right (x, y). */
    val wheelXY = floatArrayOf(
        spec.frontAxle, spec.trackWidth / 2f, spec.frontAxle, -spec.trackWidth / 2f,
        -spec.rearAxle, spec.trackWidth / 2f, -spec.rearAxle, -spec.trackWidth / 2f,
    )
    /** The door's hinge line in car space. */
    var hingeX = 0.66f; private set
    var hingeY = 0f; private set
    /** Should the closed door be drawn? The library shell has its doors moulded in. */
    val drawClosedDoor: Boolean get() = !fromLibrary

    /** The driver's eye, the bonnet camera and the steering wheel hub, in car space. */
    val eye = FloatArray(3)
    /** The navigator's eye: the driver's mirrored across the car (the car is left-hand drive). */
    val passengerEye = FloatArray(3)
    val hoodEye = FloatArray(3)
    val steeringHub = FloatArray(3)
    private var dashZ = 0.97f
    val steeringTilt = 0.42f
    /** Lamp centres for glows: x, |y|, z. */
    val headLamp: FloatArray get() = kit.headLamp
    val tailLamp: FloatArray get() = kit.tailLamp

    private val h8 = FloatArray(24)
    private val len = spec.halfLength
    private val wid = spec.halfWidth - 0.04f

    init {
        hingeY = wid
        val model = kit.model
        if (model != null) {
            libraryBody(model)
            // From the driver's seat only the nose is the shell's: the cabin has its own walls.
            bodyAhead.appendAhead(body, kit.screenBaseX - 0.04f)
            libraryWheels(model)
            libraryDoor()
        } else {
            buildBody()
            buildDoor()
            buildWheel()
            wheelRight.append(wheel)
        }
        eye[0] = min(kit.screenTopX - 0.42f, kit.screenBaseX - 0.95f); eye[1] = 0.36f * spec.halfWidth / 0.9f
        eye[2] = min(kit.screenTopZ - 0.2f, kit.roofZ - 0.2f)
        // The dash top: at the foot of the screen, but never so high that the driver cannot see over it.
        dashZ = min(kit.screenBaseZ, eye[2] - 0.27f)
        hoodEye[0] = kit.screenBaseX + 0.12f; hoodEye[1] = 0f; hoodEye[2] = dashZ + 0.34f
        passengerEye[0] = eye[0]; passengerEye[1] = -eye[1]; passengerEye[2] = eye[2]
        buildInterior()
        buildSteering()
        buildCrew()
    }

    // --- from the model library -----------------------------------------------------------------

    private fun libraryBody(model: Model) {
        val b = body
        b.material = Material.NO_SNOW
        b.push()
        b.translate(kit.shiftX, 0f, 0f)
        b.scale(kit.sx, kit.sy, kit.sz)
        b.model(model.part("body")!!)
        b.pop()
        b.material = Material.PLAIN
    }

    private fun libraryWheels(model: Model) {
        val names = arrayOf("wheel-front-left", "wheel-front-right", "wheel-back-left", "wheel-back-right")
        for (i in 0 until 4) {
            val part = model.part(names[i]) ?: continue
            wheelXY[i * 2] = kit.x(part.pivotX)
            wheelXY[i * 2 + 1] = part.pivotY * kit.sy
            if (i == 0) wheelRadius = (part.max[2] - part.min[2]) / 2f * kit.sz
            if (i < 2) {
                val b = if (i == 0) wheel else wheelRight
                b.material = Material.NO_SNOW
                b.push()
                b.scale(kit.sz, kit.sy, kit.sz)
                b.model(part, TYRE, part.pivotX, part.pivotY, part.pivotZ)
                b.pop()
                b.material = Material.PLAIN
            }
        }
    }

    private fun libraryDoor() {
        // The door covers the shell from the foot of the windscreen back to just behind the driver.
        hingeX = kit.screenBaseX - 0.05f
        hingeY = spec.halfWidth
        val length = 1.12f
        val sill = 0.36f
        val top = kit.roofZ - 0.06f
        val part = kit.doorModel?.main
        val b = door
        b.material = Material.NO_SNOW
        if (part != null) {
            b.push()
            // Model: 0.8 long centred on the hinge-to-latch axis, 0.9 high from its foot.
            b.translate(-length / 2f, 0.03f, sill)
            // Mirrored across its thickness: the pack's door is a right-hand one.
            b.scale(length / (part.max[0] - part.min[0]), -kit.sy, (top - sill) / (part.max[2] - part.min[2]))
            b.model(part, ModelStyle.PLAIN, (part.max[0] + part.min[0]) / 2f, (part.max[1] + part.min[1]) / 2f, part.min[2])
            b.pop()
        }
        val h = doorHole
        h.material = Material.NO_SNOW
        h.variation = 0f
        h.color = 0x0b0b0c
        val y = spec.halfWidth + 0.012f
        h.quad(hingeX - length, y, sill, hingeX - length, y, kit.beltZ, hingeX, y, kit.beltZ, hingeX, y, sill)
        h.material = Material.PLAIN
        b.material = Material.PLAIN
    }

    // --- the cabin --------------------------------------------------------------------------------

    private fun buildInterior() {
        val b = interior
        val k = kit
        b.material = Material.NO_SNOW
        b.variation = 0.03f
        val bx = k.screenBaseX; val bz = dashZ; val bh = k.screenBaseHalf
        val tx = k.screenTopX; val tz = k.screenTopZ; val th = k.screenTopHalf
        val wallY = spec.halfWidth - 0.07f
        val dashBack = bx - 0.5f
        // Dashboard: a top that runs from the foot of the screen back towards the crew, and its face.
        b.color = 0x1b1c1f
        b.quad(dashBack, -wallY, bz + 0.035f, bx + 0.05f, -wallY, bz - 0.01f, bx + 0.05f, wallY, bz - 0.01f, dashBack, wallY, bz + 0.035f)
        b.color = 0x141517
        b.quad(dashBack - 0.06f, -wallY, bz - 0.5f, dashBack, -wallY, bz + 0.035f, dashBack, wallY, bz + 0.035f, dashBack - 0.06f, wallY, bz - 0.5f)
        // Instrument binnacle over the wheel, with two dials and a shift light.
        val ey = eye[1]
        b.color = 0x101113
        b.taper(dashBack + 0.1f, ey, bz + 0.03f, 0.13f, 0.2f, dashBack + 0.08f, ey, bz + 0.125f, 0.1f, 0.17f)
        b.variation = 0f
        dial(b, dashBack - 0.031f, ey + 0.085f, bz + 0.055f, 0.06f, 0xd8d6cc, 0.6f)
        dial(b, dashBack - 0.031f, ey - 0.085f, bz + 0.055f, 0.06f, 0xd8d6cc, 2.2f)
        b.material = Material.DISPLAY
        b.color = 0xc23a1c
        b.box(dashBack - 0.03f, ey, bz + 0.105f, 0.004f, 0.012f, 0.008f)
        b.material = Material.NO_SNOW
        b.variation = 0.03f
        // Centre stack: switch panel and the navigator's trip meter on top of the dash.
        b.color = 0x0c0c0d
        b.box(dashBack - 0.032f, 0f, bz - 0.14f, 0.004f, 0.12f, 0.1f)
        b.color = 0x8d949c
        for (i in 0 until 4) b.box(dashBack - 0.04f, -0.08f + i * 0.053f, bz - 0.1f, 0.006f, 0.012f, 0.02f)
        b.color = 0x202226
        b.box(dashBack + 0.16f, -ey - 0.02f, bz + 0.075f, 0.05f, 0.1f, 0.045f)
        b.material = Material.DISPLAY
        b.color = 0x9fd27a
        b.box(dashBack + 0.108f, -ey - 0.02f, bz + 0.08f, 0.002f, 0.075f, 0.022f)
        b.material = Material.NO_SNOW
        // A-pillars, the header rail between them and the rails along the roof.
        b.color = 0x17181a
        for (side in -1..1 step 2) {
            val s = side.toFloat()
            b.beam(bx + 0.02f, s * (bh - 0.02f), bz - 0.04f, tx, s * (th - 0.01f), tz + 0.03f, 0.075f, 0.07f)
            b.beam(tx, s * (th - 0.01f), tz + 0.02f, k.roofBackX, s * (th - 0.01f), tz + 0.02f, 0.07f, 0.07f)
            // Door tops: the sill under each side window.
            if (side < 0) {
                b.color = 0x1d1e21
                b.box((bx + eye[0] - 0.6f) / 2f, s * wallY, k.beltZ - 0.26f, (bx - eye[0] + 0.6f) / 2f, 0.035f, 0.27f)
                b.color = 0x17181a
            }
            // B-pillar.
            b.beam(eye[0] - 0.5f, s * (spec.halfWidth - 0.08f), k.beltZ - 0.1f, eye[0] - 0.5f, s * (th - 0.01f), tz + 0.02f, 0.1f, 0.06f)
        }
        b.box(tx - 0.02f, 0f, tz + 0.03f, 0.05f, th, 0.03f)
        // Roof lining and the roll cage's front hoop just behind the screen.
        b.color = 0x232427
        b.quad(tx - 0.05f, -th, tz + 0.01f, tx - 0.05f, th, tz + 0.01f, k.roofBackX, th, tz + 0.01f, k.roofBackX, -th, tz + 0.01f)
        b.color = 0x6e7379
        for (side in -1..1 step 2) {
            val s = side.toFloat()
            b.beam(bx - 0.06f, s * (bh - 0.07f), bz - 0.45f, tx - 0.06f, s * (th - 0.07f), tz - 0.02f, 0.035f, 0.035f)
        }
        b.beam(tx - 0.06f, -(th - 0.07f), tz - 0.03f, tx - 0.06f, th - 0.07f, tz - 0.03f, 0.035f, 0.035f)
        // Rear-view mirror.
        b.color = 0x0e0e0f
        b.box(tx + 0.06f, 0f, tz - 0.075f, 0.012f, 0.115f, 0.036f)
        b.box(tx + 0.04f, 0f, tz - 0.02f, 0.012f, 0.012f, 0.03f)
        b.material = Material.GLASS
        b.color = 0x8fa3b5
        b.variation = 0f
        b.quad(tx + 0.046f, 0.105f, tz - 0.105f, tx + 0.046f, -0.105f, tz - 0.105f, tx + 0.046f, -0.105f, tz - 0.047f, tx + 0.046f, 0.105f, tz - 0.047f)
        b.material = Material.NO_SNOW
        b.variation = 0.04f
        b.material = Material.PLAIN

        // The inside of the driver's door, hung on the same hinge as the outside.
        val t = doorTrim
        t.material = Material.NO_SNOW
        t.variation = 0.03f
        t.color = 0x1d1e21
        val doorLen = if (fromLibrary) 1.12f else 1.04f
        val inY = wallY - hingeY
        t.box(-doorLen / 2f, inY, k.beltZ - 0.26f, doorLen / 2f, 0.035f, 0.27f)
        t.color = 0x2a2c30
        t.box(-doorLen * 0.55f, inY - 0.04f, k.beltZ - 0.2f, 0.16f, 0.025f, 0.025f)   // pull handle
        t.color = 0x17181a
        // Window frame: up the back edge and along the top.
        t.beam(-doorLen + 0.03f, inY, k.beltZ, -doorLen + 0.03f, k.screenTopHalf - hingeY, k.screenTopZ, 0.06f, 0.05f)
        t.material = Material.PLAIN
    }

    // --- the crew -----------------------------------------------------------------------------------

    private fun buildCrew() {
        val ex = eye[0]; val ez = eye[2]; val ey = eye[1]
        // The navigator: blue overalls, white helmet, the tablet in both hands on the knees.
        val p = passenger
        p.material = Material.NO_SNOW
        p.variation = 0.04f
        person(p, ex, -ey, ez, suit = 0x2b4a7a, helmet = 0xdedcd4, stripe = 0x2b4a7a)
        val y = -ey
        // The tablet, its far edge raised so the screen faces the eyes.
        val tx = ex + 0.34f; val tz = ez - 0.44f
        p.push()
        p.translate(tx, y, tz)
        p.rotateY(-0.62f)
        p.color = 0x151618
        p.box(0f, 0f, 0f, 0.095f, 0.135f, 0.007f)
        p.variation = 0f
        p.color = 0x2d3a40
        p.box(0f, 0f, 0.0075f, 0.082f, 0.118f, 0.0008f)
        // The road on the map: a pale ribbon winding up the screen.
        p.color = 0xc9c2ad
        p.box(-0.045f, 0.012f, 0.0086f, 0.035f, 0.011f, 0.0006f)
        p.box(0.01f, -0.01f, 0.0086f, 0.026f, 0.011f, 0.0006f)
        p.box(0.055f, -0.04f, 0.0086f, 0.022f, 0.011f, 0.0006f)
        p.color = 0xe0a21a
        p.box(-0.06f, 0.012f, 0.0092f, 0.008f, 0.008f, 0.0006f)
        p.variation = 0.04f
        p.pop()
        // Arms: shoulders down to the elbows, forearms in to the tablet's two sides.
        for (side in -1..1 step 2) {
            val s = side.toFloat()
            val handX = tx - 0.01f; val handY = y + s * 0.13f; val handZ = tz + 0.01f
            val elbowX = ex + 0.06f; val elbowY = y + s * 0.235f; val elbowZ = ez - 0.43f
            p.color = 0x2b4a7a
            p.beam(ex - 0.1f, y + s * 0.2f, ez - 0.23f, elbowX, elbowY, elbowZ, 0.095f, 0.095f)
            p.beam(elbowX, elbowY, elbowZ, handX - 0.02f, handY + s * 0.02f, handZ, 0.08f, 0.08f)
            p.color = 0x1a1a1c
            p.blob(handX, handY, handZ + 0.01f, 0.05f, 0.035f, 0.04f, 0.12f, 30 + side)
        }
        p.material = Material.PLAIN

        // The driver: red overalls, yellow helmet; the hands are on the wheel.
        val d = driver
        d.material = Material.NO_SNOW
        d.variation = 0.04f
        person(d, ex, ey, ez, suit = 0x7d2226, helmet = 0xe2c21c, stripe = 0x18191b)
        val hub = steeringHub
        for (side in -1..1 step 2) {
            val s = side.toFloat()
            // Shoulder to the elbow, where the sleeve on the steering wheel takes over.
            d.color = 0x7d2226
            d.beam(ex - 0.1f, ey + s * 0.2f, ez - 0.23f, hub[0] - 0.2f, ey + s * 0.26f, hub[2] - 0.16f, 0.095f, 0.095f)
        }
        d.material = Material.PLAIN
    }

    /**
     * One of the crew sitting in a bucket seat on the side at [y], eye at ([ex], [ez]): seat,
     * legs, body, harness and helmet. Arms are added by the caller.
     */
    private fun person(b: MeshBuilder, ex: Float, y: Float, ez: Float, suit: Int, helmet: Int, stripe: Int) {
        val hipZ = ez - 0.72f
        // The seat: cushion, back, side bolsters and a head rest.
        b.color = 0x24262b
        b.box(ex + 0.02f, y, hipZ - 0.08f, 0.26f, 0.24f, 0.05f)
        b.taper(ex - 0.24f, y, hipZ - 0.06f, 0.06f, 0.25f, ex - 0.32f, y, ez - 0.08f, 0.05f, 0.23f)
        for (side in -1..1 step 2) {
            val s = side.toFloat()
            b.box(ex - 0.16f, y + s * 0.24f, hipZ + 0.18f, 0.1f, 0.03f, 0.22f)
            b.box(ex + 0.12f, y + s * 0.23f, hipZ, 0.15f, 0.03f, 0.06f)
        }
        b.box(ex - 0.29f, y, ez + 0.0f, 0.05f, 0.13f, 0.1f)
        // Legs: thighs out along the cushion, shins down into the footwell.
        b.color = suit
        for (side in -1..1 step 2) {
            val s = side.toFloat()
            b.beam(ex - 0.06f, y + s * 0.1f, hipZ + 0.04f, ex + 0.42f, y + s * 0.12f, hipZ + 0.12f, 0.15f, 0.14f)
            b.beam(ex + 0.42f, y + s * 0.12f, hipZ + 0.12f, ex + 0.62f, y + s * 0.13f, hipZ - 0.24f, 0.12f, 0.12f)
        }
        // Body, leaning back into the seat, and the neck.
        b.taper(ex - 0.08f, y, hipZ - 0.02f, 0.13f, 0.17f, ex - 0.14f, y, ez - 0.2f, 0.11f, 0.21f)
        b.color = 0x1b1c1f
        b.prism(ex - 0.1f, y, ez - 0.22f, 0.05f, ez - 0.1f, 0.045f, 6)
        // Harness: two red shoulder straps and the lap belt.
        b.color = 0xc22a22
        for (side in -1..1 step 2) {
            val s = side.toFloat()
            b.beam(ex - 0.04f, y + s * 0.08f, ez - 0.2f, ex + 0.06f, y + s * 0.06f, hipZ + 0.06f, 0.055f, 0.014f)
        }
        b.box(ex + 0.05f, y, hipZ + 0.08f, 0.012f, 0.16f, 0.03f)
        // Helmet with a dark visor and a stripe over the crown.
        b.color = helmet
        b.blob(ex - 0.08f, y, ez + 0.02f, 0.13f, 0.115f, 0.135f, 0.05f, 7)
        b.color = 0x101114
        b.box(ex + 0.04f, y, ez + 0.0f, 0.02f, 0.085f, 0.04f)
        b.color = stripe
        b.box(ex - 0.08f, y, ez + 0.14f, 0.11f, 0.025f, 0.02f)
    }

    /** A dial facing the driver: pale face, dark needle at [angle]. */
    private fun dial(b: MeshBuilder, x: Float, y: Float, z: Float, r: Float, face: Int, angle: Float) {
        b.push()
        b.translate(x, y, z)
        b.rotateY(-M.PI / 2f)   // local z now points back at the driver (-x)
        b.material = Material.GAUGE
        b.color = face
        b.prism(0f, 0f, 0f, r, 0.004f, r, 10)
        b.material = Material.NO_SNOW
        b.color = 0x18181a
        b.prism(0f, 0f, 0.004f, r * 0.2f, 0.007f, r * 0.2f, 6)
        b.color = 0xd0331f
        b.rotateZ(angle)
        b.box(r * 0.45f, 0f, 0.006f, r * 0.45f, 0.006f, 0.002f)
        b.pop()
    }

    private fun buildSteering() {
        val k = kit
        steeringHub[0] = k.screenBaseX - 0.5f - 0.15f; steeringHub[1] = eye[1]; steeringHub[2] = dashZ + 0.03f
        val b = steering
        b.material = Material.NO_SNOW
        b.variation = 0.04f
        val r = 0.175f
        val n = 14
        // Rim: a ring of short beams in the y-z plane.
        b.color = 0x101011
        for (i in 0 until n) {
            val a0 = i * M.TAU / n; val a1 = (i + 1) * M.TAU / n
            b.beam(0f, kotlin.math.cos(a0) * r, kotlin.math.sin(a0) * r, 0f, kotlin.math.cos(a1) * r, kotlin.math.sin(a1) * r, 0.036f, 0.036f)
        }
        // A yellow mark at twelve o'clock, as rally wheels have.
        b.color = 0xe2c21c
        b.box(0f, 0f, r, 0.02f, 0.022f, 0.02f)
        // Three spokes and the hub.
        b.color = 0x2e3034
        b.beam(0.02f, 0f, 0f, 0f, r, 0f, 0.012f, 0.04f)
        b.beam(0.02f, 0f, 0f, 0f, -r, 0f, 0.012f, 0.04f)
        b.beam(0.02f, 0f, 0f, 0f, 0f, -r, 0.04f, 0.012f)
        b.color = 0x18191b
        b.push()
        b.rotateY(M.PI / 2f)   // prism axis z -> car x
        b.prism(0f, 0f, -0.03f, 0.05f, 0.03f, 0.045f, 8)
        // Column, running away from the driver into the dash.
        b.color = 0x121214
        b.prism(0f, 0f, 0.03f, 0.03f, 0.3f, 0.03f, 6, caps = false)
        b.pop()
        b.material = Material.PLAIN
        // The driver's gloves at a quarter to three; the sleeves are posed from them to the elbows.
        val hd = hands
        hd.material = Material.NO_SNOW
        hd.variation = 0.04f
        for (side in -1..1 step 2) {
            val s = side.toFloat()
            hd.color = 0x1c1c1e
            hd.blob(-0.012f, s * r, 0.012f, 0.05f, 0.042f, 0.055f, 0.12f, 20 + side)
            val o = if (side < 0) 3 else 0
            gloveAt[o] = -0.03f; gloveAt[o + 1] = s * (r + 0.01f); gloveAt[o + 2] = -0.02f
            elbowAt[o] = steeringHub[0] - 0.2f; elbowAt[o + 1] = eye[1] + s * 0.26f; elbowAt[o + 2] = steeringHub[2] - 0.16f
        }
        hd.material = Material.PLAIN
        forearm.material = Material.NO_SNOW
        forearm.variation = 0.04f
        forearm.color = 0x7d2226
        forearm.beam(0f, 0f, 0f, 1f, 0f, 0f, 0.062f, 0.062f)
        forearm.material = Material.PLAIN
    }

    // --- built here, when there is no library ------------------------------------------------------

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
