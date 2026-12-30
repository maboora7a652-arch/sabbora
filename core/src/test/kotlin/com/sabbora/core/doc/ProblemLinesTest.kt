package com.sabbora.core.doc

import com.sabbora.core.ink.InkPoint
import com.sabbora.core.ink.Stroke
import com.sabbora.core.ink.Tool
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProblemLinesTest {
    private var next = 0

    private fun stroke(tool: Tool, vararg points: Pair<Float, Float>) = Stroke("s${next++}", tool, 0xFF1B2A6B, 4f, points.map { InkPoint(it.first, it.second, 0) })

    /** A sign 30 wide and [high] high with its top left corner here. */
    private fun sign(x: Float, y: Float, high: Float = 50f) = stroke(Tool.PEN, x to y, x + 30f to y + high / 2, x to y + high)
    private fun bar(x: Float, y: Float, wide: Float) = stroke(Tool.PEN, x to y, x + wide to y)
    private fun line(y: Float, count: Int = 6) = (0 until count).map { sign(100f + 50f * it, y) }

    private fun ids(lines: List<List<Stroke>>) = lines.map { line -> line.map { it.id }.toSet() }

    @Test
    fun `lines come apart from top to bottom`() {
        val first = line(100f)
        val second = line(200f)
        assertEquals(ids(listOf(first, second)), ids(ProblemLines.split(second + first)))
    }

    @Test
    fun `a fraction stays in one piece`() {
        val fraction = line(100f, 3) + bar(90f, 165f, 160f) + line(185f, 2)
        val next = line(300f)
        assertEquals(ids(listOf(fraction, next)), ids(ProblemLines.split(fraction + next)))
    }

    @Test
    fun `an equals sign and a power stay in their line`() {
        val ink = line(100f, 3) + bar(260f, 115f, 30f) + bar(260f, 130f, 30f) + sign(300f, 100f)
        assertEquals(1, ProblemLines.split(ink).size)
        val power = sign(140f, 74f, 18f)
        assertEquals(1, ProblemLines.split(line(100f, 3) + power).size)
    }

    @Test
    fun `a line under an answer does not tie it to the next line`() {
        val answer = line(100f, 3) + bar(90f, 160f, 160f)
        val next = line(240f)
        assertEquals(ids(listOf(answer, next)), ids(ProblemLines.split(answer + next)))
    }

    @Test
    fun `a fraction in the middle of a line keeps what is under it`() {
        // Beside the bar the line goes on, so the bar is not in a row of its own.
        val ink = listOf(sign(100f, 130f), sign(180f, 100f), sign(230f, 100f), bar(170f, 158f, 110f), sign(300f, 125f), sign(180f, 186f), sign(230f, 186f))
        val next = line(300f)
        assertEquals(ids(listOf(ink, next)), ids(ProblemLines.split(ink + next)))
    }

    @Test
    fun `lines that lean into each other come apart`() {
        fun leaning(y: Float) = (0 until 10).map { sign(100f + 50f * it, y + 6f * it) }
        val lines = listOf(leaning(100f), leaning(158f), leaning(216f))
        assertEquals(ids(lines), ids(ProblemLines.split(lines.flatten())))
        // One leaning line is still one.
        assertEquals(1, ProblemLines.split((0 until 10).map { sign(100f + 50f * it, 100f + 12f * it) }).size)
    }

    @Test
    fun `writing up the page is known and can be turned`() {
        val upright = line(100f, 8)
        assertFalse(ProblemLines.mayBeSideways(upright))
        assertFalse(ProblemLines.mayBeSideways(line(100f, 2) + line(190f, 3)))
        val up = ProblemLines.turned(upright, clockwise = false)
        assertTrue(ProblemLines.mayBeSideways(up))
        val back = ProblemLines.turned(up, clockwise = true)
        assertEquals(upright.map { s -> s.points.map { it.x to it.y } }, back.map { s -> s.points.map { it.x to it.y } })
    }

    @Test
    fun `pictures and highlighting are left out`() {
        val pen = sign(0f, 0f)
        assertEquals(listOf(pen), ProblemLines.ink(listOf(pen, sign(0f, 0f).copy(picture = "p"), stroke(Tool.HIGHLIGHTER, 0f to 0f, 9f to 9f))))
        assertEquals(emptyList(), ProblemLines.split(emptyList()))
    }
}
