package com.sabbora.tablet

import android.graphics.Bitmap
import android.graphics.Canvas
import com.sabbora.core.doc.Edit
import com.sabbora.core.doc.Page
import com.sabbora.core.doc.PlacedStroke
import com.sabbora.core.ink.InkPoint
import com.sabbora.core.ink.Stroke
import com.sabbora.core.ink.Tool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.sin

/** A page with hundreds of strokes on it, which the tablet cannot paint between two frames. */
class FullPageTest : Rig() {
    private fun word(id: String, x: Float, y: Float, points: Int = 80) =
        Stroke(id, Tool.PEN, 0xFF1B2A6B, 4.5f, List(points) { InkPoint(x + it * 0.6f, y + 12 * sin(it / 5f), it * 11L) })

    /** [count] words in rows of 16. */
    private fun words(count: Int, points: Int = 80) = List(count) { word("w$it", 20f + it % 16 * 60, 40f + it / 16 * 30, points) }

    private fun fill(strokes: List<Stroke>) {
        val edit = Edit("fill", "p", add = strokes.mapIndexed { i, s -> PlacedStroke(i, s) })
        synchronized(laptop.state) { laptop.state.apply(edit) }
        server.push(laptop.snapshot())
        eventually("full page") { page.board.strokes.size == strokes.size }
    }

    private fun picture(view: InkView): IntArray {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        return IntArray(view.width * view.height).also { bitmap.getPixels(it, 0, view.width, 0, 0, view.width, view.height) }
    }

    /** What a sheet that starts from nothing shows. */
    private fun fresh(strokes: List<Stroke>, place: Sheet.Place): IntArray {
        val painter = Worker(1)
        val pictures = Pictures(File("build/tmp/none"), { emptyList() }) {}
        val sheet = Sheet(pictures, painter) {}
        val bitmap = Bitmap.createBitmap(WIDE, HIGH, Bitmap.Config.ARGB_8888)
        eventually("fresh picture") { sheet.draw(Canvas(bitmap), InkRenderer { null }, Page("p"), strokes, place, WIDE, HIGH, still = true) }
        painter.close()
        pictures.close()
        return pixels(bitmap)
    }

    /** The soft edge of a line comes out a shade different where the repainted place ends. Nobody sees that; a forgotten stroke or one painted twice is far more. */
    private fun assertSame(what: String, expected: IntArray, was: IntArray) {
        val off = expected.indices.filter { expected[it] != was[it] }
        assertTrue("$what: ${off.size} pixels differ", off.size < expected.size / 1000)
        for (i in off) for (shift in listOf(0, 8, 16)) {
            val by = abs((expected[i] shr shift and 0xFF) - (was[i] shr shift and 0xFF))
            assertTrue("$what: differs by $by at ${i % WIDE}, ${i / WIDE}", by < 48)
        }
    }

    private fun pixels(bitmap: Bitmap) = IntArray(WIDE * HIGH).also { bitmap.getPixels(it, 0, WIDE, 0, 0, WIDE, HIGH) }

    @Test
    fun `painting only what changed gives the same picture as painting everything`() {
        val painter = Worker(1)
        val pictures = Pictures(File("build/tmp/none"), { emptyList() }) {}
        val sheet = Sheet(pictures, painter) {}
        val place = Sheet.Place(13.3f, 7.7f, 1.37f)
        val bitmap = Bitmap.createBitmap(WIDE, HIGH, Bitmap.Config.ARGB_8888)
        fun show(strokes: List<Stroke>): Boolean = sheet.draw(Canvas(bitmap), InkRenderer { null }, Page("p"), strokes, place, WIDE, HIGH, still = true)

        val all = words(200)
        assertFalse("a full page is painted in the background", show(all))
        eventually("painted") { show(all) }
        assertSame("the first picture", fresh(all, place), pixels(bitmap))

        val marker = Stroke("m", Tool.HIGHLIGHTER, 0x66E0A100, 27f, List(40) { InkPoint(100f + it * 8, 101f, 0) })
        var now = all
        val steps = listOf<(List<Stroke>) -> List<Stroke>>(
            { it + word("new", 200f, 90f) },
            { it + marker },
            { list -> list.filter { it.id != "w37" } },
            { list -> list.filter { it.id !in setOf("w3", "w52", "m") } },
            { all },
            { list -> list.map { if (it.id == "w20") it.copy(id = "red", color = 0xFFCC2222) else it } },
        )
        for ((i, step) in steps.withIndex()) {
            now = step(now)
            assertTrue("step $i is shown at once", show(now))
            assertSame("step $i", fresh(now, place), pixels(bitmap))
        }
        painter.close()
        pictures.close()
    }

    @Test
    fun `writing goes on while a full page is painted in the background`() {
        tap("سطر مكبّر")
        fill(words(400))
        // Straight after a zoom, before the page has been painted again.
        page.zoomBy(1.5f)
        draw(page, 1200f to 300f, 800f to 300f)
        eventually("stroke") { laptop.strokes().size == 401 }
        assertEquals("nothing else was touched", 400, laptop.strokes().count { it.id.startsWith("w") })
        shoot("full-page")
    }

    @Test
    fun `hundreds of strokes are caught and moved together`() {
        tap("سطر مكبّر")
        fill(words(400))
        val before = laptop.strokes().associate { it.id to it.points[0] }
        tap("تحديد")
        loop(page, 960f, 400f, 380f)
        eventually("caught") { page.board.picked.strokes.size > 50 }
        val caught = page.board.picked.strokes.map { it.id }.toSet()
        picture(page)
        draw(page, 960f to 400f, 1060f to 450f)
        eventually("moved") { laptop.strokes().none { it.id in caught } }

        val now = laptop.strokes()
        assertEquals(400, now.size)
        for (s in now) before[s.id]?.let { assertEquals("${s.id} stays", it, s.points[0]) }
        assertEquals("only the caught ones have new places", caught.size, now.count { it.id !in before })
        tap("تراجع")
        eventually("back") { laptop.strokes().map { it.id } == before.keys.toList() }
    }

    private companion object {
        const val WIDE = 1100
        const val HIGH = 700
    }
}
