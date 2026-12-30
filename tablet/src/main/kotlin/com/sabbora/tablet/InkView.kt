package com.sabbora.tablet

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import com.sabbora.core.touch.TouchRoles
import kotlin.math.hypot

/** A view that stands still this long gets a sharp picture again. */
private const val SETTLE_MS = 120L

/** A little longer than the hand area stays after the hand has left. */
private const val HAND_GONE_MS = 750L

/**
 * Shows part of the page and lets the pen write on it. A [Sheet] keeps the finished strokes as a
 * picture; only the stroke being written is drawn on every frame.
 */
abstract class InkView(context: Context, protected val desk: Desk, val board: Board, private val glass: Glass) : View(context) {
    /** Page position of the view's top left corner. */
    protected var originX = 0f
    protected var originY = 0f
    protected var pxPerUnit = 1f

    private val density = resources.displayMetrics.density
    private val pxPerMm = resources.displayMetrics.xdpi / 25.4f
    private val unitsPerMm get() = pxPerMm / pxPerUnit

    private val renderer = InkRenderer(desk.pictures::get)
    private val sheet = Sheet(desk.pictures, desk.painter, ::invalidate)
    private val carried = Carried(desk.pictures, desk.painter, ::invalidate)

    private val roles get() = glass.roles
    private val largestPenMm = largestPenMm()
    private val corner = IntArray(2)

    /** Fingers here move the view instead of writing. */
    protected open val pans: Boolean get() = desk.mode == Mode.MOVE
    private var panning = false
    private val hands = HashSet<Int>()
    private var held: List<Int> = emptyList()
    private var heldX = 0f
    private var heldY = 0f
    private var heldSpan = 0f

    private var moving = false
    private val settle = Runnable {
        moving = false
        invalidate()
    }

