package com.sabbora.core.doc

import com.sabbora.core.ink.InkPoint
import com.sabbora.core.ink.Stroke
import com.sabbora.core.ink.Tool
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NeatWordsTest {
    private var next = 0

    /** A box for every letter: 0.5 wide, 0.7 high, on the baseline. */
    private val boxes = Letters { text ->
        text.indices.filter { text[it] != ' ' }.map { i -> listOf(0.6f * i to 0f, 0.6f * i to -0.7f, 0.6f * i + 0.5f to -0.7f, 0.6f * i + 0.5f to 0f, 0.6f * i to 0f) }
    }

    private fun stroke(vararg points: Pair<Float, Float>) = Stroke("s${next++}", Tool.PEN, 0xFF1B2A6B, 4f, points.map { InkPoint(it.first, it.second, 0) })

    /** A round letter around ([x], [y]). */
    private fun letter(x: Float, y: Float, r: Float = 20f) = stroke(*(0..20).map { x + r * cos(it * 0.314f) to y + r * sin(it * 0.314f) }.toTypedArray())

    private fun word(x: Float, y: Float) = listOf(letter(x, y), letter(x + 50f, y), letter(x + 100f, y))

    private fun place(ink: List<Stroke>, text: String, before: NeatWords.Line? = null) = NeatWords.place(ink, text, boxes, before) { "n${next++}" }

    @Test
    fun `words come out where they were written and as large`() {
        val ink = word(100f, 200f) + word(320f, 200f)
        val neat = place(ink, "abc def")!!.strokes
        assertEquals(2, neat.size)
        assertTrue(neat.all { it.fill && it.color == 0xFF1B2A6B })
        for ((clean, x) in neat.zip(listOf(100f, 320f))) {
            val b = Bounds.of(clean)
            assertEquals(x - 20f, b.left, 4f)
            assertEquals(222f, b.bottom, 4f)
            assertEquals(178f, b.top, 6f)
            assertTrue(b.right <= x + 126f)
        }
    }

    @Test
    fun `arabic words are placed from the right`() {
        val neat = place(word(100f, 200f) + word(320f, 200f), "كتب درس")!!.strokes
        assertEquals(442f, Bounds.of(neat[0]).right, 4f)
        assertEquals(222f, Bounds.of(neat[1]).right, 4f)
    }

    @Test
    fun `the next words on a line match the ones before them`() {
        val first = place(word(100f, 200f), "abc")!!
        val higher = listOf(letter(320f, 197f, 23f), letter(370f, 197f, 23f))
        assertEquals(first.line, place(higher, "de", first.line)!!.line)
        // Another line, or much larger writing, starts afresh.
        assertTrue(place(word(100f, 300f), "abc", first.line)!!.line != first.line)
        assertTrue(place(listOf(letter(320f, 175f, 45f)), "D", first.line)!!.line != first.line)
    }

    @Test
    fun `clean words wider than the writing do not run into each other`() {
        fun narrow(x: Float) = listOf(letter(x, 200f), letter(x + 30f, 200f), letter(x + 60f, 200f))
        val ink = narrow(100f) + narrow(230f)
        for ((text, rtl) in listOf("abcdef abcdef" to false, "كتبدرس كتبدرس" to true)) {
            for (before in listOf(null, NeatWords.Line(57f, 220f))) {
                val (first, second) = place(ink, text, before)!!.strokes.map { Bounds.of(it) }
                val gap = if (rtl) first.left - second.right else second.left - first.right
                assertTrue(gap > 5f, "$text, gap $gap")
                assertEquals(first.bottom - first.top, second.bottom - second.top, 0.5f)
                assertTrue(first.bottom - first.top > 25f, "still large enough to read")
            }
        }
    }

    @Test
    fun `text with more words than groups of ink still fits`() {
        val neat = place(listOf(letter(100f, 200f)), "a b c")!!.strokes
        assertEquals(1, neat.size)
        assertNotNull(neat.single().points.firstOrNull { it.jump })
    }

    @Test
    fun `a whole word is never swapped for a reading of one letter`() {
        // The tablet read a real Arabic word in seven strokes as a lone alif.
        assertNull(place(word(100f, 200f) + word(250f, 200f), "ا"))
        assertNull(place(word(100f, 200f), "I"))
        assertNotNull(place(word(100f, 200f), "abc"))
        assertNotNull(place(listOf(letter(100f, 200f)), "a"))
    }

    @Test
    fun `lines are told apart and dots stay with their word`() {
        val dot = stroke(110f to 165f, 111f to 165f)
        val lines = NeatWords.lines(word(100f, 200f) + dot + word(100f, 290f))
        assertEquals(listOf(4, 3), lines.map { it.size })
    }

    @Test
    fun `formulas, lines and drawings are left alone`() {
        fun may(vararg ink: Stroke) = NeatWords.mayBeWords(ink.toList(), 4.6f)
        assertTrue(may(*word(100f, 200f).toTypedArray()))
        assertFalse(may(stroke(100f to 100f, 100f to 200f)), "a lone line")
        assertFalse(may(letter(100f, 200f, 100f)), "too large for a letter")
        assertFalse(may(letter(100f, 200f), stroke(140f to 192f, 170f to 192f), stroke(140f to 206f, 170f to 206f), letter(210f, 200f)), "equals")
        assertFalse(may(letter(100f, 180f), stroke(70f to 210f, 200f to 210f)), "underlined")
        // E and T are letters.
        assertTrue(may(stroke(100f to 180f, 100f to 220f), stroke(100f to 180f, 125f to 180f), stroke(100f to 200f, 120f to 200f), stroke(100f to 220f, 125f to 220f)), "E")
        assertTrue(may(stroke(85f to 180f, 115f to 180f), stroke(100f to 180f, 100f to 220f)), "T")
        assertTrue(NeatWords.isWords("Wind Power 2"))
        assertTrue(NeatWords.isWords("القانون الأول"))
        assertFalse(NeatWords.isWords("P=GAN"))
        // What the tablet made of a real "P=npgQH" whose equals sign was one stroke.
        for (formula in listOf("Pew P gQH", "Pen P 9QH", "kWh")) assertFalse(NeatWords.isWords(formula), formula)
        for (words in listOf("HVDC line", "Zone A", "Unit 12")) assertTrue(NeatWords.isWords(words), words)
        assertFalse(NeatWords.isWords("..."))
    }
}
