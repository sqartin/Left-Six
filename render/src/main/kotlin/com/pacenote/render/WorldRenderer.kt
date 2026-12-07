package com.pacenote.render

import com.pacenote.core.game.Conditions
import com.pacenote.core.game.Environment
import com.pacenote.core.game.RunView
import com.pacenote.core.game.Stage
import com.pacenote.core.game.StageRun
import com.pacenote.core.game.TimeOfDay
import com.pacenote.core.game.Weather
import com.pacenote.core.sim.CarSpec
import com.pacenote.core.track.AnimalKind
import com.pacenote.core.track.HazardType
import com.pacenote.core.track.Track
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Draws the driver's view of a run: road, land, scenery, hazards, animals, the car, weather and
 * sky. All GL goes through [gl], so the same class runs on a phone and in a desktop test.
 *
 * Call order: [onSurfaceCreated] and [onResize] from the GL surface callbacks, [setRun] when a
 * run starts (on the GL thread), then [draw] once per frame with the latest [FrameState].
 * [draw] does not allocate.
 *
 * A frame is up to four kinds of pass, chosen by [quality] (see [Tier]):
 *  1. the sun's shadow map: the car and what stands near it, from the sun (one depth texture);
 *  2. the scene, lit in linear light and finished with a filmic curve and the hour's grade,
 *     into an offscreen 8-bit colour target (or straight to the screen on the lowest tier);
 *  3. bloom: bright parts taken down to a quarter of the size and blurred both ways;
 *  4. the final pass to whatever framebuffer was bound when [draw] was called: FXAA, bloom,
 *     vignette and dither.
 * The frame drawn is the same on every tier; the lower ones only leave out shadow, glow and
 * anti-aliasing. The bound framebuffer needs a depth buffer only on the lowest tier.
 *
 * The menu's showcase ([showcase], [drawShowcase]) is the same renderer with a parked car and
 * a camera of its own.
 */
class WorldRenderer(private val gl: Gl) {
    var cameraMode = CameraMode.CHASE
    /**
     * Turns the head in either seat by this many radians, right positive, on top of what the
     * drive does; for shots that look across the cabin.
     */
    var headTurn: Float
        get() = camera.headTurn
        set(value) { camera.headTurn = value }
    /**
     * 0.5..1: scales draw distance and prop density for slower phones. Below 1 the world fades
     * out at `sight * quality`, never further than the game's own sight limit. Prop density is
     * read when [setRun] builds the world. It also picks the [Tier]: 0.95 and over is HIGH,
     * from 0.7 MEDIUM, below that LOW (the app's "reduced graphics" is 0.6).
     */
    var quality = 1f
    /** Forces post-processing on or off; null (the default) leaves it to [quality]. For tests and settings. */
    var postProcess: Boolean? = null
    /** Forces the sun's shadow map on or off; null (the default) leaves it to [quality]. */
    var sunShadows: Boolean? = null
    /** 0xRRGGBB body paint. */
    var carColor = 0x1f6fd0
    /**
     * Opens a file of the game's assets by name, or returns null if there is none. The renderer
     * asks for [ModelLibrary.FILE] once, the first time it builds anything; without it (or
     * with this left null) everything is drawn with the plainer built-in models.
     */
    var assets: ((String) -> InputStream?)? = null

    /**
     * What a quality level costs. HIGH: 2048 shadow map, bloom, FXAA. MEDIUM: 1024 shadow map,
     * bloom. LOW: no shadow map or post pass; the frame is finished in the scene's own shaders.
     */
    enum class Tier { LOW, MEDIUM, HIGH }

    val tier: Tier
        get() = when {
            quality >= 0.95f -> Tier.HIGH
            quality >= 0.7f -> Tier.MEDIUM
            else -> Tier.LOW
        }

    /** Draw calls and triangles submitted by the last [draw], every pass; for tuning and tests. */
    var lastDrawCalls = 0; private set
    var lastTriangles = 0; private set
    /** Of [lastTriangles], how many were open terrain. */
    var lastTerrainTriangles = 0; private set
    /** Of [lastDrawCalls] and [lastTriangles], what went into the shadow map. */
    var lastShadowDrawCalls = 0; private set
    var lastShadowTriangles = 0; private set
    /** Of [lastDrawCalls], the full-screen post passes (0 when there was none). */
    var lastPostDrawCalls = 0; private set
    /** Whether the last frame had a shadow map and a post pass. */
    var lastShadowed = false; private set
    var lastPostProcessed = false; private set

    /** The static world of the current run, or null. Exposed for tests and tooling. */
    var world: World? = null; private set

    private class GlMesh(val vao: Int, val vbo: Int, val ibo: Int, val count: Int, val indexed: Boolean) {
        var cx = 0f; var cy = 0f; var cz = 0f; var radius = 0f
    }

    private var ready = false
    private var width = 1
    private var height = 1

    private var worldProgram = 0
    private var skyProgram = 0
    private var fxProgram = 0
    private var shadowProgram = 0
    private var brightProgram = 0
    private var blurProgram = 0
    private var finalProgram = 0
    private val wu = IntArray(W_COUNT)
    private val su = IntArray(S_COUNT)
    private val fu = IntArray(F_COUNT)
    private val hu = IntArray(3)
    private val bu = IntArray(2)
    private val lu = IntArray(2)
    private val pu = IntArray(4)

    // Offscreen targets: made on first use at the current size, dropped on resize or context loss.
    private var sceneFbo = 0
    private var sceneTex = 0
    private var sceneDepth = 0
    private var targetW = 0
    private var targetH = 0
    private val bloomFbo = IntArray(2)
    private val bloomTex = IntArray(2)
    private var bloomW = 0
    private var bloomH = 0
    private var shadowFbo = 0
    private var shadowTex = 0
    private var shadowSize = 0
    /** Set when a target could not be made complete on this device: that feature stays off. */
    private var postBroken = false
    private var shadowBroken = false

    private var chunkMeshes = arrayOfNulls<GlMesh>(0)
    private var tileMeshes = arrayOfNulls<GlMesh>(0)
    private var detailMeshes = arrayOfNulls<GlMesh>(0)
    private var carBody: GlMesh? = null
    private var carBodyAhead: GlMesh? = null
    private var carDoor: GlMesh? = null
    private var carDoorHole: GlMesh? = null
    private var carDoorTrim: GlMesh? = null
    private var carWheel: GlMesh? = null
    private var carWheelRight: GlMesh? = null
    private var carInterior: GlMesh? = null
    private var carSteering: GlMesh? = null
    private var carHands: GlMesh? = null
    private var carForearm: GlMesh? = null
    private var carPassenger: GlMesh? = null
    private var carDriver: GlMesh? = null
    private var skyMesh: GlMesh? = null
    private var dynMesh: GlMesh? = null
    private var fxMesh: GlMesh? = null
    private var shadeMesh: GlMesh? = null
    private var shadeFrom = IntArray(0)
    private var shadeRuns = 0

    @Volatile private var library: ModelLibrary? = null
    private var carModel = CarModel(CarSpec())
    private val projCabin = FloatArray(16)
    private val viewProjCabin = FloatArray(16)
    private val atmosphere = Atmosphere()
    private val camera = Camera()
    private val particles = Particles()
    private val dyn = DynBatch(DYN_VERTICES)
    private val fx = FxBatch(FX_QUADS)

    // Per-hazard placement, fixed for a run, and when each was first seen hit.
    private var hazX = FloatArray(0)
    private var hazY = FloatArray(0)
    private var hazZ = FloatArray(0)
    private var hazHitAt = FloatArray(0)
    private var firstFrame = true

    private var clock = 0f
    private var wheelSpin = 0f
    private var doorAngle = 0f
    private var steerShown = 0f
    private var animalHitAt = -1f
    private var lastAnimal = -1
    private var lastCamX = 0f
    private var lastCamY = 0f
    private var camVx = 0f
    private var camVy = 0f

    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val viewProj = FloatArray(16)
    private val body = FloatArray(16)
    private val model = FloatArray(16)
    private val identity = FloatArray(16).also { Mat4.identity(it) }
    private val planes = FloatArray(24)
    // The car's moving parts, posed once a frame and drawn in both the shadow and the main pass.
    private val doorM = FloatArray(16)
    private val wheelM = Array(4) { FloatArray(16) }
    private val steerM = FloatArray(16)
    private val handsM = FloatArray(16)
    private val armM = Array(2) { FloatArray(16) }
    // The sun's view: camera-relative world to its clip space, and to shadow texture space.
    private val lightM = FloatArray(16)
    private val shadowM = FloatArray(16)
    private val noShadowM = FloatArray(16)
    private var shadowCx = 0f
    private var shadowCy = 0f
    private var shadowCz = 0f
    private var shadowR = 0f
    private var shadowRx = 1f; private var shadowRy = 0f; private var shadowRz = 0f
    private var shadowUx = 0f; private var shadowUy = 1f; private var shadowUz = 0f

    // The showcase: a parked run of its own, and the frame captured from it.
    private var showRun: StageRun? = null
    private val showFrame = FrameState()

    // --- lifecycle ----------------------------------------------------------------------------

