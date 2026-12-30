package com.sabbora.desktop

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import com.sabbora.core.doc.Bounds
import com.sabbora.core.net.Msg
import com.sabbora.desktop.ui.TextPicture
import com.sabbora.desktop.ui.isArabic
import com.sabbora.desktop.ui.tidy
import org.junit.jupiter.api.io.TempDir
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PasteTest {
    @TempDir
    lateinit var root: File

    private fun content(vararg things: Pair<DataFlavor, Any>) = object : Transferable {
        override fun getTransferDataFlavors() = things.map { it.first }.toTypedArray()
        override fun isDataFlavorSupported(flavor: DataFlavor) = things.any { it.first == flavor }
        override fun getTransferData(flavor: DataFlavor) = things.firstOrNull { it.first == flavor }?.second ?: throw UnsupportedFlavorException(flavor)
    }

    private val screen = sampleScreen(400, 100)
    private fun pixels(image: BufferedImage) = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)

    @Test
    fun `a picture, words and files are told apart`() {
        assertContentEquals(pixels(screen), pixels(assertIs<Copied.Picture>(Copied.of(content(DataFlavor.imageFlavor to screen))).image))
        assertEquals("كلام", assertIs<Copied.Text>(Copied.of(StringSelection("كلام"))).text)
        val files = listOf(File(root, "a.pdf"))
        assertEquals(files, assertIs<Copied.Files>(Copied.of(content(DataFlavor.javaFileListFlavor to files, DataFlavor.stringFlavor to "a.pdf"))).files)
        assertNull(Copied.of(StringSelection("  \n ")))
        assertNull(Copied.of(content()))
    }

    @Test
    fun `when a program gives both, what was meant is taken`() {
        fun both(text: String) = Copied.of(content(DataFlavor.stringFlavor to text, DataFlavor.imageFlavor to screen))
        assertIs<Copied.Text>(both("A line from Word."))
        assertIs<Copied.Picture>(both("V\tI\n5\t2"))
        assertIs<Copied.Picture>(both("https://example.com/a.png"))
        assertIs<Copied.Text>(Copied.of(StringSelection("https://example.com")))
        assertIs<Copied.Text>(Copied.of(StringSelection("a\tb")))
    }

    @Test
    fun `a picture without any transparency set is not taken for an invisible one`() {
        val zero = BufferedImage(20, 20, BufferedImage.TYPE_INT_ARGB).apply { for (x in 0 until 20) setRGB(x, 5, 0x00C0392B) }
        val seen = assertIs<Copied.Picture>(Copied.of(content(DataFlavor.imageFlavor to zero))).image
        assertEquals(0xFFC0392B.toInt(), seen.getRGB(3, 5))
        val half = BufferedImage(20, 20, BufferedImage.TYPE_INT_ARGB).apply { for (x in 0 until 20) setRGB(x, 5, 0xFFC0392B.toInt()) }
        assertEquals(0, assertIs<Copied.Picture>(Copied.of(content(DataFlavor.imageFlavor to half))).image.getRGB(0, 0) ushr 24)
    }

    @Test
    fun `copied picture lands in sight, point for point, is saved, and can be undone`() {
        AppState(root).use {
            it.view(Msg.View(it.page.id, 200f, 600f, 400f, 300f))
            it.paste(Copied.Picture(screen))
            assertNull(it.notice)
            val stroke = it.page.strokes.single()
            val b = Bounds.of(stroke)
            assertEquals(400f, (b.left + b.right) / 2, 1f)
            assertEquals(750f, (b.top + b.bottom) / 2, 1f)
            assertEquals(4f, (b.right - b.left) / (b.bottom - b.top), 0.02f)
            assertContentEquals(pixels(screen).map { p -> p or (0xFF shl 24) }, pixels(ImageIO.read(it.pictures.files.find(stroke.picture!!)!!)).toList())
            it.undo()
            assertTrue(it.page.strokes.isEmpty())
            it.redo()
        }
        AppState(root).use { assertEquals(1, it.page.strokes.size) }
    }

    @Test
    fun `small picture is not blown up, and the next one goes below it`() {
        AppState(root).use {
            repeat(3) { _ -> it.paste(Copied.Picture(sampleScreen(100, 40))) }
            val boxes = it.page.strokes.map(Bounds::of)
            for (b in boxes) assertEquals(126f, b.right - b.left, 1f)
            for ((above, below) in boxes.zipWithNext()) assertTrue(below.top > above.bottom)
        }
    }

    @Test
    fun `where the tablet shows no free place, pictures lie over each other but none is hidden`() {
        AppState(root).use {
            it.view(Msg.View(it.page.id, 0f, 0f, 1000f, 580f))
            repeat(4) { _ -> it.paste(Copied.Picture(sampleScreen(1200, 900))) }
            val boxes = it.page.strokes.map(Bounds::of)
            assertEquals(4, boxes.map { b -> b.left to b.top }.toSet().size)
            for (b in boxes) assertTrue(b.left >= 0f && b.right <= 1000f && b.top >= 0f && (b.top + b.bottom) / 2 < 580f, "$b")
        }
    }

    @Test
    fun `words are as large as the tablet's zoom calls for, and stay on the page`() {
        AppState(root).use {
            it.paste(Copied.Text("V = I × R"))
            val plain = Bounds.of(it.page.strokes.single())
            assertTrue(plain.right - plain.left in 60f..250f, "$plain")
            assertTrue(plain.bottom - plain.top in 30f..60f, "$plain")
            it.view(Msg.View(it.page.id, 0f, 0f, 250f, 150f))
            it.paste(Copied.Text("V = I × R"))
            val near = Bounds.of(it.page.strokes.last())
            assertEquals((plain.right - plain.left) / 4, near.right - near.left, 3f)
            it.paste(Copied.Text(List(20) { n -> "سطر رقم $n" }.joinToString("\n")))
            val list = Bounds.of(it.page.strokes.last())
            assertTrue(list.top >= 0f && list.bottom <= it.page.height, "$list")
        }
    }

    @Test
    fun `long text goes on new pages with nothing left out`() {
        AppState(root).use {
            it.paste(Copied.Text(List(200) { n -> "سطر رقم $n من ملزمة طويلة" }.joinToString("\n")))
            // Thirty lines or so fit on one.
            assertTrue(it.notebook.pages.size - 1 in 6..9, "${it.notebook.pages.size}")
            assertEquals(1, it.pageIndex)
            assertNotNull(it.pictures.get(it.page.backdrop!!.picture))
            assertTrue(it.notice!!.contains("${it.notebook.pages.size - 1}"))
        }
        val inside = { image: org.jetbrains.skia.Image -> org.jetbrains.skia.Bitmap.makeFromImage(image).let { b -> (0 until b.height step 3).count { y -> (0 until b.width step 3).any { x -> b.getAlphaf(x, y) > 0.5f } } } }
        val one = TextPicture.pages(List(10) { "سطر" }.joinToString("\n")).single()
        val many = TextPicture.pages(List(100) { "سطر" }.joinToString("\n")).toList()
        assertEquals(10f, many.sumOf { p -> inside(p.image) }.toFloat() / inside(one.image), 0.4f)
    }

    @Test
    fun `a paragraph longer than a page is split between its lines, and one endless word ends`() {
        assertEquals(3, TextPicture.pages("كلمة ".repeat(1_000)).count())
        assertTrue(TextPicture.pages("x".repeat(20_000)).count() > 3)
        val address = TextPicture.one("https://example.com/" + "a".repeat(500), 28f, 800f)
        assertTrue(address.width <= 800f && address.height > 100f)
    }

    @Test
    fun `too much text, a wrong file and an empty clipboard are explained`() {
        AppState(root).use {
            it.paste(null)
            assertTrue(it.notice!!.contains("كوبي"))
            it.paste(Copied.Text("a".repeat(200_000)))
            assertTrue(it.notice!!.contains("طويل"))
            it.paste(Copied.Files(listOf(File(root, "a.docx").apply { writeText("x") })))
            assertTrue(it.notice!!.contains("a.docx"))
            assertTrue(it.page.strokes.isEmpty())
            it.paste(Copied.Files(listOf(samplePicture(File(root, "a.png")))))
            assertNull(it.notice)
            assertEquals(1, it.page.strokes.size)
        }
    }

    @Test
    fun `each line starts on the side of its language`() {
        assertTrue(isArabic("Voltage هو فرق الجهد"))
        assertTrue(isArabic("1. قانون أوم"))
        assertFalse(isArabic("Find the power of محطة"))
        assertFalse(isArabic("V = 5"))
        assertEquals("a\n\nb    c", tidy("\r\n a".trimStart(' ') .replace(" a", "a") + "\r\n\r\nb\tc\u0000  \r\n\r\n"))
    }

    @OptIn(InternalComposeUiApi::class)
    @Test
    fun `ctrl+v pastes once for each press, and leaves words to a text field`() {
        var words = false
        var pasted = 0
        val keys = PasteKeys({ words }) { pasted++ }
        fun key(type: KeyEventType, ctrl: Boolean = true) = KeyEvent(Key.V, type, isCtrlPressed = ctrl)

        repeat(5) { assertTrue(keys.before(key(KeyEventType.KeyDown))) }
        assertEquals(1, pasted)
        keys.before(key(KeyEventType.KeyUp))
        words = true
        assertFalse(keys.before(key(KeyEventType.KeyDown)))
        assertEquals(1, pasted)
        // No text field took it.
        assertTrue(keys.after(key(KeyEventType.KeyDown)))
        assertEquals(2, pasted)
        keys.before(key(KeyEventType.KeyUp))
        assertFalse(keys.after(key(KeyEventType.KeyDown, ctrl = false)))
    }
}
