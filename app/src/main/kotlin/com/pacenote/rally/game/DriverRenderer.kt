package com.pacenote.rally.game

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import com.pacenote.core.game.Light
import com.pacenote.core.game.Phase
import com.pacenote.core.game.RunView
import com.pacenote.core.sim.EventType
import com.pacenote.core.sim.GameEvent
import com.pacenote.core.track.Hazard
import com.pacenote.core.track.HazardType
import com.pacenote.core.track.Track
import com.pacenote.core.view.RoadCamera
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The driver's windscreen: the road in perspective as far as the light reaches, what is standing
 * on it, the car, and the jolt when the car hits something. It only reads a [RunView]; nothing
 * here feeds back into the simulation.
 */
class DriverRenderer {

    private val camera = RoadCamera()

    /** Ground polygons tile edge to edge, so they are drawn without anti-aliasing to avoid seams. */
    private val ground = Paint().apply { style = Paint.Style.FILL }
    private val solid = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val backdrop = Paint()
    private val path = Path()
    private val box = RectF()

    // Each visible centreline sample, in camera space: where its centre is, and where one metre
    // to its right is relative to that. Any point across the road is then a multiply-add away.
    private var depthC = FloatArray(0)
    private var acrossC = FloatArray(0)
    private var depthR = FloatArray(0)
    private var acrossR = FloatArray(0)
    private var halfW = FloatArray(0)
    private var first = 0
    private var count = 0

    private val clipD = FloatArray(4)
    private val clipA = FloatArray(4)
    private val outD = FloatArray(8)
    private val outA = FloatArray(8)
    private val visible = IntArray(48)

    private var skyShader: Shader? = null
    private var groundShader: Shader? = null
    private var shaderKey = 0L

    // Presentation-only state.
    private var shake = 0f
    private var flash = 0f
    private var clock = 0f
    private var seed = 1
    private val dustX = FloatArray(DUST)
    private val dustY = FloatArray(DUST)
    private val dustVx = FloatArray(DUST)
    private val dustVy = FloatArray(DUST)
    private val dustAge = FloatArray(DUST) { 1f }
    private var dustNext = 0
    private var dustDebt = 0f

    fun onEvent(event: GameEvent) {
        when (event.type) {
            EventType.IMPACT -> {
                shake = max(shake, 0.45f + 0.75f * event.value)
                flash = 1f
            }
            EventType.SCRAPE -> shake = max(shake, 0.2f)
            else -> Unit
        }
    }

    fun draw(canvas: Canvas, area: RectF, run: RunView, dt: Float) {
        clock += dt
        val unit = area.height() / 36f
        val scene = Scene.of(run.stage.light)
        val moving = !run.paused && run.phase != Phase.COUNTDOWN

        canvas.save()
        canvas.clipRect(area)

        // Shake rides on top of rough ground rumble while the car is off the road.
        val rumble = if (run.offroad && moving) min(1f, run.speed / 20f) * 0.12f else 0f
        val jolt = (shake + rumble) * unit
        if (jolt > 0.01f) canvas.translate(noise() * jolt, noise() * jolt * 0.7f)
        if (!run.paused) {
            shake *= max(0f, 1f - dt * 7f)
            flash = max(0f, flash - dt * 3f)
        }

        camera.setViewport(area.left, area.top, area.width(), area.height())
        camera.follow(run.track, run.carS, run.carLat)

        drawBackdrop(canvas, area, scene, run.stage.light)
        project(run)
        drawGround(canvas, run, scene)
        drawWater(canvas, run, scene)
        drawStanding(canvas, run, scene, unit, dt, moving)
        if (run.flareLeft > 0f) drawFlare(canvas, run, unit)

        canvas.restore()

        if (flash > 0f) {
            outline.color = Ink.alpha(Ink.RED, flash * 0.75f)
            outline.strokeWidth = unit * 2.4f
            canvas.drawRect(area, outline)
        }
    }

    // --- backdrop ---------------------------------------------------------------------------

