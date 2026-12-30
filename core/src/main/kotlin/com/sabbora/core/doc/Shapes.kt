package com.sabbora.core.doc

import com.sabbora.core.ink.InkPoint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.tan

/** The tablet remembers the last one by its place here, so new ones go at the end. */
enum class Shape {
    LINE, ARROW, RECTANGLE, ELLIPSE,
    TWO_WAY, DASHED,
    TRIANGLE, RIGHT_TRIANGLE, DIAMOND, PARALLELOGRAM, TRAPEZOID, HEXAGON,
    CUBE, CYLINDER, CONE,
    AXES, GRAPH, WAVE, TABLE,
    RESISTOR, CAPACITOR, COIL, SOURCE, GROUND, SUM,
}

private const val STEP = 2.5f
private const val SNAP_DEGREES = 4.0
private const val SNAP_SIDES = 0.08f

/** Thickness of a graph's squares, table lines and hidden edges, compared with the shape's own lines. */
private const val THIN = 0.45f
private const val THINNEST = 0.25f

/** Points of thin lines are farther apart: a graph has many of them. */
private const val THIN_STEP = 4f
private const val DASH = 14f

/** Clean shapes, stored as ordinary strokes so that everything that handles ink handles them. */
object Shapes {
    private class Line(val corners: List<Pair<Float, Float>>, val thin: Boolean = false, val weight: Float = if (thin) THIN else 1f)

    /**
     * The shape dragged from (x0, y0) to (x1, y1), as points [step] apart. Nearly level lines
     * become level, nearly square boxes square. [rows] and [columns] are for a table.
     */
    fun points(
        shape: Shape, x0: Float, y0: Float, x1: Float, y1: Float, strokeWidth: Float,
        step: Float = STEP, rows: Int = 3, columns: Int = 3,
    ): List<InkPoint> {
        val dx = x1 - x0
        val dy = y1 - y0
        val lines = when (shape) {
            Shape.LINE, Shape.ARROW, Shape.TWO_WAY, Shape.DASHED, Shape.RESISTOR, Shape.CAPACITOR, Shape.COIL, Shape.SOURCE, Shape.GROUND -> {
                val slope = tan(Math.toRadians(SNAP_DEGREES)).toFloat()
                val ex = if (abs(dx) < abs(dy) * slope) x0 else x1
                val ey = if (abs(dy) < abs(dx) * slope) y0 else y1
                along(shape, x0, y0, ex, ey, strokeWidth)
            }
            else -> {
                val square = shape == Shape.SUM || abs(abs(dx) - abs(dy)) < SNAP_SIDES * maxOf(abs(dx), abs(dy))
                val side = if (shape == Shape.SUM) minOf(abs(dx), abs(dy)) else (abs(dx) + abs(dy)) / 2
                val w = if (square) side * sign(dx) else dx
                val h = if (square) side * sign(dy) else dy
                if (shape == Shape.RECTANGLE) listOf(Line(listOf(x0 to y0, x0 + w to y0, x0 + w to y0 + h, x0 to y0 + h, x0 to y0)))
                else inBox(shape, x0, y0, w, h, strokeWidth, step, rows.coerceAtLeast(1), columns.coerceAtLeast(1))
            }
        }
        return lines.flatMap { line ->
            val part = path(line.corners, if (line.thin) step * THIN_STEP else step)
            part.mapIndexed { i, p -> p.copy(jump = i == 0 && line !== lines[0], w = line.weight) }
        }
    }

