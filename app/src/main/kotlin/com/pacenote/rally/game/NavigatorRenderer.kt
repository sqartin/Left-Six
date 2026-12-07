package com.pacenote.rally.game

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.pacenote.core.game.CabinAction
import com.pacenote.core.game.Callout
import com.pacenote.core.game.Hold
import com.pacenote.core.game.Phase
import com.pacenote.core.game.Readout
import com.pacenote.core.game.RunView
import com.pacenote.core.game.StageRun
import com.pacenote.core.input.NavigatorPad
import com.pacenote.core.input.NavigatorPad.Action
import com.pacenote.core.track.HazardType
import com.pacenote.core.track.NoteKind
import com.pacenote.core.track.PaceNote
import com.pacenote.core.track.Side
import com.pacenote.core.track.Track
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The navigator's tablet and switches: a strip map of the road ahead with each bend marked on
 * it, and the buttons that put a call on the driver's screen. This is the only place the whole
 * road is visible; the driver's screen never draws any of it.
 *
 * Two layouts. In the passenger seat ([seat], the navigator's own phone) the 3D view from the
 * right-hand seat fills the screen behind: the tablet is held in the lower middle, tilted a
 * little, with the cabin switches down the left and the calls down the right, and the
 * windscreen's mud and rain are drawn over the view. Flat (both seats on one device), the
 * tablet fills the navigator's half with the switches and calls in rows under it.
 *
 * The tablet has to be held: a grip down its left edge takes one thumb, and the car's motion
 * shakes it about, more when nobody is holding it, until a loose tablet slides off.
 * Wipers and door are worked by holding their switches, which means letting go of the grip.
 */
class NavigatorRenderer(private val type: Type, private val words: Words) {

    val pad = NavigatorPad()
    val pauseRect = RectF()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val path = Path()
    /** Line segments (x0, y0, x1, y1 each) drawn together in one call. */
    private val segments = FloatArray(4 * 64)
    private val windscreen = Windscreen()

    /** The passenger-seat layout, over the 3D view; false for the flat one. Set before [layout]. */
    var seat = false

    /** In the passenger seat: whether the 3D view is drawn behind. Without it the cabin is a plain dark fill. */
    var worldBehind = false

    /** True while this phone is still building the stage's 3D world. */
    var loading = false

    /** The calls (left, right, caution, brake, flare) as a column, in the passenger-seat layout. */
    private val calls = Array(Action.entries.size) { RectF() }
    /** The tablet's frame, bezel and all, in the passenger-seat layout. */
    private val tablet = RectF()
    private val glass = RectF()
    private val button = RectF()

    private val cabin = Array(3) { RectF() }
    private val desk = RectF()
    /** The strip down the tablet's left edge that the navigator keeps a thumb on. */
    val gripRect = RectF()
    private var tabletDown = false
    private var clutter = 0
    private var cabinTapped: CabinAction? = null
    /** What this device's navigator is holding right now, before the driving device has heard. */
    private val heldHere = BooleanArray(Hold.entries.size)

    /** Which call or the flare a tap at ([x], [y]) is on, if any. */
    fun actionAt(x: Float, y: Float): Action? {
        if (!seat) return pad.actionAt(x, y)
        for (action in ACTIONS) if (calls[action.ordinal].contains(x, y)) return action
        return null
    }

    /** Where the button for [action] is, for tests and for drawing. */
    fun rectOf(action: Action, out: RectF): RectF {
        if (seat) out.set(calls[action.ordinal]) else out.set(pad.leftOf(action), pad.top, pad.rightOf(action), pad.bottom)
        return out
    }

    /** What a touch at ([x], [y]) takes hold of, if anything: the grip, the wipers or the door. */
    fun holdAt(x: Float, y: Float): Hold? {
        if (gripRect.contains(x, y)) return Hold.TABLET
        if (cabin[0].contains(x, y)) return Hold.WIPERS
        if (cabin[1].contains(x, y)) return Hold.DOOR
        return null
    }

    /** The switch or strip a hold is worked from. */
    fun rectOf(what: Hold): RectF = when (what) {
        Hold.TABLET -> gripRect
        Hold.WIPERS -> cabin[0]
        Hold.DOOR -> cabin[1]
    }

    /** What a tap at ([x], [y]) does in the cabin, if anything. Held switches are [holdAt]. */
    fun cabinAt(x: Float, y: Float): CabinAction? {
        if (cabin[2].contains(x, y)) return CabinAction.HORN
        if (desk.contains(x, y) || seat && tablet.contains(x, y)) {
            if (tabletDown) return CabinAction.TABLET
            if (clutter > 0) return CabinAction.CLUTTER
        }
        return null
    }

    /** Lights a held switch or the grip at once, before the driving device has answered. */
    fun showHeld(what: Hold, on: Boolean) {
        heldHere[what.ordinal] = on
    }

    fun isShownHeld(what: Hold): Boolean = heldHere[what.ordinal]

    fun onCabinTap(action: CabinAction) {
        cabinTapped = action
        tapAge = 0f
    }

    private val map = RectF()
    private var unit = 1f
    private var headerBottom = 0f

    // Map projection, rebuilt every frame: track-up, centred on the road under the car.
    private var mapTrack: Track? = null
    private var mapHeading = 0f
    private var originX = 0f
    private var originY = 0f
    private var forwardX = 0f
    private var forwardY = 1f
    private var scale = 1f
    private var carX = 0f
    private var carY = 0f
    private var px = 0f
    private var py = 0f

    private var turnLabels: Array<String?> = emptyArray()
    private var labelsFor: Track? = null

    // The road's edges on the map, worked out once per stage: x, y in the world at every
    // [MAP_STEP] metres (stretched sideways as [place] does), so a frame only turns and scales them.
    private var edgesFor: Track? = null
    private var leftEdge = FloatArray(0)
    private var rightEdge = FloatArray(0)

    // Every number drawn as text is made into a string only when it changes, so a frame builds
    // no strings and leaves the garbage collector nothing to stop the game for.
    private val clockText = Label { Readout.clock((it + 0.5f) / 10f) }
    private val kmhText = Label { it.toString() }
    private val damageText = Label { "$it%" }
    private val screenText = Label { words.screen(it) }
    private val flareText = Label { words.flareWait(it) }
    private val ringText = Array(3) { words.metres((it + 1) * 100) }
    private var clock = 0f
    private var tapped: Action? = null
    private var tapAge = 1f

    fun layout(area: RectF) {
        if (seat) layoutSeat(area) else layoutFlat(area)
    }

    private fun layoutFlat(area: RectF) {
        unit = min(area.height() / 36f, area.width() / 27f)
        val u = unit
        headerBottom = area.top + u * 5f
        pad.setRegion(area.left + u, area.bottom - u * 6.2f, area.right - u, area.bottom - u)
        // The cabin switches sit in a row of their own above the callouts.
        val cabinBottom = pad.top - u * 0.6f
        val cabinTop = cabinBottom - u * 4.2f
        val third = (area.width() - u * 2f) / 3f
        for (i in 0..2) cabin[i].set(area.left + u + third * i + u * 0.2f, cabinTop, area.left + u + third * (i + 1) - u * 0.2f, cabinBottom)
        val top = headerBottom + u * 0.9f
        val bottom = cabinTop - u * 0.7f
        gripRect.set(area.left + u, top, area.left + u + u * GRIP_WIDTH, bottom)
        val left = gripRect.right + u * 0.6f
        desk.set(left, top, area.right - u, bottom)
        map.set(desk)
        tablet.set(gripRect.left, top, desk.right, bottom)
        val side = u * 3.6f
        pauseRect.set(area.right - u - side, area.top + u * 0.7f, area.right - u, area.top + u * 0.7f + side)
    }

    /**
     * The passenger seat: switches in a column down the left, calls down the right, the tablet
     * held low in the middle, and the top of the screen left to the view through the windscreen.
     */
    private fun layoutSeat(area: RectF) {
        unit = min(area.height() / 36f, area.width() / 60f)
        val u = unit
        val column = u * SEAT_COLUMN
        val top = area.top + u * 5.4f
        val bottom = area.bottom - u
        val gap = u * 0.6f
        val third = (bottom - top - gap * 2f) / 3f
        for (i in 0..2) cabin[i].set(area.left + u, top + (third + gap) * i, area.left + u + column, top + (third + gap) * i + third)
        val n = Action.entries.size
        val fifth = (bottom - top - gap * (n - 1)) / n
        for (i in 0 until n) calls[i].set(area.right - u - column, top + (fifth + gap) * i, area.right - u, top + (fifth + gap) * i + fifth)
        // The NavigatorPad is the flat layout's row; here it is only kept out of the way.
        pad.setRegion(0f, 0f, 0f, 0f)

        // The tablet: about the shape of a ten-inch one held sideways, as big as the gap allows.
        val room = calls[0].left - cabin[0].right - u * 3f
        val height = min(area.height() * 0.52f, room / TABLET_ASPECT)
        val width = height * TABLET_ASPECT
        val cx = area.centerX()
        val tabletBottom = area.bottom - u * 0.5f
        tablet.set(cx - width / 2f, tabletBottom - height, cx + width / 2f, tabletBottom)
        // Its left bezel is the grip; the screen is inside the bezels, with a status line along its top.
        gripRect.set(tablet.left, tablet.top, tablet.left + u * SEAT_GRIP, tablet.bottom)
        desk.set(gripRect.right, tablet.top + u * 0.8f, tablet.right - u * 0.8f, tablet.bottom - u * 0.8f)
        headerBottom = desk.top + u * 2.3f
        map.set(desk.left, headerBottom + u * 0.25f, desk.right, desk.bottom)

        glass.set(area.left, area.top, area.right, area.top + area.height() * 0.62f)
        val side = u * 3.6f
        pauseRect.set(area.right - u - side, area.top + u * 0.8f, area.right - u, area.top + u * 0.8f + side)
    }

    /** Lights the button up at once, before the call has made the round trip to the driver. */
    fun onTap(action: Action) {
        tapped = action
        tapAge = 0f
    }

    fun draw(canvas: Canvas, area: RectF, run: RunView, dt: Float, showPause: Boolean) {
        clock += dt
        tapAge += dt
        val track = run.track
        if (labelsFor !== track) {
            labelsFor = track
            turnLabels = Array(track.notes.size) { turnLabel(track.notes[it]) }
        }
        tabletDown = run.tabletDown
        clutter = run.clutter
        if (seat) drawSeat(canvas, area, run, dt, showPause) else drawFlat(canvas, area, run, dt, showPause)
    }

    private fun drawFlat(canvas: Canvas, area: RectF, run: RunView, dt: Float, showPause: Boolean) {
        val u = unit
        fill.color = Ink.ASPHALT
        canvas.drawRect(area, fill)
        drawHeader(canvas, area, run, showPause)
        val held = gripped(run)
        if (run.tabletDown) {
            drawFloor(canvas, run)
        } else {
            canvas.save()
            shakeTablet(canvas, run, held)
            drawMap(canvas, run, dt)
            drawClutter(canvas, run)
            canvas.restore()
            if (!held && run.tabletSlide > SLIP_WARNING && (clock * 4f).toInt() % 2 == 0) {
                type.tight(canvas, words.slipping, desk.centerX(), desk.top + u * 2.6f, u * 2.2f, Ink.RED, Paint.Align.CENTER)
            }
        }
        drawGrip(canvas, run, held)
        drawCabin(canvas, run)
        drawButtons(canvas, run)
    }

    /** From the right-hand seat: the view is behind; the glass, the tablet and the switches over it. */
    private fun drawSeat(canvas: Canvas, area: RectF, run: RunView, dt: Float, showPause: Boolean) {
        val u = unit
        if (!worldBehind) {
            // No 3D view on this device: a plain cabin, the glass lighter than the dash.
            fill.color = Ink.ASPHALT
            canvas.drawRect(area, fill)
            fill.color = Ink.SLATE
            canvas.drawRect(glass, fill)
        }
        windscreen.draw(canvas, glass, run, u, dt)
        drawSeatHeader(canvas, area, run, showPause)
        drawSeatCountdown(canvas, area, run)
        val held = gripped(run)
        if (run.tabletDown) {
            drawFloor(canvas, run)
        } else {
            canvas.save()
            shakeTablet(canvas, run, held)
            canvas.rotate(SEAT_TILT, tablet.centerX(), tablet.bottom)
            drawTabletFrame(canvas)
            drawStatus(canvas, run)
            drawMap(canvas, run, dt)
            drawClutter(canvas, run)
            drawGrip(canvas, run, held)
            drawHand(canvas, held)
            canvas.restore()
            if (!held && run.tabletSlide > SLIP_WARNING && (clock * 4f).toInt() % 2 == 0) {
                type.tight(canvas, words.slipping, tablet.centerX(), tablet.top - u * 1.2f, u * 2.4f, Ink.RED, Paint.Align.CENTER)
            }
        }
        drawCabin(canvas, run)
        drawButtons(canvas, run)
    }

    // --- the passenger seat -------------------------------------------------------------------

    /** Clock, speed and damage in a strip over the top left of the view; pause top right. */
    private fun drawSeatHeader(canvas: Canvas, area: RectF, run: RunView, showPause: Boolean) {
        val u = unit
        val left = area.left + u
        val baseline = area.top + u * 3.6f
        fill.color = Ink.alpha(Ink.ASPHALT, 0.72f)
        canvas.drawRect(left, area.top + u * 0.8f, left + u * 23.5f, area.top + u * 4.4f, fill)
        val low = run.phase == Phase.RUNNING && run.timeLeft < 10f
        type.tight(canvas, clock(run), left + u * 0.6f, baseline, u * 3f, if (low) Ink.RED else Ink.HEADLAMP)
        type.tight(canvas, kmhText.of(Readout.kmh(run.speed)), left + u * 13f, baseline, u * 2.3f, Ink.HEADLAMP, Paint.Align.RIGHT)
        type.plain(canvas, words.kmh, left + u * 13.4f, baseline, u * 1.1f, Ink.DUST)
        type.plain(canvas, words.damage, left + u * 16.6f, baseline, u * 1.1f, Ink.DUST)
        val damage = run.damage.roundToInt()
        val damageX = left + u * 17f + type.plainWidth(words.damage, u * 1.1f)
        type.tight(canvas, damageText.of(damage), damageX, baseline, u * 1.9f, if (damage >= 80) Ink.RED else Ink.HEADLAMP)
        if (showPause) DriverHud.drawPause(canvas, pauseRect, u, fill, line)
    }

    /** Over the view: the stage being built, the other phone being waited for, or the count. */
    private fun drawSeatCountdown(canvas: Canvas, area: RectF, run: RunView) {
        if (run.phase != Phase.COUNTDOWN) return
        val u = unit
        val cx = area.centerX()
        val y = tablet.top - u * 3.5f
        // Until the driving phone lets the countdown run, it sits at its full length.
        val held = run.countdown >= StageRun.COUNTDOWN_SECONDS - 0.01f
        val text = when {
            loading -> words.loading
            held -> words.waitingDriver
            else -> null
        }
        if (text != null) {
            val size = u * 2.8f
            val w = type.tightWidth(text, size) + u * 3f
            fill.color = Ink.alpha(Ink.ASPHALT, 0.78f)
            canvas.drawRect(cx - w / 2f, y - size * 1.05f, cx + w / 2f, y + size * 0.45f, fill)
            type.tight(canvas, text, cx, y, size, Ink.HEADLAMP, Paint.Align.CENTER)
        } else {
            val count = ceil(run.countdown).toInt().coerceAtLeast(1)
            type.tight(canvas, count.toString(), cx, y, u * 9f, Ink.HEADLAMP, Paint.Align.CENTER)
        }
    }

    /** The tablet's case and the black glass around its screen. */
    private fun drawTabletFrame(canvas: Canvas) {
        val u = unit
        fill.color = 0xFF0B0D10.toInt()
        canvas.drawRoundRect(tablet, u * 1.1f, u * 1.1f, fill)
        line.color = 0xFF3A424C.toInt()
        line.strokeWidth = max(1.5f, u * 0.12f)
        canvas.drawRoundRect(tablet, u * 1.1f, u * 1.1f, line)
        // The camera dot on the top bezel.
        fill.color = 0xFF27303A.toInt()
        canvas.drawCircle(desk.centerX(), tablet.top + u * 0.4f, u * 0.15f, fill)
    }

    /** The tablet's status line: the stage progress with its checkpoints. */
    private fun drawStatus(canvas: Canvas, run: RunView) {
        val u = unit
        fill.color = Ink.ASPHALT
        canvas.drawRect(desk.left, desk.top, desk.right, headerBottom + u * 0.25f, fill)
        val x0 = desk.left + u * 0.8f
        val w = desk.width() - u * 1.6f
        val y = (desk.top + headerBottom) / 2f
        progress(canvas, run, x0, w, y)
    }

    /** A gloved left hand with its thumb on the grip, while the tablet is held. */
    private fun drawHand(canvas: Canvas, held: Boolean) {
        if (!held) return
        val u = unit
        val g = gripRect
        val cy = g.centerY() + g.height() * 0.18f
        // Sleeve, palm behind the left edge, thumb across the bezel.
        fill.color = 0xFF2B4A7A.toInt()
        canvas.drawRoundRect(g.left - u * 4.2f, cy + u * 1.2f, g.left - u * 0.6f, cy + u * 9f, u * 1.2f, u * 1.2f, fill)
        fill.color = 0xFF1A1A1C.toInt()
        canvas.drawRoundRect(g.left - u * 3.4f, cy - u * 2.2f, g.left + u * 0.6f, cy + u * 2.6f, u * 1.4f, u * 1.4f, fill)
        canvas.save()
        canvas.rotate(-24f, g.left, cy)
        canvas.drawRoundRect(g.left - u * 0.4f, cy - u * 0.75f, g.left + u * 3f, cy + u * 0.75f, u * 0.75f, u * 0.75f, fill)
        canvas.restore()
    }

    private fun turnLabel(note: PaceNote): String? = when (note.kind) {
        NoteKind.TURN -> (if (note.side == Side.LEFT) "L" else "R") + note.grade
        NoteKind.HAIRPIN -> words.hairpin
        else -> null
    }

    /** The stage clock, to the tenth. */
    private fun clock(run: RunView): String = clockText.of((run.timeLeft.coerceAtLeast(0f) * 10f).toInt())

    // --- header -------------------------------------------------------------------------------

    private fun drawHeader(canvas: Canvas, area: RectF, run: RunView, showPause: Boolean) {
        val u = unit
        val left = area.left + u * 1.2f
        val baseline = area.top + u * 3.9f
        val low = run.phase == Phase.RUNNING && run.timeLeft < 10f
        type.tight(canvas, clock(run), left, baseline, u * 3.4f, if (low) Ink.RED else Ink.HEADLAMP)

        type.tight(canvas, kmhText.of(Readout.kmh(run.speed)), left + u * 13f, baseline, u * 2.5f, Ink.HEADLAMP, Paint.Align.RIGHT)
        type.plain(canvas, words.kmh, left + u * 13.4f, baseline, u * 1.2f, Ink.DUST)

        type.plain(canvas, words.damage, left + u * 17f, baseline, u * 1.2f, Ink.DUST)
        val damageX = left + u * 17.5f + type.plainWidth(words.damage, u * 1.2f)
        val damage = run.damage.roundToInt()
        type.tight(canvas, damageText.of(damage), damageX, baseline, u * 2f, if (damage >= 80) Ink.RED else Ink.HEADLAMP)

        if (showPause) DriverHud.drawPause(canvas, pauseRect, u, fill, line)

        // The rule under the header doubles as the stage progress bar.
        progress(canvas, run, area.left + u, area.width() - u * 2f, headerBottom)
    }

    /** The stage so far as a bar [w] long at height [y], with a tick for each checkpoint. */
    private fun progress(canvas: Canvas, run: RunView, x0: Float, w: Float, y: Float) {
        val u = unit
        val track = run.track
        fill.color = Ink.RULE
        canvas.drawRect(x0, y - u * 0.1f, x0 + w, y + u * 0.1f, fill)
        fill.color = Ink.HEADLAMP
        canvas.drawRect(x0, y - u * 0.1f, x0 + w * run.progress, y + u * 0.1f, fill)
        val span = track.finishS - track.startS
        for (i in track.checkpoints.indices) {
            val x = x0 + w * (track.checkpoints[i].s - track.startS) / span
            fill.color = if (i < run.checkpointsPassed) Ink.GREEN else Ink.DUST
            canvas.drawRect(x - u * 0.1f, y - u * 0.5f, x + u * 0.1f, y + u * 0.5f, fill)
        }
    }

    // --- strip map ----------------------------------------------------------------------------

    /** Projects a point in track space onto the map; the answer lands in [px], [py]. */
    private fun place(track: Track, s: Float, lat: Float) {
        // Lateral offsets are stretched so "left of the road" and "right of it" can be told apart.
        project(track.worldX(s, lat * LATERAL), track.worldY(s, lat * LATERAL))
    }

    /** Puts a point in the world onto the map, into [px], [py]. */
    private fun project(x: Float, y: Float) {
        val dx = x - originX
        val dy = y - originY
        px = carX + (dx * forwardY - dy * forwardX) * scale
        py = carY - (dx * forwardX + dy * forwardY) * scale
    }

    private fun drawMap(canvas: Canvas, run: RunView, dt: Float) {
        val u = unit
        val track = run.track
        val aim = track.headingAt(min(track.length, run.carS + 10f))
        if (mapTrack !== track) {
            mapTrack = track
            mapHeading = aim
        } else {
            // Turning the map a little behind the road keeps hairpins from spinning it.
            mapHeading += (aim - mapHeading) * min(1f, dt * 4f)
        }
        forwardX = cos(mapHeading)
        forwardY = sin(mapHeading)
        originX = track.centerX(run.carS)
        originY = track.centerY(run.carS)
        scale = map.height() * 0.76f / LOOKAHEAD
        carX = map.centerX()
        carY = map.top + map.height() * 0.8f

        fill.color = Ink.SLATE
        canvas.drawRect(map, fill)
        canvas.save()
        canvas.clipRect(map)

        drawRings(canvas)
        val from = max(0f, run.carS - 90f)
        val to = min(track.length, run.carS + LOOKAHEAD * 1.7f)
        road(track, from, min(to, run.carS))
        fill.color = Ink.ROAD_BEHIND
        canvas.drawPath(path, fill)
        // The stretch the driver can see for themselves is drawn lighter than the rest.
        val sight = min(to, run.carS + run.sight)
        road(track, run.carS, sight)
        fill.color = Ink.ROAD_SEEN
        canvas.drawPath(path, fill)
        road(track, sight, to)
        fill.color = Ink.ROAD_AHEAD
        canvas.drawPath(path, fill)

        drawForks(canvas, track, from, to)
        drawLines(canvas, run, from, to)
        drawHazards(canvas, run, from, to)
        drawTurnLabels(canvas, run, from, to)
        if (run.phase != Phase.ENDED) drawSight(canvas, run)
        if (run.flareLeft > 0f) drawPulse(canvas)
        drawCar(canvas, run)

        canvas.restore()
        line.color = Ink.RULE
        line.strokeWidth = max(1f, u * 0.06f)
        canvas.drawRect(map, line)
    }

    /** Builds the outline of the road between two distances into [path]. */
    private fun road(track: Track, from: Float, to: Float) {
        path.rewind()
        if (to <= from) return
        edges(track)
        // The exact ends, and the stage's own samples in between.
        val first = floor(from / MAP_STEP).toInt() + 1
        val last = min(ceil(to / MAP_STEP).toInt() - 1, leftEdge.size / 2 - 1)
        place(track, from, -track.halfWidthAt(from))
        path.moveTo(px, py)
        for (i in first..last) {
            project(leftEdge[i * 2], leftEdge[i * 2 + 1])
            path.lineTo(px, py)
        }
        place(track, to, -track.halfWidthAt(to))
        path.lineTo(px, py)
        place(track, to, track.halfWidthAt(to))
        path.lineTo(px, py)
        for (i in last downTo first) {
            project(rightEdge[i * 2], rightEdge[i * 2 + 1])
            path.lineTo(px, py)
        }
        place(track, from, track.halfWidthAt(from))
        path.lineTo(px, py)
        path.close()
    }

    /** Works out the road's edges for [track], once. */
    private fun edges(track: Track) {
        if (edgesFor === track) return
        edgesFor = track
        val n = floor(track.length / MAP_STEP).toInt() + 1
        leftEdge = FloatArray(n * 2)
        rightEdge = FloatArray(n * 2)
        for (i in 0 until n) {
            val s = i * MAP_STEP
            val hw = track.halfWidthAt(s) * LATERAL
            leftEdge[i * 2] = track.worldX(s, -hw)
            leftEdge[i * 2 + 1] = track.worldY(s, -hw)
            rightEdge[i * 2] = track.worldX(s, hw)
            rightEdge[i * 2 + 1] = track.worldY(s, hw)
        }
    }

    private fun drawRings(canvas: Canvas) {
        val u = unit
        line.color = Ink.RULE
        line.strokeWidth = max(1f, u * 0.05f)
        for (ring in ringText.indices) {
            val r = (ring + 1) * 100 * scale
            canvas.drawCircle(carX, carY, r, line)
            val dx = min(r * 0.72f, carX - map.left - u * 2.4f)
            val y = carY - sqrt(max(0f, r * r - dx * dx))
            type.plain(canvas, ringText[ring], carX - dx, y - u * 0.35f, u * 1.05f, Ink.DUST, Paint.Align.CENTER)
        }
    }

    private fun drawForks(canvas: Canvas, track: Track, from: Float, to: Float) {
        val u = unit
        for (fork in track.forks) {
            if (fork.end < from || fork.start > to) continue
            // Shade the branch that is shut.
            val shut = -fork.open.sign.toFloat()
            path.rewind()
            var s = fork.start + 14f
            place(track, s, shut * Track.MEDIAN_HALF_WIDTH)
            path.moveTo(px, py)
            while (s < fork.end) {
                s = min(fork.end, s + MAP_STEP)
                place(track, s, shut * Track.MEDIAN_HALF_WIDTH)
                path.lineTo(px, py)
            }
            while (s > fork.start + 14f) {
                place(track, s, shut * track.halfWidthAt(s))
                path.lineTo(px, py)
                s = max(fork.start + 14f, s - MAP_STEP)
            }
            place(track, s, shut * track.halfWidthAt(s))
            path.lineTo(px, py)
            path.close()
            fill.color = Ink.alpha(Ink.RED, 0.34f)
            canvas.drawPath(path, fill)

            // The median itself.
            path.rewind()
            s = fork.start
            place(track, s, 0f)
            path.moveTo(px, py)
            while (s < fork.end) {
                s = min(fork.end, s + MAP_STEP)
                place(track, s, 0f)
                path.lineTo(px, py)
            }
            line.color = Ink.SLATE
            line.strokeWidth = u * 0.28f
            canvas.drawPath(path, line)
        }
    }

    /** Water, checkpoints and the finish: things painted across the road. */
    private fun drawLines(canvas: Canvas, run: RunView, from: Float, to: Float) {
        val u = unit
        val track = run.track
        for (h in track.hazards) {
            if (h.startS > to) break
            if (h.type != HazardType.WATER || h.endS < from) continue
            path.rewind()
            place(track, h.startS, -h.halfWidth); path.moveTo(px, py)
            place(track, h.startS, h.halfWidth); path.lineTo(px, py)
            place(track, h.endS, h.halfWidth); path.lineTo(px, py)
            place(track, h.endS, -h.halfWidth); path.lineTo(px, py)
            path.close()
            fill.color = Ink.WATER_MAP
            canvas.drawPath(path, fill)
        }
        line.strokeWidth = u * 0.3f
        for (i in track.checkpoints.indices) {
            val s = track.checkpoints[i].s
            if (s < from || s > to) continue
            line.color = if (i < run.checkpointsPassed) Ink.RULE else Ink.GREEN
            across(canvas, track, s, 1.2f)
        }
        if (track.finishS in from..to) {
            line.color = Ink.HEADLAMP
            line.strokeWidth = u * 0.4f
            across(canvas, track, track.finishS, 1.2f)
            type.tight(canvas, words.finish, px + u * 0.7f, py + u * 0.5f, u * 1.5f, Ink.HEADLAMP)
        }
    }

    /** A straight line across the road at [s], overhanging each edge by [extra] metres. */
    private fun across(canvas: Canvas, track: Track, s: Float, extra: Float) {
        val hw = track.halfWidthAt(s) + extra
        place(track, s, -hw)
        val x = px
        val y = py
        place(track, s, hw)
        canvas.drawLine(x, y, px, py, line)
    }

    private fun drawHazards(canvas: Canvas, run: RunView, from: Float, to: Float) {
        val u = unit
        val track = run.track
        val lit = run.flareLeft > 0f
        for (h in track.hazards) {
            if (h.startS > to) break
            if (!h.type.solid || h.endS < from) continue
            val spent = run.isHazardHit(h.id)
            val color = when {
                spent -> Ink.RULE
                h.type == HazardType.ROADBLOCK -> Ink.RED
                else -> Ink.AMBER
            }
            if (h.type == HazardType.ROCK) {
                place(track, h.s, h.lat)
                fill.color = color
                canvas.drawCircle(px, py, u * 0.36f, fill)
            } else {
                place(track, h.s, h.lat - h.halfWidth)
                val x = px
                val y = py
                place(track, h.s, h.lat + h.halfWidth)
                line.color = color
                line.strokeWidth = u * 0.42f
                canvas.drawLine(x, y, px, py, line)
                px = (px + x) / 2f
                py = (py + y) / 2f
            }
            if (lit && !spent && h.s > run.carS && h.s < run.carS + FLARE_RANGE) {
                line.color = Ink.alpha(color, 0.5f + 0.5f * sin(clock * 9f))
                line.strokeWidth = u * 0.12f
                canvas.drawCircle(px, py, u * 0.85f, line)
            }
        }
    }

    private fun drawTurnLabels(canvas: Canvas, run: RunView, from: Float, to: Float) {
        val u = unit
        val track = run.track
        val notes = track.notes
        for (i in notes.indices) {
            val label = turnLabels[i] ?: continue
            val note = notes[i]
            val apex = note.s + note.length / 2f
            if (apex > to) break
            if (apex < from) continue
            // Hang the label off the outside of the bend, clear of the road.
            val outside = -note.side.sign * track.halfWidthAt(apex)
            place(track, apex, 0f)
            val mx = px
            val my = py
            place(track, apex, outside)
            val dx = px - mx
            val dy = py - my
            val len = max(0.001f, sqrt(dx * dx + dy * dy))
            val x = px + dx / len * u * 1.5f
            val y = py + dy / len * u * 1.3f + u * 0.55f
            val passed = apex < run.carS
            val ink = when {
                passed -> Ink.RULE
                note.demandsAction -> Ink.AMBER
                else -> Ink.HEADLAMP
            }
            type.tight(canvas, label, x, y, u * 1.7f, ink, Paint.Align.CENTER)
        }
    }

    /** Where the driver's view ends. Past this line the driver knows only what they are told. */
    private fun drawSight(canvas: Canvas, run: RunView) {
        val u = unit
        val track = run.track
        val s = run.carS + run.sight
        if (s >= track.length) return
        val hw = track.halfWidthAt(s) + 2.5f
        place(track, s, -hw)
        val x0 = px
        val y0 = py
        place(track, s, hw)
        line.color = Ink.HEADLAMP
        line.strokeWidth = max(1.5f, u * 0.09f)
        var n = 0
        for (i in 0 until 5) {
            val a = i / 5f
            val b = a + 0.12f
            segments[n++] = x0 + (px - x0) * a; segments[n++] = y0 + (py - y0) * a
            segments[n++] = x0 + (px - x0) * b; segments[n++] = y0 + (py - y0) * b
        }
        canvas.drawLines(segments, 0, n, line)
        // Say what the line means wherever the words fit; on a narrow map the shading carries it.
        val size = u * 1.05f
        val room = type.plainWidth(words.sight, size) + u
        val right = max(x0, px)
        val left = min(x0, px)
        if (right + room < map.right) {
            type.plain(canvas, words.sight, right + u * 0.5f, (if (px > x0) py else y0) + u * 0.35f, size, Ink.HEADLAMP)
        } else if (left - room > map.left) {
            type.plain(canvas, words.sight, left - u * 0.5f, (if (px < x0) py else y0) + u * 0.35f, size, Ink.HEADLAMP, Paint.Align.RIGHT)
        }
    }

    private fun drawPulse(canvas: Canvas) {
        val u = unit
        val phase = (clock * 0.9f) % 1f
        line.color = Ink.alpha(Ink.AMBER, 1f - phase)
        line.strokeWidth = u * 0.14f
        canvas.drawCircle(carX, carY, phase * FLARE_RANGE * scale, line)
    }

    private fun drawCar(canvas: Canvas, run: RunView) {
        val u = unit
        val track = run.track
        place(track, run.carS, run.carLat)
        canvas.save()
        canvas.rotate(Math.toDegrees((mapHeading - track.headingAt(run.carS)).toDouble()).toFloat(), px, py)
        path.rewind()
        path.moveTo(px, py - u * 0.95f)
        path.lineTo(px + u * 0.6f, py + u * 0.6f)
        path.lineTo(px - u * 0.6f, py + u * 0.6f)
        path.close()
        fill.color = Ink.ASPHALT
        canvas.drawCircle(px, py, u * 1.05f, fill)
        fill.color = Ink.AMBER
        canvas.drawPath(path, fill)
        canvas.restore()
    }

    /** Draws [text] at [size], or smaller if that is what it takes to fit in [room]. */
    private fun fitted(canvas: Canvas, text: String, x: Float, baseline: Float, size: Float, room: Float, ink: Int, align: Paint.Align = Paint.Align.LEFT) {
        val natural = type.tightWidth(text, size)
        val fit = if (natural > room) size * room / natural else size
        type.tight(canvas, text, x, baseline, fit, ink, align)
    }

    /** As [fitted], in the plain face. */
    private fun fittedPlain(canvas: Canvas, text: String, x: Float, baseline: Float, size: Float, room: Float, ink: Int, align: Paint.Align) {
        val natural = type.plainWidth(text, size)
        val fit = if (natural > room) size * room / natural else size
        type.plain(canvas, text, x, baseline, fit, ink, align)
    }

    // --- the tablet in the hand -----------------------------------------------------------------

    /** Held here and not let go for the dash, or held as far as the driving device knows. */
    private fun gripped(run: RunView): Boolean =
        !run.tabletDown && (run.tabletHeld || (heldHere[Hold.TABLET.ordinal] && !heldHere[Hold.WIPERS.ordinal] && !heldHere[Hold.DOOR.ordinal]))

    /**
     * Moves the page the way the car moves the tablet: a jitter as big as the jolts (a hand
     * damps most of it), and a loose tablet sliding off the knees, tilting as it goes.
     */
    private fun shakeTablet(canvas: Canvas, run: RunView, held: Boolean) {
        val u = unit
        val amplitude = u * run.tabletShake * (if (held) HELD_JITTER else LOOSE_JITTER)
        val dx = amplitude * (sin(clock * 47f) * 0.7f + sin(clock * 83f + 1.3f) * 0.3f)
        val dy = amplitude * (sin(clock * 59f + 0.4f) * 0.7f + sin(clock * 101f) * 0.3f)
        val slide = if (held) 0f else run.tabletSlide
        canvas.translate(dx + slide * u * SLIDE_ACROSS, dy + slide * u * SLIDE_DOWN)
        canvas.rotate(slide * SLIDE_TILT, desk.centerX(), desk.bottom)
    }

    /** The rubber strip down the tablet's left edge. Lit while a thumb is on it. */
    private fun drawGrip(canvas: Canvas, run: RunView, held: Boolean) {
        val u = unit
        val r = gripRect
        val warn = !held && !run.tabletDown && run.tabletSlide > SLIP_WARNING
        fill.color = when {
            held -> Ink.AMBER
            warn && (clock * 4f).toInt() % 2 == 0 -> Ink.RED
            else -> Ink.SLATE
        }
        canvas.drawRect(r, fill)
        line.color = if (held) Ink.HEADLAMP else if (warn) Ink.RED else Ink.RULE
        line.strokeWidth = max(1.5f, u * 0.12f)
        canvas.drawRect(r, line)
        // Ridges, so it reads as something to hold.
        line.color = if (held) Ink.alpha(Ink.ASPHALT, 0.5f) else Ink.RULE
        line.strokeWidth = max(1f, u * 0.1f)
        var y = r.top + u * 1.2f
        val labelTop = r.centerY() - u * 3.2f
        val labelBottom = r.centerY() + u * 3.2f
        var n = 0
        while (y < r.bottom - u * 0.8f && n + 4 <= segments.size) {
            if (y < labelTop || y > labelBottom) {
                segments[n++] = r.left + u * 0.7f; segments[n++] = y
                segments[n++] = r.right - u * 0.7f; segments[n++] = y
            }
            y += u * 0.9f
        }
        canvas.drawLines(segments, 0, n, line)
        // The slide so far, as a bar up the strip's edge.
        if (!held && run.tabletSlide > 0.02f && !run.tabletDown) {
            fill.color = Ink.RED
            canvas.drawRect(r.right - u * 0.45f, r.bottom - r.height() * run.tabletSlide, r.right - u * 0.1f, r.bottom, fill)
        }
        canvas.save()
        canvas.rotate(-90f, r.centerX(), r.centerY())
        type.tight(canvas, words.grip, r.centerX(), r.centerY() + u * 0.6f, u * 1.7f, if (held) Ink.ASPHALT else Ink.HEADLAMP, Paint.Align.CENTER)
        canvas.restore()
    }

    // --- the cabin ----------------------------------------------------------------------------

    /** The tablet has been thrown onto the floor: no map and no notes until it is picked up. */
    private fun drawFloor(canvas: Canvas, run: RunView) {
        val u = unit
        if (seat) {
            // Out of the hands: only a dark patch where it was, over the view.
            fill.color = Ink.alpha(Ink.ASPHALT, 0.82f)
            canvas.drawRoundRect(tablet, u * 1.1f, u * 1.1f, fill)
        } else {
            fill.color = Ink.SLATE
            canvas.drawRect(desk, fill)
        }
        val cx = desk.centerX()
        val cy = desk.centerY()
        // The tablet, lying askew among the pedals.
        canvas.save()
        canvas.rotate(-17f + 4f * sin(clock * 9f) * (1f - run.tabletGrab), cx, cy + u * 3f)
        fill.color = Ink.ASPHALT
        canvas.drawRect(cx - u * 5f, cy + u * 0.2f, cx + u * 5f, cy + u * 6.2f, fill)
        line.color = Ink.DUST
        line.strokeWidth = max(1.5f, u * 0.12f)
        canvas.drawRect(cx - u * 5f, cy + u * 0.2f, cx + u * 5f, cy + u * 6.2f, line)
        fill.color = Ink.ROAD_AHEAD
        canvas.drawRect(cx - u * 4.3f, cy + u * 0.9f, cx + u * 4.3f, cy + u * 5.5f, fill)
        canvas.restore()
        type.tight(canvas, words.tabletDown, cx, desk.top + u * 3.6f, u * 2.6f, Ink.AMBER, Paint.Align.CENTER)
        type.plain(canvas, words.tabletGrab, cx, desk.top + u * 5.8f, u * 1.4f, Ink.HEADLAMP, Paint.Align.CENTER)
        val w = u * 14f
        val y = desk.top + u * 7f
        fill.color = Ink.RULE
        canvas.drawRect(cx - w / 2f, y, cx + w / 2f, y + u * 0.6f, fill)
        fill.color = Ink.AMBER
        canvas.drawRect(cx - w / 2f, y, cx - w / 2f + w * run.tabletGrab.coerceIn(0f, 1f), y + u * 0.6f, fill)
    }

    /** Things that have landed on the tablet. Each one hides part of it until it is tapped away. */
    private fun drawClutter(canvas: Canvas, run: RunView) {
        if (run.clutter <= 0) return
        val u = unit
        for (i in 0 until run.clutter) {
            val w = desk.width() * (0.3f + 0.05f * i)
            val h = desk.height() * (0.34f + 0.06f * i)
            val l = desk.left + desk.width() * CLUTTER_X[i]
            val t = desk.top + desk.height() * CLUTTER_Y[i]
            canvas.save()
            canvas.rotate(CLUTTER_TILT[i], l + w / 2f, t + h / 2f)
            fill.color = CLUTTER_INK[i]
            canvas.drawRect(l, t, l + w, t + h, fill)
            line.color = Ink.ASPHALT
            line.strokeWidth = max(2f, u * 0.2f)
            canvas.drawRect(l, t, l + w, t + h, line)
            // A strap or a fold, so it reads as a thing and not a hole in the screen.
            canvas.drawLine(l, t + h * 0.38f, l + w, t + h * 0.38f, line)
            type.plain(canvas, words.clutter(i), l + w / 2f, t + h * 0.72f, u * 1.3f, Ink.ASPHALT, Paint.Align.CENTER)
            canvas.restore()
        }
        type.tight(canvas, words.clutterHint, desk.centerX(), desk.bottom - u * 0.8f, u * 1.6f, Ink.AMBER, Paint.Align.CENTER)
    }

    private fun drawCabin(canvas: Canvas, run: RunView) {
        val u = unit
        for (i in 0..2) {
            val r = cabin[i]
            val action = CABIN_ROW[i]
            val alert = when (action) {
                CabinAction.WIPERS -> !run.wipers && run.blinded > 0.25f
                CabinAction.DOOR -> run.doorOpen
                else -> run.animalId >= 0 && !run.animalFleeing && !run.animalHit
            }
            val pressed = when (action) {
                CabinAction.WIPERS -> heldHere[Hold.WIPERS.ordinal]
                CabinAction.DOOR -> heldHere[Hold.DOOR.ordinal]
                else -> false
            }
            val on = pressed || when (action) {
                CabinAction.WIPERS -> run.wipers
                CabinAction.HORN -> run.hornLeft > 0f
                else -> false
            }
            val flash = alert && (clock * 3f).toInt() % 2 == 0
            fill.color = when {
                on -> Ink.HEADLAMP
                flash -> Ink.RED
                else -> Ink.alpha(Ink.SLATE, if (seat) SEAT_OPACITY else 1f)
            }
            canvas.drawRect(r, fill)
            if (action == CabinAction.DOOR && run.doorOpen && run.doorPull > 0f) {
                // How far the door has been pulled towards shut.
                fill.color = Ink.AMBER
                canvas.drawRect(r.left, r.top, r.left + r.width() * run.doorPull.coerceIn(0f, 1f), r.top + u * 0.6f, fill)
            }
            line.color = if (pressed || cabinTapped == action && tapAge < TAP_SECONDS) Ink.HEADLAMP else if (alert) Ink.RED else Ink.RULE
            line.strokeWidth = max(1.5f, u * 0.09f)
            canvas.drawRect(r, line)
            val ink = if (on) Ink.ASPHALT else Ink.HEADLAMP
            val label = when (action) {
                CabinAction.WIPERS -> words.wipers
                CabinAction.DOOR -> if (run.doorOpen) words.doorShut else words.door
                else -> words.horn
            }
            val status = when (action) {
                CabinAction.WIPERS -> screenText.of((run.blinded * 100f).roundToInt())
                CabinAction.DOOR -> if (run.doorOpen) words.doorOpen else words.doorOk
                else -> if (alert) words.animalAhead else words.hornIdle
            }
            val labelY = if (seat) r.centerY() + u * 0.5f else r.top + u * 2.1f
            val labelSize = if (seat) u * 2.3f else u * 1.9f
            fitted(canvas, label, r.centerX(), labelY, labelSize, r.width() - u * 1.2f, ink, Paint.Align.CENTER)
            val tag = type.plainWidth(words.hold, u)
            if (action != CabinAction.HORN && (seat || type.tightWidth(label, labelSize) + tag * 2f + u * 2f < r.width())) {
                // A held switch, not a button: say so in its corner, where there is room.
                type.plain(canvas, words.hold, r.right - u * 0.5f, r.top + u * 1.3f, u, if (on) Ink.ASPHALT else Ink.DUST, Paint.Align.RIGHT)
            }
            val statusInk = if (on) Ink.ASPHALT else if (alert) Ink.HEADLAMP else Ink.DUST
            fittedPlain(canvas, status, r.centerX(), r.bottom - u * 0.6f, u * 1.15f, r.width() - u * 0.8f, statusInk, Paint.Align.CENTER)
        }
    }

    private fun drawButtons(canvas: Canvas, run: RunView) {
        val u = unit
        val inset = if (seat) 0f else u * 0.2f
        val widest = type.tightWidth(words.callout(Callout.CAUTION), u * 2.3f)
        val room = rectOf(Action.LEFT, button).width() - inset * 2f - u * 1.2f
        val size = if (widest > room) u * 2.3f * room / widest else u * 2.3f
        val live = run.phase == Phase.RUNNING

        for (action in ACTIONS) {
            rectOf(action, button)
            val l = button.left + inset
            val r = button.right - inset
            val t = button.top
            val b = button.bottom
            val cx = (l + r) / 2f
            val mid = (t + b) / 2f
            val flare = action == Action.FLARE
            val recharging = flare && run.flareCooldown > 0f && run.flareLeft <= 0f
            val active = if (flare) run.flareLeft > 0f else run.callout?.ordinal == action.ordinal
            val urgent = action == Action.BRAKE

            fill.color = when {
                active && urgent -> Ink.RED
                active -> Ink.AMBER
                else -> Ink.alpha(Ink.SLATE, if (seat) SEAT_OPACITY else 1f)
            }
            canvas.drawRect(l, t, r, b, fill)
            line.color = if (tapped == action && tapAge < TAP_SECONDS) Ink.HEADLAMP else if (active) fill.color else Ink.RULE
            line.strokeWidth = max(1.5f, u * 0.09f)
            canvas.drawRect(l, t, r, b, line)

            val ink = when {
                active && urgent -> Ink.HEADLAMP
                active -> Ink.ASPHALT
                recharging || !live -> Ink.DUST
                else -> Ink.HEADLAMP
            }
            val label = if (flare) words.flare else words.callout(Callout.entries[action.ordinal])
            if (recharging) {
                type.tight(canvas, label, cx, mid - u * 0.2f, size, ink, Paint.Align.CENTER)
                type.tight(canvas, flareText.of(ceil(run.flareCooldown).toInt()), cx, mid + u * 1.9f, u * 1.5f, Ink.DUST, Paint.Align.CENTER)
            } else {
                type.tight(canvas, label, cx, mid + size * 0.34f, size, ink, Paint.Align.CENTER)
            }
        }
    }

    private companion object {
        /** Metres of road shown ahead of the car on the strip map. */
        const val LOOKAHEAD = 250f
        const val LATERAL = 1.8f
        const val MAP_STEP = 4f
        const val FLARE_RANGE = 170f
        const val TAP_SECONDS = 0.18f
        /** Width of the grip strip, in units. */
        const val GRIP_WIDTH = 3.4f
        /** In the passenger seat: width of the switch and call columns, and of the grip bezel, in units. */
        const val SEAT_COLUMN = 10f
        const val SEAT_GRIP = 3f
        /** Width over height of the tablet held in the passenger seat. */
        const val TABLET_ASPECT = 1.6f
        /** How far the held tablet leans, in degrees: a little anticlockwise, as a left hand holds it. */
        const val SEAT_TILT = -2.5f
        /** How much of the view the switches and calls let through. */
        const val SEAT_OPACITY = 0.88f
        /** Jitter of the page per unit of shake, in units: in a hand, and loose. */
        const val HELD_JITTER = 0.25f
        const val LOOSE_JITTER = 0.8f
        /** How far a tablet on the point of falling has moved: across, down (units), and tilted (degrees). */
        const val SLIDE_ACROSS = 3.5f
        const val SLIDE_DOWN = 2.5f
        const val SLIDE_TILT = 9f
        const val SLIP_WARNING = 0.3f
        val ACTIONS = Action.entries.toTypedArray()
        val CABIN_ROW = arrayOf(CabinAction.WIPERS, CabinAction.DOOR, CabinAction.HORN)
        val CLUTTER_X = floatArrayOf(0.06f, 0.5f, 0.28f)
        val CLUTTER_Y = floatArrayOf(0.12f, 0.3f, 0.5f)
        val CLUTTER_TILT = floatArrayOf(-8f, 11f, -3f)
        val CLUTTER_INK = intArrayOf(0xFF6F7A52.toInt(), 0xFFB9B3A3.toInt(), 0xFF8A5A3C.toInt())
    }
}

/** The text of a whole number, made again only when the number changes. */
private class Label(private val make: (Int) -> String) {
    private var value = Int.MIN_VALUE
    private var text = ""

    fun of(value: Int): String {
        if (value != this.value) {
            this.value = value
            text = make(value)
        }
        return text
    }
}