    private fun drawBackdrop(canvas: Canvas, area: RectF, scene: Scene, light: Light) {
        val key = area.top.toRawBits().toLong() * 31L + area.height().toRawBits() * 7L + light.ordinal
        if (key != shaderKey) {
            shaderKey = key
            val horizon = camera.horizonY
            skyShader = LinearGradient(0f, area.top, 0f, horizon, scene.skyTop, scene.haze, Shader.TileMode.CLAMP)
            groundShader = LinearGradient(
                0f, horizon, 0f, horizon + (area.bottom - horizon) * 0.45f,
                scene.haze, scene.ground, Shader.TileMode.CLAMP,
            )
        }
        // Drawn oversized so a shake never shows bare canvas at the edges.
        val pad = area.height() * 0.1f
        backdrop.shader = skyShader
        canvas.drawRect(area.left - pad, area.top - pad, area.right + pad, camera.horizonY, backdrop)
        backdrop.shader = groundShader
        canvas.drawRect(area.left - pad, camera.horizonY, area.right + pad, area.bottom + pad, backdrop)
    }

    // --- road -------------------------------------------------------------------------------

    private fun project(run: RunView) {
        val track = run.track
        val step = Track.STEP
        first = max(0, floor((run.carS - camera.back - 8f) / step).toInt())
        val last = min(track.sampleCount - 1, ceil((run.carS + run.stage.visibility) / step).toInt())
        count = max(0, last - first + 1)
        if (depthC.size < count) {
            depthC = FloatArray(count + 16)
            acrossC = FloatArray(count + 16)
            depthR = FloatArray(count + 16)
            acrossR = FloatArray(count + 16)
            halfW = FloatArray(count + 16)
        }
        for (k in 0 until count) {
            val s = (first + k) * step
            val cx = track.centerX(s)
            val cy = track.centerY(s)
            val d = camera.depth(cx, cy)
            val a = camera.across(cx, cy)
            val rx = track.worldX(s, 1f)
            val ry = track.worldY(s, 1f)
            depthC[k] = d
            acrossC[k] = a
            depthR[k] = camera.depth(rx, ry) - d
            acrossR[k] = camera.across(rx, ry) - a
            halfW[k] = track.halfWidthAt(s)
        }
    }

    /** 0 near the car, rising to 1 where the light gives out. */
    private fun fade(run: RunView, s: Float): Float {
        val t = ((s - run.carS) / run.stage.visibility - FADE_START) / (1f - FADE_START)
        val k = t.coerceIn(0f, 1f)
        return k * k * (3f - 2f * k)
    }

    private fun drawGround(canvas: Canvas, run: RunView, scene: Scene) {
        val track = run.track
        for (k in count - 2 downTo 0) {
            val index = first + k
            val s = index * Track.STEP
            val f = fade(run, s)
            val h0 = halfW[k]
            val h1 = halfW[k + 1]
            val outer0 = h0 + Track.SHOULDER
            val outer1 = h1 + Track.SHOULDER

            strip(canvas, k, -outer0, outer0, -outer1, outer1, Ink.mix(scene.verge, scene.haze, f))
            val surface = if (index / 4 % 2 == 0) scene.road else scene.roadBand
            strip(canvas, k, -h0, h0, -h1, h1, Ink.mix(surface, scene.haze, f))

            val paint = Ink.mix(scene.line, scene.haze, f)
            strip(canvas, k, -h0 + 0.25f, -h0 + 0.5f, -h1 + 0.25f, -h1 + 0.5f, paint)
            strip(canvas, k, h0 - 0.5f, h0 - 0.25f, h1 - 0.5f, h1 - 0.25f, paint)

            val inFork = track.forkAt(s) != null
            if (inFork) {
                val m = Track.MEDIAN_HALF_WIDTH
                strip(canvas, k, -m, m, -m, m, Ink.mix(scene.verge, scene.haze, f))
            } else if (index / 3 % 2 == 0 && s > run.carS + 2f) {
                strip(canvas, k, -0.09f, 0.09f, -0.09f, 0.09f, Ink.mix(scene.line, scene.haze, 0.35f + f * 0.65f))
            }
        }
    }

