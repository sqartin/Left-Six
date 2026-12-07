package com.pacenote.rally.ui

import android.app.ActivityManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.pacenote.core.game.TimeOfDay
import com.pacenote.core.game.Weather
import com.pacenote.rally.MainActivity
import com.pacenote.rally.game.WorldLayer
import com.pacenote.rally.gl.WorldView
import kotlin.random.Random

/**
 * What stands behind every screen outside a stage: the player's car parked on a stage, in 3D,
 * with the camera circling it. One for the whole app, so moving between the menu, the garage and
 * the stage screen never rebuilds it; a screen only says what should be on it, and a change
 * waits [SETTLE_MS] for the player to stop changing things before the scene is rebuilt.
 *
 * Without 3D (graphics turned down, no OpenGL ES 3, tests) a painted still of the same light
 * and weather stands in; the same still covers the 3D view until its first frame is drawn, so
 * there is never a dark gap.
 */
class Backdrop(private val activity: MainActivity) {
    val view = FrameLayout(activity)
    private val still = Still(activity)
    private val cover = Still(activity)
    private var world: WorldLayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var wanted: Scene? = null
    private var sent: Scene? = null
    private var intro = true
    private var resumed = true

    /** What is on the backdrop: which stage, car and paint, in what light and weather. */
    data class Scene(val stage: Int, val car: Int, val paint: Int, val time: TimeOfDay, val weather: Weather)

    /** The scene asked for last. */
    val scene: Scene? get() = wanted

    private val send = Runnable { push() }

