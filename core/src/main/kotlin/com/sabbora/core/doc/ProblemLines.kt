package com.sabbora.core.doc

import com.sabbora.core.ink.Stroke
import com.sabbora.core.ink.Tool

// All of these are in heights of a letter.

/** A row of ink lower than this is a power, a dot or a fraction bar, not a line. */
private const val PART_OF_A_LINE = 0.55f

/** A fraction's bar is this close to what is above and below it, and at least this long. */
private const val BESIDE_A_BAR = 0.7f
private const val BAR = 0.7f

/** Higher than this, a row may be two lines that lean into each other. */
private const val MORE_THAN_A_LINE = 1.7f

/** How far a letter may reach into the line above it. */
private const val REACH = 0.35f

/** Lines at least this many times as wide as high are surely lines. */
private const val SHORT = 2.5f

/** Lines that become this much longer when the page is turned were not lines. */
private const val SIDEWAYS = 2f

/** Splits a written problem into its lines, because the reader takes one line at a time. */
object ProblemLines {
    /** Without pictures and highlighting, which are not part of what is written. */
    fun ink(strokes: List<Stroke>): List<Stroke> =
        strokes.filter { it.picture == null && it.tool != Tool.HIGHLIGHTER && it.points.isNotEmpty() }

    /** From top to bottom. A fraction stays in one piece. */
    fun split(strokes: List<Stroke>): List<List<Stroke>> {
        if (strokes.isEmpty()) return emptyList()
        val letter = letterHeight(strokes)
        val rows = ArrayList<ArrayList<Stroke>>()
        var bottom = 0f
        for (stroke in strokes.sortedBy { it.box.top }) {
            if (rows.isEmpty() || stroke.box.top > bottom) {
                rows += arrayListOf(stroke)
                bottom = stroke.box.bottom
            } else {
                rows.last() += stroke
                bottom = maxOf(bottom, stroke.box.bottom)
            }
        }
        joinFractions(rows, letter)
        joinSmall(rows, letter)
        val order = strokes.withIndex().associate { (i, s) -> s.id to i }
        return rows.flatMap { row -> apart(row.sortedBy { order[it.id] }, letter) }
    }

    /** The usual height of a letter: dots, bars and minus signs are much lower, brackets are few. */
    internal fun letterHeight(strokes: List<Stroke>): Float {
        val heights = strokes.map { high(it) }.sorted()
        val tall = heights[heights.size * 9 / 10]
        return heights.filter { it >= 0.4f * tall }.let { it[it.size / 2] }
    }

    private fun joinFractions(rows: ArrayList<ArrayList<Stroke>>, letter: Float) {
        var i = 0
        while (i < rows.lastIndex) {
            if (fraction(rows[i], rows[i + 1], letter)) rows[i] += rows.removeAt(i + 1) else i++
        }
    }

    /** Whether these two are above and below a bar that is in one of them. */
    private fun fraction(upper: List<Stroke>, lower: List<Stroke>, letter: Float): Boolean =
        lower.all { s -> upper.any { bar -> bar !== s && isBar(bar, letter) && beside(bar, s, s.box.top - bar.box.bottom, letter) } } ||
            upper.all { s -> lower.any { bar -> bar !== s && isBar(bar, letter) && beside(bar, s, bar.box.top - s.box.bottom, letter) } }

    private fun isBar(s: Stroke, letter: Float) = wide(s) > BAR * letter && wide(s) > 3 * high(s)

    private fun beside(bar: Stroke, s: Stroke, gap: Float, letter: Float): Boolean {
        val middle = (s.box.left + s.box.right) / 2
        return gap < BESIDE_A_BAR * letter && middle in bar.box.left - REACH * letter..bar.box.right + REACH * letter
    }

    private fun joinSmall(rows: ArrayList<ArrayList<Stroke>>, letter: Float) {
        var i = 0
        while (i < rows.size) {
            val box = Bounds.of(rows[i])!!
            if (rows.size > 1 && box.bottom - box.top < PART_OF_A_LINE * letter) {
                val up = rows.getOrNull(i - 1)?.let { box.top - Bounds.of(it)!!.bottom } ?: Float.MAX_VALUE
                val down = rows.getOrNull(i + 1)?.let { Bounds.of(it)!!.top - box.bottom } ?: Float.MAX_VALUE
                if (minOf(up, down) < letter) {
                    rows[if (up <= down) i - 1 else i + 1] += rows.removeAt(i)
                    continue
                }
            }
            i++
        }
    }

    /** Parts lines that lean into each other where the pen went back to start a new one. [row] is as it was written. */
    private fun apart(row: List<Stroke>, letter: Float): List<List<Stroke>> {
        val box = Bounds.of(row)!!
        if (box.bottom - box.top <= MORE_THAN_A_LINE * letter) return listOf(row)
        for (k in 1 until row.size) {
            val upper = row.subList(0, k)
            val lower = row.subList(k, row.size)
            val back = row[k].box.left < Bounds.of(upper)!!.right - letter
            // The pen also goes back to draw a fraction's bar, and what is under it.
            val inFraction = upper.any { isBar(it, letter) && beside(it, row[k], row[k].box.top - it.box.bottom, letter) } ||
                isBar(row[k], letter) && upper.any { beside(row[k], it, row[k].box.top - it.box.bottom, letter) }
            if (back && !inFraction && lower.all { below(it, upper, letter) }) return listOf(upper) + apart(lower, letter)
        }
        return listOf(row)
    }

    /** Whether [s] is lower than all that is right above it, and not only lower than something far to the side. */
    private fun below(s: Stroke, upper: List<Stroke>, letter: Float): Boolean {
        val near = upper.filter { it.box.left < s.box.right + letter && it.box.right > s.box.left - letter }
        return if (near.isEmpty()) s.box.top > Bounds.of(upper)!!.top + letter / 2 else near.all { s.box.top > it.box.bottom - REACH * letter }
    }

    private fun high(s: Stroke) = s.box.bottom - s.box.top
    private fun wide(s: Stroke) = s.box.right - s.box.left

    /**
     * Whether the writing may run up or down the page: its letters then stand one below the other.
     * Short lines right below each other look the same, so only reading it tells for sure.
     */
    fun mayBeSideways(strokes: List<Stroke>): Boolean {
        val upright = wideness(strokes)
        return upright < SHORT && wideness(turned(strokes, clockwise = true)) > SIDEWAYS * upright
    }

    /** How many times as wide as high its lines are. */
    private fun wideness(strokes: List<Stroke>): Float {
        val rows = split(strokes).mapNotNull { Bounds.of(it) }
        val high = rows.sumOf { (it.bottom - it.top).toDouble() }
        return if (high > 0) (rows.sumOf { (it.right - it.left).toDouble() } / high).toFloat() else 1f
    }

    /** The ink turned a quarter, for writing that runs up or down the page. */
    fun turned(strokes: List<Stroke>, clockwise: Boolean): List<Stroke> = strokes.map { s ->
        s.copy(points = s.points.map { if (clockwise) it.copy(x = -it.y, y = it.x) else it.copy(x = it.y, y = -it.x) })
    }
}
