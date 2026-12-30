package com.sabbora.core.doc

import com.sabbora.core.ink.InkPoint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

private const val SAMPLES = 72
private const val SMALLEST_MM = 6f

/** Largest bulge of a line, as a part of its length. */
private const val LINE_BULGE = 0.06f

/** Largest opening of a closed shape, as a part of its size. */
private const val OPENING = 0.3f

/** Part of the path at each end in which the ends may cross. */
private const val ENDS = 0.2f

/** Corners must fit this much better than a round shape to be believed. */
private const val CORNERS_COST = 1.25f

/** Largest mean distance between the ink and the shape, as a part of the shape's size. */
private const val LARGEST_MISS = 0.045f

private const val SQUARE_CORNER = 20.0
private const val SNAP_TILT = 10.0
private const val SNAP_LEVEL = 7.0
private const val SAME_SIDES = 0.86f

/** Sine of the flattest corner. A four-sided shape with one flatter than 150 degrees is a triangle. */
private const val FLAT = 0.2
private const val FLAT_QUAD = 0.5

/**
 * Largest oval that is looked for, as a part of the ink's own size. Flat or tangled ink fits an endlessly
 * long oval best of all, so without this the search would never end.
 */
private const val LARGEST_OVAL = 2.0

/** Rounds of the search for an oval. A real one takes about 30. */
private const val MOST_ROUNDS = 400

/** Finds the clean shape that a hand-drawn one stands for. */
object ShapeGuess {
    private class P(val x: Float, val y: Float)
    private class Fit(val outline: List<InkPoint>, val miss: Float, val cost: Float = miss)

    /** The line, circle, ellipse, triangle or four-sided shape in [points], or null if it is none of these. */
    fun of(points: List<InkPoint>, unitsPerMm: Float): List<InkPoint>? {
        val path = points.map { P(it.x, it.y) }
        if (path.size < 5) return null
        val size = hypot(path.maxOf { it.x } - path.minOf { it.x }, path.maxOf { it.y } - path.minOf { it.y })
        if (size < SMALLEST_MM * unitsPerMm) return null
        line(path)?.let { return it }
        val loop = closed(spread(path), size) ?: return null
        val best = listOfNotNull(ellipse(loop), polygon(loop, triangle(loop)), polygon(loop, quad(loop))).minByOrNull { it.cost } ?: return null
        return best.outline.takeIf { best.miss <= LARGEST_MISS * size }
    }

    private fun line(path: List<P>): List<InkPoint>? {
        val a = path.first()
        val b = path.last()
        val length = far(a, b)
        val walked = path.zipWithNext { p, q -> far(p, q) }.sum()
        if (length == 0f || walked > length * 1.25f || path.any { toSegment(it, a, b) > LINE_BULGE * length }) return null
        return Shapes.points(Shape.LINE, a.x, a.y, b.x, b.y, 0f)
    }

    /** The same path as points at equal distances. */
    private fun spread(path: List<P>, count: Int = SAMPLES): List<P> {
        val step = path.zipWithNext { p, q -> far(p, q) }.sum() / (count - 1)
        val out = arrayListOf(path.first())
        var need = step
        for ((a, b) in path.zipWithNext()) {
            val length = far(a, b)
            var at = 0f
            while (length - at >= need && out.size < count) {
                at += need
                need = step
                out += P(a.x + (b.x - a.x) * at / length, a.y + (b.y - a.y) * at / length)
            }
            need -= length - at
        }
        return out
    }

    /** Cuts off ends that cross, or closes a small opening. Null if the path does not come back. */
    private fun closed(path: List<P>, size: Float): List<P>? {
        val ends = (path.size * ENDS).toInt()
        var from = 0
        var to = path.lastIndex
        // Of two equally good places the one that cuts less wins.
        fun cost(i: Int, j: Int) = far(path[i], path[j]) + size * 0.004f * (i + path.lastIndex - j)
        for (i in 0 until ends) for (j in path.size - ends until path.size) if (cost(i, j) < cost(from, to)) {
            from = i
            to = j
        }
        if (far(path[from], path[to]) > OPENING * size) return null
        return spread(path.subList(from, to + 1) + path[from]).dropLast(1)
    }

    /** Middle, half lengths along and across, tilt. */
    private class Oval(val x: Double, val y: Double, val along: Double, val across: Double, val tilt: Double) {
        fun with(i: Int, d: Double) = when (i) {
            0 -> Oval(x + d, y, along, across, tilt)
            1 -> Oval(x, y + d, along, across, tilt)
            2 -> Oval(x, y, along + d, across, tilt)
            3 -> Oval(x, y, along, across + d, tilt)
            else -> Oval(x, y, along, across, tilt + d / along)
        }

        private val cos = cos(tilt)
        private val sin = sin(tilt)