    init {
        val match = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        view.addView(still, match)
        view.addView(cover, match)
        cover.visibility = View.GONE
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    /** True while a live 3D scene is behind the screens. */
    val live: Boolean get() = world != null

    /**
     * Asks for this scene. The still changes at once; the 3D scene follows straight away the
     * first time and [SETTLE_MS] after the last change otherwise.
     */
    fun show(stage: Int, car: Int, paint: Int, time: TimeOfDay = TimeOfDay.DUSK, weather: Weather = Weather.CLEAR) {
        val key = Scene(stage, car, paint, time, weather)
        still.set(time, weather)
        cover.set(time, weather)
        if (key == wanted) return
        val first = wanted == null || sent == null
        wanted = key
        handler.removeCallbacks(send)
        if (first) push() else handler.postDelayed(send, SETTLE_MS)
    }

    /** Puts the backdrop in [root], under everything, making the 3D view if it is wanted. */
    fun attach(root: ViewGroup) {
        if (view.parent !== root) {
            (view.parent as? ViewGroup)?.removeView(view)
            root.addView(view, 0, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        if (activity.prefs.reducedGraphics) release()
        else if (world == null) {
            world = make(activity)?.also { w ->
                view.addView(w.view, 1, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                cover.alpha = 1f
                cover.visibility = View.VISIBLE
                intro = animationsOn(activity)
                sent = null
                if (!resumed) w.pause()
            }
            if (world != null && wanted != null) push()
        }
        if (resumed) world?.resume()
    }

    /** Out of the way for a stage: the 3D view and its scene are let go, the still stays. */
    fun detach() {
        handler.removeCallbacks(send)
        release()
        (view.parent as? ViewGroup)?.removeView(view)
    }

    private fun release() {
        val w = world ?: return
        world = null
        sent = null
        w.stopShowcase()
        w.pause()
        (w as? WorldView)?.dispose()
        view.removeView(w.view)
        cover.visibility = View.GONE
    }

    private fun push() {
        val key = wanted ?: return
        val w = world ?: return
        if (key == sent) return
        w.showcase(key.stage, key.car, key.paint, key.time, key.weather, intro)
        intro = false
        sent = key
    }

    /** Once a frame: the still over the 3D view fades out when the 3D view has something to show. */
    fun frame() {
        if (cover.visibility != View.VISIBLE) return
        val w = world as? WorldView ?: return
        if (!w.showcaseDrawn) return
        if (!animationsOn(activity)) {
            cover.visibility = View.GONE
        } else if (cover.tag == null) {
            cover.tag = FADING
            cover.animate().alpha(0f).setDuration(FADE_MS).withEndAction {
                cover.visibility = View.GONE
                cover.tag = null
            }.start()
        }
    }

    fun pause() {
        resumed = false
        world?.pause()
    }

    fun resume() {
        resumed = true
        if (view.parent != null) world?.resume()
    }

    /** For a test: a picture in place of the 3D view. */
    fun cover(picture: View) {
        view.addView(picture, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    companion object {
        /** How long the scene waits after the last change before it is rebuilt. */
        const val SETTLE_MS = 400L
        private const val FADE_MS = 450L
        private const val FADING = "fading"

        /** The 3D showcase, unless graphics are turned down, the phone has no OpenGL ES 3, or it cannot be made. */
        private fun make(activity: MainActivity): WorldLayer? {
            if (activity.prefs.reducedGraphics) return null
            val factory = MainActivity.worldFactory ?: return null
            val gl = activity.getSystemService(ActivityManager::class.java)?.deviceConfigurationInfo?.reqGlEsVersion ?: 0
            if (gl < 0x30000) return null
            return try {
                factory(activity)
            } catch (_: RuntimeException) {
                null
            }
        }

        /** Whether the phone allows animations (Settings, Accessibility, Remove animations). */
        fun animationsOn(c: Context): Boolean =
            Settings.Global.getFloat(c.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }

    /**
     * A painted still of a stage road running off to the horizon on the right, in the light and
     * weather asked for: the 3D scene's stand-in, and its cover while it builds.
     */
    private class Still(c: Context) : View(c) {
        private var time = TimeOfDay.DUSK
        private var weather = Weather.CLEAR
        private val sky = Paint()
        private val glow = Paint()
        private val ground = Paint()
        private val hills = Paint(Paint.ANTI_ALIAS_FLAG)
        private val road = Paint(Paint.ANTI_ALIAS_FLAG)
        private val verge = Paint(Paint.ANTI_ALIAS_FLAG)
        private val haze = Paint()
        private val drops = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()

        fun set(time: TimeOfDay, weather: Weather) {
            if (time == this.time && weather == this.weather) return
            this.time = time
            this.weather = weather
            shade(width, height)
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = shade(w, h)

        private fun shade(w: Int, h: Int) {
            if (w == 0 || h == 0) return
            val horizon = h * HORIZON
            val wet = weather == Weather.RAIN || weather == Weather.FOG
            val skyColours = when (time) {
                TimeOfDay.DAY -> if (wet) intArrayOf(0xFF4A5562.toInt(), 0xFF76818C.toInt(), 0xFFA3ABB2.toInt()) else intArrayOf(0xFF3E6A97.toInt(), 0xFF84A6C2.toInt(), 0xFFD5DCD6.toInt())
                TimeOfDay.DUSK -> if (wet) intArrayOf(0xFF2A2630.toInt(), 0xFF4E4040.toInt(), 0xFF8A6450.toInt()) else intArrayOf(0xFF2B2230.toInt(), 0xFF6B4535.toInt(), 0xFFC07A45.toInt())
                TimeOfDay.NIGHT -> intArrayOf(0xFF05080F.toInt(), 0xFF0C1422.toInt(), 0xFF1C283A.toInt())
            }
            sky.shader = LinearGradient(0f, 0f, 0f, horizon, skyColours, floatArrayOf(0f, 0.62f, 1f), Shader.TileMode.CLAMP)
            val (gx, gy, glowColour) = when (time) {
                TimeOfDay.DAY -> Triple(w * 0.78f, horizon * 0.35f, 0x66FFF6D8)
                TimeOfDay.DUSK -> Triple(w * 0.70f, horizon, 0x99F3B562.toInt())
                TimeOfDay.NIGHT -> Triple(w * 0.80f, horizon * 0.30f, 0x44A9C4FF)
            }
            glow.shader = RadialGradient(gx, gy, maxOf(w, h) * (if (time == TimeOfDay.NIGHT) 0.22f else 0.45f), intArrayOf(glowColour, glowColour and 0x00FFFFFF), null, Shader.TileMode.CLAMP)
            hills.color = when (time) {
                TimeOfDay.DAY -> 0xFF5D7466.toInt()
                TimeOfDay.DUSK -> 0xFF3A2A2C.toInt()
                TimeOfDay.NIGHT -> 0xFF0A111B.toInt()
            }
            val groundColours = when (time) {
                TimeOfDay.DAY -> intArrayOf(0xFF6C8150.toInt(), 0xFF3B4A2E.toInt(), 0xFF1E2619.toInt())
                TimeOfDay.DUSK -> intArrayOf(0xFF5A3C2E.toInt(), 0xFF231D1F.toInt(), 0xFF12161B.toInt())
                TimeOfDay.NIGHT -> intArrayOf(0xFF141B24.toInt(), 0xFF0C1117.toInt(), 0xFF080B0F.toInt())
            }
            ground.shader = LinearGradient(0f, horizon, 0f, h.toFloat(), if (weather == Weather.SNOW) intArrayOf(0xFFB9C2C8.toInt(), 0xFF6F7880.toInt(), 0xFF2A3036.toInt()) else groundColours, null, Shader.TileMode.CLAMP)
            road.shader = LinearGradient(
                0f, horizon, 0f, h.toFloat(),
                when (time) {
                    TimeOfDay.DAY -> intArrayOf(0xFFA48D6C.toInt(), 0xFF6E5C47.toInt())
                    TimeOfDay.DUSK -> intArrayOf(0xFFB0805A.toInt(), 0xFF3A2C27.toInt())
                    TimeOfDay.NIGHT -> intArrayOf(0xFF2A3340.toInt(), 0xFF131820.toInt())
                },
                null, Shader.TileMode.CLAMP,
            )
            verge.color = 0x33000000
            haze.shader = LinearGradient(
                0f, horizon - h * 0.25f, 0f, horizon + h * 0.2f,
                intArrayOf(0x00C9CED6, if (weather == Weather.FOG) 0xCCC9CED6.toInt() else 0x33C9CED6, 0x00C9CED6),
                null, Shader.TileMode.CLAMP,
            )
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val horizon = h * HORIZON
            canvas.drawRect(0f, 0f, w, horizon, sky)
            canvas.drawRect(0f, 0f, w, horizon + 1f, glow)
            // Far hills, a low ragged line.
            path.reset()
            path.moveTo(0f, horizon)
            val rnd = Random(7)
            var x = 0f
            path.lineTo(0f, horizon - h * 0.05f)
            while (x < w) {
                x += w * (0.06f + rnd.nextFloat() * 0.08f)
                path.lineTo(x, horizon - h * (0.02f + rnd.nextFloat() * 0.07f))
            }
            path.lineTo(w, horizon)
            path.close()
            canvas.drawPath(path, hills)
            canvas.drawRect(0f, horizon, w, h, ground)
            // The road, off to a vanishing point right of centre, clear of the words on the left.
            val vx = w * 0.70f
            path.reset()
            path.moveTo(vx - w * 0.006f, horizon)
            path.lineTo(vx + w * 0.006f, horizon)
            path.lineTo(w * 1.10f, h)
            path.lineTo(w * 0.38f, h)
            path.close()
            canvas.drawPath(path, road)
            path.reset()
            path.moveTo(vx - w * 0.006f, horizon)
            path.lineTo(w * 0.38f, h)
            path.lineTo(w * 0.33f, h)
            path.close()
            canvas.drawPath(path, verge)
            canvas.drawRect(0f, horizon - h * 0.25f, w, horizon + h * 0.2f, haze)
            when (weather) {
                Weather.RAIN -> {
                    drops.color = 0x40D8E2EA
                    drops.strokeWidth = h * 0.003f
                    val r = Random(3)
                    repeat(140) {
                        val px = r.nextFloat() * w
                        val py = r.nextFloat() * h
                        canvas.drawLine(px, py, px - h * 0.02f, py + h * 0.07f, drops)
                    }
                }
                Weather.SNOW -> {
                    drops.color = 0xCCF3F6F8.toInt()
                    val r = Random(5)
                    repeat(160) {
                        canvas.drawCircle(r.nextFloat() * w, r.nextFloat() * h, h * (0.002f + r.nextFloat() * 0.004f), drops)
                    }
                }
                Weather.FOG -> {
                    drops.color = 0x55B9C0C6
                    canvas.drawRect(0f, 0f, w, h, drops)
                }
                Weather.CLEAR -> Unit
            }
        }

        private companion object {
            const val HORIZON = 0.56f
        }
    }
}
