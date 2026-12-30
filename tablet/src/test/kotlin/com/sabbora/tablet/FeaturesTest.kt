package com.sabbora.tablet

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.util.Base64
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import com.sabbora.core.doc.Bounds
import com.sabbora.core.doc.Edit
import com.sabbora.core.doc.Page
import com.sabbora.core.doc.PictureFiles
import com.sabbora.core.doc.PlacedStroke
import com.sabbora.core.doc.pictureStroke
import com.sabbora.core.ink.Stroke
import com.sabbora.core.net.Msg
import com.sabbora.core.net.SplitTo
import com.sabbora.core.net.Thumb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs

/** Gestures, turning the screen, shapes, pictures, a second page, PDFs and the help for a weak pen. */
class FeaturesTest : Rig() {
    private class FakeReader : InkReader {
        var says = listOf("Power", "Pomer")
        val asked = ArrayList<Pair<String, Int>>()
        val prepared = ArrayList<String>()
        override fun prepare(language: String, done: (Boolean) -> Unit) {
            prepared += language
            done(true)
        }

        override fun read(ink: List<Stroke>, language: String, done: (List<String>) -> Unit) {
            asked += language to ink.size
            done(says)
        }

        override fun close() = Unit
    }

    private val reader = FakeReader()

    override fun prepare() {
        NeatWriter.makeReader = { reader }
    }

    private fun toast() = ShadowToast.getTextOfLatestToast().orEmpty()

    private fun fingers(view: View, vararg at: Pair<Float, Float>) {
        val down = ArrayList<Finger>()
        at.forEachIndexed { i, (x, y) ->
            down += Finger(i, x, y)
            send(view, if (i == 0) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_POINTER_DOWN, *down.toTypedArray(), index = i)
        }
        repeat(5) { send(view, MotionEvent.ACTION_MOVE, *down.toTypedArray()) }
        while (down.size > 1) {
            send(view, MotionEvent.ACTION_POINTER_UP, *down.toTypedArray(), index = down.size - 1)
            down.removeAt(down.size - 1)
        }
        send(view, MotionEvent.ACTION_UP, down[0])
        idle(200)
    }

    @Test
    fun `two fingers undo and three take the eraser`() {
        tap("سطر مكبّر")
        draw(page, 1200f to 300f, 800f to 300f)
        draw(page, 1200f to 500f, 800f to 500f)
        eventually("two strokes") { laptop.strokes().size == 2 }
        fingers(page, 700f to 700f, 900f to 640f)
        eventually("undone") { laptop.strokes().size == 1 }
        assertEquals("تراجع", toast())
        idle(500)
        assertEquals("no stray ink", 1, laptop.strokes().size)
        assertEquals(1f, page.zoom, 0.01f)

        fingers(page, 700f to 700f, 900f to 640f, 1100f to 660f)
        assertTrue(text("ممحاة")!!.isSelected)
        assertEquals("ممحاة", toast())
        draw(page, 1000f to 250f, 1000f to 350f)
        eventually("erased") { laptop.strokes().isEmpty() }
        fingers(page, 700f to 700f, 900f to 640f)
        eventually("eraser undone") { laptop.strokes().size == 1 }
        fingers(page, 700f to 700f, 900f to 640f, 1100f to 660f)
        assertTrue(text("قلم")!!.isSelected)

        // Can be turned off.
        app.get().getSharedPreferences("settings", 0).edit().putBoolean("fingerTaps", false).commit()
        fingers(page, 700f to 700f, 900f to 640f)
        idle(300)
        assertEquals(1, laptop.strokes().size)
    }

    @Test
    fun `finger taps also work with the strip open and leave it in its place`() {
        draw(strip, 1500f to 100f, 1200f to 200f)
        eventually("stroke") { laptop.strokes().size == 1 }
        idle(500)
        val before = strip.window!!.left to strip.window!!.top
        fingers(page, 300f to 400f, 500f to 380f)
        eventually("undone on the small page") { laptop.strokes().isEmpty() }
        assertEquals(before, strip.window!!.left to strip.window!!.top)
        tap("إعادة")
        eventually("back") { laptop.strokes().size == 1 }
        fingers(strip, 900f to 200f, 1100f to 180f)
        eventually("undone in the strip") { laptop.strokes().isEmpty() }
    }