        /** About how far [p] is from the outline. */
        fun miss(p: P): Double {
            val dx = p.x - x
            val dy = p.y - y
            val u = (dx * cos + dy * sin) / along
            val v = (dy * cos - dx * sin) / across
            val out = sqrt(u * u + v * v)
            if (out == 0.0) return minOf(along, across)
            val steepU = u / along
            val steepV = v / across
            return abs(out - 1) * out / sqrt(steepU * steepU + steepV * steepV)
        }
    }

    private fun ellipse(loop: List<P>): Fit? {
        val mx = loop.map { it.x }.average()
        val my = loop.map { it.y }.average()
        val (_, tilt) = through(loop)
        val along = loop.map { (it.x - mx) * cos(tilt) + (it.y - my) * sin(tilt) }
        val across = loop.map { (it.y - my) * cos(tilt) - (it.x - mx) * sin(tilt) }
        val first = Oval(mx, my, (along.max() - along.min()) / 2, (across.max() - across.min()) / 2, tilt)
        if (minOf(first.along, first.across) < 0.12 * maxOf(first.along, first.across)) return null
        var best = settle(loop, first, 5) ?: return null
        if (minOf(best.along, best.across) > SAME_SIDES * maxOf(best.along, best.across)) {
            val r = sqrt(best.along * best.across)
            best = Oval(best.x, best.y, r, r, 0.0)
        } else {
            val straight = nearest(best.tilt, PI / 2)
            if (abs(best.tilt - straight) < Math.toRadians(SNAP_TILT)) {
                best = settle(loop, Oval(best.x, best.y, best.along, best.across, straight), 4) ?: return null
            }
        }
        val count = (2 * PI * maxOf(best.along, best.across) / 2.5).toInt().coerceIn(48, 1500)
        val outline = (0..count).map { i ->
            val u = best.along * cos(2 * PI * i / count)
            val v = best.across * sin(2 * PI * i / count)
            InkPoint((best.x + u * cos(best.tilt) - v * sin(best.tilt)).toFloat(), (best.y + u * sin(best.tilt) + v * cos(best.tilt)).toFloat(), 0)
        }
        return Fit(outline, loop.map(best::miss).average().toFloat())
    }

    /** Nudges the first [free] measures of the oval, by less and less, for as long as it fits better. Null if no oval is anywhere near. */
    private fun settle(loop: List<P>, start: Oval, free: Int): Oval? {
        fun cost(o: Oval): Double {
            if (o.along <= 0 || o.across <= 0) return Double.MAX_VALUE
            var sum = 0.0
            for (p in loop) o.miss(p).let { sum += it * it }
            return sum
        }
        val size = maxOf(start.along, start.across)
        var best = start
        var least = cost(best)
        var step = size / 8
        var rounds = 0
        while (step > size / 500 && rounds++ < MOST_ROUNDS) {
            if (maxOf(best.along, best.across) > LARGEST_OVAL * size) return null
            var better = false
            for (i in 0 until free) for (d in doubleArrayOf(step, -step)) {
                val next = best.with(i, d)
                val c = cost(next)
                if (c < least) {
                    best = next
                    least = c
                    better = true
                }
            }
            if (!better) step /= 2
        }
        return best
    }

    /** Positions of the three points that span the largest triangle. */
    private fun triangle(loop: List<P>): List<Int> {
        var best = listOf(0, 1, 2)
        var most = 0f
        for (i in loop.indices) for (j in i + 1 until loop.size) for (k in j + 1 until loop.size) {
            val area = area(loop[i], loop[j], loop[k])
            if (area > most) {
                most = area
                best = listOf(i, j, k)
            }
        }
        return best
    }

    private fun quad(loop: List<P>): List<Int> {
        val n = loop.size
        var best = listOf(0, 1, 2, 3)
        var most = 0f
        for (i in 0 until n) for (k in i + 2 until n) {
            // The farthest point on each side of the line from i to k.
            var j = -1
            var l = -1
            var one = -1f
            var other = -1f
            for (step in 1 until n) {
                val at = (i + step) % n
                if (at == k) continue
                val area = area(loop[i], loop[at], loop[k])
                if (at in i + 1 until k) {
                    if (area > one) { one = area; j = at }
                } else if (area > other) { other = area; l = at }
            }
            if (j >= 0 && l >= 0 && one + other > most) {
                most = one + other
                best = listOf(i, j, k, l).sorted()
            }
        }
        return best
    }