    /** One slice of ground between sample [k] and the next, from lateral l0..l1 to m0..m1. */
    private fun strip(canvas: Canvas, k: Int, l0: Float, l1: Float, m0: Float, m1: Float, color: Int) {
        clipD[0] = depthC[k] + l0 * depthR[k]; clipA[0] = acrossC[k] + l0 * acrossR[k]
        clipD[1] = depthC[k] + l1 * depthR[k]; clipA[1] = acrossC[k] + l1 * acrossR[k]
        clipD[2] = depthC[k + 1] + m1 * depthR[k + 1]; clipA[2] = acrossC[k + 1] + m1 * acrossR[k + 1]
        clipD[3] = depthC[k + 1] + m0 * depthR[k + 1]; clipA[3] = acrossC[k + 1] + m0 * acrossR[k + 1]
        fillClipped(canvas, color)
    }

    /** Clips the quad in clipD/clipA against the near plane and fills what is left. */
    private fun fillClipped(canvas: Canvas, color: Int) {
        val near = camera.near
        var n = 0
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            val di = clipD[i]
            val dj = clipD[j]
            if (di >= near) {
                outD[n] = di; outA[n] = clipA[i]; n++
            }
            if ((di >= near) != (dj >= near)) {
                val t = (near - di) / (dj - di)
                outD[n] = near; outA[n] = clipA[i] + (clipA[j] - clipA[i]) * t; n++
            }
        }
        if (n < 3) return
        path.rewind()
        for (i in 0 until n) {
            val x = camera.screenX(outA[i], outD[i])
            val y = camera.screenY(outD[i])
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        ground.color = color
        canvas.drawPath(path, ground)
    }

    private fun drawWater(canvas: Canvas, run: RunView, scene: Scene) {
        val track = run.track
        val from = first * Track.STEP
        val to = (first + count - 1) * Track.STEP
        for (h in track.hazards) {
            if (h.startS > to) break
            if (h.type != HazardType.WATER || h.endS < from) continue
            val a = max(h.startS, from)
            val b = min(h.endS, to)
            if (b <= a) continue
            val w = h.halfWidth - 0.6f
            point(0, track, a, -w); point(1, track, a, w); point(2, track, b, w); point(3, track, b, -w)
            fillClipped(canvas, Ink.mix(Ink.WATER, scene.haze, fade(run, (a + b) / 2f)))
        }
    }

    private fun point(i: Int, track: Track, s: Float, lat: Float) {
        val x = track.worldX(s, lat)
        val y = track.worldY(s, lat)
        clipD[i] = camera.depth(x, y)
        clipA[i] = camera.across(x, y)
    }

    // --- things standing on the ground, far to near -------------------------------------------

