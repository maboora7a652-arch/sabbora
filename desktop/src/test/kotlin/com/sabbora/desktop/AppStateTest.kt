package com.sabbora.desktop

import com.sabbora.core.doc.Edit
import com.sabbora.core.doc.PageSize
import com.sabbora.core.doc.PlacedStroke
import com.sabbora.core.doc.Template
import com.sabbora.core.doc.size
import com.sabbora.core.ink.InkPoint
import com.sabbora.core.ink.Stroke
import com.sabbora.core.ink.Tool
import com.sabbora.core.net.Msg
import com.sabbora.core.net.NavKind
import com.sabbora.core.net.SplitTo
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppStateTest {
    @TempDir
    lateinit var root: File

    private fun stroke(id: String) = Stroke(id, Tool.PEN, 0xFF000000, 4f, listOf(InkPoint(1f, 2f, 0)))
    private fun write(id: String, pageId: String) =
        Edit("e-$id", pageId, add = listOf(PlacedStroke(Int.MAX_VALUE, stroke(id))))

    @Test
    fun `tablet strokes are saved and come back`() {
        AppState(root).use { it.applyEdit(write("a", it.page.id)) }
        AppState(root).use { assertEquals(listOf("a"), it.page.strokes.map(Stroke::id)) }
    }

    @Test
    fun `offline stroke lands on the page it was written on`() {
        AppState(root).use {
            val first = it.page.id
            it.go(NavKind.NEW)
            it.applyEdit(write("late", first))
            assertTrue(it.page.strokes.isEmpty())
            it.go(NavKind.PREVIOUS)
            assertEquals(listOf("late"), it.page.strokes.map(Stroke::id))
        }
    }

    @Test
    fun `new page goes after the current one and keeps its background`() {
        AppState(root).use {
            val first = it.page
            it.go(NavKind.NEW)
            it.go(NavKind.PREVIOUS)
            it.go(NavKind.NEW)
            assertEquals(1, it.pageIndex)
            assertEquals(3, it.notebook.pages.size)
            assertEquals(first.background, it.page.background)
        }
    }

    @Test
    fun `live ink is replaced from the changed point and removed when saved`() {
        AppState(root).use {
            fun p(x: Int) = InkPoint(x.toFloat(), 0f, 0)
            it.live(Msg.Live("s", Tool.PEN, 0xFF000000, 4f, 0, listOf(p(1), p(2), p(3)), it.page.id))
            it.live(Msg.Live("s", Tool.PEN, 0xFF000000, 4f, 2, listOf(p(30), p(40)), it.page.id))
            assertEquals(listOf(1f, 2f, 30f, 40f), it.live!!.points.map(InkPoint::x))
            it.applyEdit(write("s", it.page.id))
            assertNull(it.live)
        }
    }

    @Test
    fun `undo on the laptop is saved`() {
        AppState(root).use {
            it.applyEdit(write("a", it.page.id))
            it.undo()
        }
        AppState(root).use { assertTrue(it.page.strokes.isEmpty()) }
    }

    @Test
    fun `page size is saved, undone, and used for the next page`() {
        AppState(root).use {
            it.resize(PageSize(800f, 900f))
            it.go(NavKind.NEW)
            assertEquals(PageSize(800f, 900f), it.page.size)
        }
        AppState(root).use {
            it.go(NavKind.PREVIOUS)
            assertEquals(PageSize(800f, 900f), it.page.size)
            it.resize(PageSize(1200f, 900f))
            it.undo()
            assertEquals(PageSize(800f, 900f), it.page.size)
            it.createNotebook("جديد")
            assertEquals(Template.A4.size, it.page.size)
        }
    }

    @Test
    fun `tablet's place counts only for the page on screen`() {
        AppState(root).use {
            it.view(Msg.View("other", 0f, 0f, 1000f, 580f))
            assertNull(it.view)
            it.view(Msg.View(it.page.id, 0f, 300f, 1000f, 580f))
            assertEquals(300f, it.view!!.top)
            it.go(NavKind.NEW)
            assertNull(it.view)
        }
    }

    @Test
    fun `pin stays the same between runs`() {
        val pin = AppState(root).use { it.pin }
        assertEquals(6, pin.length)
        assertEquals(pin, AppState(root).use { it.pin })
    }

    @Test
    fun `adb device list is understood`() {
        val text = "List of devices attached\r\n52003abc\tdevice\r\nxyz\tunauthorized\r\n\r\n"
        assertEquals(mapOf("52003abc" to "device", "xyz" to "unauthorized"), parseUsbDevices(text))
        assertEquals(emptyMap(), parseUsbDevices("* daemon started successfully\nList of devices attached\n"))
    }

    @Test
    fun `phones on wifi and emulators are not taken for the tablet`() {
        val text = "adb-17ec-4hB._adb-tls-connect._tcp\tdevice\n192.168.1.5:5555\tdevice\nemulator-5554\tdevice\n5200\tdevice\n"
        assertEquals(mapOf("5200" to "device"), parseUsbDevices(text))
    }

    @Test
    fun `second page is written, saved and undone apart from the first`() {
        AppState(root).use {
            val first = it.page.id
            it.split(SplitTo.OPEN)
            val second = it.beside!!.page.id
            assertEquals(listOf(first, second), it.notebook.pages)
            it.applyEdit(write("above", first))
            it.applyEdit(write("below", second))
            it.live(Msg.Live("l", Tool.PEN, 0xFF000000, 4f, 0, listOf(InkPoint(1f, 1f, 0)), second))
            assertNull(it.live)
            assertEquals("l", it.beside!!.live!!.id)
            assertEquals(listOf("above"), it.page.strokes.map(Stroke::id))
            assertEquals(listOf("below"), it.beside!!.page.strokes.map(Stroke::id))
            it.undo()
            assertTrue(it.page.strokes.isEmpty())
            assertEquals(1, it.beside!!.page.strokes.size)
            it.split(SplitTo.CLOSE)
            assertNull(it.beside)
            it.go(NavKind.NEXT)
            assertEquals(listOf("below"), it.page.strokes.map(Stroke::id))
        }
    }

    @Test
    fun `the two pages are never the same one`() {
        AppState(root).use {
            val a = it.page.id
            it.go(NavKind.NEW)
            it.go(NavKind.NEW)
            it.go(NavKind.PREVIOUS)
            it.go(NavKind.PREVIOUS)
            val (_, b, c) = it.notebook.pages
            it.split(SplitTo.OPEN)
            assertEquals(b, it.beside!!.page.id)
            // Going on to the page below swaps the two.
            it.go(NavKind.NEXT)
            assertEquals(b to a, it.page.id to it.beside!!.page.id)
            it.split(SplitTo.NEXT)
            assertEquals(c, it.beside!!.page.id)
            it.split(SplitTo.PREVIOUS)
            assertEquals(a, it.beside!!.page.id)
            it.split(SplitTo.PAGE, b)
            assertEquals(a, it.beside!!.page.id)
            it.split(SplitTo.NEW)
            assertEquals(4, it.notebook.pages.size)
            assertEquals(b, it.page.id)
            assertEquals(b, it.notebook.pages[it.pageIndex])
            it.createNotebook("جديد")
            assertNull(it.beside)
        }
    }

    @Test
    fun `dropped image lands in sight, small enough and the right way round`() {
        AppState(root).use {
            it.view(Msg.View(it.page.id, 200f, 600f, 400f, 300f))
            it.import(listOf(samplePicture(File(root, "رسمة.png"))))
            assertNull(it.notice)
            val stroke = it.page.strokes.single()
            val b = com.sabbora.core.doc.Bounds.of(stroke)
            assertEquals(2f, (b.right - b.left) / (b.bottom - b.top), 0.02f)
            assertEquals(400f, (b.left + b.right) / 2, 1f)
            assertEquals(750f, (b.top + b.bottom) / 2, 1f)
            val stored = it.pictures.get(stroke.picture!!)!!
            assertEquals(2000 to 1000, stored.width to stored.height)
            it.undo()
            assertTrue(it.page.strokes.isEmpty())
            it.redo()
            assertEquals(1, it.page.strokes.size)
        }
    }

    @Test
    fun `see-through picture stays see-through`() {
        AppState(root).use {
            it.import(listOf(samplePicture(File(root, "a.png"), 300, 300, java.awt.image.BufferedImage.TYPE_INT_ARGB)))
            assertTrue(it.page.strokes.single().picture!!.endsWith(".png"))
        }
    }

    @Test
    fun `pages of a pdf follow the open page`() {
        AppState(root).use {
            val before = it.page.id
            it.go(NavKind.NEW)
            it.go(NavKind.PREVIOUS)
            it.import(listOf(samplePdf(File(root, "شيت.pdf"))))
            assertNull(it.notice)
            assertEquals(4, it.notebook.pages.size)
            assertEquals(before, it.notebook.pages[0])
            assertEquals(1, it.pageIndex)
            assertEquals(1000f, it.page.width, 1f)
            assertEquals(1414f, it.page.height, 2f)
            assertTrue(it.pictures.get(it.page.backdrop!!.picture)!!.height == 2000)
            it.go(NavKind.NEXT)
            assertTrue(it.page.width > it.page.height)
        }
    }

    @Test
    fun `a file that cannot be opened is named and changes nothing`() {
        AppState(root).use {
            val bad = File(root, "notes.docx").apply { writeText("hello") }
            val broken = File(root, "broken.pdf").apply { writeText("%PDF-1.4 nothing here") }
            it.import(listOf(bad, broken))
            assertTrue("notes.docx" in it.notice!! && "broken.pdf" in it.notice!!)
            assertTrue(it.page.strokes.isEmpty())
            assertEquals(1, it.notebook.pages.size)
        }
    }

    @Test
    fun `only the chosen pages are exported, in the order asked for`() {
        AppState(root).use {
            it.resize(PageSize(800f, 900f))
            it.go(NavKind.NEW)
            it.resize(PageSize(1200f, 900f))
            it.go(NavKind.NEW)
            it.resize(PageSize(1000f, 900f))
            val (a, _, c) = it.notebook.pages
            val out = File(root, "out.pdf")
            it.exportPdf(out, listOf(c, a, "no such page"))
            org.apache.pdfbox.Loader.loadPDF(out).use { doc ->
                assertEquals(listOf(595f, 476f), doc.pages.map { p -> p.mediaBox.width.toInt().toFloat() })
            }
        }
    }

    @Test
    fun `selected problem is read and the lines go to the tablet`() {
        val asked = ArrayList<List<String>>()
        var fails = false
        val reader = object : ProblemReader {
            override var present = true
            override fun read(strokes: List<Stroke>): Reading {
                asked += strokes.map { it.id }
                if (fails) throw java.io.IOException("the reader ended")
                return Reading(listOf("5+6="), 0.8f)
            }
            override fun close() = Unit
        }
        AppState(root, port = 0, reader = reader).use { state ->
            state.startServer()
            Listener(File(root, "outbox.txt"), state.serverPort).use { tablet ->
                tablet.await<Msg.Snapshot>("first page")
                listOf("a", "b", "c").forEach { tablet.client.submit(write(it, state.page.id)) }
                // The ink goes first, so the laptop has it when it is asked.
                tablet.client.tell(Msg.Calculate("1", state.page.id, listOf("a", "c")))
                assertEquals(Msg.Problem("1", listOf("5+6="), 0.8f), tablet.await<Msg.Problem>("problem"))
                assertEquals(listOf("a", "c"), asked.single())
                fails = true
                tablet.client.tell(Msg.Calculate("2", state.page.id, listOf("a")))
                assertEquals(emptyList(), tablet.await<Msg.Problem>("not read") { it.id == "2" }.lines)
                reader.present = false
                tablet.client.tell(Msg.Calculate("3", state.page.id, listOf("a")))
                assertNull(tablet.await<Msg.Problem>("no reader") { it.id == "3" }.lines)
            }
        }
    }

    @Test
    fun `tablet gets pictures, small pages, a second page and a pdf`() {
        AppState(root, port = 0).use { state ->
            state.startServer()
            Listener(File(root, "outbox.txt"), state.serverPort).use { tablet ->
                tablet.await<Msg.Snapshot>("first page")
                state.import(listOf(samplePicture(File(root, "a.png"))))
                val id = state.page.strokes.single().picture!!
                tablet.client.tell(Msg.Want(id))
                assertTrue(tablet.await<Msg.Picture>("picture").data.length > 1000)

                tablet.client.tell(Msg.Split(SplitTo.OPEN))
                val beside = tablet.await<Msg.Beside>("second page") { it.page != null }.page!!
                assertEquals(1, beside.index)
                assertEquals(2, beside.count)

                tablet.client.tell(Msg.AskThumbs)
                assertEquals(state.notebook.pages, tablet.await<Msg.Thumbs>("small pages").pages.map { it.pageId })
                tablet.client.tell(Msg.Export(listOf(beside.page.id)))
                val pdf = tablet.await<Msg.Pdf>("pdf")
                assertEquals("كشكول جديد.pdf", pdf.name)
                org.apache.pdfbox.Loader.loadPDF(kotlin.io.encoding.Base64.decode(pdf.data!!)).use { assertEquals(1, it.numberOfPages) }

                // A picture that is only on the tablet is asked for.
                val mine = com.sabbora.core.doc.PictureFiles.newId(png = false)
                tablet.client.tell(Msg.Insert(listOf(com.sabbora.core.doc.NewPage(1000f, 700f, mine))))
                tablet.await<Msg.Want>("wants the picture") { it.id == mine }
                tablet.client.tell(Msg.Picture(mine, kotlin.io.encoding.Base64.encode(byteArrayOf(1, 2, 3))))
                val end = System.nanoTime() + 10_000_000_000
                while (state.pictures.files.find(mine) == null) { check(System.nanoTime() < end); Thread.sleep(10) }
                assertEquals(700f, state.page.height)
                assertEquals(mine, state.page.backdrop!!.picture)
            }
        }
    }
}
