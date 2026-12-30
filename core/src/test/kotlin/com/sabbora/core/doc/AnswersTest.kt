package com.sabbora.core.doc

import com.sabbora.core.ink.InkPoint
import com.sabbora.core.ink.Stroke
import com.sabbora.core.ink.Tool
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AnswersTest {
    private var next = 0
    private fun id() = "s${next++}"

    /** Every letter is a box half as wide as an em and 0.7 high. Spaces take room and draw nothing. */
    private val drawn = ArrayList<String>()
    private val letters = Letters { text ->
        drawn += text
        text.mapIndexedNotNull { i, c ->
            val x = 0.6f * i
            if (c == ' ') null else listOf(x to 0f, x + 0.5f to 0f, x + 0.5f to -0.7f, x to -0.7f)
        }
    }

    private fun sign(x: Float, y: Float, high: Float = 50f) =
        Stroke(id(), Tool.PEN, 0xFFC0392B, 4f, listOf(InkPoint(x, y, 0), InkPoint(x + 30f, y + high, 0)))
    private fun line(x: Float, y: Float, count: Int = 6) = (0 until count).map { sign(x + 50f * it, y) }
    private fun page(strokes: List<Stroke>) = Page("p", width = 1400f, height = 2000f, strokes = strokes)

    @Test
    fun `answer goes behind the last line, as high as its letters and in its colour`() {
        val problem = line(100f, 100f) + line(100f, 200f, 3)
        val answer = Answers.beside(problem, "= 42", page(problem), letters, ::id)!!
        val box = answer.box
        assertTrue(box.left > 230f && box.left < 290f, "$box")
        assertEquals(225f, (box.top + box.bottom) / 2, 1f)
        // The pen is 4 thick, and so are the letters it wrote.
        assertEquals(54f, box.bottom - box.top, 3f)
        assertEquals(0xFFC0392B, answer.color)
        assertTrue(answer.fill)
        assertEquals(3, answer.points.count { it.jump } + 1)
    }

    @Test
    fun `answer goes below where something is in the way or the page ends`() {
        val problem = line(100f, 100f)
        val note = line(420f, 100f)
        val under = Answers.beside(problem, "= 42", page(problem + note), letters, ::id)!!.box
        assertTrue(under.top > 150f && under.left < 110f, "$under")
        val more = line(100f, 180f, 10)
        val lower = Answers.beside(problem, "= 42", page(problem + note + more), letters, ::id)!!.box
        assertTrue(lower.top > 230f, "$lower")

        val late = line(1000f, 100f, 7)
        val long = Answers.beside(late, "x = 123.456 ,  y = 654.321", page(late), letters, ::id)!!.box
        assertTrue(long.top > 150f && long.left >= 0f && long.right <= 1402f, "$long")
    }

    @Test
    fun `small digits are large ones drawn small`() {
        val problem = line(100f, 100f)
        drawn.clear()
        val answer = Answers.beside(problem, "P₁ = 7×10¹²", page(problem), letters, ::id)!!
        assertEquals(listOf("0", "P", "1", "= 7×10", "12"), drawn)
        // The power stands out above the line and the index below it.
        assertTrue(answer.box.top < 95f && answer.box.bottom > 153f, "${answer.box}")
        assertNull(Answers.beside(problem, " ", page(problem), letters, ::id))
    }

    @Test
    fun `equals sign is not written twice`() {
        assertEquals("11", Answers.behind(listOf("2+3", "5+6="), "= 11"))
        assertEquals("= 11", Answers.behind(listOf("5+6"), "= 11"))
        assertEquals("x = 3", Answers.behind(listOf("x+1=4"), "x = 3"))
        assertEquals("= 11", Answers.behind(emptyList(), "= 11"))
    }

    @Test
    fun `answer without a problem goes where it is told and stays on the page`() {
        val box = Answers.at(700f, 500f, "= 42", 40f, 0x1B2A6B, 4f, page(emptyList()), letters, ::id)!!.box
        assertEquals(700f, (box.left + box.right) / 2, 2f)
        assertEquals(500f, (box.top + box.bottom) / 2, 2f)
        assertTrue(Answers.at(1390f, 500f, "= 42", 40f, 0x1B2A6B, 4f, page(emptyList()), letters, ::id)!!.box.right <= 1402f)
    }
}
