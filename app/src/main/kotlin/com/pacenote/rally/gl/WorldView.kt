package com.pacenote.rally.gl

import android.content.Context
import android.opengl.GLSurfaceView
import android.view.View
import com.pacenote.core.game.Garage
import com.pacenote.core.game.RunView
import com.pacenote.core.game.Stages
import com.pacenote.core.game.TimeOfDay
import com.pacenote.core.game.Weather
import com.pacenote.core.sim.EventType
import com.pacenote.core.sim.GameEvent
import com.pacenote.rally.game.WorldLayer
import com.pacenote.render.CameraMode
import com.pacenote.render.FrameState
import com.pacenote.render.World
import com.pacenote.render.WorldRenderer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.roundToInt
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * The 3D stage on a real phone. The game thread copies the run into a [FrameState] once a
 * frame and asks for one draw; the GL thread draws the latest copy. The stage's world is built
 * once per run on a background thread, so neither the game nor the GL thread stalls on it.
 */
class WorldView(context: Context, quality: Float, private val paint: Int) : WorldLayer {

    private val surface = GLSurfaceView(context)
    private val renderer = WorldRenderer(AndroidGl()).also {
        it.quality = quality
        it.carColor = paint
        // The Kenney models, converted at build time; without them the plainer built-in ones are drawn.
        val files = context.applicationContext.assets
        it.assets = { name ->
            try {
                files.open("models/$name")
            } catch (_: java.io.IOException) {
                null
            }
        }
    }

    // Written on the game thread, read on the GL thread, both under [lock].
    private val lock = Any()
    private val pending = FrameState()
    private val drawing = FrameState()
    private var pendingRun: RunView? = null
    private var builtFor: RunView? = null
    private var pendingDt = 0f
    private var pendingShake = 0f
    private var hasFrame = false
    @Volatile private var mode = CameraMode.COCKPIT

    // The world being built, and the last one finished, for which run. Under [lock].
    private var buildingFor: RunView? = null
    private var preparedFor: RunView? = null
    private var prepared: World? = null
    // Set on the GL thread once the world of that run has been drawn.
    @Volatile private var onScreen: RunView? = null
    private val builder = Executors.newSingleThreadExecutor { r ->
        Thread(r, "world-builder").apply { isDaemon = true; priority = Thread.NORM_PRIORITY }
    }

    // The showcase: what is wanted (under [lock]), what has been built for it, and whether it is on.
    private data class ShowKey(val stage: Int, val car: Int, val paint: Int, val time: TimeOfDay, val weather: Weather)
    private var showWanted: ShowKey? = null
    private var showBuilt: WorldRenderer.Showcase? = null
    private var showBuiltFor: ShowKey? = null
    @Volatile private var showOnScreen: ShowKey? = null

    /** True once a showcase scene is on screen, so a still laid over the view can make way. */
    @Volatile var showcaseDrawn = false
        private set
    private var lastShowNanos = 0L
    @Volatile private var showIntro = true

    override val view: View get() = surface

    override var passenger: Boolean
        get() = mode == CameraMode.PASSENGER
        set(value) {
            mode = if (value) CameraMode.PASSENGER else CameraMode.COCKPIT
            // Set before the view is on screen, so the GL thread has not drawn with the old look.
            seatLook(renderer, value)
            scale = bufferScale(value)
            sizeBuffer()
        }

    /** The drawing buffer's size as a share of the view's: below 1 the screen scales it up. */
    private var scale = 1f
    private var bufferW = 0
    private var bufferH = 0

    /** Sizes the GL buffer to [scale] of the view, or lets it follow the view at 1. */
    private fun sizeBuffer() {
        val w = surface.width
        val h = surface.height
        if (w <= 0 || h <= 0) return
        val bw = if (scale < 1f) max(1, (w * scale).roundToInt()) else 0
        val bh = if (scale < 1f) max(1, (h * scale).roundToInt()) else 0
        if (bw == bufferW && bh == bufferH) return
        bufferW = bw
        bufferH = bh
        if (bw == 0) surface.holder.setSizeFromLayout() else surface.holder.setFixedSize(bw, bh)
    }