    /** (Re)creates every GL object. Safe after the context was lost: old names are just forgotten. */
    fun onSurfaceCreated() {
        worldProgram = program(Shaders.WORLD_VS, Shaders.WORLD_FS)
        skyProgram = program(Shaders.SKY_VS, Shaders.SKY_FS)
        fxProgram = program(Shaders.FX_VS, Shaders.FX_FS)
        shadowProgram = program(Shaders.SHADOW_VS, Shaders.SHADOW_FS)
        brightProgram = program(Shaders.POST_VS, Shaders.BRIGHT_FS)
        blurProgram = program(Shaders.POST_VS, Shaders.BLUR_FS)
        finalProgram = program(Shaders.POST_VS, Shaders.FINAL_FS)
        for (i in 0 until W_COUNT) wu[i] = gl.getUniformLocation(worldProgram, W_NAMES[i])
        for (i in 0 until S_COUNT) su[i] = gl.getUniformLocation(skyProgram, S_NAMES[i])
        for (i in 0 until F_COUNT) fu[i] = gl.getUniformLocation(fxProgram, F_NAMES[i])
        hu[0] = gl.getUniformLocation(shadowProgram, "u_model")
        hu[1] = gl.getUniformLocation(shadowProgram, "u_camPos")
        hu[2] = gl.getUniformLocation(shadowProgram, "u_light")
        bu[0] = gl.getUniformLocation(brightProgram, "u_src")
        bu[1] = gl.getUniformLocation(brightProgram, "u_params")
        lu[0] = gl.getUniformLocation(blurProgram, "u_src")
        lu[1] = gl.getUniformLocation(blurProgram, "u_dir")
        pu[0] = gl.getUniformLocation(finalProgram, "u_scene")
        pu[1] = gl.getUniformLocation(finalProgram, "u_bloom")
        pu[2] = gl.getUniformLocation(finalProgram, "u_params")
        pu[3] = gl.getUniformLocation(finalProgram, "u_look")
        // Samplers never change unit: the frame on 0, the bloom on 1, the shadow map on 2.
        gl.useProgram(worldProgram)
        gl.uniform1i(wu[W_SHADOWMAP], SHADOW_UNIT)
        gl.useProgram(finalProgram)
        gl.uniform1i(pu[0], 0)
        gl.uniform1i(pu[1], 1)
        gl.useProgram(brightProgram)
        gl.uniform1i(bu[0], 0)
        gl.useProgram(blurProgram)
        gl.uniform1i(lu[0], 0)
        gl.useProgram(0)

        // The sky and the post passes: one triangle covering the screen.
        val tri = ByteBuffer.allocateDirect(6 * 4).order(ByteOrder.nativeOrder())
        tri.putFloat(-1f).putFloat(-1f).putFloat(3f).putFloat(-1f).putFloat(-1f).putFloat(3f)
        tri.position(0)
        val vao = gl.genVertexArray()
        gl.bindVertexArray(vao)
        val vbo = gl.genBuffer()
        gl.bindBuffer(Gl.ARRAY_BUFFER, vbo)
        gl.bufferData(Gl.ARRAY_BUFFER, 24, tri, Gl.STATIC_DRAW)
        gl.enableVertexAttribArray(0)
        gl.vertexAttribPointer(0, 2, Gl.FLOAT, false, 8, 0)
        skyMesh = GlMesh(vao, vbo, 0, 3, false)

        dynMesh = worldMesh(null, DYN_VERTICES, null, 0, Gl.DYNAMIC_DRAW)

        // Effects: four vertices a quad, and an index buffer that never changes.
        val fvao = gl.genVertexArray()
        gl.bindVertexArray(fvao)
        val fvbo = gl.genBuffer()
        gl.bindBuffer(Gl.ARRAY_BUFFER, fvbo)
        gl.bufferData(Gl.ARRAY_BUFFER, FX_QUADS * 4 * FxBatch.STRIDE, null, Gl.DYNAMIC_DRAW)
        gl.enableVertexAttribArray(0)
        gl.vertexAttribPointer(0, 3, Gl.FLOAT, false, FxBatch.STRIDE, 0)
        gl.enableVertexAttribArray(1)
        gl.vertexAttribPointer(1, 3, Gl.FLOAT, false, FxBatch.STRIDE, 12)
        gl.enableVertexAttribArray(2)
        gl.vertexAttribPointer(2, 4, Gl.UNSIGNED_BYTE, true, FxBatch.STRIDE, 24)
        val idx = ByteBuffer.allocateDirect(FX_QUADS * 6 * 2).order(ByteOrder.nativeOrder())
        for (q in 0 until FX_QUADS) {
            val v = q * 4
            idx.putShort(v.toShort()).putShort((v + 1).toShort()).putShort((v + 2).toShort())
            idx.putShort(v.toShort()).putShort((v + 2).toShort()).putShort((v + 3).toShort())
        }
        idx.position(0)
        val fibo = gl.genBuffer()
        gl.bindBuffer(Gl.ELEMENT_ARRAY_BUFFER, fibo)
        gl.bufferData(Gl.ELEMENT_ARRAY_BUFFER, FX_QUADS * 12, idx, Gl.STATIC_DRAW)
        fxMesh = GlMesh(fvao, fvbo, fibo, 0, true)
        gl.bindVertexArray(0)

        // Targets of the old context went with it.
        sceneFbo = 0; sceneTex = 0; sceneDepth = 0; targetW = 0; targetH = 0
        bloomFbo.fill(0); bloomTex.fill(0); bloomW = 0; bloomH = 0
        shadowFbo = 0; shadowTex = 0; shadowSize = 0
        postBroken = false; shadowBroken = false

        ready = true
        shadeMesh = null
        detailMeshes = arrayOfNulls(0)
        chunkMeshes = arrayOfNulls(0)
        tileMeshes = arrayOfNulls(0)
        models()
        uploadCar()
        uploadWorld()
    }

    /** The model library, read on first use. */
    private fun models(): ModelLibrary {
        val l = library()
        // The car built before the library was known is the plain one: build it again.
        if (carModel.library !== l) carModel = CarModel(carModel.spec, l)
        return l
    }

    /** The model library, read once; safe from any thread. */
    private fun library(): ModelLibrary = synchronized(libraryLock) {
        var l = library
        if (l == null) {
            l = try { ModelLibrary.read(assets?.invoke(ModelLibrary.FILE)) } catch (e: Exception) { ModelLibrary.EMPTY }
            library = l
        }
        l
    }

    private val libraryLock = Any()

    /**
     * Builds the static world for [run] without touching GL: the slow part of [setRun]. Safe on
     * a background thread, so a phone can build the stage while the screen stays live; hand the
     * result to [setRun].
     */
    fun buildWorld(run: RunView): World {
        val stage = run.stage
        // The furthest the driver can ever see on this run: the weather may turn part way through.
        var reach = Conditions.sight(run.time, run.weather, stage.sightScale)
        val turn = stage.weatherTurn
        if (turn != null) reach = max(reach, Conditions.sight(run.time, turn, stage.sightScale))
        val q = quality.coerceIn(0.5f, 1f)
        return World.build(run.track, stage.environment, reach * q, q, library(), run.time)
    }

    fun onResize(width: Int, height: Int) {
        this.width = max(1, width)
        this.height = max(1, height)
    }

    /**
     * Builds (or, for null, drops) the static world for this run's track, stage and conditions.
     * Call on the GL thread; it meshes the whole stage, which takes a moment.
     */
    fun setRun(run: RunView?, built: World? = null) {
        releaseWorld()
        world = null
        if (run !== showRun) showRun = null
        if (run == null) return
        val lib = models()
        val w = built ?: buildWorld(run)
        world = w
        if (run.car != carModel.spec) {
            carModel = CarModel(run.car, lib)
            if (ready) { releaseCar(); uploadCar() }
        }
        val n = w.track.hazards.size
        hazX = FloatArray(n); hazY = FloatArray(n); hazZ = FloatArray(n)
        hazHitAt = FloatArray(n) { -1f }
        for (i in 0 until n) {
            val h = w.track.hazards[i]
            hazX[i] = w.track.worldX(h.s, h.lat); hazY[i] = w.track.worldY(h.s, h.lat)
            hazZ[i] = w.track.elevationAt(h.s)
        }
        firstFrame = true
        animalHitAt = -1f
        lastAnimal = -1
        doorAngle = 0f
        particles.clear()
        camera.reset()
        atmosphere.reset()
        if (ready) uploadWorld()
    }

    /** A camera kick on impact; [intensity] around 0..1. It decays on its own. */
    fun shake(intensity: Float) = camera.kick(intensity)

    // --- the showcase -------------------------------------------------------------------------

    /**
     * A stage with the car parked on it, for the menu's showcase. Building one meshes the whole
     * stage, so do it off the GL thread ([prepareShowcase]) and hand it to [showcase].
     */
    class Showcase internal constructor(internal val run: StageRun, internal val world: World, val paint: Int)

    /**
     * Builds a showcase without touching GL; safe on any thread. The car is parked at the side
     * of the road a little way down the stage, lights on, at [time] in [weather]. Golden hour
     * (DUSK, CLEAR) is the one the menu is meant to use.
     */
    fun prepareShowcase(
        stage: Stage, car: CarSpec, paint: Int, time: TimeOfDay = TimeOfDay.DUSK, weather: Weather = Weather.CLEAR, seed: Long = 1L,
    ): Showcase {
        val run = StageRun(stage, seed, Conditions(time, weather), car)
        val t = run.track
        run.placeAt((t.startS + SHOWCASE_DISTANCE).coerceAtMost(t.finishS - 10f), -t.halfWidthAt(t.startS + SHOWCASE_DISTANCE) * 0.35f, 0f)
        return Showcase(run, buildWorld(run), paint)
    }

    /**
     * Shows [scene] with the showcase camera from the start of its opening move. Call on the GL
     * thread, then [drawShowcase] every frame. [setRun] with a run (or null) ends it.
     */
    fun showcase(scene: Showcase) {
        setRun(scene.run, scene.world)
        showRun = scene.run
        carColor = scene.paint
        cameraMode = CameraMode.SHOWCASE
        camera.showcaseTime = 0f
    }

    /** [prepareShowcase] and [showcase] in one go, on the GL thread (it takes a moment). */
    fun showcase(stage: Stage, car: CarSpec, paint: Int, time: TimeOfDay = TimeOfDay.DUSK, weather: Weather = Weather.CLEAR) =
        showcase(prepareShowcase(stage, car, paint, time, weather))

    /** True while a showcase is set. */
    val showingShowcase: Boolean get() = showRun != null

    /** Seconds into the showcase's camera move; settable, for stills. */
    var showcaseTime: Float
        get() = camera.showcaseTime
        set(value) { camera.showcaseTime = value }

    /** Draws one frame of the showcase and moves its camera on by [dt] seconds. Nothing is drawn without one. */
    fun drawShowcase(dt: Float) {
        val run = showRun ?: return clearOnly()
        showFrame.capture(run)
        cameraMode = CameraMode.SHOWCASE
        camera.showcaseTime += dt.coerceIn(0f, 0.1f)
        draw(showFrame, dt)
    }

    private fun program(vs: String, fs: String): Int {
        val v = shader(Gl.VERTEX_SHADER, vs)
        val f = shader(Gl.FRAGMENT_SHADER, fs)
        val p = gl.createProgram()
        gl.attachShader(p, v)
        gl.attachShader(p, f)
        gl.linkProgram(p)
        check(gl.programLinked(p)) { "program link failed: " + gl.programInfoLog(p) }
        gl.deleteShader(v)
        gl.deleteShader(f)
        return p
    }

    private fun shader(type: Int, source: String): Int {
        val s = gl.createShader(type)
        gl.shaderSource(s, source)
        gl.compileShader(s)
        check(gl.shaderCompiled(s)) { "shader compile failed: " + gl.shaderInfoLog(s) }
        return s
    }