    private fun drawStanding(canvas: Canvas, run: RunView, scene: Scene, unit: Float, dt: Float, moving: Boolean) {
        val track = run.track
        val hazards = track.hazards
        val from = first * Track.STEP
        val to = (first + count - 1) * Track.STEP

        var seen = 0
        for (h in hazards) {
            if (h.startS > to) break
            if (h.type != HazardType.WATER && h.s >= from && seen < visible.size) visible[seen++] = h.id
        }
        var cursor = seen - 1
        var carDrawn = false

        for (k in count - 1 downTo 0) {
            val index = first + k
            val s = index * Track.STEP
            if (!carDrawn && s < run.carS) {
                drawCar(canvas, run, unit, dt, moving)
                carDrawn = true
            }
            val f = fade(run, s)
            drawTrees(canvas, track, index, s, halfW[k], Ink.mix(scene.tree, scene.haze, f))
            if (index % 10 == 0) {
                drawPost(canvas, track, s, -(halfW[k] + 0.7f), Ink.AMBER, scene, f)
                drawPost(canvas, track, s, halfW[k] + 0.7f, Ink.HEADLAMP, scene, f)
            }
            if (k < count - 1 && track.forkAt(s) != null) {
                val rail = Ink.mix(0xFF9C968A.toInt(), scene.haze, f)
                board(canvas, track, s, 0f, s + Track.STEP, 0f, 0.3f, 0.62f, rail)
                if (index % 3 == 0) board(canvas, track, s, -0.12f, s, 0.12f, 0f, 0.62f, rail)
            }
            for (i in track.checkpoints.indices) {
                val cp = track.checkpoints[i].s
                if (cp >= s && cp < s + Track.STEP) drawArch(canvas, track, cp, scene, f, finish = false)
            }
            if (track.finishS >= s && track.finishS < s + Track.STEP) drawArch(canvas, track, track.finishS, scene, f, finish = true)

            while (cursor >= 0 && hazards[visible[cursor]].s >= s) {
                val h = hazards[visible[cursor--]]
                drawHazard(canvas, track, h, run.isHazardHit(h.id), scene, fade(run, h.s))
            }
        }
        if (!carDrawn) drawCar(canvas, run, unit, dt, moving)
    }

    private fun drawTrees(canvas: Canvas, track: Track, index: Int, s: Float, halfWidth: Float, color: Int) {
        if (index % 4 != 0) return
        val h = index * -1640531535
        for (side in -1..1 step 2) {
            val bits = if (side < 0) h ushr 3 else h ushr 13
            if (bits and 3 == 0) continue
            val lat = side * (halfWidth + Track.SHOULDER + 2.5f + (bits ushr 2 and 7))
            val height = 6.5f + (bits ushr 5 and 7) * 0.9f
            val x = track.worldX(s, lat)
            val y = track.worldY(s, lat)
            val d = camera.depth(x, y)
            if (d < camera.near * 3f) continue
            val sx = camera.screenX(camera.across(x, y), d)
            val half = camera.scaleAt(d) * height * 0.2f
            val base = camera.screenY(d)
            path.rewind()
            path.moveTo(sx - half, base)
            path.lineTo(sx, camera.screenY(d, height))
            path.lineTo(sx + half, base)
            path.close()
            solid.color = color
            canvas.drawPath(path, solid)
        }
    }

    /** A marker post with a reflector, which stays readable a little deeper into the murk. */
    private fun drawPost(canvas: Canvas, track: Track, s: Float, lat: Float, reflector: Int, scene: Scene, f: Float) {
        val x = track.worldX(s, lat)
        val y = track.worldY(s, lat)
        val d = camera.depth(x, y)
        if (d < camera.near) return
        val sx = camera.screenX(camera.across(x, y), d)
        val scale = camera.scaleAt(d)
        val w = max(1f, scale * 0.07f)
        solid.color = Ink.mix(0xFF59616B.toInt(), scene.haze, f)
        canvas.drawRect(sx - w, camera.screenY(d, 0.95f), sx + w, camera.screenY(d), solid)
        solid.color = Ink.mix(reflector, scene.haze, f * 0.55f)
        val r = max(1.2f, scale * 0.1f)
        canvas.drawRect(sx - r, camera.screenY(d, 0.95f) - r, sx + r, camera.screenY(d, 0.95f) + r, solid)
    }

    /** A flat upright panel between two points on the ground, from height h0 to h1. */
    private fun board(
        canvas: Canvas, track: Track,
        sA: Float, latA: Float, sB: Float, latB: Float,
        h0: Float, h1: Float, color: Int,
    ) {
        val ax = track.worldX(sA, latA); val ay = track.worldY(sA, latA)
        val bx = track.worldX(sB, latB); val by = track.worldY(sB, latB)
        val dA = camera.depth(ax, ay)
        val dB = camera.depth(bx, by)
        if (dA < camera.near || dB < camera.near) return
        val xA = camera.screenX(camera.across(ax, ay), dA)
        val xB = camera.screenX(camera.across(bx, by), dB)
        path.rewind()
        path.moveTo(xA, camera.screenY(dA, h0))
        path.lineTo(xB, camera.screenY(dB, h0))
        path.lineTo(xB, camera.screenY(dB, h1))
        path.lineTo(xA, camera.screenY(dA, h1))
        path.close()
        solid.color = color
        canvas.drawPath(path, solid)
    }

