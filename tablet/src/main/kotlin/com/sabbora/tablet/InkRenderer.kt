package com.sabbora.tablet

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import com.sabbora.core.doc.Background
import com.sabbora.core.doc.FIRST_LINE
import com.sabbora.core.doc.LINE_SPACING
import com.sabbora.core.doc.Page
import com.sabbora.core.ink.Stroke
import com.sabbora.core.ink.Tool

/** Draws in page units. Its brushes are its own, so every thread needs one of its own. [picture] gives a picture once it is in memory. */
class InkRenderer(private val picture: (String) -> Bitmap?) {
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thin = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val path = Path()
    private val place = RectF()
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)

    // On an opaque page this tints the paper but leaves darker ink as it is.
    private val darken = PorterDuffXfermode(PorterDuff.Mode.DARKEN)

    fun paper(canvas: Canvas, page: Page) {
        fill.color = Color.WHITE
        canvas.drawRect(0f, 0f, page.width, page.height, fill)
        page.backdrop?.let { picture(canvas, it.picture, it.x, 0f, it.x + it.width, it.height) }
        if (page.background == Background.BLANK) return
        fill.color = Color.rgb(0xD5, 0xDE, 0xE3)
        fill.strokeWidth = 1f
        val grid = page.background == Background.GRID
        var y = if (grid) LINE_SPACING else FIRST_LINE
        while (y < page.height) {
            canvas.drawLine(0f, y, page.width, y, fill)
            y += LINE_SPACING
        }
        if (grid) {
            var x = LINE_SPACING
            while (x < page.width) {
                canvas.drawLine(x, 0f, x, page.height, fill)
                x += LINE_SPACING
            }
        }
    }

    private fun picture(canvas: Canvas, id: String, left: Float, top: Float, right: Float, bottom: Float) {
        place.set(left, top, right, bottom)
        val bitmap = picture(id)
        if (bitmap != null) return canvas.drawBitmap(bitmap, null, place, smooth)
        // Still on its way.
        fill.color = Color.rgb(0xEC, 0xF0, 0xEE)
        canvas.drawRect(place, fill)
    }

    fun stroke(canvas: Canvas, stroke: Stroke) {
        val points = stroke.points
        if (points.isEmpty()) return
        stroke.picture?.let { id ->
            val b = stroke.box
            return picture(canvas, id, b.left, b.top, b.right, b.bottom)
        }
        val color = stroke.color.toInt()
        if (stroke.fill) return letters(canvas, stroke, color)
        if (points.size == 1) {
            fill.color = color
            canvas.drawCircle(points[0].x, points[0].y, stroke.width * points[0].w / 2, fill)
            return
        }
        line.color = color
        if (stroke.tool == Tool.HIGHLIGHTER) {
            line.strokeWidth = stroke.width
            line.xfermode = darken
            path.rewind()
            path.moveTo(points[0].x, points[0].y)
            for (i in 1 until points.size) path.lineTo(points[i].x, points[i].y)
            canvas.drawPath(path, line)
            line.xfermode = null
            return
        }
        if (points.any { it.jump }) return parts(canvas, stroke)
        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            line.strokeWidth = stroke.width * (a.w + b.w) / 2
            canvas.drawLine(a.x, a.y, b.x, b.y, line)
        }
    }

    /** Clean letters: their outlines filled in, and a thin line around them. */
    private fun letters(canvas: Canvas, stroke: Stroke, color: Int) {
        path.rewind()
        stroke.points.forEachIndexed { i, p ->
            if (i > 0 && p.jump) path.close()
            if (i == 0 || p.jump) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        path.close()
        fill.color = color
        canvas.drawPath(path, fill)
        line.color = color
        line.strokeWidth = stroke.width
        canvas.drawPath(path, line)
    }

    /** A shape made of several lines, each equally thick all along. */
    private fun parts(canvas: Canvas, stroke: Stroke) {
        val points = stroke.points
        var from = 0
        for (i in 1..points.size) {
            if (i < points.size && !points[i].jump) continue
            path.rewind()
            path.moveTo(points[from].x, points[from].y)
            for (k in from + 1 until i) path.lineTo(points[k].x, points[k].y)
            line.strokeWidth = stroke.width * points[from].w
            canvas.drawPath(path, line)
            from = i
        }
    }

    /** The loop being drawn, or the box around the caught strokes, and with [ink] those too. [dp] is one dp in page units. */
    fun picked(canvas: Canvas, picked: Picked, dp: Float, ink: Boolean) {
        thin.strokeWidth = 1.5f * dp
        thin.color = Color.rgb(0x2B, 0x6C, 0xB0)
        thin.pathEffect = DashPathEffect(floatArrayOf(6 * dp, 4 * dp), 0f)
        if (picked.loop.size > 1) {
            path.rewind()
            path.moveTo(picked.loop[0].first, picked.loop[0].second)
            for (i in 1 until picked.loop.size) path.lineTo(picked.loop[i].first, picked.loop[i].second)
            canvas.drawPath(path, thin)
        }
        val box = picked.box
        if (box != null) {
            canvas.save()
            canvas.translate(picked.dx, picked.dy)
            canvas.scale(picked.scale, picked.scale, box.left, box.top)
            if (ink) for (s in picked.strokes) stroke(canvas, s)
            canvas.drawRect(box.left, box.top, box.right, box.bottom, thin)
            fill.color = thin.color
            canvas.drawCircle(box.right, box.bottom, 8 * dp / picked.scale, fill)
            canvas.restore()
        }
        thin.pathEffect = null
    }

    fun eraser(canvas: Canvas, x: Float, y: Float, radius: Float, dp: Float) {
        thin.strokeWidth = 1.5f * dp
        thin.color = Color.rgb(0x5A, 0x6B, 0x66)
        canvas.drawCircle(x, y, radius, thin)
    }

    fun laser(canvas: Canvas, x: Float, y: Float) {
        fill.color = Color.argb(0x55, 0xE5, 0x32, 0x2D)
        canvas.drawCircle(x, y, 14f, fill)
        fill.color = Color.rgb(0xE5, 0x32, 0x2D)
        canvas.drawCircle(x, y, 6f, fill)
    }
}