    /** A vertex array in the world vertex layout; [vertices] null allocates room for [vertexCount]. */
    private fun worldMesh(vertices: ByteBuffer?, vertexCount: Int, indices: ByteBuffer?, indexCount: Int, usage: Int): GlMesh {
        val vao = gl.genVertexArray()
        gl.bindVertexArray(vao)
        val vbo = gl.genBuffer()
        gl.bindBuffer(Gl.ARRAY_BUFFER, vbo)
        vertices?.position(0)
        gl.bufferData(Gl.ARRAY_BUFFER, vertexCount * MeshData.STRIDE, vertices, usage)
        gl.enableVertexAttribArray(0)
        gl.vertexAttribPointer(0, 3, Gl.FLOAT, false, MeshData.STRIDE, 0)
        gl.enableVertexAttribArray(1)
        gl.vertexAttribPointer(1, 4, Gl.BYTE, true, MeshData.STRIDE, 12)
        gl.enableVertexAttribArray(2)
        gl.vertexAttribPointer(2, 4, Gl.UNSIGNED_BYTE, true, MeshData.STRIDE, 16)
        var ibo = 0
        if (indices != null) {
            ibo = gl.genBuffer()
            gl.bindBuffer(Gl.ELEMENT_ARRAY_BUFFER, ibo)
            indices.position(0)
            gl.bufferData(Gl.ELEMENT_ARRAY_BUFFER, indexCount * 2, indices, usage)
        }
        gl.bindVertexArray(0)
        return GlMesh(vao, vbo, ibo, if (indices != null) indexCount else vertexCount, indices != null)
    }

    private fun upload(m: MeshData): GlMesh? {
        if (m.vertexCount == 0) return null
        val mesh = worldMesh(m.vertices, m.vertexCount, m.indices, m.indexCount, Gl.STATIC_DRAW)
        mesh.cx = m.centerX; mesh.cy = m.centerY; mesh.cz = m.centerZ; mesh.radius = m.radius
        return mesh
    }

    private fun uploadWorld() {
        val w = world ?: return
        chunkMeshes = arrayOfNulls(w.chunks.size)
        for (i in w.chunks.indices) chunkMeshes[i] = upload(w.chunks[i])
        tileMeshes = arrayOfNulls(w.tiles.size)
        for (i in w.tiles.indices) tileMeshes[i] = upload(w.tiles[i])
        detailMeshes = arrayOfNulls(w.details.size)
        for (i in w.details.indices) detailMeshes[i] = upload(w.details[i])
        shadeFrom = IntArray(w.chunks.size * 2 + 2)
        val total = w.shadeStart[w.shadeStart.size - 1]
        if (total > 0) {
            val vao = gl.genVertexArray()
            gl.bindVertexArray(vao)
            val vbo = gl.genBuffer()
            gl.bindBuffer(Gl.ARRAY_BUFFER, vbo)
            w.shades.position(0)
            gl.bufferData(Gl.ARRAY_BUFFER, total * FxBatch.STRIDE, w.shades, Gl.STATIC_DRAW)
            fxLayout()
            gl.bindVertexArray(0)
            shadeMesh = GlMesh(vao, vbo, 0, total, false)
        }
    }

    private fun fxLayout() {
        gl.enableVertexAttribArray(0)
        gl.vertexAttribPointer(0, 3, Gl.FLOAT, false, FxBatch.STRIDE, 0)
        gl.enableVertexAttribArray(1)
        gl.vertexAttribPointer(1, 3, Gl.FLOAT, false, FxBatch.STRIDE, 12)
        gl.enableVertexAttribArray(2)
        gl.vertexAttribPointer(2, 4, Gl.UNSIGNED_BYTE, true, FxBatch.STRIDE, 24)
    }

    private fun uploadCar() {
        val c = carModel
        carBody = upload(c.body.build())
        carBodyAhead = upload(c.bodyAhead.build())
        carDoor = upload(c.door.build())
        carDoorHole = upload(c.doorHole.build())
        carDoorTrim = upload(c.doorTrim.build())
        carWheel = upload(c.wheel.build())
        carWheelRight = upload(c.wheelRight.build())
        carInterior = upload(c.interior.build())
        carSteering = upload(c.steering.build())
        carHands = upload(c.hands.build())
        carForearm = upload(c.forearm.build())
        carPassenger = upload(c.passenger.build())
        carDriver = upload(c.driver.build())
    }

    private fun release(m: GlMesh?) {
        if (m == null || !ready) return
        gl.deleteVertexArray(m.vao)
        gl.deleteBuffer(m.vbo)
        if (m.ibo != 0) gl.deleteBuffer(m.ibo)
    }

    private fun releaseWorld() {
        for (m in chunkMeshes) release(m)
        for (m in tileMeshes) release(m)
        for (m in detailMeshes) release(m)
        release(shadeMesh)
        shadeMesh = null
        detailMeshes = arrayOfNulls(0)
        chunkMeshes = arrayOfNulls(0)
        tileMeshes = arrayOfNulls(0)
    }

    private fun releaseCar() {
        release(carBody); release(carBodyAhead); release(carDoor); release(carDoorHole); release(carDoorTrim)
        release(carWheel); release(carWheelRight); release(carInterior); release(carSteering)
        release(carHands); release(carForearm)
        release(carPassenger); release(carDriver)
        carBody = null; carBodyAhead = null; carDoor = null; carDoorHole = null; carDoorTrim = null
        carWheel = null; carWheelRight = null; carInterior = null; carSteering = null
        carHands = null; carForearm = null
        carPassenger = null; carDriver = null
    }

    // --- render targets -----------------------------------------------------------------------

    /** The scene's colour texture and depth, at the view's size. False if this device cannot have them. */
    private fun sceneTarget(): Boolean {
        if (postBroken) return false
        if (sceneFbo != 0 && targetW == width && targetH == height) return true
        dropScene()
        sceneTex = colorTexture(width, height)
        sceneDepth = gl.genRenderbuffer()
        gl.bindRenderbuffer(sceneDepth)
        gl.renderbufferStorage(Gl.DEPTH_COMPONENT24, width, height)
        gl.bindRenderbuffer(0)
        sceneFbo = gl.genFramebuffer()
        gl.bindFramebuffer(Gl.FRAMEBUFFER, sceneFbo)
        gl.framebufferTexture2D(Gl.FRAMEBUFFER, Gl.COLOR_ATTACHMENT0, Gl.TEXTURE_2D, sceneTex)
        gl.framebufferRenderbuffer(Gl.FRAMEBUFFER, Gl.DEPTH_ATTACHMENT, sceneDepth)
        var ok = gl.checkFramebufferStatus(Gl.FRAMEBUFFER) == Gl.FRAMEBUFFER_COMPLETE
        // Bloom at a quarter of the size each way.
        bloomW = max(1, width / 4); bloomH = max(1, height / 4)
        for (i in 0 until 2) {
            bloomTex[i] = colorTexture(bloomW, bloomH)
            bloomFbo[i] = gl.genFramebuffer()
            gl.bindFramebuffer(Gl.FRAMEBUFFER, bloomFbo[i])
            gl.framebufferTexture2D(Gl.FRAMEBUFFER, Gl.COLOR_ATTACHMENT0, Gl.TEXTURE_2D, bloomTex[i])
            ok = ok && gl.checkFramebufferStatus(Gl.FRAMEBUFFER) == Gl.FRAMEBUFFER_COMPLETE
        }
        targetW = width; targetH = height
        if (!ok) { dropScene(); postBroken = true }
        return ok
    }

    private fun colorTexture(w: Int, h: Int): Int {
        val t = gl.genTexture()
        gl.bindTexture(Gl.TEXTURE_2D, t)
        gl.texImage2D(Gl.TEXTURE_2D, Gl.RGBA8, w, h, Gl.RGBA, Gl.UNSIGNED_BYTE)
        gl.texParameteri(Gl.TEXTURE_2D, Gl.TEXTURE_MIN_FILTER, Gl.LINEAR)
        gl.texParameteri(Gl.TEXTURE_2D, Gl.TEXTURE_MAG_FILTER, Gl.LINEAR)
        gl.texParameteri(Gl.TEXTURE_2D, Gl.TEXTURE_WRAP_S, Gl.CLAMP_TO_EDGE)
        gl.texParameteri(Gl.TEXTURE_2D, Gl.TEXTURE_WRAP_T, Gl.CLAMP_TO_EDGE)
        gl.bindTexture(Gl.TEXTURE_2D, 0)
        return t
    }

    private fun dropScene() {
        if (sceneFbo != 0) gl.deleteFramebuffer(sceneFbo)
        if (sceneTex != 0) gl.deleteTexture(sceneTex)
        if (sceneDepth != 0) gl.deleteRenderbuffer(sceneDepth)
        for (i in 0 until 2) {
            if (bloomFbo[i] != 0) gl.deleteFramebuffer(bloomFbo[i])
            if (bloomTex[i] != 0) gl.deleteTexture(bloomTex[i])
        }
        sceneFbo = 0; sceneTex = 0; sceneDepth = 0
        bloomFbo.fill(0); bloomTex.fill(0)
        targetW = 0; targetH = 0
    }

    /** The shadow map, [size] square. False if this device cannot have one. */
    private fun shadowTarget(size: Int): Boolean {
        if (shadowBroken) return false
        if (shadowFbo != 0 && shadowSize == size) return true
        if (shadowFbo != 0) gl.deleteFramebuffer(shadowFbo)
        if (shadowTex != 0) gl.deleteTexture(shadowTex)
        shadowTex = gl.genTexture()
        gl.bindTexture(Gl.TEXTURE_2D, shadowTex)
        gl.texImage2D(Gl.TEXTURE_2D, Gl.DEPTH_COMPONENT16, size, size, Gl.DEPTH_COMPONENT, Gl.UNSIGNED_SHORT)
        gl.texParameteri(Gl.TEXTURE_2D, Gl.TEXTURE_MIN_FILTER, Gl.LINEAR)
        gl.texParameteri(Gl.TEXTURE_2D, Gl.TEXTURE_MAG_FILTER, Gl.LINEAR)
        gl.texParameteri(Gl.TEXTURE_2D, Gl.TEXTURE_WRAP_S, Gl.CLAMP_TO_EDGE)
        gl.texParameteri(Gl.TEXTURE_2D, Gl.TEXTURE_WRAP_T, Gl.CLAMP_TO_EDGE)
        // Compared in hardware: each lookup is already a 2x2 filtered test.
        gl.texParameteri(Gl.TEXTURE_2D, Gl.TEXTURE_COMPARE_MODE, Gl.COMPARE_REF_TO_TEXTURE)
        gl.texParameteri(Gl.TEXTURE_2D, Gl.TEXTURE_COMPARE_FUNC, Gl.LEQUAL)
        gl.bindTexture(Gl.TEXTURE_2D, 0)
        shadowFbo = gl.genFramebuffer()
        gl.bindFramebuffer(Gl.FRAMEBUFFER, shadowFbo)
        gl.framebufferTexture2D(Gl.FRAMEBUFFER, Gl.DEPTH_ATTACHMENT, Gl.TEXTURE_2D, shadowTex)
        val ok = gl.checkFramebufferStatus(Gl.FRAMEBUFFER) == Gl.FRAMEBUFFER_COMPLETE
        shadowSize = size
        if (!ok) {
            gl.deleteFramebuffer(shadowFbo); gl.deleteTexture(shadowTex)
            shadowFbo = 0; shadowTex = 0; shadowSize = 0
            shadowBroken = true
        }
        return ok
    }

