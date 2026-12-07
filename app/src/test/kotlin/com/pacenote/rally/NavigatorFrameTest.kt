package com.pacenote.rally

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.KeyEvent
import com.pacenote.core.game.DriverInput
import com.pacenote.core.game.Phase
import com.pacenote.core.game.StageRun
import com.pacenote.core.net.LocalLink
import com.pacenote.core.session.Session
import com.pacenote.rally.game.GameView
import com.pacenote.rally.gl.WorldView
import com.pacenote.render.Gl
import com.pacenote.render.WorldRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

/**
 * What a frame costs the navigator's phone: the tablet and switches drawn over the 3D view
 * every frame, and how that view is drawn from the passenger seat.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NavigatorFrameTest {

    private val context = RuntimeEnvironment.getApplication()
    private val frame = 1f / 60f

    /** Bytes this thread has allocated so far, from the JVM running the test. */
    private val threads = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null)
    private val allocatedBytes = Class.forName("com.sun.management.ThreadMXBean").getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
    private fun allocated(): Long = allocatedBytes.invoke(threads, Thread.currentThread().id) as Long

    @Test
    fun `drawing the navigator's phone builds nothing new frame after frame`() {
        for (stage in 0..2) {
            val ends = LocalLink.pair()
            val driver = Session.host(ends.first, "Ada") { 11L }
            val navigator = Session.client(ends.second, "Bo")
            repeat(6) { driver.update(frame, DriverInput()); navigator.update(frame, DriverInput()) }
            driver.selectStage(stage)
            navigator.setReady(true)
            repeat(6) { driver.update(frame, DriverInput()); navigator.update(frame, DriverInput()) }
            driver.start()
            val view = GameView(context)
            view.session = navigator
            view.worldBehind = true
            Screens.size(view, 2400, 1080)
            val real = driver.run as StageRun
            // The navigator holds the tablet; nothing has knocked it out of their hands.
            view.onKeyDown(KeyEvent.KEYCODE_G, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_G))
            val canvas = Canvas(Bitmap.createBitmap(2400, 1080, Bitmap.Config.ARGB_8888))
            fun frame() {
                if (real.tabletDown || real.clutter > 0) real.mess(tablet = false, clutter = 0)
                driver.update(frame, DriverInput(throttle = real.phase == Phase.RUNNING && real.speed < 14f))
                view.advance(frame)
                view.draw(canvas)
            }
            // Through the countdown and off, so the clock, the speed and the map are all moving.
            repeat(60 * 7) { frame() }
            assertEquals(Phase.RUNNING, real.phase)
            assertFalse(navigator.run!!.tabletDown)

            val frames = 300
            var drawing = 0L
            repeat(frames) {
                driver.update(frame, DriverInput(throttle = real.phase == Phase.RUNNING && real.speed < 14f))
                view.advance(frame)
                val before = allocated()
                view.draw(canvas)
                drawing += allocated() - before
            }
            // Before: about 4 to 9 kB a frame (the clock, speed, damage, ring and percentage
            // strings formatted afresh, the road's edges worked out again). A little is left
            // for the test's own canvas.
            val perFrame = drawing / frames
            println("NAVIGATOR stage ${stage + 1}: $perFrame bytes allocated per frame drawn")
            assertTrue("stage ${stage + 1}: $perFrame bytes allocated per frame drawn", perFrame < 400)
        }
    }

    @Test
    fun `the view from the passenger seat leaves out the post pass and draws fewer pixels`() {
        val renderer = WorldRenderer(noGl())
        renderer.quality = 1f
        WorldView.seatLook(renderer, passenger = true)
        assertEquals(false, renderer.postProcess)
        // The shadow map is kept: the cabin's roof shades the passenger.
        assertNull(renderer.sunShadows)
        assertTrue(WorldView.bufferScale(passenger = true) < 0.8f)

        // The driver's seat keeps the full look the quality allows.
        WorldView.seatLook(renderer, passenger = false)
        assertNull(renderer.sunShadows)
        assertNull(renderer.postProcess)
        assertEquals(1f, WorldView.bufferScale(passenger = false))
    }

    /** A [Gl] that does nothing: enough to hold a renderer's settings without a GL context. */
    private fun noGl(): Gl = java.lang.reflect.Proxy.newProxyInstance(Gl::class.java.classLoader, arrayOf(Gl::class.java)) { _, method, _ ->
        when (method.returnType) {
            Int::class.javaPrimitiveType -> 0
            Boolean::class.javaPrimitiveType -> false
            Float::class.javaPrimitiveType -> 0f
            String::class.java -> ""
            else -> null
        }
    } as Gl
}
