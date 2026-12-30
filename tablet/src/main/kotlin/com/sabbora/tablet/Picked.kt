package com.sabbora.tablet

import com.sabbora.core.doc.Bounds
import com.sabbora.core.doc.Edit
import com.sabbora.core.doc.Eraser
import com.sabbora.core.doc.PlacedStroke
import com.sabbora.core.doc.Selection
import com.sabbora.core.ink.Stroke
import kotlin.math.hypot

private const val HANDLE_MM = 5f
private const val TAP_MM = 3f
private const val COPY_SHIFT = 24f

/** The selection tool: draw a loop, or tap a line, then drag the box to move it or its corner to resize it. */
class Picked(private val board: Board) {
    private enum class Doing { NOTHING, LOOP, MOVE, SCALE }

    private var doing = Doing.NOTHING
    private var startX = 0f
    private var startY = 0f
    private var unitsPerMm = 1f

    var strokes: List<Stroke> = emptyList()
        private set
    var box: Bounds? = null
        private set

    /** The loop being drawn, in page units. */
    val loop = ArrayList<Pair<Float, Float>>()

    var dx = 0f
        private set
    var dy = 0f
        private set
    var scale = 1f
        private set
    val dragging get() = doing == Doing.MOVE || doing == Doing.SCALE

    fun down(x: Float, y: Float, unitsPerMm: Float) {
        this.unitsPerMm = unitsPerMm
        startX = x
        startY = y
        val b = box
        val reach = HANDLE_MM * unitsPerMm
        doing = when {
            b != null && hypot(x - b.right, y - b.bottom) <= reach -> Doing.SCALE
            b != null && Bounds(b.left - reach / 2, b.top - reach / 2, b.right + reach / 2, b.bottom + reach / 2).contains(x, y) -> Doing.MOVE
            else -> Doing.LOOP
        }
        if (doing == Doing.LOOP) {
            pick(emptyList())
            loop += x to y
        }
        board.refreshStrokes()
    }

    fun move(x: Float, y: Float) {
        val b = box
        when (doing) {
            Doing.LOOP -> loop += x to y
            Doing.MOVE -> {
                dx = x - startX
                dy = y - startY
            }
            Doing.SCALE -> if (b != null) {
                val from = hypot(startX - b.left, startY - b.top).coerceAtLeast(1f)
                scale = (hypot(x - b.left, y - b.top) / from).coerceIn(0.2f, 5f)
            }
            Doing.NOTHING -> Unit
        }
    }

    fun up() {
        val was = doing
        val page = board.page
        val b = box
        val old = strokes
        val changed = dx != 0f || dy != 0f || scale != 1f
        val new = if (b == null || !changed) old else Selection.moved(old, dx, dy, scale, b.left, b.top).map { it.copy(id = board.newId()) }
        rest()
        if (page == null) return
        if (was == Doing.LOOP) {
            pick(caught(page.strokes))
            loop.clear()
        } else if (changed) {
            pick(new)
            board.submit(Selection.replace(board.newId(), page, old, new))
            return
        }
        board.refreshStrokes()
        if (was == Doing.LOOP && strokes.isEmpty()) board.placed() else board.changed()
    }

    /** Stops a drag without moving anything. */
    fun cancel() {
        rest()
        loop.clear()
    }

    fun clear() {
        if (strokes.isEmpty() && doing == Doing.NOTHING) return
        cancel()
        pick(emptyList())
        board.dropped()
        board.refreshStrokes()
        board.changed()
    }

    /** Catches this one. */
    fun choose(stroke: Stroke) {
        cancel()
        pick(listOf(stroke))
        board.refreshStrokes()
    }

    /** Drops the selection if the laptop changed any of it. */
    fun check() {
        val here = board.page?.strokes.orEmpty().mapTo(HashSet()) { it.id }
        if (strokes.any { it.id !in here }) {
            cancel()
            pick(emptyList())
            board.dropped()
        }
    }

    fun delete() {
        val page = board.page ?: return
        val ids = strokes.map { it.id }
        cancel()
        pick(emptyList())
        board.dropped()
        board.submit(Edit(board.newId(), page.id, remove = ids))
    }

    /** Puts a copy a little lower and selects it. */
    fun copy() {
        val page = board.page ?: return
        val new = Selection.moved(strokes, COPY_SHIFT, COPY_SHIFT).map { it.copy(id = board.newId()) }
        pick(new)
        board.submit(Edit(board.newId(), page.id, add = new.mapIndexed { i, s -> PlacedStroke(page.strokes.size + i, s) }))
    }

    /** [color] is 0xRRGGBB; a highlighter stays see-through. */
    fun recolor(color: Long) {
        val page = board.page ?: return
        val old = strokes
        val new = old.map { it.copy(id = board.newId(), color = it.color and 0xFF000000L or color) }
        pick(new)
        board.submit(Selection.replace(board.newId(), page, old, new))
    }

    private fun caught(all: List<Stroke>): List<Stroke> {
        val reach = TAP_MM * unitsPerMm
        val tapped = loop.all { hypot(it.first - startX, it.second - startY) <= reach }
        val ids = when {
            !tapped -> Selection.inside(all, loop).toHashSet()
            else -> Eraser.hit(all, startX, startY, startX, startY, reach).takeLast(1).ifEmpty { listOfNotNull(Selection.pictureAt(all, startX, startY)) }.toHashSet()
        }
        return all.filter { it.id in ids }
    }

    private fun pick(new: List<Stroke>) {
        strokes = new
        box = Bounds.of(new)
    }

    private fun rest() {
        doing = Doing.NOTHING
        dx = 0f
        dy = 0f
        scale = 1f
    }
}
