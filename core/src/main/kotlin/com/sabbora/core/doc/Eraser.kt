package com.sabbora.core.doc

import com.sabbora.core.ink.Stroke
import kotlin.math.ceil
import kotlin.math.hypot

object Eraser {
    /** Ids of the strokes touched by an eraser of [radius] moving from (x0, y0) to (x1, y1). */
    fun hit(strokes: List<Stroke>, x0: Float, y0: Float, x1: Float, y1: Float, radius: Float): List<String> {
        val path = path(x0, y0, x1, y1).grown(radius)
        val stops = ceil(hypot(x1 - x0, y1 - y0) / radius).toInt().coerceAtLeast(1)
        // A picture is taken away with the selection tool, so writing on it can be erased.
        return strokes.filter { stroke ->
            stroke.picture == null && stroke.box.overlaps(path) && (0..stops).any { i ->
                val f = i.toFloat() / stops
                touches(stroke, x0 + (x1 - x0) * f, y0 + (y1 - y0) * f, radius + stroke.width / 2)
            }
        }.map { it.id }
    }

    /**
     * What is left of [stroke] after an eraser of [radius] moved from (x0, y0) to (x1, y1):
     * null if it was not touched, otherwise the pieces, each with an id from [newId].
     */
    fun cut(stroke: Stroke, x0: Float, y0: Float, x1: Float, y1: Float, radius: Float, newId: () -> String): List<Stroke>? {
        if (stroke.picture != null || !stroke.box.overlaps(path(x0, y0, x1, y1).grown(radius))) return null
        val points = stroke.points
        // Line ends are round and half a line width long, so the cut starts that much farther out.
        val reach = radius + stroke.width / 2
        val gone = BooleanArray(points.size) { toLine(points[it].x, points[it].y, x0, y0, x1, y1) <= reach }
        if (gone.none { it }) return null
        // Part of an outline cannot be filled in, so a letter goes as a whole.
        if (stroke.fill) return emptyList()
        val pieces = ArrayList<Stroke>()
        var from = 0
        for (i in 0..points.size) {
            if (i < points.size && !gone[i]) continue
            if (i - from > 1) pieces += stroke.copy(id = newId(), points = points.subList(from, i).toList())
            from = i + 1
        }
        return pieces
    }

    private fun path(x0: Float, y0: Float, x1: Float, y1: Float) = Bounds(minOf(x0, x1), minOf(y0, y1), maxOf(x0, x1), maxOf(y0, y1))

    private fun toLine(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax
        val dy = by - ay
        val size = dx * dx + dy * dy
        val f = if (size == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / size).coerceIn(0f, 1f)
        return hypot(ax + dx * f - px, ay + dy * f - py)
    }

    private fun touches(stroke: Stroke, x: Float, y: Float, reach: Float): Boolean {
        val points = stroke.points
        if (points.size == 1) return hypot(points[0].x - x, points[0].y - y) <= reach
        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            if (!b.jump && toLine(x, y, a.x, a.y, b.x, b.y) <= reach) return true
        }
        return false
    }
}
