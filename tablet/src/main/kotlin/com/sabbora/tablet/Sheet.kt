package com.sabbora.tablet

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.sabbora.core.doc.Bounds
import com.sabbora.core.doc.Change
import com.sabbora.core.doc.Page
import com.sabbora.core.doc.pictures
import com.sabbora.core.ink.Stroke
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

/** Points that can be painted between two frames without the pen noticing. The SM-T585 needs about 15 ms for a thousand. */
private const val MOST_AT_ONCE = 2_000

/** Largest picture of strokes that are being moved. */
private const val MOST_CARRIED_PIXELS = 3_000_000f

private val DESK = Color.rgb(0xDF, 0xE5, 0xE1)

private fun work(strokes: List<Stroke>) = strokes.sumOf { it.points.size }

/**
 * The finished strokes of a page as a picture. After a small change only that place is painted again.
 * What takes longer is painted in the background, and until then the last picture stays on screen, so
 * the pen never waits. Main thread only.
 */
class Sheet(private val pictures: Pictures, private val painter: Worker, private val ready: () -> Unit) {
    data class Place(val x: Float, val y: Float, val scale: Float)

    /** What [bitmap] shows. */
    private class Shown(val page: Page, val strokes: List<Stroke>, val place: Place, val pictures: Int, val bitmap: Bitmap) {
        fun fits(width: Int, height: Int) = bitmap.width == width && bitmap.height == height
    }

    private var shown: Shown? = null

    /** The bitmap before the last one, for the next picture. */
    private var spare: Bitmap? = null
    private var painting = false

    /** Something newer than what is being painted is on screen already. */
    private var overtaken = false
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)

    /**
     * Draws the page with its finished [strokes]. While the view is not [still] the last picture is
     * shifted and scaled, which is fast enough for every frame of a zoom. Returns whether what is on
     * screen is exactly [strokes].
     */
    fun draw(canvas: Canvas, renderer: InkRenderer, page: Page, strokes: List<Stroke>, place: Place, width: Int, height: Int, still: Boolean): Boolean {
        val old = shown?.takeIf { it.page.id == page.id && it.fits(width, height) }
        if (old == null || still) {
            if (old != null && follow(old, renderer, page, strokes, place) || paint(renderer, page, strokes, place, width, height)) {
                canvas.drawBitmap(shown!!.bitmap, 0f, 0f, null)
                return true
            }
        }
        canvas.drawColor(DESK)
        canvas.save()
        canvas.scale(place.scale, place.scale)
        canvas.translate(-place.x, -place.y)
        canvas.clipRect(0f, 0f, page.width, page.height)
        renderer.paper(canvas, page)
        if (old != null) {
            canvas.save()
            canvas.translate(old.place.x, old.place.y)
            canvas.scale(1 / old.place.scale, 1 / old.place.scale)
            canvas.drawBitmap(old.bitmap, 0f, 0f, smooth)
            canvas.restore()
            // What was written since then must not disappear.
            val new = Change.between(old.strokes, strokes).new
            if (work(new) <= MOST_AT_ONCE) for (s in new) renderer.stroke(canvas, s)
        }
        canvas.restore()
        return false
    }

    /** Brings the picture up to date where it changed. False if that would take too long. */
    private fun follow(old: Shown, renderer: InkRenderer, page: Page, strokes: List<Stroke>, place: Place): Boolean {
        val paper = old.page
        if (old.place != place || old.pictures != pictures.version || paper.background != page.background ||
            paper.backdrop != page.backdrop || paper.width != page.width || paper.height != page.height
        ) return false
        if (old.strokes === strokes) return true
        val change = Change.between(old.strokes, strokes)
        if (!change.isEmpty) {
            val canvas = Canvas(old.bitmap)
            if (change.onTop) {
                if (work(change.new) > MOST_AT_ONCE) return false
                paint(canvas, renderer, page, change.new, place, null)
            } else {
                val parts = change.places.map { it.grown(1 / place.scale) }.map { part -> part to strokes.filter { it.box.overlaps(part) } }
                if (parts.sumOf { work(it.second) } > MOST_AT_ONCE) return false
                for ((part, inside) in parts) paint(canvas, renderer, page, inside, place, part)
            }
        }
        shown = Shown(page, strokes, place, old.pictures, old.bitmap)
        return true
    }

    /** A new picture. Returns whether it is there already; otherwise it follows from the background. */
    private fun paint(renderer: InkRenderer, page: Page, strokes: List<Stroke>, place: Place, width: Int, height: Int): Boolean {
        val seen = Bounds(place.x, place.y, place.x + width / place.scale, place.y + height / place.scale)
        val inside = strokes.filter { it.box.overlaps(seen) }
        val quick = work(inside) <= MOST_AT_ONCE
        if (painting && !quick) return false
        val bitmap = spare?.takeIf { it.width == width && it.height == height } ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        spare = null
        val next = Shown(page, strokes, place, pictures.version, bitmap)
        if (quick) {
            overtaken = painting
            paint(Canvas(bitmap), renderer, page, inside, place, null, afresh = true)
            show(next)
            return true
        }
        painting = true
        overtaken = false
        val images = page.pictures.mapNotNull { id -> pictures.get(id)?.let { id to it } }.toMap()
        painter.later({ paint(Canvas(bitmap), InkRenderer(images::get), page, inside, place, null, afresh = true) }) { done ->
            painting = false
            if (done.isSuccess && !overtaken) show(next) else spare = bitmap
            // Trying again at once would not end if there is no memory for it.
            if (done.isSuccess) ready()
        }
        return false
    }

    private fun show(next: Shown) {
        spare = shown?.bitmap
        shown = next
    }

    /** Paints [strokes] over what is there, or [afresh] on new paper, or on new paper within [part] of the page only. */
    private fun paint(canvas: Canvas, renderer: InkRenderer, page: Page, strokes: List<Stroke>, place: Place, part: Bounds?, afresh: Boolean = part != null) {
        canvas.save()
        if (part != null) {
            canvas.clipRect(
                floor((part.left - place.x) * place.scale), floor((part.top - place.y) * place.scale),
                ceil((part.right - place.x) * place.scale), ceil((part.bottom - place.y) * place.scale),
            )
        }
        if (afresh) canvas.drawColor(DESK)
        canvas.scale(place.scale, place.scale)
        canvas.translate(-place.x, -place.y)
        canvas.clipRect(0f, 0f, page.width, page.height)
        if (afresh) renderer.paper(canvas, page)
        for (s in strokes) renderer.stroke(canvas, s)
        canvas.restore()
    }
}

