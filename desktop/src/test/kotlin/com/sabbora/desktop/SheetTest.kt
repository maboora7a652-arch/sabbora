package com.sabbora.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import com.sabbora.core.doc.Page
import com.sabbora.core.ink.InkPoint
import com.sabbora.core.ink.Stroke
import com.sabbora.core.ink.Tool
import com.sabbora.desktop.ui.Camera
import com.sabbora.desktop.ui.Sheet
import java.io.File
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SheetTest {
    private val pictures = Pictures(File("build/tmp/none"))
    private val camera = Camera(13.3f, 7.7f, 1.37f)

    private fun word(id: String, x: Float, y: Float, color: Long = 0xFF1B2A6B) =
        Stroke(id, Tool.PEN, color, 4.5f, List(80) { InkPoint(x + it * 0.6f, y + 12 * sin(it / 5f), it * 11L) })

    private fun Sheet.show(page: Page) = render(page, pictures, camera, 1100, 700)

    @Test
    fun `painting only what changed gives the same picture as painting everything`() {
        val all = List(200) { word("w$it", 20f + it % 16 * 60, 40f + it / 16 * 30) }
        val marker = Stroke("m", Tool.HIGHLIGHTER, 0x66E0A100, 27f, List(40) { InkPoint(100f + it * 8, 101f, 0) })
        val steps = listOf<(List<Stroke>) -> List<Stroke>>(
            { it + word("new", 200f, 90f) },
            { it + marker },
            { list -> list.filter { it.id !in setOf("w3", "w52", "m") } },
            { all },
            { list -> list.map { if (it.id == "w20") word("red", 260f, 70f, 0xFFCC2222) else it } },
        )
        val sheet = Sheet()
        var page = Page("p", strokes = all)
        val first = sheet.show(page)
        for ((i, step) in steps.withIndex()) {
            page = page.copy(strokes = step(page.strokes))
            val now = sheet.show(page)
            assertSame(first, now, "step $i keeps the picture it had")
            compare("step $i", Sheet().show(page), now)
        }
    }

    /** The soft edge of a line comes out a shade different where the repainted place ends. A forgotten stroke is far more. */
    private fun compare(what: String, expected: ImageBitmap, was: ImageBitmap) {
        val a = expected.toPixelMap()
        val b = was.toPixelMap()
        var off = 0
        for (y in 0 until a.height) for (x in 0 until a.width) {
            val p = a[x, y]
            val q = b[x, y]
            val by = maxOf(abs(p.red - q.red), abs(p.green - q.green), abs(p.blue - q.blue))
            if (by < 0.04f) continue
            off++
            assertTrue(by < 0.19f, "$what: $p became $q at $x, $y")
        }
        assertTrue(off < a.width * a.height / 1000, "$what: $off pixels differ")
    }
}
