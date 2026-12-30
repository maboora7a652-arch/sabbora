package com.sabbora.core.ink

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A touch sample in page units, before smoothing. */
internal class Raw(val x: Float, val y: Float, val t: Long, val guessed: Boolean = false)

private const val STEP_MM = 0.4f
private const val DOT_MM = 0.6f
private const val DOT_WEIGHT = 1.3f

/** Line weight for a pen moving at [speed] mm/ms: slow is thick, fast is thin. */
internal fun weightForSpeed(speed: Float): Float = 1.15f - 0.5f * (speed / 0.15f).coerceIn(0f, 1f)

/**
 * One Euro filter: heavy smoothing while the pen is slow, light while it is fast,
 * so the live line is calm without lagging behind the pen.
 */
internal class LiveFilter(level: Smoothing, private val unitsPerMm: Float) {
    private val enabled = level != Smoothing.OFF
    private val minCutoff = when (level) {
        Smoothing.OFF, Smoothing.LIGHT -> 4f
        Smoothing.MEDIUM -> 2.5f
        Smoothing.STRONG -> 1.5f
    }
    private val beta = when (level) {
        Smoothing.OFF, Smoothing.LIGHT -> 0.35f
        Smoothing.MEDIUM -> 0.2f
        Smoothing.STRONG -> 0.1f
    }
    private var x = 0f
    private var y = 0f
    private var speed = 0f
    private var t = 0L
    private var started = false

    /** Smoothed speed in mm/ms. */
    val speedMmPerMs get() = speed / 1000f

    fun reset(px: Float, py: Float, time: Long) {
        x = px; y = py; t = time; started = true
    }

    fun next(px: Float, py: Float, time: Long): Pair<Float, Float> {
        if (!started) {
            reset(px, py, time)
            return px to py
        }
        val dt = (time - t).coerceAtLeast(1) / 1000f
        val now = hypot(px - x, py - y) / unitsPerMm / dt
        speed += alpha(5f, dt) * (now - speed)
        val a = if (enabled) alpha(minCutoff + beta * speed, dt) else 1f
        x += a * (px - x)
        y += a * (py - y)
        t = time
        return x to y
    }

    private fun alpha(cutoff: Float, dt: Float): Float {
        val tau = 1f / (2f * PI.toFloat() * cutoff)
        return 1f / (1f + tau / dt)
    }
}

/** Turns the samples of a finished stroke into evenly spaced, smoothed, weighted points. */
internal fun finishStroke(raw: List<Raw>, level: Smoothing, unitsPerMm: Float): List<InkPoint> {
    val first = raw.first()
    val reach = raw.maxOf { hypot(it.x - first.x, it.y - first.y) } / unitsPerMm
    if (reach < DOT_MM) return listOf(InkPoint(first.x, first.y, 0, DOT_WEIGHT))

    val even = resample(raw, STEP_MM * unitsPerMm)
    val smooth = gaussian(even, level.sigmaMm / STEP_MM)
    return weigh(smooth, first.t, unitsPerMm)
}

/**
 * Fills in the path between samples with a centripetal Catmull-Rom curve. A fast pen leaves
 * samples many millimetres apart, and straight lines between them show as corners. On real
 * handwriting the curve lands about twice as close to where the pen was.
 */
private fun resample(raw: List<Raw>, step: Float): List<Raw> {
    val out = ArrayList<Raw>()
    out += raw.first()
    for (i in 1 until raw.size) {
        val a = raw[i - 1]
        val b = raw[i]
        val parts = ceil(hypot(b.x - a.x, b.y - a.y) / step).toInt().coerceAtLeast(1)
        val curve = Curve(raw.getOrNull(i - 2), a, b, raw.getOrNull(i + 1))
        for (k in 1..parts) {
            val f = k.toFloat() / parts
            out += Raw(curve.x(f), curve.y(f), a.t + ((b.t - a.t) * f).toLong(), a.guessed || b.guessed)
        }
    }
    return out
}

/** The path from [a] to [b], given the samples around them. At an end of the stroke it is mirrored. */
private class Curve(before: Raw?, private val a: Raw, private val b: Raw, after: Raw?) {
    private val x0 = before?.x ?: (2 * a.x - b.x)
    private val y0 = before?.y ?: (2 * a.y - b.y)
    private val x3 = after?.x ?: (2 * b.x - a.x)
    private val y3 = after?.y ?: (2 * b.y - a.y)
    private val d1 = knot(x0, y0, a.x, a.y)
    private val d2 = knot(a.x, a.y, b.x, b.y)
    private val d3 = knot(b.x, b.y, x3, y3)

    fun x(f: Float) = at(x0, a.x, b.x, x3, f)
    fun y(f: Float) = at(y0, a.y, b.y, y3, f)

    private fun at(p0: Float, p1: Float, p2: Float, p3: Float, f: Float): Float {
        if (f >= 1f) return p2
        val m1 = p2 - p1 + d2 * ((p1 - p0) / d1 - (p2 - p0) / (d1 + d2))
        val m2 = p2 - p1 + d2 * ((p3 - p2) / d3 - (p3 - p1) / (d2 + d3))
        val f2 = f * f
        val f3 = f2 * f
        return (2 * f3 - 3 * f2 + 1) * p1 + (f3 - 2 * f2 + f) * m1 + (3 * f2 - 2 * f3) * p2 + (f3 - f2) * m2
    }

    private fun knot(ax: Float, ay: Float, bx: Float, by: Float) = sqrt(hypot(bx - ax, by - ay)).coerceAtLeast(1e-3f)
}

/** The window shrinks near the ends, so both ends stay exactly where the pen was. */
private fun gaussian(points: List<Raw>, sigma: Float): List<Raw> {
    if (sigma <= 0f || points.size < 3) return points
    val radius = ceil(sigma * 3).toInt()
    val kernel = FloatArray(radius + 1) { exp(-(it * it) / (2 * sigma * sigma)) }
    return points.mapIndexed { i, p ->
        val r = min(radius, min(i, points.lastIndex - i))
        var sx = 0f
        var sy = 0f
        var total = 0f
        for (k in -r..r) {
            val weight = kernel[if (k < 0) -k else k]
            sx += points[i + k].x * weight
            sy += points[i + k].y * weight
            total += weight
        }
        Raw(sx / total, sy / total, p.t, p.guessed)
    }
}

/** Two decimals are far finer than the pen, and halve the size of saved pages. */
private fun short(value: Float) = (value * 100).roundToInt() / 100f

private fun weigh(points: List<Raw>, start: Long, unitsPerMm: Float): List<InkPoint> {
    val along = FloatArray(points.size)
    for (i in 1 until points.size) {
        along[i] = along[i - 1] + hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y) / unitsPerMm
    }
    val length = along.last()
    return points.mapIndexed { i, p ->
        val a = (i - 6).coerceAtLeast(0)
        val b = (i + 6).coerceAtMost(points.lastIndex)
        val speed = (along[b] - along[a]) / (points[b].t - points[a].t).coerceAtLeast(1)
        var w = weightForSpeed(speed)
        if (length > 3f) {
            val head = (along[i] / 1f).coerceAtMost(1f)
            val tail = ((length - along[i]) / 1.5f).coerceAtMost(1f)
            w *= 0.6f + 0.4f * min(head, tail)
        }
        InkPoint(short(p.x), short(p.y), p.t - start, short(w), p.guessed)
    }
}