    // --- one frame ----------------------------------------------------------------------------

    /** Clears the view to the loading colour: what shows while a stage's world is still being built. */
    fun clearOnly() {
        if (!ready) return
        gl.viewport(0, 0, width, height)
        gl.clearColor(0.08f, 0.09f, 0.10f, 1f)
        gl.depthMask(true)
        gl.clear(Gl.COLOR_BUFFER_BIT or Gl.DEPTH_BUFFER_BIT)
    }

    fun draw(frame: FrameState, dt: Float) {
        if (!ready) return
        if (cameraMode != CameraMode.SHOWCASE && showRun != null) showRun = null
        val w = world
        val step = dt.coerceIn(0f, 0.1f)
        clock += step
        val env = w?.environment ?: Environment.COUNTRYSIDE
        atmosphere.update(frame.time, frame.weather, env, step)
        val a = atmosphere
        val q = quality.coerceIn(0.5f, 1f)
        val sight = frame.sight * q
        val tier = tier
        val output = gl.getInteger(Gl.FRAMEBUFFER_BINDING)

        // Where the car stands: on the real ground under it, tilted with the road.
        val terrain = w?.terrain
        val groundZ = terrain?.height(frame.carX, frame.carY) ?: frame.carZ
        var grade = 0f
        if (w != null) grade = w.track.gradeAt(frame.carS) * cos(frame.heading - w.track.headingAt(frame.carS))
        Mat4.identity(body)
        Mat4.translate(body, frame.carX, frame.carY, groundZ)
        Mat4.rotateZ(body, frame.heading)
        Mat4.rotateY(body, -atan(grade))
        Mat4.translate(body, 0f, 0f, frame.heave)
        Mat4.rotateX(body, frame.roll)
        Mat4.rotateY(body, -frame.pitch)

        camera.update(cameraMode, frame, groundZ, grade, body, terrain, carModel, step)
        val camX = camera.eyeX; val camY = camera.eyeY; val camZ = camera.eyeZ
        if (step > 0f && !firstFrame) {
            val k = 1f - exp(-step * 8f)
            camVx += ((camX - lastCamX) / step).coerceIn(-70f, 70f) * k - camVx * k
            camVy += ((camY - lastCamY) / step).coerceIn(-70f, 70f) * k - camVy * k
        } else if (firstFrame) {
            camVx = cos(frame.heading) * frame.speed; camVy = sin(frame.heading) * frame.speed
        }
        lastCamX = camX; lastCamY = camY

        val aspect = width.toFloat() / height
        val far = sight + 90f
        Mat4.perspective(proj, camera.fov, aspect, camera.near, far)
        // The view matrix has the eye at the origin; positions are made camera-relative in the shader.
        Mat4.lookAlong(view, 0f, 0f, 0f, camera.fx, camera.fy, camera.fz, camera.ux, camera.uy, camera.uz)
        Mat4.multiply(viewProj, proj, view)
        Mat4.frustumPlanes(planes, viewProj)

        lastDrawCalls = 0
        lastTriangles = 0
        lastShadowDrawCalls = 0
        lastShadowTriangles = 0
        lastPostDrawCalls = 0
        val inside = cameraMode == CameraMode.COCKPIT || cameraMode == CameraMode.PASSENGER || cameraMode == CameraMode.HOOD
        val seat = cameraMode == CameraMode.COCKPIT || cameraMode == CameraMode.PASSENGER
        val reach = sight + 4f
        poseCar(frame, step, seat)

        // ---- what moves this frame, built before any pass so it can cast a shadow too ----
        dyn.reset()
        if (w != null) {
            hazards(w, frame, reach)
            animal(w, frame)
        }
        val dm = dynMesh
        if (dm != null && dyn.count > 0) {
            dyn.buffer.flip()
            gl.bindVertexArray(dm.vao)
            gl.bindBuffer(Gl.ARRAY_BUFFER, dm.vbo)
            gl.bufferSubData(Gl.ARRAY_BUFFER, 0, dyn.count * MeshData.STRIDE, dyn.buffer)
        }

        // ---- the sun's shadow map ----
        // Only worth it when the sun is a real part of the light: not in fog, rain or under a dull sky.
        val sunLum = a.sunL[0] * 0.3f + a.sunL[1] * 0.59f + a.sunL[2] * 0.11f
        val skyLum = a.ambSkyL[0] * 0.3f + a.ambSkyL[1] * 0.59f + a.ambSkyL[2] * 0.11f
        val wantShadow = (sunShadows ?: (tier != Tier.LOW)) && sunLum > skyLum * 0.6f && sunLum > 0.15f
        val shadowed = wantShadow && shadowTarget(if (tier == Tier.HIGH) 2048 else 1024) &&
            shadowPass(frame, camX, camY, camZ, inside)
        lastShadowed = shadowed

        // ---- the scene ----
        val post = (postProcess ?: (tier != Tier.LOW)) && sceneTarget()
        lastPostProcessed = post
        gl.bindFramebuffer(Gl.FRAMEBUFFER, if (post) sceneFbo else output)
        gl.viewport(0, 0, width, height)
        gl.clearColor(a.horizonL[0], a.horizonL[1], a.horizonL[2], 1f)
        gl.depthMask(true)
        gl.colorMask(true, true, true, true)
        gl.clear(Gl.COLOR_BUFFER_BIT or Gl.DEPTH_BUFFER_BIT)
        gl.enable(Gl.DEPTH_TEST)
        gl.depthFunc(Gl.LESS)
        gl.enable(Gl.CULL_FACE)
        gl.cullFace(Gl.BACK)
        gl.frontFace(Gl.CCW)
        gl.disable(Gl.BLEND)

        // ---- opaque world ----
        val carRelX = frame.carX - camX; val carRelY = frame.carY - camY; val carRelZ = groundZ - camZ
        val fogStart = sight * a.misc[0]
        gl.activeTexture(Gl.TEXTURE0 + SHADOW_UNIT)
        gl.bindTexture(Gl.TEXTURE_2D, if (shadowed) shadowTex else 0)
        gl.activeTexture(Gl.TEXTURE0)
        gl.useProgram(worldProgram)
        gl.uniformMatrix4f(wu[W_VIEWPROJ], viewProj)
        gl.uniformMatrix4f(wu[W_MODEL], identity)
        gl.uniform3f(wu[W_CAMPOS], camX, camY, camZ)
        gl.uniform1f(wu[W_DENT], 0f)
        gl.uniform3f(wu[W_SUNDIR], a.sunDir[0], a.sunDir[1], a.sunDir[2])
        gl.uniform3f(wu[W_SUNCOLOR], a.sunL[0], a.sunL[1], a.sunL[2])
        gl.uniform3f(wu[W_AMBSKY], a.ambSkyL[0], a.ambSkyL[1], a.ambSkyL[2])
        gl.uniform3f(wu[W_AMBGROUND], a.ambGroundL[0], a.ambGroundL[1], a.ambGroundL[2])
        gl.uniform4f(wu[W_FOG], fogStart, 1f / (sight - fogStart), a.ground[1], a.ground[0])
        gl.uniform3f(wu[W_CARREL], carRelX, carRelY, carRelZ)
        gl.uniformMatrix4f(wu[W_SHADOWMAT], if (shadowed) shadowM else noShadowM)
        val fine = ((quality - 0.5f) * 2f).coerceIn(0f, 1f)
        gl.uniform4f(wu[W_SHADOWINFO], if (shadowed) 1f else 0f, if (shadowSize > 0) 0.9f / shadowSize else 0f, 0f, 0.4f + 0.6f * fine)
        gl.uniform4f(wu[W_HEIGHTFOG], groundZ - 1.5f, a.air[1], a.air[0] * (0.4f + 0.6f * fine), 0f)
        skyUniforms(wu, W_ZENITH, post)
        // Headlights: from the nose of the car, dipped a little. Always on for the showcase.
        val lamp = if (cameraMode == CameraMode.SHOWCASE) max(a.misc[2], 0.9f) else a.misc[2]
        val lx = Mat4.transformX(body, 1.9f, 0f, 0.75f); val ly = Mat4.transformY(body, 1.9f, 0f, 0.75f); val lz = Mat4.transformZ(body, 1.9f, 0f, 0.75f)
        var ldx = body[0] - body[8] * 0.05f; var ldy = body[1] - body[9] * 0.05f; var ldz = body[2] - body[10] * 0.05f
        val ll = 1f / sqrt(ldx * ldx + ldy * ldy + ldz * ldz)
        ldx *= ll; ldy *= ll; ldz *= ll
        val lampPower = lamp * LAMP_POWER
        gl.uniform3f(wu[W_LAMPPOS], lx - camX, ly - camY, lz - camZ)
        gl.uniform3f(wu[W_LAMPDIR], ldx, ldy, ldz)
        gl.uniform3f(wu[W_LAMPCOLOR], 1.0f * lampPower, 0.9f * lampPower, 0.72f * lampPower)
        gl.uniform4f(wu[W_MISC], clock, if (frame.braking || frame.handbrake) 1f else 0f, if (lamp > 0.05f) 1f else 0f, a.misc[3])
        gl.uniform4f(wu[W_PAINT], 1f, 1f, 1f, 0f)

        if (w != null) {
            val before = lastTriangles
            for (i in tileMeshes.indices) {
                val m = tileMeshes[i] ?: continue
                if (visible(m, frame.carX, frame.carY, camX, camY, camZ, reach)) drawMesh(m)
            }
            lastTerrainTriangles = lastTriangles - before
            for (i in chunkMeshes.indices) {
                val m = chunkMeshes[i] ?: continue
                if (visible(m, frame.carX, frame.carY, camX, camY, camZ, reach)) drawMesh(m)
            }
            val near = min(reach, World.DETAIL_RANGE)
            for (i in detailMeshes.indices) {
                val m = detailMeshes[i] ?: continue
                if (visible(m, frame.carX, frame.carY, camX, camY, camZ, near)) drawMesh(m)
            }
            // Which stretches of the shade buffer are near enough to matter: runs of chunks.
            shadeRuns = 0
            if (shadeMesh != null) {
                var open = false
                for (i in chunkMeshes.indices) {
                    val m = chunkMeshes[i]
                    val near2 = m != null && w.shadeStart[i + 1] > w.shadeStart[i] && visible(m, frame.carX, frame.carY, camX, camY, camZ, min(reach, SHADE_RANGE))
                    if (near2 && !open) { shadeFrom[shadeRuns * 2] = w.shadeStart[i]; open = true }
                    if (open) {
                        if (near2) shadeFrom[shadeRuns * 2 + 1] = w.shadeStart[i + 1] else { open = false; shadeRuns++ }
                    }
                }
                if (open) shadeRuns++
            }
            if (dm != null && dyn.count > 0) {
                gl.bindVertexArray(dm.vao)
                gl.drawArrays(Gl.TRIANGLES, 0, dyn.count)
                lastDrawCalls++
                lastTriangles += dyn.count / 3
            }
        }
        if (!inside) car(frame, false)

        // ---- sky, behind everything already drawn ----
        gl.depthFunc(Gl.LEQUAL)
        gl.depthMask(false)
        gl.useProgram(skyProgram)
        skyUniforms(su, S_ZENITH, post)
        val th = tan(camera.fov / 2f)
        // right = forward x up, up = right x forward
        var rx = camera.fy * camera.uz - camera.fz * camera.uy
        var ry = camera.fz * camera.ux - camera.fx * camera.uz
        var rz = camera.fx * camera.uy - camera.fy * camera.ux
        val rl = 1f / sqrt(rx * rx + ry * ry + rz * rz)
        rx *= rl; ry *= rl; rz *= rl
        val upx = ry * camera.fz - rz * camera.fy
        val upy = rz * camera.fx - rx * camera.fz
        val upz = rx * camera.fy - ry * camera.fx
        gl.uniform3f(su[S_FORWARD], camera.fx, camera.fy, camera.fz)
        gl.uniform3f(su[S_RIGHT], rx * th * aspect, ry * th * aspect, rz * th * aspect)
        gl.uniform3f(su[S_UP], upx * th, upy * th, upz * th)
        val night = frame.time == TimeOfDay.NIGHT
        // The disc: far brighter than anything lit, so it blooms; the moon a cool, dimmer one.
        val disc = if (night) 3f else if (frame.time == TimeOfDay.DUSK) 26f else 40f
        gl.uniform4f(su[S_SUN], if (night) 0.75f else 1f, if (night) 0.82f else 0.78f, if (night) 1f else 0.5f, a.ground[2] * disc)
        gl.uniform1f(su[S_STARS], a.misc[1])
        gl.uniform4f(su[S_CLOUD], a.cloudL[0], a.cloudL[1], a.cloudL[2], if (quality < 0.6f) 0f else a.cloud[3])
        gl.uniform4f(su[S_OVERCAST], 0f, 0f, 0f, a.air[2])
        gl.uniform1f(su[S_TIME], clock)
        val sm = skyMesh
        if (sm != null) {
            gl.bindVertexArray(sm.vao)
            gl.drawArrays(Gl.TRIANGLES, 0, 3)
            lastDrawCalls++
            lastTriangles++
        }

        // ---- blended effects ----
        fx.reset()
        fx.rx = rx; fx.ry = ry; fx.rz = rz
        fx.ux = upx; fx.uy = upy; fx.uz = upz
        effects(w, frame, groundZ, camX, camY, camZ, step, lamp, shadowed)
        val fm = fxMesh
        if (fm != null && fx.quads > 0) {
            gl.enable(Gl.BLEND)
            // Colour premultiplied; the frame's alpha is left alone.
            gl.blendFuncSeparate(Gl.ONE, Gl.ONE_MINUS_SRC_ALPHA, Gl.ZERO, Gl.ONE)
            gl.disable(Gl.CULL_FACE)
            gl.useProgram(fxProgram)
            gl.uniformMatrix4f(fu[F_VIEWPROJ], viewProj)
            gl.uniform3f(fu[F_CARREL], carRelX, carRelY, carRelZ)
            gl.uniform4f(fu[F_FOG], fogStart, 1f / (sight - fogStart), 0f, 0f)
            gl.uniform3f(fu[F_SUNDIR], a.sunDir[0], a.sunDir[1], a.sunDir[2])
            gl.uniform3f(
                fu[F_LIGHT],
                min(1f, a.ambSky[0] + a.sunColor[0] * 0.6f), min(1f, a.ambSky[1] + a.sunColor[1] * 0.6f), min(1f, a.ambSky[2] + a.sunColor[2] * 0.6f),
            )
            val back = if (frame.weather == Weather.CLEAR && !night) 0.9f else 0f
            gl.uniform3f(fu[F_BACK], a.sunColor[0] * back, a.sunColor[1] * back, a.sunColor[2] * back)
            // Shade is strongest under a clear sun and all but gone in flat light; near the car the shadow map has it.
            gl.uniform1f(fu[F_SHADOW], (0.2f + 0.42f * min(1f, a.sunColor[1])).coerceAtMost(0.6f) * (if (shadowed) 0.75f else 1f))
            val sh = shadeMesh
            if (sh != null && shadeRuns > 0) {
                gl.uniform3f(fu[F_OFFSET], -camX, -camY, -camZ)
                gl.bindVertexArray(sh.vao)
                for (i in 0 until shadeRuns) {
                    val n = shadeFrom[i * 2 + 1] - shadeFrom[i * 2]
                    gl.drawArrays(Gl.TRIANGLES, shadeFrom[i * 2], n)
                    lastDrawCalls++
                    lastTriangles += n / 3
                }
            }
            gl.uniform3f(fu[F_OFFSET], 0f, 0f, 0f)
            fx.buffer.flip()
            gl.bindVertexArray(fm.vao)
            gl.bindBuffer(Gl.ARRAY_BUFFER, fm.vbo)
            gl.bufferSubData(Gl.ARRAY_BUFFER, 0, fx.quads * 4 * FxBatch.STRIDE, fx.buffer)
            gl.drawElements(Gl.TRIANGLES, fx.quads * 6, Gl.UNSIGNED_SHORT, 0)
            lastDrawCalls++
            lastTriangles += fx.quads * 2
            gl.disable(Gl.BLEND)
        }
        gl.depthMask(true)
        gl.depthFunc(Gl.LESS)
        if (inside) {
            // From on or in the car, the car is drawn last over a fresh depth buffer with planes
            // of its own: nothing of it clips at the eye, and the world keeps its depth precision.
            gl.clear(Gl.DEPTH_BUFFER_BIT)
            gl.enable(Gl.CULL_FACE)
            Mat4.perspective(projCabin, camera.fov, aspect, Camera.CABIN_NEAR, Camera.CABIN_FAR)
            Mat4.multiply(viewProjCabin, projCabin, view)
            gl.useProgram(worldProgram)
            gl.uniformMatrix4f(wu[W_VIEWPROJ], viewProjCabin)
            // In the cabin: softer shadow, the roof over the sky, no headlight on the dash.
            gl.uniform4f(wu[W_SHADOWINFO], if (shadowed) 1f else 0f, if (shadowSize > 0) 0.9f / shadowSize else 0f, if (seat) 1f else 0f, 0.4f + 0.6f * fine)
            car(frame, seat)
        }
        gl.activeTexture(Gl.TEXTURE0 + SHADOW_UNIT)
        gl.bindTexture(Gl.TEXTURE_2D, 0)
        gl.activeTexture(Gl.TEXTURE0)

        if (post) postPass(output, tier, frame)
        gl.bindVertexArray(0)
        firstFrame = false
    }