    /** A board painted in alternating blocks, the way road barriers are. */
    private fun stripedBoard(
        canvas: Canvas, track: Track, s: Float, from: Float, to: Float,
        h0: Float, h1: Float, a: Int, b: Int,
    ) {
        val blocks = max(2, ((to - from) / 0.9f).toInt())
        val w = (to - from) / blocks
        for (i in 0 until blocks) {
            board(canvas, track, s, from + i * w, s, from + (i + 1) * w, h0, h1, if (i % 2 == 0) a else b)
        }
    }

    private fun drawArch(canvas: Canvas, track: Track, s: Float, scene: Scene, f: Float, finish: Boolean) {
        val w = track.halfWidthAt(s) + 0.8f
        val pole = Ink.mix(0xFF8A8478.toInt(), scene.haze, f)
        board(canvas, track, s, -w - 0.12f, s, -w + 0.12f, 0f, 4.2f, pole)
        board(canvas, track, s, w - 0.12f, s, w + 0.12f, 0f, 4.2f, pole)
        if (finish) {
            stripedBoard(canvas, track, s, -w, w, 3.5f, 4.2f, Ink.mix(Ink.HEADLAMP, scene.haze, f), Ink.mix(Ink.ASPHALT, scene.haze, f))
        } else {
            board(canvas, track, s, -w, s, w, 3.6f, 4.2f, Ink.mix(Ink.AMBER, scene.haze, f))
        }
    }

    private fun drawHazard(canvas: Canvas, track: Track, h: Hazard, hit: Boolean, scene: Scene, f: Float) {
        val from = h.lat - h.halfWidth
        val to = h.lat + h.halfWidth
        when (h.type) {
            HazardType.ROCK -> drawRock(canvas, track, h, hit, scene, f)
            HazardType.LOG -> {
                // A broken log is a low smear of splinters; a whole one stands knee high.
                val top = if (hit) 0.18f else 0.75f
                board(canvas, track, h.s, from, h.s, to, 0f, top, Ink.mix(Ink.WOOD, scene.haze, f))
                if (!hit) board(canvas, track, h.s, from, h.s, to, 0.55f, 0.75f, Ink.mix(0xFFA07C55.toInt(), scene.haze, f))
            }
            HazardType.BARRIER -> if (hit) {
                board(canvas, track, h.s, from, h.s, to, 0f, 0.15f, Ink.mix(Ink.DUST, scene.haze, f))
            } else {
                stripedBoard(canvas, track, h.s, from, to, 0.35f, 1.15f, Ink.mix(Ink.AMBER, scene.haze, f), Ink.mix(Ink.ASPHALT, scene.haze, f))
            }
            HazardType.ROADBLOCK -> if (hit) {
                board(canvas, track, h.s, from, h.s, to, 0f, 0.2f, Ink.mix(Ink.DUST, scene.haze, f))
            } else {
                stripedBoard(canvas, track, h.s, from, to, 0.3f, 1.5f, Ink.mix(Ink.RED, scene.haze, f), Ink.mix(Ink.HEADLAMP, scene.haze, f))
            }
            HazardType.WATER -> Unit
        }
    }