    /** Shapes that follow the line from one end of the drag to the other. */
    private fun along(shape: Shape, x0: Float, y0: Float, x1: Float, y1: Float, strokeWidth: Float): List<Line> {
        val length = hypot(x1 - x0, y1 - y0)
        // Exactly 0 or 1 for a level line, so it stays level.
        val cos = if (length == 0f) 1f else (x1 - x0) / length
        val sin = if (length == 0f) 0f else (y1 - y0) / length

        /** [u] along the line, [v] to its right. */
        fun at(u: Float, v: Float) = x0 + u * cos - v * sin to y0 + u * sin + v * cos
        fun line(vararg p: Pair<Float, Float>) = Line(p.map { (u, v) -> at(u, v) })
        val head = (strokeWidth * 5).coerceAtMost(length / 2)
        fun tip(u: Float, back: Float) = listOf(u to 0f, u - back * cos(0.5f) to back * sin(0.5f), u to 0f, u - back * cos(0.5f) to -back * sin(0.5f))
        // The part in the middle that makes it a resistor, a coil and so on.
        val part = (length * 0.5f).coerceAtMost(110f)
        val from = (length - part) / 2
        val to = from + part
        return when (shape) {
            Shape.ARROW -> listOf(line(0f to 0f, *tip(length, head).toTypedArray()))
            Shape.TWO_WAY -> listOf(line(*tip(0f, -head).reversed().toTypedArray(), 0f to 0f, *tip(length, head).toTypedArray()))
            Shape.DASHED -> {
                val count = ((length / DASH).toInt() / 2 * 2 + 1).coerceAtLeast(1)
                (0 until count step 2).map { line(length * it / count to 0f, length * (it + 1) / count to 0f) }
            }
            Shape.RESISTOR -> {
                val high = part * 0.16f
                val teeth = (0 until 6).map { from + part * (it + 0.5f) / 6 to if (it % 2 == 0) -high else high }
                listOf(line(0f to 0f, from to 0f, *teeth.toTypedArray(), to to 0f, length to 0f))
            }
            Shape.COIL -> {
                val r = part / 8
                val humps = (0 until 4).flatMap { k -> (0..12).map { from + r * (2 * k + 1) - r * cos(PI.toFloat() * it / 12) to -r * 1.3f * sin(PI.toFloat() * it / 12) } }
                listOf(line(0f to 0f, *humps.toTypedArray(), length to 0f))
            }
            Shape.CAPACITOR -> {
                val gap = part * 0.09f
                val high = part * 0.32f
                val mid = length / 2
                listOf(
                    line(0f to 0f, mid - gap to 0f), line(mid - gap to -high, mid - gap to high),
                    line(mid + gap to -high, mid + gap to high), line(mid + gap to 0f, length to 0f),
                )
            }
            Shape.SOURCE -> {
                val r = part * 0.36f
                val mid = length / 2
                val sign = r * 0.22f
                listOf(
                    line(0f to 0f, mid - r to 0f),
                    line(*(0..48).map { mid - r * cos(2 * PI.toFloat() * it / 48) to -r * sin(2 * PI.toFloat() * it / 48) }.toTypedArray()),
                    line(mid + r to 0f, length to 0f),
                    // Minus at the start of the drag, plus at its end.
                    line(mid - r / 2 to -sign, mid - r / 2 to sign),
                    line(mid + r / 2 to -sign, mid + r / 2 to sign), line(mid + r / 2 - sign to 0f, mid + r / 2 + sign to 0f),
                )
            }
            Shape.GROUND -> {
                val high = (length * 0.4f).coerceAtMost(40f)
                val gap = high * 0.35f
                listOf(line(0f to 0f, length to 0f)) + (0..2).map { k -> line(length + gap * k to -high * (1 - k * 0.33f), length + gap * k to high * (1 - k * 0.33f)) }
            }
            else -> listOf(line(0f to 0f, length to 0f))
        }
    }

    /** Shapes that fill the box from (x0, y0), [w] wide and [h] high; either can be negative. */
    private fun inBox(shape: Shape, x0: Float, y0: Float, w: Float, h: Float, strokeWidth: Float, step: Float, rows: Int, columns: Int): List<Line> {
        // Standing shapes keep their top up, whichever corner the drag began in.
        val left = minOf(x0, x0 + w)
        val top = minOf(y0, y0 + h)
        val wide = abs(w)
        val high = abs(h)
        fun p(fx: Float, fy: Float) = left + wide * fx to top + high * fy
        fun closed(vararg c: Pair<Float, Float>) = listOf(Line(c.toList() + c.first()))
        fun arc(cx: Float, cy: Float, rx: Float, ry: Float, from: Int, to: Int, thin: Boolean = false): Line {
            val count = ceil(2 * PI * maxOf(rx, ry) / step * (to - from) / 360).toInt().coerceIn(24, 1500)
            return Line((0..count).map { i ->
                val a = Math.toRadians(from + (to - from) * i.toDouble() / count)
                cx + rx * cos(a).toFloat() to cy + ry * sin(a).toFloat()
            }, thin)
        }
        val midX = left + wide / 2
        val midY = top + high / 2
        val right = left + wide
        val bottom = top + high
        return when (shape) {
            Shape.TRIANGLE -> closed(p(0.5f, 0f), p(1f, 1f), p(0f, 1f))
            // The square corner is where the drag began, across from where it ended.
            Shape.RIGHT_TRIANGLE -> closed(x0 to y0, x0 to y0 + h, x0 + w to y0 + h)
            Shape.DIAMOND -> closed(p(0.5f, 0f), p(1f, 0.5f), p(0.5f, 1f), p(0f, 0.5f))
            Shape.PARALLELOGRAM -> closed(p(0.25f, 0f), p(1f, 0f), p(0.75f, 1f), p(0f, 1f))
            Shape.TRAPEZOID -> closed(p(0.22f, 0f), p(0.78f, 0f), p(1f, 1f), p(0f, 1f))
            Shape.HEXAGON -> closed(p(0.25f, 0f), p(0.75f, 0f), p(1f, 0.5f), p(0.75f, 1f), p(0.25f, 1f), p(0f, 0.5f))
            Shape.CUBE -> {
                val d = 0.28f
                closed(p(0f, d), p(1 - d, d), p(1 - d, 1f), p(0f, 1f)) + listOf(
                    Line(listOf(p(0f, d), p(d, 0f), p(1f, 0f), p(1f, 1 - d), p(1 - d, 1f))),
                    Line(listOf(p(1 - d, d), p(1f, 0f))),
                    Line(listOf(p(d, 0f), p(d, 1 - d), p(1f, 1 - d)), thin = true),
                    Line(listOf(p(d, 1 - d), p(0f, 1f)), thin = true),
                )
            }
            Shape.CYLINDER -> {
                val ry = minOf(wide * 0.17f, high * 0.25f)
                listOf(
                    arc(midX, top + ry, wide / 2, ry, 0, 360),
                    Line(listOf(right to top + ry, right to bottom - ry)),
                    arc(midX, bottom - ry, wide / 2, ry, 0, 180),
                    Line(listOf(left to bottom - ry, left to top + ry)),
                    arc(midX, bottom - ry, wide / 2, ry, 180, 360, thin = true),
                )
            }
            Shape.CONE -> {
                val ry = minOf(wide * 0.17f, high * 0.25f)
                listOf(
                    Line(listOf(left to bottom - ry, midX to top, right to bottom - ry)),
                    arc(midX, bottom - ry, wide / 2, ry, 0, 180),
                    arc(midX, bottom - ry, wide / 2, ry, 180, 360, thin = true),
                )
            }
            Shape.AXES, Shape.GRAPH -> graph(shape == Shape.GRAPH, left, top, wide, high, strokeWidth)
            Shape.WAVE -> {
                val count = ceil(wide / step).toInt().coerceIn(48, 1500)
                listOf(Line((0..count).map { left + wide * it / count to midY - high / 2 * sin(4 * PI * it / count).toFloat() }))
            }
            Shape.TABLE ->
                closed(p(0f, 0f), p(1f, 0f), p(1f, 1f), p(0f, 1f)) +
                    (1 until rows).map { Line(listOf(p(0f, it.toFloat() / rows), p(1f, it.toFloat() / rows)), thin = true) } +
                    (1 until columns).map { Line(listOf(p(it.toFloat() / columns, 0f), p(it.toFloat() / columns, 1f)), thin = true) }
            Shape.SUM -> {
                val d = 0.146f
                listOf(arc(midX, midY, wide / 2, high / 2, 0, 360), Line(listOf(p(d, d), p(1 - d, 1 - d))), Line(listOf(p(1 - d, d), p(d, 1 - d))))
            }
            else -> listOf(arc(x0 + w / 2, y0 + h / 2, wide / 2, high / 2, 0, 360))
        }
    }