    init {
        surface.setEGLContextClientVersion(3)
        surface.setEGLConfigChooser(8, 8, 8, 8, 24, 0)
        surface.preserveEGLContextOnPause = true
        surface.setRenderer(Draw())
        surface.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
        // Out of the layout pass: a new buffer size asks for another layout.
        surface.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> surface.post { sizeBuffer() } }
    }

    override fun ready(run: RunView): Boolean = onScreen === run

    override fun showcase(stageIndex: Int, carIndex: Int, paint: Int, time: TimeOfDay, weather: Weather, intro: Boolean) {
        showIntro = intro
        val key = ShowKey(
            stageIndex.coerceIn(0, Stages.all.size - 1), carIndex.coerceIn(0, Garage.cars.size - 1), paint, time, weather,
        )
        synchronized(lock) {
            if (showWanted == key) return
            showWanted = key
            if (showBuiltFor != key) {
                builder.execute {
                    val scene = try {
                        renderer.prepareShowcase(Stages.all[key.stage], Garage.cars[key.car], key.paint, key.time, key.weather)
                    } catch (e: Throwable) {
                        null
                    }
                    synchronized(lock) {
                        if (showWanted == key && scene != null) { showBuilt = scene; showBuiltFor = key }
                    }
                    surface.requestRender()
                }
            }
        }
        surface.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
    }

    override fun stopShowcase() {
        val was: Boolean
        synchronized(lock) {
            was = showWanted != null
            showWanted = null
            showcaseDrawn = false
            showBuilt = null
            showBuiltFor = null
        }
        if (!was) return
        surface.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
        surface.queueEvent {
            // Let the stage's world go, unless a run has taken over meanwhile.
            if (showOnScreen != null) {
                showOnScreen = null
                renderer.setRun(null)
                builtFor = null
            }
        }
    }

    override fun show(run: RunView, dt: Float) {
        if (showWanted != null) stopShowcase()
        synchronized(lock) {
            if (buildingFor !== run && preparedFor !== run) {
                buildingFor = run
                builder.execute { build(run) }
            }
            pending.capture(run)
            pendingRun = run
            pendingDt += dt
            hasFrame = true
        }
        surface.requestRender()
    }

    private fun build(run: RunView) {
        val world = try {
            renderer.buildWorld(run)
        } catch (e: Throwable) {
            // Drawn without a world rather than not at all: the GL thread builds it inline.
            null
        }
        synchronized(lock) {
            if (buildingFor === run) {
                buildingFor = null
                preparedFor = run
                prepared = world
            }
        }
        surface.requestRender()
    }

    override fun onEvent(event: GameEvent) {
        if (event.type == EventType.IMPACT) {
            synchronized(lock) { pendingShake = maxOf(pendingShake, event.value.coerceIn(0.15f, 1f)) }
        }
    }

    override fun pause() = surface.onPause()

    /** Done with for good: the showcase ends and the builder thread goes. */
    fun dispose() {
        stopShowcase()
        builder.shutdown()
    }

    override fun resume() = surface.onResume()

    /**
     * The stage screen is closing: the world's meshes are deleted on the GL thread while its
     * context is still current (waiting a moment for it), then the view pauses and the builder
     * goes. Left to the context's end, each stage played kept about 40 MB on the emulator.
     */
    override fun release() {
        synchronized(lock) {
            buildingFor = null
            preparedFor = null
            prepared = null
            pendingRun = null
            hasFrame = false
        }
        val done = CountDownLatch(1)
        surface.queueEvent {
            renderer.setRun(null)
            builtFor = null
            onScreen = null
            done.countDown()
        }
        try {
            done.await(RELEASE_WAIT_MS, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        surface.onPause()
        builder.shutdownNow()
    }

    /** Draws a frame of the showcase if one is wanted; false to draw the game as usual. GL thread. */
    private fun drawShowcase(): Boolean {
        val want: ShowKey?
        val scene: WorldRenderer.Showcase?
        synchronized(lock) {
            want = showWanted
            scene = if (showBuiltFor == want) showBuilt else null
        }
        if (want == null) return false
        val now = System.nanoTime()
        if (scene == null) {
            if (showOnScreen != null && renderer.showingShowcase) {
                // The next scene is still building: keep the last one moving rather than go dark.
                val dt = ((now - lastShowNanos) / 1e9f).coerceIn(0f, 0.1f)
                lastShowNanos = now
                renderer.drawShowcase(dt)
                return true
            }
            // Still building: a plain frame meanwhile.
            renderer.clearOnly()
            lastShowNanos = now
            return true
        }
        if (showOnScreen != want || !renderer.showingShowcase) {
            // A change of car, paint or light carries on round the orbit instead of starting over.
            val was = if (showOnScreen != null && renderer.showingShowcase) renderer.showcaseTime else 0f
            renderer.showcase(scene)
            // Straight onto the orbit when the phone asks for no animations.
            if (!showIntro) renderer.showcaseTime = maxOf(SHOWCASE_INTRO, was)
            showOnScreen = want
            builtFor = null
            lastShowNanos = now
        }
        showcaseDrawn = true
        val dt = ((now - lastShowNanos) / 1e9f).coerceIn(0f, 0.1f)
        lastShowNanos = now
        renderer.drawShowcase(dt)
        return true
    }

    private inner class Draw : GLSurfaceView.Renderer {
        override fun onSurfaceCreated(unused: GL10?, config: EGLConfig?) {
            renderer.onSurfaceCreated()
            // A lost context loses the world's buffers with it: build them again.
            builtFor = null
            showOnScreen = null
        }

        override fun onSurfaceChanged(unused: GL10?, width: Int, height: Int) = renderer.onResize(width, height)

        override fun onDrawFrame(unused: GL10?) {
            if (drawShowcase()) return
            val run: RunView?
            val dt: Float
            val kick: Float
            val world: World?
            val worldReady: Boolean
            synchronized(lock) {
                if (!hasFrame) return
                run = pendingRun
                worldReady = run != null && preparedFor === run
                world = prepared
                if (run !== builtFor && !worldReady) {
                    // Still building: keep the frame waiting, draw the sky meanwhile.
                    renderer.clearOnly()
                    return
                }
                drawing.copyFrom(pending)
                dt = pendingDt
                kick = pendingShake
                pendingDt = 0f
                pendingShake = 0f
            }
            if (run !== builtFor || showOnScreen != null) {
                showOnScreen = null
                renderer.setRun(run, world)
                builtFor = run
            }
            onScreen = run
            renderer.carColor = paint
            renderer.cameraMode = mode
            if (kick > 0f) renderer.shake(kick)
            renderer.draw(drawing, dt.coerceAtMost(0.1f))
        }
    }

    companion object {
        /** Seconds of the showcase's opening move (the renderer's Camera.SHOWCASE_INTRO). */
        private const val SHOWCASE_INTRO = 4.5f

        /** How long a closing stage screen waits for the GL thread to let go of the world. */
        private const val RELEASE_WAIT_MS = 400L

        /**
         * The navigator's view through the windscreen is drawn at this share of the screen's
         * width and height (about half the pixels) and scaled up by the display hardware.
         */
        const val NAVIGATOR_BUFFER_SCALE = 0.72f

        /**
         * How the world is drawn from each seat. The navigator's phone draws the tablet and the
         * switches over most of the view, and its player mostly reads the tablet, so it leaves
         * out the post pass (bloom, FXAA, vignette: the scene into a texture and several more
         * passes over the screen) and draws fewer pixels ([bufferScale]). The sun's shadow map
         * stays: without it the cabin around the passenger is lit as if it had no roof. From
         * the driver's seat the [WorldRenderer.quality] decides everything.
         */
        fun seatLook(renderer: WorldRenderer, passenger: Boolean) {
            renderer.postProcess = if (passenger) false else null
        }

        /** The drawing buffer's share of the view's width and height for a seat. */
        fun bufferScale(passenger: Boolean): Float = if (passenger) NAVIGATOR_BUFFER_SCALE else 1f
    }
}
