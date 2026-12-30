package com.sabbora.desktop

import com.sabbora.core.doc.Backdrop
import com.sabbora.core.doc.Background
import com.sabbora.core.doc.Edit
import com.sabbora.core.doc.Page
import com.sabbora.core.doc.PlacedStroke
import com.sabbora.core.doc.pictureStroke
import com.sabbora.core.ink.InkPoint
import com.sabbora.core.ink.Stroke
import com.sabbora.core.ink.Tool
import com.sabbora.desktop.store.NotebookStore
import com.sabbora.desktop.store.PdfExport
import org.apache.pdfbox.Loader
import org.apache.pdfbox.rendering.PDFRenderer
import org.junit.jupiter.api.io.TempDir
import java.awt.Color
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StoreTest {
    @TempDir
    lateinit var root: File

    private fun stroke(id: String, y: Float, tool: Tool = Tool.PEN, color: Long = 0xFF1A2B3C) =
        Stroke(id, tool, color, 8f, List(20) { InkPoint(100f + it * 20f, y, it * 12L) })

    private fun edit(id: String, pageId: String, y: Float = 200f) =
        Edit("e-$id", pageId, add = listOf(PlacedStroke(Int.MAX_VALUE, stroke(id, y))))

    @Test
    fun `strokes are there after the program is killed`() {
        val store = NotebookStore(root)
        val book = store.create("محاضرة", Background.GRID)
        listOf("a", "b").forEach { store.append(book.id, edit(it, book.pages[0])) }

        val again = NotebookStore(root)
        val page = again.load(again.list().single().id, book.pages[0])
        assertEquals(listOf("a", "b"), page.strokes.map { it.id })
        assertEquals(Background.GRID, page.background)
    }

    @Test
    fun `a cut-off journal line loses only itself`() {
        val store = NotebookStore(root)
        val book = store.create("x", Background.BLANK)
        val pageId = book.pages[0]
        store.append(book.id, edit("a", pageId))
        File(root, "${book.id}/pages/$pageId.journal").appendText("\n{\"id\":\"e-cut\",\"pageId\":\"")
        store.append(book.id, edit("b", pageId))
        assertEquals(listOf("a", "b"), store.load(book.id, pageId).strokes.map { it.id })
    }

    @Test
    fun `compacting keeps the page and removes the journal`() {
        val store = NotebookStore(root)
        val book = store.create("x", Background.BLANK)
        val pageId = book.pages[0]
        store.append(book.id, edit("a", pageId))
        store.compact(book, store.load(book.id, pageId))
        assertTrue(!File(root, "${book.id}/pages/$pageId.journal").exists())
        assertEquals(listOf("a"), store.load(book.id, pageId).strokes.map { it.id })
    }

    @Test
    fun `titles with arabic and reserved characters are kept`() {
        val store = NotebookStore(root)
        val title = "دوائر/كهربا: a?*"
        store.rename(store.create("x", Background.BLANK), title)
        assertEquals(title, NotebookStore(root).list().single().title)
    }

    @Test
    fun `newest notebook comes first and a broken one is skipped`() {
        var now = 1L
        val store = NotebookStore(root) { now++ }
        store.create("old", Background.BLANK)
        store.create("new", Background.BLANK)
        File(root, "junk").mkdirs()
        File(root, "junk/notebook.json").writeText("{")
        assertEquals(listOf("new", "old"), store.list().map { it.title })
    }

    @Test
    fun `pdf has every page and the ink is where it was written`() {
        val out = File(root, "دوائر.pdf")
        val pages = listOf(
            Page("1", background = Background.BLANK, strokes = listOf(stroke("a", 300f), stroke("dot", 900f).let { it.copy(points = it.points.take(1)) })),
            Page("2", background = Background.GRID, strokes = listOf(stroke("h", 500f, Tool.HIGHLIGHTER, 0x66FFD400))),
        )
        PdfExport.write(pages.asSequence(), out)

        Loader.loadPDF(out).use { doc ->
            assertEquals(2, doc.numberOfPages)
            val image = PDFRenderer(doc).renderImageWithDPI(0, 121f) // about 1000 px wide
            val k = image.width / 1000f
            fun dark(x: Float, y: Float) = (image.getRGB((x * k).toInt(), (y * k).toInt()) and 0xFF) < 128
            assertTrue(dark(300f, 300f))
            assertTrue(dark(100f, 900f), "single dot is missing")
            assertTrue(!dark(300f, 330f))
        }
    }

    @Test
    fun `pdf shows pictures, clean letters and shapes in parts`() {
        val picture = samplePicture(File(root, "a.png"), 400, 200)
        val hole = listOf(0f to 0f, 100f to 0f, 100f to 100f, 0f to 100f, 0f to 0f)
        val letter = Stroke("o", Tool.PEN, 0xFF000000, 1f, fill = true, points =
            hole.map { InkPoint(100f + it.first, 800f + it.second, 0) } +
                // The inside runs the other way round, as in a font.
                hole.reversed().mapIndexed { i, p -> InkPoint(130f + p.first * 0.4f, 830f + p.second * 0.4f, 0, jump = i == 0) })
        val parts = stroke("parts", 1200f).let { s -> s.copy(points = s.points.mapIndexed { i, p -> if (i == 10) p.copy(jump = true) else p }) }
        val page = Page(
            "1", background = Background.BLANK, backdrop = Backdrop("a.png", 1000f, 500f),
            strokes = listOf(pictureStroke("p", "a.png", 700f, 900f, 200f, 100f), letter, parts),
        )
        val out = File(root, "x.pdf")
        PdfExport.write(sequenceOf(page), out) { picture }
        Loader.loadPDF(out).use { doc ->
            val image = PDFRenderer(doc).renderImageWithDPI(0, 121f)
            val k = image.width / 1000f
            fun at(x: Float, y: Float) = Color(image.getRGB((x * k).toInt(), (y * k).toInt()))
            assertTrue(at(250f, 250f).red > 150 && at(750f, 250f).blue > 150, "backdrop")
            assertTrue(at(650f, 900f).red > 150 && at(750f, 900f).blue > 150, "picture")
            assertEquals(Color.WHITE, at(850f, 900f))
            assertTrue(at(110f, 850f).red < 60, "letter")
            assertEquals(Color.WHITE, at(150f, 850f), "hole in the letter")
            assertTrue(at(200f, 1200f).red < 128)
            assertEquals(Color.WHITE, at(290f, 1200f), "no line across the jump")
        }
    }
}