    /**
     * Fits the shadow map round the car (and ahead of it, where the camera looks), draws into
     * it what casts a shadow there, and leaves [shadowM] ready for the scene. Returns false if
     * there was nothing to draw it for.
     */
    private fun shadowPass(f: FrameState, camX: Float, camY: Float, camZ: Float, inside: Boolean): Boolean {
        val a = atmosphere
        var lx = a.sunDir[0]; var ly = a.sunDir[1]; var lz = a.sunDir[2]
        val l = 1f / sqrt(lx * lx + ly * ly + lz * lz)
        lx *= l; ly *= l; lz *= l
        if (lz < 0.05f) return false
        // right: square to the sun and level; up: square to both.
        var rx = -ly; var ry = lx; var rz = 0f
        val rl = sqrt(rx * rx + ry * ry)
        if (rl < 1e-3f) { rx = 1f; ry = 0f } else { rx /= rl; ry /= rl }
        val ux = ly * rz - lz * ry; val uy = lz * rx - lx * rz; val uz = lx * ry - ly * rx
        val showcase = cameraMode == CameraMode.SHOWCASE
        val r = if (showcase) 22f else if (tier == Tier.HIGH) 30f else 24f
        val depth = r + 40f
        // The middle of the map: the car, moved on along the way the camera looks.
        var hx = camera.fx; var hy = camera.fy
        val hl = sqrt(hx * hx + hy * hy)
        if (hl > 1e-3f) { hx /= hl; hy /= hl } else { hx = 0f; hy = 0f }
        val ahead = if (showcase) 0f else r * 0.5f
        val wx = f.carX + hx * ahead; val wy = f.carY + hy * ahead; val wz = camZ
        // Snapped to whole texels across the sun's view, so the shadow edges do not crawl as the car moves.
        val texel = 2f * r / shadowSize
        val pr = rx * wx + ry * wy + rz * wz; val pu = ux * wx + uy * wy + uz * wz
        val dr = floor(pr / texel) * texel - pr; val du = floor(pu / texel) * texel - pu
        val cx = wx + rx * dr + ux * du - camX
        val cy = wy + ry * dr + uy * du - camY
        val cz = wz + rz * dr + uz * du - camZ
        val m = lightM
        m[0] = rx / r; m[4] = ry / r; m[8] = rz / r; m[12] = -(rx * cx + ry * cy + rz * cz) / r
        m[1] = ux / r; m[5] = uy / r; m[9] = uz / r; m[13] = -(ux * cx + uy * cy + uz * cz) / r
        m[2] = -lx / depth; m[6] = -ly / depth; m[10] = -lz / depth; m[14] = (lx * cx + ly * cy + lz * cz) / depth
        m[3] = 0f; m[7] = 0f; m[11] = 0f; m[15] = 1f
        for (c in 0 until 4) {
            for (row in 0 until 3) shadowM[c * 4 + row] = 0.5f * m[c * 4 + row] + 0.5f * m[c * 4 + 3]
            shadowM[c * 4 + 3] = m[c * 4 + 3]
        }
        shadowCx = cx + camX; shadowCy = cy + camY; shadowCz = cz + camZ; shadowR = r
        shadowRx = rx; shadowRy = ry; shadowRz = rz; shadowUx = ux; shadowUy = uy; shadowUz = uz

        gl.bindFramebuffer(Gl.FRAMEBUFFER, shadowFbo)
        gl.viewport(0, 0, shadowSize, shadowSize)
        gl.colorMask(false, false, false, false)
        gl.depthMask(true)
        gl.clear(Gl.DEPTH_BUFFER_BIT)
        gl.enable(Gl.DEPTH_TEST)
        gl.depthFunc(Gl.LESS)
        // Both faces: thin things (fences, leaves) cast from either side. Pushed back a little against acne.
        gl.disable(Gl.CULL_FACE)
        gl.enable(Gl.POLYGON_OFFSET_FILL)
        gl.polygonOffset(1.6f, 3f)
        gl.useProgram(shadowProgram)
        gl.uniformMatrix4f(hu[2], lightM)
        gl.uniform3f(hu[1], camX, camY, camZ)
        gl.uniformMatrix4f(hu[0], identity)
        val calls = lastDrawCalls; val tris = lastTriangles
        val w = world
        if (w != null) {
            // The scenery round the road (trees, walls, houses: whole 100 m chunks, so HIGH only)
            // and the small things by it.
            if (tier == Tier.HIGH || showcase) {
                // At most the few nearest the car: on a hairpin many chunks overlap the map.
                var n = 0
                for (i in chunkMeshes.indices) {
                    val mesh = chunkMeshes[i] ?: continue
                    if (!castsHere(mesh, r, depth)) continue
                    val dx = mesh.cx - f.carX; val dy = mesh.cy - f.carY
                    val d = dx * dx + dy * dy
                    // Insertion into a short list ordered by distance.
                    var k = min(n, SHADOW_CHUNKS - 1)
                    if (n == SHADOW_CHUNKS && d >= casterDist[k]) continue
                    while (k > 0 && casterDist[k - 1] > d) { casterDist[k] = casterDist[k - 1]; casterIdx[k] = casterIdx[k - 1]; k-- }
                    casterDist[k] = d; casterIdx[k] = i
                    if (n < SHADOW_CHUNKS) n++
                }
                for (k in 0 until n) drawMesh(chunkMeshes[casterIdx[k]]!!)
            }
            for (i in detailMeshes.indices) {
                val mesh = detailMeshes[i] ?: continue
                if (castsHere(mesh, r, depth)) drawMesh(mesh)
            }
            val dm = dynMesh
            if (dm != null && dyn.count > 0) {
                gl.bindVertexArray(dm.vao)
                gl.drawArrays(Gl.TRIANGLES, 0, dyn.count)
                lastDrawCalls++
                lastTriangles += dyn.count / 3
            }
        }
        // The whole car, roof and all: from inside, it is what shades the cabin.
        gl.uniformMatrix4f(hu[0], body)
        carBody?.let { drawMesh(it) }
        if (doorAngle > 0.02f || carModel.drawClosedDoor) {
            gl.uniformMatrix4f(hu[0], doorM)
            carDoor?.let { drawMesh(it) }
        }
        for (i in 0 until 4) {
            val wheelMesh = (if (i % 2 == 0) carWheel else carWheelRight) ?: continue
            gl.uniformMatrix4f(hu[0], wheelM[i])
            drawMesh(wheelMesh)
        }
        if (inside) {
            gl.uniformMatrix4f(hu[0], body)
            carInterior?.let { drawMesh(it) }
            carPassenger?.let { drawMesh(it) }
            carDriver?.let { drawMesh(it) }
            gl.uniformMatrix4f(hu[0], steerM)
            carSteering?.let { drawMesh(it) }
        }
        lastShadowDrawCalls = lastDrawCalls - calls
        lastShadowTriangles = lastTriangles - tris
        gl.disable(Gl.POLYGON_OFFSET_FILL)
        gl.colorMask(true, true, true, true)
        // Nothing but the depth of this pass is wanted after it.
        return true
    }

