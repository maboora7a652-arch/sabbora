package com.sabbora.tablet

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.sabbora.core.doc.FIRST_LINE
import com.sabbora.core.doc.PAGE_HEIGHT
import com.sabbora.core.doc.PAGE_WIDTH
import com.sabbora.core.doc.PageSize
import com.sabbora.core.doc.size
import com.sabbora.core.ink.Stroke
import com.sabbora.core.touch.PageWindow
import com.sabbora.core.touch.ZoomWindow

private const val PAUSE_BEFORE_MOVING_MS = 350L

/** How far down the strip a ruled line sits, leaving room for the tails of letters. */
private const val LINE_IN_STRIP = 0.65f

/** The page, at any zoom. With the strip open it shows, and moves, the strip's place on the page. */
class PageView(context: Context, desk: Desk, board: Board, glass: Glass) : InkView(context, desk, board, glass) {
    private val window = PageWindow(PAGE_WIDTH, PAGE_HEIGHT)
    val zoom get() = window.zoom
    val pxPerPageUnit get() = window.pxPerUnit
    var onZoom: () -> Unit = {}

    /** The strip, when it is open. */
    var strip: StripView? = null
        set(value) {
            if (field === value) return
            field = value
            follow()
        }

    /** Where the strip was before a finger touched the page. */
    private var stripBefore: Pair<Float, Float>? = null

    override val pans get() = super.pans || strip != null
    private var pinched = false

    private val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * resources.displayMetrics.density
        color = context.getColor(R.color.yellow)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        window.resize(w.toFloat(), h.toFloat())
        show()
        follow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // Which of two pages undo and the colours work on.
        if (desk.split && desk.active === board) canvas.drawRect(0f, 0f, width.toFloat(), frame.strokeWidth / 2, frame)
        val w = strip?.window ?: return
        canvas.drawRect(
            (w.left - originX) * pxPerUnit, (w.top - originY) * pxPerUnit,
            (w.left + w.width - originX) * pxPerUnit, (w.top + w.height - originY) * pxPerUnit, frame,
        )
    }

    /** Scrolls so the strip's place is in view. */
    fun follow() {
        val s = strip?.window ?: return invalidate()
        window.moveTo(s.left + (s.width - width / pxPerUnit) / 2, s.top + (s.height - height / pxPerUnit) / 2)
        show()
    }

    private var shown: String? = null
    private var shownSize: PageSize? = null

    /** Follows the board to another page, or to a new size of this one. */
    fun refresh() {
        invalidate()
        val page = board.page
        if (page?.id != shown) startPage() else if (page?.size != shownSize) pageResized()
        shown = page?.id
        shownSize = page?.size
    }

    /** Goes to where writing starts, for a page that was just opened. */
    private fun startPage() {
        val page = board.page ?: return
        window.setPage(page.width, page.height)
        window.moveTo(if (desk.prefs.rtl) page.width else 0f, 0f)
        show()
    }

    /** The page on screen may have got a new size. */
    private fun pageResized() {
        val page = board.page ?: return
        if (!window.setPage(page.width, page.height)) return
        show()
        follow()
        onZoom()
    }

    fun zoomBy(factor: Float) {
        window.zoomBy(factor)
        show()
        onZoom()
    }

    fun fitWidth() {
        window.fitWidth()
        show()
        onZoom()
    }

    private fun show() {
        originX = window.left
        originY = window.top
        pxPerUnit = window.pxPerUnit
        if (width > 0) board.showing(originX, originY, width / pxPerUnit, height / pxPerUnit)
        viewMoved()
    }

    override fun panned(x: Float, y: Float, dx: Float, dy: Float, factor: Float, fingers: Int) {
        if (fingers > 1 && !pinched) {
            pinched = true
            // The first of the two fingers was not meant to move the strip.
            stripBefore?.let { (left, top) -> strip?.window?.moveTo(left, top) }
            strip?.windowMoved()
        }
        if (strip != null && desk.mode != Mode.MOVE && !pinched) return place(x, y)
        window.drag(dx, dy)
        window.zoomBy(factor, x, y)
        show()
        if (factor != 1f) onZoom()
    }

    override fun panEnded() {
        if (!pinched && desk.mode != Mode.MOVE) follow()
        pinched = false
        stripBefore = null
    }

    private fun place(x: Float, y: Float) {
        val s = strip ?: return
        val w = s.window ?: return
        if (stripBefore == null) stripBefore = w.left to w.top
        w.moveTo(toPageX(x) - w.width / 2, toPageY(y) - w.height / 2)
        s.windowMoved()
        invalidate()
    }
}

