package com.pacenote.rally.gl

import android.content.Context
import android.opengl.GLSurfaceView
import android.view.View
import com.pacenote.core.game.RunView
import com.pacenote.core.sim.EventType
import com.pacenote.core.sim.GameEvent
import com.pacenote.rally.game.WorldLayer
import com.pacenote.render.CameraMode
import com.pacenote.render.FrameState
import com.pacenote.render.World
import com.pacenote.render.WorldRenderer
import java.util.concurrent.Executors
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * The 3D stage on a real phone. The game thread copies the run into a [FrameState] once a
 * frame and asks for one draw; the GL thread draws the latest copy. The stage's world is built
 * once per run on a background thread, so neither the game nor the GL thread stalls on it.
 */
class WorldView(context: Context, quality: Float, paint: Int) : WorldLayer {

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
    @Volatile private var mode = CameraMode.CHASE

    // The world being built, and the last one finished, for which run. Under [lock].
    private var buildingFor: RunView? = null
    private var preparedFor: RunView? = null
    private var prepared: World? = null
    // Set on the GL thread once the world of that run has been drawn.
    @Volatile private var onScreen: RunView? = null
    private val builder = Executors.newSingleThreadExecutor { r ->
        Thread(r, "world-builder").apply { isDaemon = true; priority = Thread.NORM_PRIORITY }
    }

    override val view: View get() = surface

    override var camera: Int
        get() = mode.ordinal
        set(value) {
            // A renderer without the asked-for camera shows the chase camera instead.
            mode = CameraMode.entries.getOrElse(value) { CameraMode.CHASE }
        }

    init {
        surface.setEGLContextClientVersion(3)
        surface.setEGLConfigChooser(8, 8, 8, 8, 24, 0)
        surface.preserveEGLContextOnPause = true
        surface.setRenderer(Draw())
        surface.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
    }

    override fun ready(run: RunView): Boolean = onScreen === run

    override fun show(run: RunView, dt: Float) {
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

    override fun resume() = surface.onResume()

    private inner class Draw : GLSurfaceView.Renderer {
        override fun onSurfaceCreated(unused: GL10?, config: EGLConfig?) {
            renderer.onSurfaceCreated()
            // A lost context loses the world's buffers with it: build them again.
            builtFor = null
        }

        override fun onSurfaceChanged(unused: GL10?, width: Int, height: Int) = renderer.onResize(width, height)

        override fun onDrawFrame(unused: GL10?) {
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
            if (run !== builtFor) {
                renderer.setRun(run, world)
                builtFor = run
            }
            onScreen = run
            renderer.cameraMode = mode
            if (kick > 0f) renderer.shake(kick)
            renderer.draw(drawing, dt.coerceAtMost(0.1f))
        }
    }
}