    /** Two axes with arrows and marks. A [full] graph has them in the middle, over fine squares. */
    private fun graph(full: Boolean, left: Float, top: Float, wide: Float, high: Float, strokeWidth: Float): List<Line> {
        val size = maxOf(wide, high)
        // About a dozen squares along the longer side, each a round part of the page's own.
        val square = LINE_SPACING * listOf(0.25f, 0.5f, 1f, 2f, 4f).minByOrNull { abs(size / (LINE_SPACING * it) - 12) }!!
        val head = (strokeWidth * 4).coerceAtMost(size / 12)
        // Longer than the axis is thick, or they look like dots.
        val mark = maxOf(square * 0.14f, strokeWidth * 1.3f)
        val edge = maxOf(mark, head / 2)
        val ox = if (full) left + wide / 2 else left + edge
        val oy = if (full) top + high / 2 else top + high - edge
        val right = left + wide
        val bottom = top + high
        // Marks stop before the arrows.
        fun places(from: Float, to: Float, origin: Float) =
            (ceil((from - origin) / square).toInt()..((to - origin) / square).toInt()).filter { it != 0 }.map { origin + it * square }
        val xs = places(left, right, ox)
        val ys = places(top, bottom, oy)
        val lines = arrayListOf(
            Line(listOf(left to oy, right to oy, right - head to oy - head / 2, right to oy, right - head to oy + head / 2)),
            Line(listOf(ox to bottom, ox to top, ox - head / 2 to top + head, ox to top, ox + head / 2 to top + head)),
        )
        if (full) {
            xs.mapTo(lines) { Line(listOf(it to top, it to bottom), thin = true, THINNEST) }
            ys.mapTo(lines) { Line(listOf(left to it, right to it), thin = true, THINNEST) }
        }
        xs.filter { it < right - head }.mapTo(lines) { Line(listOf(it to oy - mark, it to oy + mark), weight = THIN) }
        ys.filter { it > top + head }.mapTo(lines) { Line(listOf(ox - mark to it, ox + mark to it), weight = THIN) }
        return lines
    }

    private fun sign(v: Float) = if (v < 0) -1f else 1f

    /** Points close together along straight sides, so the eraser can cut a shape anywhere. */
    internal fun path(corners: List<Pair<Float, Float>>, step: Float = STEP): List<InkPoint> {
        val out = arrayListOf(InkPoint(corners[0].first, corners[0].second, 0))
        for ((a, b) in corners.zipWithNext()) {
            val parts = ceil(hypot(b.first - a.first, b.second - a.second) / step).toInt().coerceAtLeast(1)
            for (k in 1..parts) {
                val f = k.toFloat() / parts
                out += InkPoint(a.first + (b.first - a.first) * f, a.second + (b.second - a.second) * f, 0)
            }
        }
        return out
    }
}