    private fun drawRock(canvas: Canvas, track: Track, h: Hazard, hit: Boolean, scene: Scene, f: Float) {
        val x = track.worldX(h.s, h.lat)
        val y = track.worldY(h.s, h.lat)
        val d = camera.depth(x, y)
        if (d < camera.near) return
        val sx = camera.screenX(camera.across(x, y), d)
        val base = camera.screenY(d)
        val m = camera.scaleAt(d)
        val w = h.halfWidth * m
        // Hit rocks are knocked flat and pale so they read as spent.
        val height = (if (hit) 0.35f else 1.15f) * m
        path.rewind()
        path.moveTo(sx - w, base)
        path.lineTo(sx - w * 0.75f, base - height * 0.7f)
        path.lineTo(sx - w * 0.15f, base - height)
        path.lineTo(sx + w * 0.6f, base - height * 0.8f)
        path.lineTo(sx + w, base)
        path.close()
        solid.color = Ink.mix(if (hit) Ink.RULE else Ink.ROCK, scene.haze, f)
        canvas.drawPath(path, solid)
        if (!hit) {
            path.rewind()
            path.moveTo(sx - w * 0.75f, base - height * 0.7f)
            path.lineTo(sx - w * 0.15f, base - height)
            path.lineTo(sx + w * 0.6f, base - height * 0.8f)
            path.lineTo(sx - w * 0.1f, base - height * 0.55f)
            path.close()
            solid.color = Ink.mix(0xFFA9B0B8.toInt(), scene.haze, f)
            canvas.drawPath(path, solid)
        }
    }

    // --- the navigator's flare ----------------------------------------------------------------

    /** Marks every solid hazard within range, through fog and darkness, while the flare burns. */
    private fun drawFlare(canvas: Canvas, run: RunView, unit: Float) {
        val track = run.track
        val pulse = 0.7f + 0.3f * sin(clock * 9f)
        for (h in track.hazards) {
            if (h.startS > run.carS + FLARE_RANGE) break
            if (!h.type.solid || h.s < run.carS + 4f || run.isHazardHit(h.id)) continue
            val x = track.worldX(h.s, h.lat)
            val y = track.worldY(h.s, h.lat)
            val d = camera.depth(x, y)
            if (d < camera.near * 4f) continue
            val sx = camera.screenX(camera.across(x, y), d)
            val foot = camera.screenY(d)
            val head = camera.screenY(d, 2.2f) - unit * 0.6f
            val r = (camera.scaleAt(d) * 0.9f).coerceIn(unit * 0.35f, unit * 1.1f)
            val color = if (h.type == HazardType.ROADBLOCK) Ink.RED else Ink.AMBER
            outline.color = Ink.alpha(color, 0.55f * pulse)
            outline.strokeWidth = max(1.5f, unit * 0.08f)
            canvas.drawLine(sx, foot, sx, head + r, outline)
            path.rewind()
            path.moveTo(sx, head - r)
            path.lineTo(sx + r, head)
            path.lineTo(sx, head + r)
            path.lineTo(sx - r, head)
            path.close()
            solid.color = Ink.alpha(color, pulse)
            canvas.drawPath(path, solid)
        }
    }

    // --- the car ------------------------------------------------------------------------------