    /** Whether a mesh's bounds reach into the shadow map's square, seen from the sun. */
    private fun castsHere(m: GlMesh, r: Float, depth: Float): Boolean {
        val dx = m.cx - shadowCx; val dy = m.cy - shadowCy; val dz = m.cz - shadowCz
        val pr = shadowRx * dx + shadowRy * dy + shadowRz * dz
        val pu = shadowUx * dx + shadowUy * dy + shadowUz * dz
        val a = atmosphere.sunDir
        val pl = a[0] * dx + a[1] * dy + a[2] * dz
        return abs(pr) < r + m.radius && abs(pu) < r + m.radius && abs(pl) < depth + m.radius
    }

    private val casterIdx = IntArray(SHADOW_CHUNKS)
    private val casterDist = FloatArray(SHADOW_CHUNKS)

    /** Bloom (bright pass, blur across, blur down) and the final composite into [output]. */
    private fun postPass(output: Int, tier: Tier, f: FrameState) {
        val sm = skyMesh ?: return
        gl.invalidateFramebuffer(Gl.FRAMEBUFFER, Gl.DEPTH_ATTACHMENT)
        gl.disable(Gl.DEPTH_TEST)
        gl.disable(Gl.CULL_FACE)
        gl.disable(Gl.BLEND)
        gl.depthMask(false)
        gl.bindVertexArray(sm.vao)
        // Threshold: lower at night, when the lamps are the bright things.
        val night = f.time == TimeOfDay.NIGHT
        val threshold = if (night) 0.62f else 0.78f
        gl.bindFramebuffer(Gl.FRAMEBUFFER, bloomFbo[0])
        gl.viewport(0, 0, bloomW, bloomH)
        gl.useProgram(brightProgram)
        gl.activeTexture(Gl.TEXTURE0)
        gl.bindTexture(Gl.TEXTURE_2D, sceneTex)
        gl.uniform4f(bu[1], threshold, 1f / (1f - threshold), 1f / width, 1f / height)
        post3()
        gl.useProgram(blurProgram)
        gl.bindFramebuffer(Gl.FRAMEBUFFER, bloomFbo[1])
        gl.bindTexture(Gl.TEXTURE_2D, bloomTex[0])
        gl.uniform2f(lu[1], 1f / bloomW, 0f)
        post3()
        gl.bindFramebuffer(Gl.FRAMEBUFFER, bloomFbo[0])
        gl.bindTexture(Gl.TEXTURE_2D, bloomTex[1])
        gl.uniform2f(lu[1], 0f, 1f / bloomH)
        post3()

        gl.bindFramebuffer(Gl.FRAMEBUFFER, output)
        gl.viewport(0, 0, width, height)
        gl.useProgram(finalProgram)
        gl.bindTexture(Gl.TEXTURE_2D, sceneTex)
        gl.activeTexture(Gl.TEXTURE0 + 1)
        gl.bindTexture(Gl.TEXTURE_2D, bloomTex[0])
        val bloom = if (night) 1.1f else if (f.time == TimeOfDay.DUSK) 0.9f else 0.7f
        gl.uniform4f(pu[2], 1f / width, 1f / height, if (tier == Tier.HIGH) 1f else 0f, bloom)
        val vignette = if (cameraMode == CameraMode.SHOWCASE) 0.75f else 0.5f
        gl.uniform4f(pu[3], vignette, 1.5f / 255f, 0f, 0f)
        post3()
        gl.bindTexture(Gl.TEXTURE_2D, 0)
        gl.activeTexture(Gl.TEXTURE0)
        gl.bindTexture(Gl.TEXTURE_2D, 0)
        gl.depthMask(true)
        gl.enable(Gl.DEPTH_TEST)
    }

    private fun post3() {
        gl.drawArrays(Gl.TRIANGLES, 0, 3)
        lastDrawCalls++
        lastPostDrawCalls++
        lastTriangles++
    }

    private fun skyUniforms(u: IntArray, first: Int, post: Boolean) {
        val a = atmosphere
        gl.uniform3f(u[first], a.zenithL[0], a.zenithL[1], a.zenithL[2])
        gl.uniform3f(u[first + 1], a.horizonL[0], a.horizonL[1], a.horizonL[2])
        gl.uniform3f(u[first + 2], a.glowL[0], a.glowL[1], a.glowL[2])
        gl.uniform3f(u[first + 3], a.sunDir[0], a.sunDir[1], a.sunDir[2])
        gl.uniform4f(u[first + 4], a.backdropL[0], a.backdropL[1], a.backdropL[2], a.backdrop[3])
        gl.uniform4f(u[first + 5], a.ridge[0], a.ridge[1], a.ridge[2], a.ridge[3])
        // Aerial haze is the first thing to go on a slow device; the vignette is the post pass's when there is one.
        val fine = ((quality - 0.5f) * 2f).coerceIn(0f, 1f)
        gl.uniform4f(u[first + 6], 1f / width, 1f / height, if (post) 0f else 0.5f, 0.1f + 0.14f * fine)
        gl.uniform4f(u[first + 7], a.tone[0], a.tone[1], a.tone[2], a.tone[3])
        gl.uniform3f(u[first + 8], a.lift[0], a.lift[1], a.lift[2])
        gl.uniform3f(u[first + 9], a.gain[0], a.gain[1], a.gain[2])
    }

    /** Within sight of the car, and inside the view volume. */
    private fun visible(m: GlMesh, carX: Float, carY: Float, camX: Float, camY: Float, camZ: Float, reach: Float): Boolean {
        val dx = m.cx - carX; val dy = m.cy - carY
        val r = reach + m.radius
        if (dx * dx + dy * dy > r * r) return false
        return Mat4.sphereVisible(planes, m.cx - camX, m.cy - camY, m.cz - camZ, m.radius)
    }