/** The enlarged writing strip, with room below for the hand. */
class StripView(context: Context, desk: Desk, board: Board) : InkView(context, desk, board, Glass(desk)) {
    var window: ZoomWindow? = null
        private set
    var onMoved: () -> Unit = {}

    private val restHeight = 84f * resources.displayMetrics.density
    override val writingBottom get() = height - restHeight

    private val rest = Paint().apply { color = context.getColor(R.color.board) }
    private val words = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.chalk_dim)
        textSize = 16f * resources.displayMetrics.density
        textAlign = Paint.Align.CENTER
    }
    private val zone = Paint().apply { color = Color.argb(0x22, 0xF0, 0xB8, 0x3F) }
    private var reachedEnd = false
    private val moveOn = Runnable {
        reachedEnd = false
        window?.advance()
        windowMoved()
        onMoved()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = rebuild()

    /** After a change of size, zoom or direction. */
    fun rebuild() {
        if (width == 0 || writingBottom <= 0) return
        val old = window
        val page = board.page
        window = ZoomWindow(page?.width ?: 1000f, page?.height ?: 1414f, width.toFloat(), writingBottom, ZOOMS[desk.prefs.zoom], desk.prefs.rtl)
            .apply { moveTo(left, old?.top ?: (FIRST_LINE - height * LINE_IN_STRIP)) }
        windowMoved()
        onMoved()
    }

    private var shown: String? = null
    private var shownSize: PageSize? = null

    /** Follows the board to another page, or to a new size of this one. */
    fun refresh() {
        invalidate()
        val page = board.page
        if (page?.id != shown) startPage() else if (page?.size != shownSize) rebuild()
        shown = page?.id
        shownSize = page?.size
    }

    /** Goes to the first line, for a page that was just opened. */
    private fun startPage() {
        removeCallbacks(moveOn)
        reachedEnd = false
        window = null
        rebuild()
    }

    fun windowMoved() {
        val w = window ?: return
        originX = w.left
        originY = w.top
        pxPerUnit = 1 / w.unitsPerPixel
        invalidate()
    }

    fun step(move: ZoomWindow.() -> Unit) {
        removeCallbacks(moveOn)
        reachedEnd = false
        window?.move()
        windowMoved()
        onMoved()
    }

    /** Moves along after a short pause once writing has reached the end of the strip. */
    fun strokeFinished(stroke: Stroke) {
        val w = window ?: return
        if (stroke.points.any { w.inAdvanceZone(it.x) }) reachedEnd = true
        if (reachedEnd) {
            removeCallbacks(moveOn)
            postDelayed(moveOn, PAUSE_BEFORE_MOVING_MS)
        }
    }

    override fun penDown(x: Float, y: Float, t: Long) {
        removeCallbacks(moveOn)
        super.penDown(x, y, t)
    }

    override fun panned(x: Float, y: Float, dx: Float, dy: Float, factor: Float, fingers: Int) {
        step { moveTo(left - dx * unitsPerPixel, top - dy * unitsPerPixel) }
        viewMoved()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val end = width * 0.25f
        if (desk.prefs.rtl) canvas.drawRect(0f, 0f, end, writingBottom, zone) else canvas.drawRect(width - end, 0f, width.toFloat(), writingBottom, zone)
        canvas.drawRect(0f, writingBottom, width.toFloat(), height.toFloat(), rest)
        canvas.drawText(context.getString(R.string.rest_hand), width / 2f, writingBottom + restHeight / 2 + words.textSize / 3, words)
    }
}