    private fun drawCar(canvas: Canvas, run: RunView, unit: Float, dt: Float, moving: Boolean) {
        val m = camera.scaleAt(camera.back)
        val cx = camera.screenX(0f, camera.back)
        val floor = camera.screenY(camera.back)

        updateDust(run, cx, floor, m, dt, moving)
        drawDust(canvas, m)

        // Shadow.
        solid.color = Ink.alpha(0xFF000000.toInt(), 0.35f)
        box.set(cx - m * 1.05f, floor - m * 0.12f, cx + m * 1.05f, floor + m * 0.16f)
        canvas.drawOval(box, solid)

        canvas.save()
        // Lean into the steering, and hang the tail out when sliding.
        canvas.translate(run.steer * m * 0.12f, 0f)
        canvas.rotate(run.steer * (2.5f + 5f * run.slip), cx, floor)

        val half = m * 0.9f
        solid.color = 0xFF0A0C0F.toInt()
        canvas.drawRect(cx - half, floor - m * 0.62f, cx - half + m * 0.3f, floor, solid)
        canvas.drawRect(cx + half - m * 0.3f, floor - m * 0.62f, cx + half, floor, solid)

        // Body, darker lower valance, then the cabin.
        solid.color = 0xFFD8D0C2.toInt()
        canvas.drawRect(cx - half, floor - m * 0.98f, cx + half, floor - m * 0.3f, solid)
        solid.color = 0xFF262C33.toInt()
        canvas.drawRect(cx - half, floor - m * 0.42f, cx + half, floor - m * 0.24f, solid)
        path.rewind()
        path.moveTo(cx - half * 0.94f, floor - m * 0.98f)
        path.lineTo(cx - half * 0.7f, floor - m * 1.38f)
        path.lineTo(cx + half * 0.7f, floor - m * 1.38f)
        path.lineTo(cx + half * 0.94f, floor - m * 0.98f)
        path.close()
        solid.color = 0xFFBDB5A7.toInt()
        canvas.drawPath(path, solid)
        path.rewind()
        path.moveTo(cx - half * 0.8f, floor - m * 1.02f)
        path.lineTo(cx - half * 0.62f, floor - m * 1.31f)
        path.lineTo(cx + half * 0.62f, floor - m * 1.31f)
        path.lineTo(cx + half * 0.8f, floor - m * 1.02f)
        path.close()
        solid.color = 0xFF161B21.toInt()
        canvas.drawPath(path, solid)

        // Stripe in the one accent colour, so the car is the thing the eye finds first.
        solid.color = Ink.AMBER
        canvas.drawRect(cx - m * 0.09f, floor - m * 0.98f, cx + m * 0.09f, floor - m * 0.44f, solid)

        solid.color = if (run.braking) 0xFFFF6A4A.toInt() else 0xFF8E2C1F.toInt()
        canvas.drawRect(cx - half * 0.96f, floor - m * 0.9f, cx - half * 0.56f, floor - m * 0.72f, solid)
        canvas.drawRect(cx + half * 0.56f, floor - m * 0.9f, cx + half * 0.96f, floor - m * 0.72f, solid)
        canvas.restore()
    }

    private fun updateDust(run: RunView, cx: Float, floor: Float, m: Float, dt: Float, moving: Boolean) {
        if (!moving) return
        val kicking = when {
            run.speed < 3f -> 0f
            run.offroad -> 1f
            run.inWater -> 0.9f
            else -> run.slip
        }
        dustDebt += kicking * 70f * dt
        while (dustDebt >= 1f) {
            dustDebt -= 1f
            val i = dustNext
            dustNext = (dustNext + 1) % DUST
            val side = if (i % 2 == 0) -1f else 1f
            dustX[i] = cx + side * m * 0.75f + noise() * m * 0.2f
            dustY[i] = floor - m * 0.1f
            dustVx[i] = side * m * (0.5f + 0.6f * abs(noise())) - run.steer * m * 1.5f
            dustVy[i] = -m * (0.5f + 0.9f * abs(noise()))
            dustAge[i] = 0f
        }
        for (i in 0 until DUST) {
            if (dustAge[i] >= 1f) continue
            dustAge[i] += dt * 2.2f
            dustX[i] += dustVx[i] * dt
            dustY[i] += dustVy[i] * dt
        }
    }

    private fun drawDust(canvas: Canvas, m: Float) {
        for (i in 0 until DUST) {
            val age = dustAge[i]
            if (age >= 1f) continue
            solid.color = Ink.alpha(Ink.DUST, 0.28f * (1f - age))
            canvas.drawCircle(dustX[i], dustY[i], m * (0.15f + 0.45f * age), solid)
        }
    }

    /** Cheap repeatable jitter in -1..1; no allocation, no shared Random. */
    private fun noise(): Float {
        seed = seed * 1103515245 + 12345
        return ((seed ushr 16) and 0x7FFF) / 16383.5f - 1f
    }

    private companion object {
        const val DUST = 40
        const val FADE_START = 0.3f
        const val FLARE_RANGE = 170f
    }
}