    private val handFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(0x1E, 0x1F, 0x3A, 0x34) }
    private val handEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(0x66, 0x1F, 0x3A, 0x34)
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }

    /** Bottom of the area that writes; below it the hand can rest. */
    protected open val writingBottom: Float get() = height.toFloat()

    fun followRules() = glass.followRules()

    // Where a touch is on the glass, whichever page it is on.
    private fun mmX(x: Float) = (x + corner[0]) / pxPerMm
    private fun mmY(y: Float) = (y + corner[1]) / pxPerMm

    protected fun toPageX(x: Float) = originX + x / pxPerUnit
    protected fun toPageY(y: Float) = originY + y / pxPerUnit

    /** The view shows another place now. Draws the old picture there until it stands still. */
    protected fun viewMoved() {
        moving = true
        removeCallbacks(settle)
        postDelayed(settle, SETTLE_MS)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val page = board.page ?: return
        if (width == 0 || height == 0) return
        val current = sheet.draw(canvas, renderer, page, board.strokes, Sheet.Place(originX, originY, pxPerUnit), width, height, still = !moving)
        canvas.save()
        canvas.clipRect(0f, 0f, width.toFloat(), writingBottom)
        canvas.scale(pxPerUnit, pxPerUnit)
        canvas.translate(-originX, -originY)
        val drawn = carried.draw(canvas, board.picked, pxPerUnit, current)
        renderer.picked(canvas, board.picked, density / pxPerUnit, ink = board.picked.dragging && !drawn)
        board.live?.let { renderer.stroke(canvas, it) }
        board.eraserAt?.let { renderer.eraser(canvas, it.x, it.y, board.eraserMm * unitsPerMm, density / pxPerUnit) }
        board.laser?.let { renderer.laser(canvas, it.x, it.y) }
        canvas.restore()
        if (!panning) drawHand(canvas)
    }

    private fun drawHand(canvas: Canvas) {
        val a = roles.shownArea(SystemClock.uptimeMillis()) ?: return
        val round = a.corner * pxPerMm
        getLocationInWindow(corner)
        canvas.save()
        canvas.translate(-corner[0].toFloat(), -corner[1].toFloat())
        for (i in 0..1) canvas.drawRoundRect(a.left * pxPerMm, a.top * pxPerMm, a.right * pxPerMm, a.bottom * pxPerMm, round, round, if (i == 0) handFill else handEdge)
        canvas.restore()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        desk.touches.add(e, pxPerUnit)
        getLocationInWindow(corner)
        val index = e.actionIndex
        val first = e.actionMasked == MotionEvent.ACTION_DOWN
        if (first) {
            requestUnbufferedDispatch(e)
            hands.clear()
            glass.followRules()
        }
        val tapped = watchTaps(e, index)
        if ((first || e.actionMasked == MotionEvent.ACTION_POINTER_DOWN) && pans != panning) switchPanning(e, index)
        if (panning) pan(e) else write(e, index)
        if (tapped > 0 && desk.prefs.fingerTaps) onFingers(tapped)
        return true
    }

    /** Returns how many fingers have just tapped together, or 0. */
    private fun watchTaps(e: MotionEvent, index: Int): Int {
        val taps = glass.taps
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
                taps.onDown(e.getPointerId(index), mmX(e.getX(index)), mmY(e.getY(index)), size(e, index), e.eventTime, free = roles.area(e.eventTime) == null)
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) taps.onMove(e.getPointerId(i), mmX(e.getX(i)), mmY(e.getY(i)), size(e, i))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> return taps.onUp(e.getPointerId(index), e.eventTime)
            MotionEvent.ACTION_CANCEL -> taps.cancel()
        }
        return 0
    }

    private fun onFingers(count: Int) {
        desk.active = board
        if (count == 2) desk.quickUndo() else desk.toggleEraser()
    }

    /** The tool changed while something, probably the hand, was still on the glass. */
    private fun switchPanning(e: MotionEvent, newIndex: Int) {
        glass.cancelPen()
        roles.reset()
        held = emptyList()
        panning = pans
        if (panning) return
        for (i in 0 until e.pointerCount) {
            if (i != newIndex && e.getPointerId(i) in hands) {
                roles.onDown(e.getPointerId(i), mmX(e.getX(i)), mmY(e.getY(i)), Float.MAX_VALUE, e.eventTime)
            }
        }
    }

    private fun write(e: MotionEvent, index: Int) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val id = e.getPointerId(index)
                val x = e.getX(index)
                val y = e.getY(index)
                act(roles.onDown(id, mmX(x), mmY(y), size(e, index), e.eventTime, y > writingBottom), id, x, y, e.eventTime)
            }
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) {
                val id = e.getPointerId(i)
                for (h in 0 until e.historySize) {
                    moved(id, e.getHistoricalX(i, h), e.getHistoricalY(i, h), e.getHistoricalTouchMajor(i, h) / pxPerMm, e.getHistoricalEventTime(h))
                }
                moved(id, e.getX(i), e.getY(i), size(e, i), e.eventTime)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val id = e.getPointerId(index)
                act(roles.onUp(id, e.eventTime), id, e.getX(index), e.getY(index), e.eventTime)
                postDelayed(desk.onInk, HAND_GONE_MS)
            }
            MotionEvent.ACTION_CANCEL -> {
                // The system took the touch away. Keep what was written.
                val i = if (glass.pen === this) e.findPointerIndex(glass.penId) else -1
                if (i >= 0) penUp(e.getX(i), e.getY(i), e.eventTime)
                roles.reset()
            }
        }
        if (roles.pinching) pan(e) else endPan()
        if (roles.shownArea(e.eventTime) != null) if (desk.split) desk.onInk() else invalidate()
    }

    private fun moved(id: Int, x: Float, y: Float, sizeMm: Float, t: Long) =
        act(roles.onMove(id, mmX(x), mmY(y), sizeMm, t), id, x, y, t)

    private fun act(action: TouchRoles.Action, id: Int, x: Float, y: Float, t: Long) {
        when (action) {
            TouchRoles.Action.PEN_DOWN, TouchRoles.Action.PEN_TAP -> {
                glass.penOn(this, id, y + corner[1])
                roles.path(id).forEachIndexed { i, p ->
                    val px = p.x * pxPerMm - corner[0]
                    val py = p.y * pxPerMm - corner[1]
                    if (i == 0) penDown(px, py, p.t) else penMove(px, py, p.t)
                }
                if (action == TouchRoles.Action.PEN_TAP) penUp(x, y, t)
            }
            TouchRoles.Action.PEN_MOVE -> penMove(x, y, t)
            TouchRoles.Action.PEN_UP -> penUp(x, y, t)
            TouchRoles.Action.PEN_LOST -> {
                glass.penGone()
                board.penLost(roles.lostAt)
            }
            TouchRoles.Action.PEN_CANCEL -> glass.cancelPen()
            TouchRoles.Action.IGNORE -> Unit
        }
    }

    private fun pan(e: MotionEvent) {
        for (i in 0 until e.pointerCount) if (size(e, i) > largestPenMm) hands += e.getPointerId(i)
        val over = e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL
        val lifted = if (e.actionMasked == MotionEvent.ACTION_POINTER_UP) e.actionIndex else -1
        val fingers = (0 until e.pointerCount).filter { !over && it != lifted && e.getPointerId(it) !in hands }
        if (lifted >= 0) hands -= e.getPointerId(lifted)
        if (fingers.isEmpty()) return endPan()

        val x = fingers.map { e.getX(it) }.average().toFloat()
        val y = fingers.map { e.getY(it) }.average().toFloat()
        val span = fingers.map { hypot(e.getX(it) - x, e.getY(it) - y) }.average().toFloat()
        val ids = fingers.map { e.getPointerId(it) }
        if (ids.size > 1) desk.active = board
        if (ids == held) {
            panned(x, y, x - heldX, y - heldY, if (heldSpan > 0 && span > 0) span / heldSpan else 1f, ids.size)
        } else {
            panned(x, y, 0f, 0f, 1f, ids.size)
        }
        held = ids
        heldX = x
        heldY = y
        heldSpan = span
    }

    private fun endPan() {
        if (held.isEmpty()) return
        held = emptyList()
        panEnded()
    }

    /** [fingers] moved together to ([x], [y]), by ([dx], [dy]) view pixels, and spread by [factor]. */
    protected abstract fun panned(x: Float, y: Float, dx: Float, dy: Float, factor: Float, fingers: Int)

    protected open fun panEnded() = Unit

    private fun size(e: MotionEvent, index: Int) = e.getTouchMajor(index) / pxPerMm

    // View pixels

    protected open fun penDown(x: Float, y: Float, t: Long) = board.penDown(toPageX(x), toPageY(y), t, unitsPerMm, roles.handDown)

    private fun penMove(x: Float, y: Float, t: Long) = board.penMove(toPageX(x), toPageY(y), t, unitsPerMm)

    private fun penUp(x: Float, y: Float, t: Long) {
        glass.penGone()
        board.penUp(toPageX(x), toPageY(y), t)
    }
}