    @Test
    fun `screen turns only by the button and stays usable upright`() {
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, app.get().requestedOrientation)
        tap("سطر مكبّر")
        draw(page, 1200f to 300f, 800f to 300f)
        eventually("stroke") { laptop.strokes().size == 1 }
        tap("المزيد")
        tap("لف الشاشة")
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT, app.get().requestedOrientation)
        RuntimeEnvironment.setQualifiers("+w800dp-h1280dp-port")
        app.configurationChange(app.get().resources.configuration)
        idle(300)
        shoot("upright, turning")
        tap("لف كمان")
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE, app.get().requestedOrientation)
        tap("لف كمان")
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, app.get().requestedOrientation)
        tap("تمام")
        idle(300)
        assertEquals(1200, page.width)
        for (label in listOf("قلم", "ممحاة", "تراجع", "إعادة", "كبّر", "التالية", "المزيد", "متصل")) {
            val seen = android.graphics.Rect()
            val button = text(label)!!
            assertTrue("$label is on screen", button.getGlobalVisibleRect(seen) && seen.width() == button.width && seen.height() == button.height)
        }
        draw(page, 900f to 1000f, 600f to 1000f)
        eventually("second stroke") { laptop.strokes().size == 2 }
        assertEquals(900f / 1.2f, laptop.strokes().last().points.first().x, 1f)
        shoot("upright")
        tap("المزيد")
        shoot("upright, more")
    }

    @Test
    fun `every shape is drawn, and the table has the cells that were asked for`() {
        tap("سطر مكبّر")
        for ((i, look) in SHAPE_LOOKS.entries.withIndex()) {
            tap("أشكال")
            if (i == 0) shoot("all shapes panel")
            tap(app.get().getString(look.value.first))
            val x = 1880f - (i % 8) * 232f
            val y = 30f + (i / 8) * 255f
            draw(page, x - 200f to y + 40f, x to y + 230f)
            eventually(look.key.name) { laptop.strokes().size == i + 1 }
        }
        shoot("all shapes")
        fun steps(name: String, times: Int) = repeat(times) {
            all(app.get().window.decorView).first { it.contentDescription == name }.performClick()
            idle(50)
        }
        tap("أشكال")
        steps("صفوف الجدول +", 2)
        steps("أعمدة −", 1)
        shoot("table size")
        closePanel()
        draw(page, 300f to 850f, 900f to 1080f)
        eventually("table") { laptop.strokes().size == SHAPE_LOOKS.size + 1 }
        // 5 rows and 2 columns: 4 lines across, 1 down, after the frame.
        assertEquals(5, laptop.strokes().last().points.count { it.jump })
    }

    private fun drawing(width: Int, height: Int) = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
        val canvas = Canvas(it)
        canvas.drawColor(Color.rgb(0xC0, 0x39, 0x2B))
        canvas.drawCircle(width / 2f, height / 2f, height / 3f, Paint().apply { color = Color.rgb(0x1C, 0x7E, 0xD6) })
        it.setHasAlpha(false)
    }

    private fun bytes(bitmap: Bitmap, format: Bitmap.CompressFormat = Bitmap.CompressFormat.JPEG) =
        ByteArrayOutputStream().also { bitmap.compress(format, 90, it) }.toByteArray()

    @Test
    fun `picture dropped on the laptop arrives, is put in its place and written on`() {
        tap("سطر مكبّر")
        val id = PictureFiles.newId(png = false)
        laptop.pictures.save(id, bytes(drawing(800, 400)))
        val put = Edit("put", "p", add = listOf(PlacedStroke(0, pictureStroke("s", id, 500f, 300f, 400f, 200f))))
        laptop.applyEdit(put)
        server.push(Msg.EditMsg(put))
        eventually("picture is here and selected") { text("خلاص")?.isShown == true && laptop.heard.any { it is Msg.Want } }
        assertTrue(text("تحديد")!!.isSelected)
        idle(300)
        eventually("picture is drawn") { color(page, 960f, 576f) == Color.rgb(0x1C, 0x7E, 0xD6) }
        shoot("picture arrived")
        draw(page, 960f to 576f, 660f to 676f)
        eventually("moved") { laptop.strokes().single().id != "s" }
        val box = Bounds.of(laptop.strokes().single())
        assertEquals(500f - 300f / 1.92f, (box.left + box.right) / 2, 1f)
        tap("خلاص")
        assertTrue("the pen is back", text("قلم")!!.isSelected)
        draw(page, 500f to 676f, 800f to 676f)
        eventually("ink on the picture") { laptop.strokes().size == 2 }
        assertEquals(id, laptop.strokes().first().picture)
        shoot("written on a picture")
    }

    @Test
    fun `the pen is back when a new picture goes away before it was put in place`() {
        tap("سطر مكبّر")
        var n = 0
        fun arrive() {
            val put = Edit("put${++n}", "p", add = listOf(PlacedStroke(0, pictureStroke("s$n", PictureFiles.newId(png = false), 500f, 300f, 400f, 200f))))
            laptop.applyEdit(put)
            server.push(Msg.EditMsg(put))
            eventually("selected") { text("تحديد")!!.isSelected && text("خلاص")?.isShown == true }
        }
        arrive()
        Edit("gone", "p", remove = listOf("s1")).let { laptop.applyEdit(it); server.push(Msg.EditMsg(it)) }
        eventually("removed on the laptop") { text("قلم")!!.isSelected }
        arrive()
        tap("امسح")
        eventually("deleted here") { text("قلم")!!.isSelected && laptop.strokes().isEmpty() }
        arrive()
        server.push(Msg.Snapshot("n", 1, 3, Page("other", 1000f, 1414f)))
        eventually("another page") { text("قلم")!!.isSelected && text("2 / 3") != null }
        // Someone who took another tool meanwhile keeps it.
        server.push(laptop.snapshot())
        eventually("first page") { text("1 / 3") != null }
        arrive()
        tap("هايلايتر")
        assertTrue(text("هايلايتر")!!.isSelected && !text("قلم")!!.isSelected)
    }

    private fun color(view: View, x: Float, y: Float): Int {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val c = bitmap.getPixel(x.toInt(), y.toInt())
        // JPEG and 16-bit colours are a little off.
        return listOf(Color.rgb(0x1C, 0x7E, 0xD6), Color.rgb(0xC0, 0x39, 0x2B)).firstOrNull {
            abs(Color.red(it) - Color.red(c)) < 12 && abs(Color.green(it) - Color.green(c)) < 12 && abs(Color.blue(it) - Color.blue(c)) < 12
        } ?: c
    }

    private fun chooseFile(file: File) {
        tap("المزيد")
        tap("صورة أو PDF")
        val asked = shadowOf(app.get()).nextStartedActivityForResult.intent
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, asked.action)
        shadowOf(app.get()).receiveResult(asked, Activity.RESULT_OK, Intent().setData(Uri.fromFile(file)))
    }

    @Test
    fun `picture from the tablet goes on the page and to the laptop`() {
        tap("سطر مكبّر")
        val file = File("build/tmp/photo.png").apply { parentFile!!.mkdirs(); writeBytes(bytes(drawing(3000, 1500), Bitmap.CompressFormat.PNG)) }
        chooseFile(file)
        eventually("on the laptop's page") { laptop.strokes().size == 1 }
        val stroke = laptop.strokes().single()
        val box = Bounds.of(stroke)
        assertEquals(2f, (box.right - box.left) / (box.bottom - box.top), 0.01f)
        assertTrue("in sight", box.top > 0 && box.bottom < page.height / 1.92f)
        eventually("drawn on the tablet itself") {
            color(page, (box.left + box.right) / 2 * 1.92f, (box.top + box.bottom) / 2 * 1.92f) == Color.rgb(0x1C, 0x7E, 0xD6)
        }
        server.push(Msg.Want(stroke.picture!!))
        eventually("file sent") { laptop.pictures.find(stroke.picture!!) != null }
        assertTrue(text("خلاص")!!.isShown)
        // Touching beside it is as good as the button.
        draw(page, 60f to 900f, 60f to 900f)
        assertTrue(text("قلم")!!.isSelected)
        assertEquals(1, laptop.strokes().size)
        val broken = File("build/tmp/broken.png").apply { writeText("no picture") }
        chooseFile(broken)
        eventually("said so") { toast().startsWith("الملف ده ما اتفتحش") }
    }

    @Test
    fun `two pages are written, undone, zoomed and closed apart from each other`() {
        tap("المزيد")
        tap("صفحتين")
        eventually("second page") { lowerPage.isShown && text("2 / 3") != null }
        // A page that was made for the lower half counts for the upper one too.
        server.push(Msg.Beside(Msg.Snapshot("n", 3, 4, Page("new", 1000f, 1414f))))
        eventually("both know four pages") { text("4 / 4") != null && text("1 / 4") != null }
        server.push(Msg.Beside(Msg.Snapshot("n", 1, 3, Page("q", 1000f, 1414f))))
        eventually("as before") { text("2 / 3") != null && text("1 / 3") != null }
        idle(300)
        assertFalse("no room for the strip", strip.isShown)
        assertTrue(abs(page.height - lowerPage.height) < 90)
        draw(page, 1200f to 200f, 800f to 200f)
        eventually("above") { laptop.strokes().size == 1 }
        draw(lowerPage, 1000f to 100f, 700f to 100f)
        draw(lowerPage, 1000f to 200f, 700f to 200f)
        eventually("below") { laptop.lower().size == 2 }
        assertEquals(1, laptop.strokes().size)
        assertEquals(1000f / 1.92f, laptop.lower().first().points.first().x, 1f)
        assertEquals(100f / 1.92f, laptop.lower().first().points.first().y, 1f)
        shoot("two pages")
        tap("تراجع")
        eventually("undone below only") { laptop.lower().size == 1 }
        assertEquals(1, laptop.strokes().size)

        // Two fingers move and zoom only the page they are on.
        val a = Finger(0, 800f, 200f)
        val b = Finger(1, 1100f, 200f)
        send(lowerPage, MotionEvent.ACTION_DOWN, a)
        send(lowerPage, MotionEvent.ACTION_POINTER_DOWN, a, b, index = 1)
        repeat(9) { send(lowerPage, MotionEvent.ACTION_MOVE, a, b) }
        repeat(20) { a.x -= 7.5f; b.x += 7.5f; send(lowerPage, MotionEvent.ACTION_MOVE, a, b) }
        send(lowerPage, MotionEvent.ACTION_POINTER_UP, a, b, index = 1)
        send(lowerPage, MotionEvent.ACTION_UP, a)
        idle(300)
        assertEquals(2f, lowerPage.zoom, 0.1f)
        assertEquals(1f, page.zoom, 0.001f)
        assertEquals("nothing written by it", 1, laptop.lower().size)
        eventually("laptop knows both places") { laptop.view?.pageId == "q" }

        // The bar between them moves.
        val high = page.height
        val grip = all(app.get().window.decorView).filterIsInstance<TextView>().first { it.text.toString() == "2 / 3" }
        val at = IntArray(2).also(grip::getLocationInWindow)
        val finger = Finger(0, at[0] + grip.width / 2f, at[1] + 30f)
        val root = app.get().window.decorView
        send(root, MotionEvent.ACTION_DOWN, finger)
        repeat(10) { finger.y += 20f; send(root, MotionEvent.ACTION_MOVE, finger) }
        send(root, MotionEvent.ACTION_UP, finger)
        idle(300)
        assertTrue("$high to ${page.height}", page.height > high + 100)
        shoot("two pages, upper larger")
        tap("اقفل")
        eventually("closed") { !lowerPage.isShown && strip.isShown }
        idle(300)
        assertEquals(page.height.toFloat(), strip.height.toFloat(), 2f)
        assertEquals(SplitTo.CLOSE, laptop.heard.filterIsInstance<Msg.Split>().last().to)
    }

    @Test
    fun `hand rests on the lower page while the pen writes on the upper one`() {
        tap("المزيد")
        tap("صفحتين")
        eventually("second page") { lowerPage.isShown }
        idle(300)
        val root = app.get().window.decorView
        val hand = Finger(0, 1300f, 900f, HAND)
        val pen = Finger(1, 1000f, 450f)
        send(root, MotionEvent.ACTION_DOWN, hand)
        repeat(15) { send(root, MotionEvent.ACTION_MOVE, hand) }
        send(root, MotionEvent.ACTION_POINTER_DOWN, hand, pen, index = 1)
        repeat(30) { pen.x -= 8f; send(root, MotionEvent.ACTION_MOVE, hand, pen) }
        shoot("hand below, pen above")
        send(root, MotionEvent.ACTION_POINTER_UP, hand, pen, index = 1)
        // The side of the hand touches again, on the upper page.
        val side = Finger(1, 1350f, 615f)
        send(root, MotionEvent.ACTION_POINTER_DOWN, hand, side, index = 1)
        repeat(10) { side.x += 6f; send(root, MotionEvent.ACTION_MOVE, hand, side) }
        send(root, MotionEvent.ACTION_POINTER_UP, hand, side, index = 1)
        send(root, MotionEvent.ACTION_UP, hand)
        idle(1000)
        eventually("one stroke above") { laptop.strokes().size == 1 }
        assertTrue(laptop.lower().isEmpty())
        val top = IntArray(2).also(page::getLocationInWindow)[1]
        assertEquals((450f - top) / 1.92f, laptop.strokes().single().points.first().y, 1f)
        assertEquals(1000f / 1.92f, laptop.strokes().single().points.first().x, 1f)
    }

    @Test
    fun `chosen pages come back as a pdf and a page can be picked for below`() {
        tap("المزيد")
        tap("صدّر PDF")
        eventually("asked") { Msg.AskThumbs in laptop.heard }
        val small = Base64.encodeToString(bytes(drawing(140, 198)), Base64.NO_WRAP)
        val thumbs = Msg.Thumbs((listOf("p", "q") + (1..18).map { "r$it" }).map { Thumb(it, small) })
        server.push(thumbs)
        eventually("panel") { text("صدّر صفحة واحدة") != null }
        fun page(n: Int) = (text("صفحة $n")!!.parent as View).performClick()
        page(3)
        page(2)
        page(1)
        shoot("export panel")
        tap("صدّر صفحتين")
        eventually("sent") { Msg.Export(listOf("q", "r1")) in laptop.heard }
        server.push(Msg.Pdf("كشكول.pdf", Base64.encodeToString("%PDF".toByteArray(), Base64.NO_WRAP)))
        eventually("saved") { toast().startsWith("الـPDF اتحفظ") && "كشكول.pdf" in toast() }
        server.push(Msg.Pdf("كشكول.pdf", null))
        eventually("too large") { "صدّرها من اللابتوب" in toast() }

        tap("المزيد")
        tap("صفحتين")
        eventually("second page") { lowerPage.isShown }
        idle(300)
        tap("اختار صفحة")
        eventually("asked again") { laptop.heard.count { it == Msg.AskThumbs } == 2 }
        server.push(thumbs)
        eventually("pages") { text("صفحة 3") != null }
        idle(100)
        page(3)
        eventually("chosen") { Msg.Split(SplitTo.PAGE, "r1") in laptop.heard }
    }

    /** Three strokes that could be a short word, about 8 mm high. */
    private fun word(x: Float, y: Float) {
        for (i in 0..2) draw(page, x + i * 60f to y, x + 40f + i * 60f to y + 70f)
    }

    @Test
    fun `weak pen help is off at first and then changes nothing`() {
        tap("سطر مكبّر")
        word(600f, 300f)
        eventually("strokes") { laptop.strokes().size == 3 }
        val before = laptop.strokes()
        idle(5000)
        assertEquals(before, laptop.strokes())
        assertTrue(reader.asked.isEmpty() && reader.prepared.isEmpty())
    }

    @Test
    fun `weak pen writes clean words, and one step brings the handwriting back`() {
        tap("سطر مكبّر")
        tap("المزيد")
        tap("إنجليزي")
        assertEquals(listOf("en-US"), reader.prepared)
        assertTrue(toast().startsWith("جاهز"))
        word(600f, 300f)
        eventually("strokes") { laptop.strokes().size == 3 }
        val ink = laptop.strokes()
        idle(1200)
        eventually("clean") { laptop.strokes().size == 1 }
        val clean = laptop.strokes().single()
        assertTrue(clean.fill)
        val box = Bounds.of(clean)
        val was = Bounds.of(ink)!!
        assertEquals(was.left, box.left, 6f)
        assertEquals(was.bottom - was.top, box.bottom - box.top, 12f)
        shoot("clean word")
        tap("تراجع")
        eventually("handwriting") { laptop.strokes() == ink }
        assertEquals("nothing left to choose", View.GONE, choiceBar())

        // The next word: another reading, then the handwriting after all.
        tap("إعادة")
        eventually("clean again") { laptop.strokes().size == 1 }
        word(900f, 300f)
        idle(1200)
        eventually("two words") { laptop.strokes().size == 2 }
        assertEquals(View.VISIBLE, choiceBar())
        tap("Pomer")
        eventually("other reading") { laptop.strokes().size == 2 && laptop.strokes().last().fill }
        tap("زي ما كتبتها")
        eventually("as written") { laptop.strokes().size == 4 }
        assertEquals(View.GONE, choiceBar())

        // A formula stays as it was written.
        reader.says = listOf("P=QH")
        word(600f, 600f)
        eventually("formula") { laptop.strokes().size == 7 }
        idle(1500)
        assertEquals("P=QH was read", 3, reader.asked.size)
        assertEquals(7, laptop.strokes().size)
        // Off again: nothing is read any more.
        tap("المزيد")
        tap("مقفول")
        val asked = reader.asked.size
        word(900f, 600f)
        eventually("last word") { laptop.strokes().size == 10 }
        idle(3000)
        assertEquals(asked, reader.asked.size)
        assertEquals(10, laptop.strokes().size)
    }

    @Test
    fun `the other readings stay out of the way of the pen`() {
        if (text("سطر مكبّر") != null) tap("سطر مكبّر")
        tap("المزيد")
        tap("إنجليزي")
        val middle = app.get().window.decorView.height / 2
        fun top(): Int = IntArray(2).also { choicePanel()!!.getLocationInWindow(it) }[1]
        // Written near the top: the readings are in the lower half, and the other way round.
        for ((y, below) in listOf(250f to true, 800f to false)) {
            word(600f, y)
            idle(1200)
            eventually("readings") { choiceBar() == View.VISIBLE }
            idle(50)
            assertEquals("written at $y, readings at ${top()}", below, top() > middle)
            val pen = Finger(0, 900f, y)
            send(page, MotionEvent.ACTION_DOWN, pen)
            idle(20)
            assertEquals("gone as soon as the pen writes on", View.GONE, choiceBar())
            repeat(10) { pen.x += 6f; send(page, MotionEvent.ACTION_MOVE, pen) }
            send(page, MotionEvent.ACTION_UP, pen)
            idle(3000)
        }
    }

    private fun choicePanel() = generateSequence(text("زي ما كتبتها") as View?) { it.parent as? View }.firstOrNull { it is HandProof }

    private fun choiceBar() = choicePanel()?.visibility ?: View.GONE

    @Test
    fun `a word that is still being written is not read yet`() {
        tap("سطر مكبّر")
        tap("المزيد")
        tap("إنجليزي")
        draw(page, 600f to 300f, 640f to 370f)
        val pen = Finger(0, 660f, 300f)
        send(page, MotionEvent.ACTION_DOWN, pen)
        repeat(150) { pen.x += 0.4f; pen.y += if (it % 20 < 10) 6f else -6f; send(page, MotionEvent.ACTION_MOVE, pen) }
        assertTrue("1.8 s into the second stroke", reader.asked.isEmpty())
        send(page, MotionEvent.ACTION_UP, pen)
        idle(1500)
        assertEquals(listOf("en-US" to 2), reader.asked.toList())
    }
}