/**
 * Many selected strokes as one picture, so that they keep up with the pen. A few are simply drawn.
 * Main thread only.
 */
class Carried(private val pictures: Pictures, private val painter: Worker, private val ready: () -> Unit) {
    private class Shown(val strokes: List<Stroke>, val box: Bounds, val bitmap: Bitmap)

    private var shown: Shown? = null
    private var painting: List<Stroke>? = null
    private var dx = 0f
    private var dy = 0f
    private var scale = 1f
    private var moved = false
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)

    /** Draws them where they are dragged to, and there until the page itself is [current]. Returns whether it saw to them. */
    fun draw(canvas: Canvas, picked: Picked, pxPerUnit: Float, current: Boolean): Boolean {
        val strokes = picked.strokes
        if (picked.dragging) {
            if (work(strokes) <= MOST_AT_ONCE) return false
            dx = picked.dx
            dy = picked.dy
            scale = picked.scale
            moved = true
        } else {
            if (current) moved = false
            if (!moved) {
                if (work(strokes) > MOST_AT_ONCE) prepare(strokes, pxPerUnit) else shown = null
                return true
            }
        }
        val at = shown ?: return true
        canvas.save()
        canvas.translate(at.box.left + dx, at.box.top + dy)
        val zoom = (at.box.right - at.box.left) * scale / at.bitmap.width
        canvas.scale(zoom, zoom)
        canvas.drawBitmap(at.bitmap, 0f, 0f, smooth)
        canvas.restore()
        return true
    }

    private fun prepare(strokes: List<Stroke>, pxPerUnit: Float) {
        if (shown?.strokes === strokes || painting === strokes) return
        shown = null
        painting = strokes
        val box = Bounds.of(strokes) ?: return
        val wide = box.right - box.left
        val high = box.bottom - box.top
        val zoom = minOf(pxPerUnit, sqrt(MOST_CARRIED_PIXELS / (wide * high)))
        val images = strokes.mapNotNull { s -> s.picture?.let { id -> pictures.get(id)?.let { id to it } } }.toMap()
        painter.later({
            val bitmap = Bitmap.createBitmap(ceil(wide * zoom).toInt().coerceAtLeast(1), ceil(high * zoom).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.scale(bitmap.width / wide, bitmap.width / wide)
            canvas.translate(-box.left, -box.top)
            val renderer = InkRenderer(images::get)
            for (s in strokes) renderer.stroke(canvas, s)
            bitmap
        }) { done ->
            if (painting !== strokes) return@later
            painting = null
            done.onSuccess { shown = Shown(strokes, box, it) }
            ready()
        }
    }
}
