package com.sabbora.core.doc

import com.sabbora.core.ink.InkPoint
import com.sabbora.core.ink.Stroke
import com.sabbora.core.ink.Tool
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PageStateTest {
    private fun stroke(id: String, x: Float = 0f) =
        Stroke(id, Tool.PEN, 0xFF000000, 4f, listOf(InkPoint(x, 10f, 0), InkPoint(x + 100f, 10f, 50)))

    private fun write(id: String, at: Int) = Edit("write-$id", "p", add = listOf(PlacedStroke(at, stroke(id))))
    private fun PageState.ids() = page.strokes.map { it.id }

    private fun threeStrokes() = PageState(Page("p")).apply {
        apply(write("a", 0)); apply(write("b", 1)); apply(write("c", 2))
    }

    @Test
    fun `undo puts erased strokes back in their places`() {
        val s = threeStrokes()
        s.apply(Edit("erase", "p", remove = listOf("a", "b")))
        assertEquals(listOf("c"), s.ids())
        s.undo("u1")
        assertEquals(listOf("a", "b", "c"), s.ids())
        s.redo("r1")
        assertEquals(listOf("c"), s.ids())
    }

    @Test
    fun `a new edit clears redo`() {
        val s = threeStrokes()
        s.undo("u1")
        assertTrue(s.canRedo)
        s.apply(write("d", 2))
        assertFalse(s.canRedo)
        assertNull(s.redo("r1"))
    }

    @Test
    fun `both sides end up equal after undo and redo`() {
        val tablet = threeStrokes()
        val laptop = threeStrokes()
        listOfNotNull(tablet.undo("u1"), tablet.undo("u2"), tablet.redo("r1")).forEach(laptop::apply)
        assertEquals(tablet.page, laptop.page)
        assertEquals(listOf("a", "b"), laptop.ids())
        laptop.undo("u3")?.let(tablet::apply)
        assertEquals(listOf("a"), tablet.ids())
        assertEquals(tablet.page, laptop.page)
    }

    @Test
    fun `replaying edits on a saved page changes nothing`() {
        val edits = listOf(write("a", 0), write("b", 1), Edit("erase", "p", remove = listOf("a")))
        val first = PageState(Page("p")).apply { edits.forEach(::apply) }
        val replayed = PageState(first.page).apply { edits.forEach(::apply) }
        assertEquals(first.page, replayed.page)
        assertFalse(first.apply(edits[1]))
    }

    @Test
    fun `background change can be undone`() {
        val s = PageState(Page("p", background = Background.LINES))
        s.apply(Edit("bg", "p", background = Background.GRID))
        s.undo("u1")
        assertEquals(Background.LINES, s.page.background)
    }

    @Test
    fun `edit for another page is ignored`() {
        assertFalse(PageState(Page("p")).apply(write("a", 0).copy(pageId = "q")))
    }

    @Test
    fun `eraser hits only what it crosses`() {
        val strokes = listOf(stroke("near"), stroke("far", x = 500f))
        assertEquals(listOf("near"), Eraser.hit(strokes, 50f, 0f, 50f, 30f, 5f))
        assertEquals(emptyList(), Eraser.hit(strokes, 300f, 0f, 300f, 30f, 5f))
    }

    @Test
    fun `fast eraser does not skip over a line`() {
        assertEquals(listOf("near"), Eraser.hit(listOf(stroke("near")), 50f, -200f, 50f, 200f, 5f))
    }

    private fun written(vararg x: Float, background: Background = Background.LINES) = Page(
        "p", background = background,
        strokes = x.map { com.sabbora.core.ink.Stroke("$it", com.sabbora.core.ink.Tool.PEN, 0, 4f, listOf(com.sabbora.core.ink.InkPoint(it, 50f, 0))) },
    )

    @Test
    fun `page written from the right grows and shrinks on its left`() {
        val s = PageState(written(900f, 500f))
        val before = s.page
        assertTrue(s.apply(resized("r", s.page, PageSize(1500f, 2000f))!!))
        assertEquals(PageSize(1500f, 2000f), s.page.size)
        assertEquals(listOf(1400f, 1000f), s.page.strokes.map { it.points[0].x })
        s.apply(resized("r2", s.page, PageSize(800f, 800f))!!)
        assertEquals(listOf(700f, 300f), s.page.strokes.map { it.points[0].x })
        s.undo("u")
        s.undo("u2")
        assertEquals(before, s.page)
        s.redo("d")
        assertEquals(1500f, s.page.width)
    }

    @Test
    fun `page written from the left grows on its right and an empty one just changes`() {
        assertEquals(0f, resized("r", written(100f, 500f), PageSize(1500f, 1414f))!!.shiftX)
        assertEquals(0f, resized("r", Page("p"), PageSize(1500f, 1414f))!!.shiftX)
        assertNull(resized("r", Page("p"), PageSize(1000f, 1414f)))
    }

    @Test
    fun `drawing on squares stays on the squares`() {
        assertEquals(484f, resized("r", written(900f, background = Background.GRID), PageSize(1500f, 1414f))!!.shiftX)
    }

    @Test
    fun `ink erased before the page grew comes back in its place`() {
        val s = PageState(written(900f, 500f))
        s.apply(Edit("e", "p", remove = listOf("500.0")))
        s.apply(resized("r", s.page, PageSize(1500f, 1414f))!!)
        s.undo("u")
        s.undo("u2")
        assertEquals(listOf(900f, 500f), s.page.strokes.map { it.points[0].x })
    }

    @Test
    fun `typed sizes are read in both kinds of digits and kept within reason`() {
        assertEquals(800f, sideOf(" 800 "))
        assertEquals(1200f, sideOf("١٢٠٠"))
        for (bad in listOf("", "12", "99999", "-800", "abc")) assertNull(sideOf(bad), bad)
    }
}
