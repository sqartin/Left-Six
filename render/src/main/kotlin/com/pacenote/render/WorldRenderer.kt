package com.pacenote.render

import com.pacenote.core.game.Conditions
import com.pacenote.core.game.Environment
import com.pacenote.core.game.RunView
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
 * The scene is cleared to nothing and drawn into whatever framebuffer is bound. It needs a
 * depth buffer; ask for 24 bits, 16 will shimmer at a distance.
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
     * read when [setRun] builds the world.
     */
    var quality = 1f
    /** 0xRRGGBB body paint. */
    var carColor = 0x1f6fd0
    /**
     * Opens a file of the game's assets by name, or returns null if there is none. The renderer
     * asks for [ModelLibrary.FILE] once, the first time it builds anything; without it (or
     * with this left null) everything is drawn with the plainer built-in models.
     */
    var assets: ((String) -> InputStream?)? = null

    /** Draw calls and triangles submitted by the last [draw]; for tuning and tests. */
    var lastDrawCalls = 0; private set
    var lastTriangles = 0; private set
    /** Of [lastTriangles], how many were open terrain. */
    var lastTerrainTriangles = 0; private set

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
    private val wu = IntArray(W_COUNT)
    private val su = IntArray(S_COUNT)
    private val fu = IntArray(F_COUNT)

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

    // --- lifecycle ----------------------------------------------------------------------------

    /** (Re)creates every GL object. Safe after the context was lost: old names are just forgotten. */
    fun onSurfaceCreated() {
        worldProgram = program(Shaders.WORLD_VS, Shaders.WORLD_FS)
        skyProgram = program(Shaders.SKY_VS, Shaders.SKY_FS)
        fxProgram = program(Shaders.FX_VS, Shaders.FX_FS)
        for (i in 0 until W_COUNT) wu[i] = gl.getUniformLocation(worldProgram, W_NAMES[i])
        for (i in 0 until S_COUNT) su[i] = gl.getUniformLocation(skyProgram, S_NAMES[i])
        for (i in 0 until F_COUNT) fu[i] = gl.getUniformLocation(fxProgram, F_NAMES[i])

        // The sky: one triangle covering the screen.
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
        release(carPassenger); release(carDriver)
        carBody = null; carBodyAhead = null; carDoor = null; carDoorHole = null; carDoorTrim = null
        carWheel = null; carWheelRight = null; carInterior = null; carSteering = null
        carPassenger = null; carDriver = null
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
        val w = world
        val step = dt.coerceIn(0f, 0.1f)
        clock += step
        val env = w?.environment ?: Environment.COUNTRYSIDE
        atmosphere.update(frame.time, frame.weather, env, step)
        val a = atmosphere
        val q = quality.coerceIn(0.5f, 1f)
        val sight = frame.sight * q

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
        gl.viewport(0, 0, width, height)
        gl.clearColor(a.horizon[0], a.horizon[1], a.horizon[2], 1f)
        gl.depthMask(true)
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
        gl.useProgram(worldProgram)
        gl.uniformMatrix4f(wu[W_VIEWPROJ], viewProj)
        gl.uniformMatrix4f(wu[W_MODEL], identity)
        gl.uniform3f(wu[W_CAMPOS], camX, camY, camZ)
        gl.uniform1f(wu[W_DENT], 0f)
        gl.uniform3f(wu[W_SUNDIR], a.sunDir[0], a.sunDir[1], a.sunDir[2])
        gl.uniform3f(wu[W_SUNCOLOR], a.sunColor[0], a.sunColor[1], a.sunColor[2])
        gl.uniform3f(wu[W_AMBSKY], a.ambSky[0], a.ambSky[1], a.ambSky[2])
        gl.uniform3f(wu[W_AMBGROUND], a.ambGround[0], a.ambGround[1], a.ambGround[2])
        gl.uniform4f(wu[W_FOG], fogStart, 1f / (sight - fogStart), a.ground[1], a.ground[0])
        gl.uniform3f(wu[W_CARREL], carRelX, carRelY, carRelZ)
        skyUniforms(wu, W_ZENITH)
        // Headlights: from the nose of the car, dipped a little.
        val lamp = a.misc[2]
        val lx = Mat4.transformX(body, 1.9f, 0f, 0.75f); val ly = Mat4.transformY(body, 1.9f, 0f, 0.75f); val lz = Mat4.transformZ(body, 1.9f, 0f, 0.75f)
        var ldx = body[0] - body[8] * 0.05f; var ldy = body[1] - body[9] * 0.05f; var ldz = body[2] - body[10] * 0.05f
        val ll = 1f / sqrt(ldx * ldx + ldy * ldy + ldz * ldz)
        ldx *= ll; ldy *= ll; ldz *= ll
        gl.uniform3f(wu[W_LAMPPOS], lx - camX, ly - camY, lz - camZ)
        gl.uniform3f(wu[W_LAMPDIR], ldx, ldy, ldz)
        gl.uniform3f(wu[W_LAMPCOLOR], 1.0f * lamp, 0.95f * lamp, 0.82f * lamp)
        gl.uniform4f(wu[W_MISC], clock, if (frame.braking || frame.handbrake) 1f else 0f, if (lamp > 0.05f) 1f else 0f, a.misc[3])
        gl.uniform4f(wu[W_PAINT], 1f, 1f, 1f, 0f)

        if (w != null) {
            val reach = sight + 4f
            for (i in tileMeshes.indices) {
                val m = tileMeshes[i] ?: continue
                if (visible(m, frame.carX, frame.carY, camX, camY, camZ, reach)) drawMesh(m)
            }
            lastTerrainTriangles = lastTriangles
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
            dyn.reset()
            hazards(w, frame, reach)
            animal(w, frame)
            val dm = dynMesh
            if (dm != null && dyn.count > 0) {
                dyn.buffer.flip()
                gl.bindVertexArray(dm.vao)
                gl.bindBuffer(Gl.ARRAY_BUFFER, dm.vbo)
                gl.bufferSubData(Gl.ARRAY_BUFFER, 0, dyn.count * MeshData.STRIDE, dyn.buffer)
                gl.drawArrays(Gl.TRIANGLES, 0, dyn.count)
                lastDrawCalls++
                lastTriangles += dyn.count / 3
            }
        }
        val inside = cameraMode != CameraMode.CHASE
        if (!inside) car(frame, step, false)

        // ---- sky, behind everything already drawn ----
        gl.depthFunc(Gl.LEQUAL)
        gl.depthMask(false)
        gl.useProgram(skyProgram)
        skyUniforms(su, S_ZENITH)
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
        gl.uniform4f(su[S_SUN], if (night) 0.8f else 1f, if (night) 0.85f else 0.95f, if (night) 1f else 0.8f, a.ground[2])
        gl.uniform1f(su[S_STARS], a.misc[1])
        gl.uniform4f(su[S_CLOUD], a.cloud[0], a.cloud[1], a.cloud[2], if (quality < 0.6f) 0f else a.cloud[3])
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
        effects(w, frame, groundZ, camX, camY, camZ, step, lamp)
        val fm = fxMesh
        if (fm != null && fx.quads > 0) {
            gl.enable(Gl.BLEND)
            gl.blendFunc(Gl.ONE, Gl.ONE_MINUS_SRC_ALPHA)
            gl.disable(Gl.CULL_FACE)
            gl.useProgram(fxProgram)
            gl.uniformMatrix4f(fu[F_VIEWPROJ], viewProj)
            gl.uniform3f(fu[F_CARREL], carRelX, carRelY, carRelZ)
            gl.uniform4f(fu[F_FOG], fogStart, 1f / (sight - fogStart), 0f, 0f)
            gl.uniform3f(
                fu[F_LIGHT],
                min(1f, a.ambSky[0] + a.sunColor[0] * 0.6f), min(1f, a.ambSky[1] + a.sunColor[1] * 0.6f), min(1f, a.ambSky[2] + a.sunColor[2] * 0.6f),
            )
            // Shade is strongest under a clear sun and all but gone in flat light.
            gl.uniform1f(fu[F_SHADOW], (0.2f + 0.42f * min(1f, a.sunColor[1])).coerceAtMost(0.6f))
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
            car(frame, step, cameraMode == CameraMode.COCKPIT || cameraMode == CameraMode.PASSENGER)
        }
        gl.bindVertexArray(0)
        firstFrame = false
    }

    private fun skyUniforms(u: IntArray, first: Int) {
        val a = atmosphere
        gl.uniform3f(u[first], a.zenith[0], a.zenith[1], a.zenith[2])
        gl.uniform3f(u[first + 1], a.horizon[0], a.horizon[1], a.horizon[2])
        gl.uniform3f(u[first + 2], a.glow[0], a.glow[1], a.glow[2])
        gl.uniform3f(u[first + 3], a.sunDir[0], a.sunDir[1], a.sunDir[2])
        gl.uniform4f(u[first + 4], a.backdrop[0], a.backdrop[1], a.backdrop[2], a.backdrop[3])
        gl.uniform4f(u[first + 5], a.ridge[0], a.ridge[1], a.ridge[2], a.ridge[3])
        // Vignette and aerial haze are the first things to go on a slow device.
        val fine = ((quality - 0.5f) * 2f).coerceIn(0f, 1f)
        gl.uniform4f(u[first + 6], 1f / width, 1f / height, 0.55f, 0.1f + 0.14f * fine)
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

    private fun car(f: FrameState, dt: Float, cockpit: Boolean) {
        val bodyMesh = (if (cockpit) carBodyAhead ?: carBody else carBody) ?: return
        val c = carModel
        val damage = M.clamp01(f.damage / 100f)
        gl.uniform4f(wu[W_PAINT], ((carColor shr 16) and 255) / 255f, ((carColor shr 8) and 255) / 255f, (carColor and 255) / 255f, damage)
        gl.uniform1f(wu[W_DENT], damage * damage * 0.09f)
        gl.uniformMatrix4f(wu[W_MODEL], body)
        drawMesh(bodyMesh)

        // The driver's door flaps on its hinge once it has come open.
        val want = if (f.doorOpen) 1.05f + 0.12f * sin(clock * 7f) * M.clamp01(f.speed / 15f) else 0f
        doorAngle += (want - doorAngle) * (1f - exp(-dt * 9f))
        val open = doorAngle > 0.02f
        if (open) carDoorHole?.let { drawMesh(it) }
        Mat4.copy(model, body)
        Mat4.translate(model, c.hingeX, c.hingeY, 0f)
        Mat4.rotateZ(model, -doorAngle)
        gl.uniformMatrix4f(wu[W_MODEL], model)
        if (open || c.drawClosedDoor) carDoor?.let { drawMesh(it) }
        gl.uniform1f(wu[W_DENT], 0f)
        if (cockpit) carDoorTrim?.let { drawMesh(it) }

        if (cameraMode == CameraMode.CHASE) {
            wheelSpin = (wheelSpin + f.speed / c.wheelRadius * dt) % M.TAU
            for (i in 0 until 4) {
                val wheelMesh = (if (i % 2 == 0) carWheel else carWheelRight) ?: continue
                Mat4.copy(model, body)
                Mat4.translate(model, c.wheelXY[i * 2], c.wheelXY[i * 2 + 1], c.wheelRadius + f.wheelTravel[i].coerceIn(-0.12f, 0.12f))
                if (i < 2) Mat4.rotateZ(model, -f.steerAngle)
                // Driven wheels spin up when they break loose; locked ones stop.
                val spin = if (i >= 2 && f.handbrake) 0f else wheelSpin * (if (i >= 2) 1f + f.wheelspin else 1f)
                Mat4.rotateY(model, spin)
                gl.uniformMatrix4f(wu[W_MODEL], model)
                drawMesh(wheelMesh)
            }
        }
        if (cockpit) {
            gl.uniformMatrix4f(wu[W_MODEL], body)
            carInterior?.let { drawMesh(it) }
            // Whoever sits in the other seat.
            (if (cameraMode == CameraMode.PASSENGER) carDriver else carPassenger)?.let { drawMesh(it) }
            // The wheel turns several times further than the road wheels, as through a real rack.
            val turn = (f.steerAngle * STEERING_RATIO).coerceIn(-2.2f, 2.2f)
            steerShown += (turn - steerShown) * (1f - exp(-dt * 18f))
            Mat4.copy(model, body)
            Mat4.translate(model, c.steeringHub[0], c.steeringHub[1], c.steeringHub[2])
            Mat4.rotateY(model, c.steeringTilt)
            Mat4.rotateX(model, steerShown)
            gl.uniformMatrix4f(wu[W_MODEL], model)
            carSteering?.let { drawMesh(it) }
        }
        gl.uniformMatrix4f(wu[W_MODEL], identity)
    }

    // --- dust, weather, glows, markers --------------------------------------------------------

    private fun effects(w: World?, f: FrameState, groundZ: Float, camX: Float, camY: Float, camZ: Float, dt: Float, lamp: Float) {
        val c = carModel
        val fxd = cos(f.heading); val fyd = sin(f.heading)
        // Shadow under the car: a soft dark patch lying on the road.
        val hl = c.spec.halfLength * 1.25f; val hw = c.spec.halfWidth * 1.35f
        val shade = 0.5f * min(1f, 0.25f + atmosphere.sunColor[1] + atmosphere.ambSky[1])
        fx.quad(
            f.carX - camX, f.carY - camY, groundZ + 0.04f - camZ,
            fxd * hl, fyd * hl, body[2] * hl, -fyd * hw, fxd * hw, 0f, FxBatch.SHADOW, 0f, 0f, 0f, shade,
        )

        val rlx = Mat4.transformX(body, c.wheelXY[4] - 0.3f, c.wheelXY[5], 0f); val rly = Mat4.transformY(body, c.wheelXY[4] - 0.3f, c.wheelXY[5], 0f)
        val rrx = Mat4.transformX(body, c.wheelXY[6] - 0.3f, c.wheelXY[7], 0f); val rry = Mat4.transformY(body, c.wheelXY[6] - 0.3f, c.wheelXY[7], 0f)
        particles.update(f, rlx, rly, rrx, rry, groundZ, dt)
        particles.emitTo(fx, camX, camY, camZ)
        particles.weather(fx, f.weather, 0.5f + 0.5f * quality.coerceIn(0.5f, 1f), camX, camY, camZ, camera.fx, camera.fy, camVx, camVy, dt)

        // Lamp glows.
        if (lamp > 0.05f) {
            val g = min(1f, lamp)
            val p = c.headLamp
            var side = -1
            while (side <= 1) {
                val y = side * p[1]
                fx.billboard(
                    Mat4.transformX(body, p[0] + 0.06f, y, p[2]) - camX, Mat4.transformY(body, p[0] + 0.06f, y, p[2]) - camY,
                    Mat4.transformZ(body, p[0] + 0.06f, y, p[2]) - camZ, 0.55f, FxBatch.GLOW, 1f, 0.95f, 0.8f, 0.55f * g,
                )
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

    companion object {
        private const val DYN_VERTICES = 12000
        private const val FX_QUADS = 2048
        private const val FLARE_RANGE = 170f
        private const val FLARE_HEIGHT = 16f
        private const val STEERING_RATIO = 5.5f

        private val W_NAMES = arrayOf(
            "u_viewProj", "u_model", "u_camPos", "u_dent", "u_sunColor", "u_ambSky", "u_ambGround", "u_fog", "u_carRel",
            "u_lampPos", "u_lampDir", "u_lampColor", "u_misc", "u_paint",
            "u_zenith", "u_horizon", "u_glow", "u_sunDir", "u_backdrop", "u_ridge", "u_grade",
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
        private val W_COUNT = W_NAMES.size

        private val S_NAMES = arrayOf(
            "u_forward", "u_right", "u_up", "u_sun", "u_stars", "u_zenith", "u_horizon", "u_glow", "u_sunDir", "u_backdrop", "u_ridge", "u_grade",
            "u_cloud", "u_time",
        )
        private const val S_CLOUD = 12
        private const val S_TIME = 13
        private const val S_FORWARD = 0
        private const val S_RIGHT = 1
        private const val S_UP = 2
        private const val S_SUN = 3
        private const val S_STARS = 4
        private const val S_ZENITH = 5
        private val S_COUNT = S_NAMES.size

        private val F_NAMES = arrayOf("u_viewProj", "u_carRel", "u_fog", "u_light", "u_offset", "u_shadow")
        private const val F_OFFSET = 4
        private const val F_SHADOW = 5
        private const val SHADE_RANGE = 170f
        private const val F_VIEWPROJ = 0
        private const val F_CARREL = 1
        private const val F_FOG = 2
        private const val F_LIGHT = 3
        private val F_COUNT = F_NAMES.size
    }
}