    private fun polygon(loop: List<P>, corners: List<Int>): Fit? {
        val n = corners.size
        // Hand-drawn corners are round, so each side is taken from its middle part.
        val sides = corners.indices.map { c ->
            val from = corners[c]
            val length = (corners[(c + 1) % n] - from + loop.size) % loop.size
            if (length < 4) return null
            val inner = (length / 5..length - length / 5).map { loop[(from + it) % loop.size] }
            through(inner)
        }
        val sharp = corners.indices.map { c -> cross(sides[(c + n - 1) % n], sides[c], if (n == 4) FLAT_QUAD else FLAT) ?: return null }
        val size = hypot(loop.maxOf { it.x } - loop.minOf { it.x }, loop.maxOf { it.y } - loop.minOf { it.y })
        if (sharp.indices.any { far(sharp[it], loop[corners[it]]) > 0.25f * size }) return null
        val clean = if (n == 4) rectangle(sharp) ?: level(sharp) else level(sharp)
        val miss = loop.map { p -> clean.indices.minOf { toSegment(p, clean[it], clean[(it + 1) % n]) } }.average().toFloat()
        val corner = (clean + clean.first()).map { it.x to it.y }
        return Fit(Shapes.path(corner), miss, miss * CORNERS_COST)
    }

    /** A point and a direction. */
    private fun through(points: List<P>): Pair<P, Double> {
        val mx = points.map { it.x }.average()
        val my = points.map { it.y }.average()
        val xx = points.sumOf { (it.x - mx) * (it.x - mx) }
        val yy = points.sumOf { (it.y - my) * (it.y - my) }
        val xy = points.sumOf { (it.x - mx) * (it.y - my) }
        return P(mx.toFloat(), my.toFloat()) to atan2(2 * xy, xx - yy) / 2
    }

    private fun cross(a: Pair<P, Double>, b: Pair<P, Double>, flat: Double): P? {
        val det = sin(b.second - a.second)
        if (abs(det) < flat) return null
        val along = ((b.first.x - a.first.x) * sin(b.second) - (b.first.y - a.first.y) * cos(b.second)) / det
        return P((a.first.x + along * cos(a.second)).toFloat(), (a.first.y + along * sin(a.second)).toFloat())
    }

    /** Four nearly square corners made exactly square, or null if they are not nearly square. */
    private fun rectangle(c: List<P>): List<P>? {
        val turns = c.indices.map { i -> direction(c[i], c[(i + 1) % 4]) }
        val square = c.indices.all { i ->
            val corner = Math.toDegrees(abs(nearestZero(turns[(i + 1) % 4] - turns[i])))
            abs(corner - 90) <= SQUARE_CORNER
        }
        if (!square) return null
        // Every side says how far the shape is tilted; longer ones say it better.
        val first = turns[0]
        var weight = 0.0
        var off = 0.0
        for (i in 0 until 4) {
            val length = far(c[i], c[(i + 1) % 4]).toDouble()
            val d = turns[i] - first
            off += length * (d - nearest(d, PI / 2))
            weight += length
        }
        var tilt = first + off / weight
        val straight = nearest(tilt, PI / 4)
        if (abs(tilt - straight) < Math.toRadians(SNAP_TILT)) tilt = straight
        val mx = c.map { it.x }.average()
        val my = c.map { it.y }.average()
        var a = (far(c[0], c[1]) + far(c[2], c[3])) / 4.0
        var b = (far(c[1], c[2]) + far(c[3], c[0])) / 4.0
        if (minOf(a, b) > SAME_SIDES * maxOf(a, b)) {
            a = (a + b) / 2
            b = a
        }
        return listOf(-a to -b, a to -b, a to b, -a to b).map { (u, v) ->
            P((mx + u * cos(tilt) - v * sin(tilt)).toFloat(), (my + u * sin(tilt) + v * cos(tilt)).toFloat())
        }
    }

    /** Sides that are nearly level or upright become exactly so. */
    private fun level(c: List<P>): List<P> {
        val x = FloatArray(c.size) { c[it].x }
        val y = FloatArray(c.size) { c[it].y }
        for (i in c.indices) {
            val j = (i + 1) % c.size
            val angle = direction(c[i], c[j])
            val off = Math.toDegrees(abs(angle - nearest(angle, PI / 2)))
            if (off > SNAP_LEVEL) continue
            if (abs(c[j].x - c[i].x) > abs(c[j].y - c[i].y)) {
                y[i] = (y[i] + y[j]) / 2
                y[j] = y[i]
            } else {
                x[i] = (x[i] + x[j]) / 2
                x[j] = x[i]
            }
        }
        return c.indices.map { P(x[it], y[it]) }
    }

    private fun direction(a: P, b: P) = atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble())
    private fun nearest(angle: Double, step: Double) = Math.rint(angle / step) * step
    private fun nearestZero(angle: Double) = angle - nearest(angle, 2 * PI)
    private fun far(a: P, b: P) = hypot(b.x - a.x, b.y - a.y)
    private fun area(a: P, b: P, c: P) = abs((b.x - a.x) * (c.y - a.y) - (c.x - a.x) * (b.y - a.y)) / 2

    private fun toSegment(p: P, a: P, b: P): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val size = dx * dx + dy * dy
        val f = if (size == 0f) 0f else (((p.x - a.x) * dx + (p.y - a.y) * dy) / size).coerceIn(0f, 1f)
        return hypot(a.x + dx * f - p.x, a.y + dy * f - p.y)
    }
}