    private fun drawMesh(m: GlMesh) {
        gl.bindVertexArray(m.vao)
        if (m.indexed) gl.drawElements(Gl.TRIANGLES, m.count, Gl.UNSIGNED_SHORT, 0) else gl.drawArrays(Gl.TRIANGLES, 0, m.count)
        lastDrawCalls++
        lastTriangles += m.count / 3
    }

    // --- hazards and animals ------------------------------------------------------------------

    private fun hazards(w: World, f: FrameState, reach: Float) {
        val list = w.track.hazards
        for (i in list.indices) {
            val h = list[i]
            if (h.type == HazardType.WATER) continue
            val hit = f.isHazardHit(i)
            if (hit && hazHitAt[i] < 0f) hazHitAt[i] = if (firstFrame) clock - 10f else clock
            if (!hit) hazHitAt[i] = -1f
            val dx = hazX[i] - f.carX; val dy = hazY[i] - f.carY
            if (dx * dx + dy * dy > (reach + 8f) * (reach + 8f)) continue
            HazardModels.placement(w.track, h, model)
            if (hit) {
                // Knocked aside: thrown down the road and off towards its own verge.
                val t = M.clamp01((clock - hazHitAt[i]) / 0.45f)
                val k = 1f - (1f - t) * (1f - t)
                val away = if (h.lat > 0f) -1f else 1f
                when (h.type) {
                    HazardType.ROCK -> {
                        Mat4.translate(model, 2.6f * k, away * 2.0f * k, 0f)
                        Mat4.rotateZ(model, 1.4f * k)
                        Mat4.rotateX(model, 0.9f * k)
                    }
                    HazardType.LOG -> {
                        // Swings about the end that is out in the verge.
                        val pivot = away * h.halfWidth
                        Mat4.translate(model, 0.6f * k, pivot, 0f)
                        Mat4.rotateZ(model, away * 0.62f * k)
                        Mat4.translate(model, 0f, -pivot, 0f)
                    }
                    else -> {
                        Mat4.translate(model, 1.5f * k, 0f, 0.05f * k)
                        Mat4.rotateZ(model, away * 0.3f * k)
                        Mat4.rotateY(model, 1.42f * k)
                    }
                }
            }
            dyn.append(w.hazards[i], model)
        }
    }

    private fun animal(w: World, f: FrameState) {
        val id = f.animalId
        if (id != lastAnimal) { lastAnimal = id; animalHitAt = -1f }
        if (id < 0 || id >= w.track.animals.size) return
        val spec = w.track.animals[id]
        val m = w.animals[spec.kind.ordinal]
        if (f.animalHit && animalHitAt < 0f) animalHitAt = if (firstFrame) clock - 10f else clock
        val track = w.track
        val h = track.headingAt(spec.s)
        val x = track.worldX(spec.s, f.animalLat); val y = track.worldY(spec.s, f.animalLat)
        // On the road's level even where it starts inside a wall or out over a drop.
        val roadZ = track.elevationAt(spec.s)
        val z = roadZ + (w.terrain.height(x, y) - roadZ).coerceIn(-0.15f, 0.3f)
        // It walks across the road, away from the side it started on.
        val dir = -spec.from.sign
        val yaw = h - dir * M.PI / 2f
        Mat4.identity(model)
        var swing = 0f
        if (f.animalHit) {
            // Knocked down the road, rolling onto its side.
            val t = M.clamp01((clock - animalHitAt) / 0.7f)
            val k = 1f - (1f - t) * (1f - t)
            Mat4.translate(model, x + cos(h) * 4.5f * k, y + sin(h) * 4.5f * k, z + sin(t * M.PI) * 0.9f + 0.25f * k)
            Mat4.rotateZ(model, yaw + 2.2f * k)
            Mat4.rotateX(model, 1.5f * k)
        } else {
            val stride = m.hipZ * 1.6f
            val phase = f.animalLat / stride * M.TAU
            val run = f.animalFleeing
            swing = sin(phase) * (if (run) 0.85f else 0.5f)
            Mat4.translate(model, x, y, z + abs(sin(phase)) * (if (run) 0.12f else 0.03f))
            Mat4.rotateZ(model, yaw)
            if (run) Mat4.rotateY(model, sin(phase * 2f) * 0.12f)
        }
        dyn.append(m.body, model)
        for (leg in 0 until 4) {
            Mat4.copy(scratch, model)
            Mat4.translate(scratch, m.hips[leg * 2], m.hips[leg * 2 + 1], m.hipZ)
            // Diagonal pairs move together.
            Mat4.rotateY(scratch, if (leg == 0 || leg == 3) swing else -swing)
            dyn.append(m.leg, scratch)
        }
    }

    private val scratch = FloatArray(16)

    // --- the car ------------------------------------------------------------------------------

    /** Poses the moving parts for this frame: door, wheels, steering wheel, hands and the sleeves to the elbows. */
    private fun poseCar(f: FrameState, dt: Float, seat: Boolean) {
        val c = carModel
        // The driver's door flaps on its hinge once it has come open.
        val want = if (f.doorOpen) 1.05f + 0.12f * sin(clock * 7f) * M.clamp01(f.speed / 15f) else 0f
        doorAngle += (want - doorAngle) * (1f - exp(-dt * 9f))
        Mat4.copy(doorM, body)
        Mat4.translate(doorM, c.hingeX, c.hingeY, 0f)
        Mat4.rotateZ(doorM, -doorAngle)

        wheelSpin = (wheelSpin + f.speed / c.wheelRadius * dt) % M.TAU
        for (i in 0 until 4) {
            val m = wheelM[i]
            Mat4.copy(m, body)
            Mat4.translate(m, c.wheelXY[i * 2], c.wheelXY[i * 2 + 1], c.wheelRadius + f.wheelTravel[i].coerceIn(-0.12f, 0.12f))
            if (i < 2) Mat4.rotateZ(m, -f.steerAngle)
            // Driven wheels spin up when they break loose; locked ones stop.
            val spin = if (i >= 2 && f.handbrake) 0f else wheelSpin * (if (i >= 2) 1f + f.wheelspin else 1f)
            Mat4.rotateY(m, spin)
        }

        // The wheel turns far further than the road wheels, as through a real rack (see SteeringWheel).
        val turn = SteeringWheel.rimAngle(f.steerAngle, c.spec)
        steerShown += (turn - steerShown) * (1f - exp(-dt * 18f))
        Mat4.copy(steerM, body)
        Mat4.translate(steerM, c.steeringHub[0], c.steeringHub[1], c.steeringHub[2])
        Mat4.rotateY(steerM, c.steeringTilt)
        Mat4.copy(handsM, steerM)
        Mat4.rotateX(steerM, steerShown)
        Mat4.rotateX(handsM, SteeringWheel.handAngle(steerShown))
        if (!seat) return
        // Each sleeve runs from its glove, wherever the hands are, back to its elbow.
        for (side in 0 until 2) {
            val o = side * 3
            val g = c.gloveAt; val e = c.elbowAt
            val gx = Mat4.transformX(handsM, g[o], g[o + 1], g[o + 2]); val gy = Mat4.transformY(handsM, g[o], g[o + 1], g[o + 2]); val gz = Mat4.transformZ(handsM, g[o], g[o + 1], g[o + 2])
            val ex = Mat4.transformX(body, e[o], e[o + 1], e[o + 2]); val ey = Mat4.transformY(body, e[o], e[o + 1], e[o + 2]); val ez = Mat4.transformZ(body, e[o], e[o + 1], e[o + 2])
            val ax = ex - gx; val ay = ey - gy; val az = ez - gz
            val len = sqrt(ax * ax + ay * ay + az * az).coerceAtLeast(1e-3f)
            // A side square to the arm and the car's up, and an up square to both.
            var sx = body[9] * az - body[10] * ay; var sy = body[10] * ax - body[8] * az; var sz = body[8] * ay - body[9] * ax
            val sl = sqrt(sx * sx + sy * sy + sz * sz).coerceAtLeast(1e-4f)
            sx /= sl; sy /= sl; sz /= sl
            val nx = ax / len; val ny = ay / len; val nz = az / len
            val tx = ny * sz - nz * sy; val ty = nz * sx - nx * sz; val tz = nx * sy - ny * sx
            val m = armM[side]
            m[0] = ax; m[1] = ay; m[2] = az; m[3] = 0f
            m[4] = sx; m[5] = sy; m[6] = sz; m[7] = 0f
            m[8] = tx; m[9] = ty; m[10] = tz; m[11] = 0f
            m[12] = gx; m[13] = gy; m[14] = gz; m[15] = 1f
        }
    }

    private fun car(f: FrameState, cockpit: Boolean) {
        val bodyMesh = (if (cockpit) carBodyAhead ?: carBody else carBody) ?: return
        val c = carModel
        val damage = M.clamp01(f.damage / 100f)
        val pr = lin(((carColor shr 16) and 255) / 255f); val pg = lin(((carColor shr 8) and 255) / 255f); val pb = lin((carColor and 255) / 255f)
        gl.uniform4f(wu[W_PAINT], pr, pg, pb, damage)
        gl.uniform1f(wu[W_DENT], damage * damage * 0.09f)
        gl.uniformMatrix4f(wu[W_MODEL], body)
        drawMesh(bodyMesh)

        val open = doorAngle > 0.02f
        if (open) carDoorHole?.let { drawMesh(it) }
        gl.uniformMatrix4f(wu[W_MODEL], doorM)
        if (open || c.drawClosedDoor) carDoor?.let { drawMesh(it) }
        gl.uniform1f(wu[W_DENT], 0f)
        if (cockpit) carDoorTrim?.let { drawMesh(it) }

        if (cameraMode == CameraMode.CHASE || cameraMode == CameraMode.SHOWCASE) {
            for (i in 0 until 4) {
                val wheelMesh = (if (i % 2 == 0) carWheel else carWheelRight) ?: continue
                gl.uniformMatrix4f(wu[W_MODEL], wheelM[i])
                drawMesh(wheelMesh)
            }
        }
        if (cockpit) {
            gl.uniformMatrix4f(wu[W_MODEL], body)
            carInterior?.let { drawMesh(it) }
            // Whoever sits in the other seat.
            (if (cameraMode == CameraMode.PASSENGER) carDriver else carPassenger)?.let { drawMesh(it) }
            gl.uniformMatrix4f(wu[W_MODEL], steerM)
            carSteering?.let { drawMesh(it) }
            gl.uniformMatrix4f(wu[W_MODEL], handsM)
            carHands?.let { drawMesh(it) }
            val arm = carForearm
            if (arm != null) {
                for (side in 0 until 2) {
                    gl.uniformMatrix4f(wu[W_MODEL], armM[side])
                    drawMesh(arm)
                }
            }
        }
        gl.uniformMatrix4f(wu[W_MODEL], identity)
    }

    private fun lin(c: Float): Float = Math.pow(c.toDouble(), 2.2).toFloat()

    // --- dust, weather, glows, markers --------------------------------------------------------

    private fun effects(w: World?, f: FrameState, groundZ: Float, camX: Float, camY: Float, camZ: Float, dt: Float, lamp: Float, shadowed: Boolean) {
        val c = carModel
        val fxd = cos(f.heading); val fyd = sin(f.heading)
        // Contact shadow under the car: where neither sun nor sky reaches. With a shadow map the
        // sun's part is drawn there; this is only the dark close under the sills.
        val hl = c.spec.halfLength * (if (shadowed) 1.08f else 1.25f); val hw = c.spec.halfWidth * (if (shadowed) 1.12f else 1.35f)
        val shade = (if (shadowed) 0.62f else 0.5f) * min(1f, 0.25f + atmosphere.sunColor[1] + atmosphere.ambSky[1])
        fx.quad(
            f.carX - camX, f.carY - camY, groundZ + 0.04f - camZ,
            fxd * hl, fyd * hl, body[2] * hl, -fyd * hw, fxd * hw, 0f, FxBatch.SHADOW, 0f, 0f, 0f, shade,
        )

        val rlx = Mat4.transformX(body, c.wheelXY[4] - 0.3f, c.wheelXY[5], 0f); val rly = Mat4.transformY(body, c.wheelXY[4] - 0.3f, c.wheelXY[5], 0f)
        val rrx = Mat4.transformX(body, c.wheelXY[6] - 0.3f, c.wheelXY[7], 0f); val rry = Mat4.transformY(body, c.wheelXY[6] - 0.3f, c.wheelXY[7], 0f)
        particles.update(f, rlx, rly, rrx, rry, groundZ, dt)
        particles.emitTo(fx, camX, camY, camZ)
        particles.weather(fx, f.weather, 0.5f + 0.5f * quality.coerceIn(0.5f, 1f), camX, camY, camZ, camera.fx, camera.fy, camVx, camVy, dt)

        // Lamp glows, and the beams the headlights throw through the air.
        if (lamp > 0.05f) {
            val g = min(1f, lamp)
            val p = c.headLamp
            val thick = when (f.weather) { Weather.FOG -> 0.2f; Weather.RAIN, Weather.SNOW -> 0.14f; else -> 0.06f } * g
            val inside = cameraMode == CameraMode.COCKPIT || cameraMode == CameraMode.PASSENGER || cameraMode == CameraMode.HOOD
            var side = -1
            while (side <= 1) {
                val y = side * p[1]
                val sx = Mat4.transformX(body, p[0] + 0.06f, y, p[2]) - camX
                val sy = Mat4.transformY(body, p[0] + 0.06f, y, p[2]) - camY
                val sz = Mat4.transformZ(body, p[0] + 0.06f, y, p[2]) - camZ
                if (!inside) fx.billboard(sx, sy, sz, 0.55f, FxBatch.GLOW, 1f, 0.95f, 0.8f, 0.6f * g)
                if (thick > 0.01f) beam(sx, sy, sz, side, thick)
                side += 2
            }
        }
        if ((f.braking || f.handbrake) || lamp > 0.05f) {
            val g = if (f.braking || f.handbrake) 0.8f else 0.25f
            val p = c.tailLamp
            var side = -1
            while (side <= 1) {
                val y = side * p[1]
                fx.billboard(
                    Mat4.transformX(body, p[0] - 0.06f, y, p[2]) - camX, Mat4.transformY(body, p[0] - 0.06f, y, p[2]) - camY,
                    Mat4.transformZ(body, p[0] - 0.06f, y, p[2]) - camZ, if (g > 0.5f) 0.42f else 0.3f, FxBatch.GLOW, 1f, 0.12f, 0.06f, g,
                )
                side += 2
            }
        }

        // The navigator's flare: a tall amber marker over every solid hazard still standing nearby.
        if (w != null && f.flareLeft > 0f) {
            val list = w.track.hazards
            val pulse = 0.75f + 0.25f * sin(clock * 9f)
            val fade = M.clamp01(f.flareLeft / 0.5f)
            for (i in list.indices) {
                val h = list[i]
                if (!h.type.solid || f.isHazardHit(i)) continue
                val dx = hazX[i] - f.carX; val dy = hazY[i] - f.carY
                if (dx * dx + dy * dy > FLARE_RANGE * FLARE_RANGE) continue
                val x = hazX[i] - camX; val y = hazY[i] - camY; val z = hazZ[i] - camZ
                // A beam turned to face the camera, a hot core, and a glow at its foot.
                fx.streak(x, y, z + FLARE_HEIGHT / 2f, 0f, 0f, FLARE_HEIGHT / 2f, 0.9f, FxBatch.BEAM, 1f, 0.62f, 0.12f, 0.85f * pulse * fade)
                fx.streak(x, y, z + FLARE_HEIGHT / 2f, 0f, 0f, FLARE_HEIGHT / 2f, 0.25f, FxBatch.BEAM, 1f, 0.9f, 0.6f, 0.9f * fade)
                fx.billboard(x, y, z + 1.2f, 2.6f, FxBatch.GLOW, 1f, 0.6f, 0.15f, 0.7f * pulse * fade)
            }
        }
    }

    /**
     * One headlight's beam in the air: a flat wedge from the lamp out along the road, turned
     * about its own axis to face the camera, brightest at the lamp.
     */
    private fun beam(sx: Float, sy: Float, sz: Float, side: Int, alpha: Float) {
        // Ahead, dipped, and splayed a touch outwards.
        val out = side * 0.06f
        var dx = body[0] - body[8] * 0.06f + body[4] * out
        var dy = body[1] - body[9] * 0.06f + body[5] * out
        var dz = body[2] - body[10] * 0.06f + body[6] * out
        val dl = 1f / sqrt(dx * dx + dy * dy + dz * dz)
        dx *= dl; dy *= dl; dz *= dl
        val len = BEAM_LENGTH
        val ex = sx + dx * len; val ey = sy + dy * len; val ez = sz + dz * len
        // Across: square to the beam and to the line from the camera to its middle.
        val mx = sx + dx * len * 0.5f; val my = sy + dy * len * 0.5f; val mz = sz + dz * len * 0.5f
        var ax = dy * mz - dz * my; var ay = dz * mx - dx * mz; var az = dx * my - dy * mx
        val al = sqrt(ax * ax + ay * ay + az * az)
        if (al < 1e-4f) return
        ax /= al; ay /= al; az /= al
        val n = 0.12f; val w = 2.6f
        fx.corners(
            sx - ax * n, sy - ay * n, sz - az * n, sx + ax * n, sy + ay * n, sz + az * n,
            ex + ax * w, ey + ay * w, ez + az * w, ex - ax * w, ey - ay * w, ez - az * w,
            FxBatch.CONE, 1f, 0.92f, 0.78f, alpha,
        )
    }

    companion object {
        private const val DYN_VERTICES = 12000
        private const val FX_QUADS = 2048
        private const val FLARE_RANGE = 170f
        private const val FLARE_HEIGHT = 16f
        private const val BEAM_LENGTH = 16f
        /** Headlight intensity in linear light, times the atmosphere's lamp level. */
        private const val LAMP_POWER = 2.6f
        /** How far down the stage the showcase car is parked, metres. */
        private const val SHOWCASE_DISTANCE = 70f
        private const val SHADOW_UNIT = 2
        /** Most road chunks (whole 100 m stretches with their trees and buildings) drawn into the shadow map. */
        private const val SHADOW_CHUNKS = 2

        private val W_NAMES = arrayOf(
            "u_viewProj", "u_model", "u_camPos", "u_dent", "u_sunColor", "u_ambSky", "u_ambGround", "u_fog", "u_carRel",
            "u_lampPos", "u_lampDir", "u_lampColor", "u_misc", "u_paint",
            "u_zenith", "u_horizon", "u_glow", "u_sunDir", "u_backdrop", "u_ridge", "u_grade", "u_tone", "u_lift", "u_gain",
            "u_shadowMat", "u_shadowInfo", "u_shadowMap", "u_heightFog",
        )
        private const val W_VIEWPROJ = 0
        private const val W_MODEL = 1
        private const val W_CAMPOS = 2
        private const val W_DENT = 3
        private const val W_SUNCOLOR = 4
        private const val W_AMBSKY = 5
        private const val W_AMBGROUND = 6
        private const val W_FOG = 7
        private const val W_CARREL = 8
        private const val W_LAMPPOS = 9
        private const val W_LAMPDIR = 10
        private const val W_LAMPCOLOR = 11
        private const val W_MISC = 12
        private const val W_PAINT = 13
        private const val W_ZENITH = 14
        private const val W_SUNDIR = 17
        private const val W_SHADOWMAT = 24
        private const val W_SHADOWINFO = 25
        private const val W_SHADOWMAP = 26
        private const val W_HEIGHTFOG = 27
        private val W_COUNT = W_NAMES.size

        private val S_NAMES = arrayOf(
            "u_forward", "u_right", "u_up", "u_sun", "u_stars", "u_zenith", "u_horizon", "u_glow", "u_sunDir", "u_backdrop", "u_ridge", "u_grade",
            "u_tone", "u_lift", "u_gain", "u_cloud", "u_time", "u_overcast",
        )
        private const val S_FORWARD = 0
        private const val S_RIGHT = 1
        private const val S_UP = 2
        private const val S_SUN = 3
        private const val S_STARS = 4
        private const val S_ZENITH = 5
        private const val S_CLOUD = 15
        private const val S_TIME = 16
        private const val S_OVERCAST = 17
        private val S_COUNT = S_NAMES.size

        private val F_NAMES = arrayOf("u_viewProj", "u_carRel", "u_fog", "u_light", "u_offset", "u_shadow", "u_sunDir", "u_back")
        private const val F_VIEWPROJ = 0
        private const val F_CARREL = 1
        private const val F_FOG = 2
        private const val F_LIGHT = 3
        private const val F_OFFSET = 4
        private const val F_SHADOW = 5
        private const val F_SUNDIR = 6
        private const val F_BACK = 7
        private const val SHADE_RANGE = 170f
        private val F_COUNT = F_NAMES.size
    }
}
