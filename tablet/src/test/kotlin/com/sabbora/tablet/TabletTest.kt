package com.sabbora.tablet

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import com.sabbora.core.doc.FIRST_LINE
import com.sabbora.core.ink.InkPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowToast
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Writing, the hand, and the tools of the bar. */
class TabletTest : Rig() {
    @Test
    fun `writing in the strip reaches the laptop small and in the right place`() {
        val window = strip.window!!
        assertEquals("arabic starts at the right", 1000f, window.left + window.width, 0.5f)
        assertTrue("first ruled line is in the strip", FIRST_LINE in window.top..window.top + window.height)
        draw(strip, 1500f to 100f, 1200f to 200f)
        eventually("stroke") { laptop.strokes().size == 1 }

        val stroke = laptop.strokes().single()
        assertEquals(window.toPageX(1500f), stroke.points.first().x, 1f)
        assertEquals(window.toPageY(200f), stroke.points.last().y, 1f)
        assertTrue(laptop.lives > 0)
        shoot("strip")
    }

    @Test
    fun `strip moves along after writing reaches its end`() {
        val before = strip.window!!.left
        draw(strip, 700f to 150f, 200f to 150f)
        eventually("strip moves") { strip.window!!.left < before - 1f }
    }

    @Test
    fun `resting hand and palm write nothing`() {
        draw(strip, 900f to strip.height - 20f, 700f to strip.height - 20f)
        draw(strip, 900f to 100f, 700f to 100f, size = HAND)
        draw(strip, 900f to 200f, 700f to 200f)
        eventually("only the pen") { laptop.strokes().size == 1 }
    }

    @Test
    fun `whole page mode writes, erases and undoes`() {
        tap("سطر مكبّر")
        assertEquals(View.GONE, (strip.parent as View).visibility)
        draw(page, 1200f to 300f, 800f to 300f)
        draw(page, 1200f to 500f, 800f to 500f)
        eventually("two strokes") { laptop.strokes().size == 2 }
        shoot("page")

        tap("ممحاة")
        draw(page, 1000f to 250f, 1000f to 350f)
        eventually("erased") { laptop.strokes().size == 1 }
        tap("تراجع")
        eventually("back") { laptop.strokes().size == 2 }
    }

    @Test
    fun `settings open`() {
        tap("المزيد")
        shoot("more")
        assertTrue("panel is only as wide as its buttons", (text("إعدادات")!!.parent as View).width < 700)
        tap("إعدادات")
        idle(100)
        val dialog = ShadowDialog.getLatestDialog()
        assertTrue(dialog.isShowing)
        shoot("settings", dialog.window!!.decorView)
    }

    @Test
    fun `hand rests on the page while the second touch writes`() {
        tap("سطر مكبّر")
        val hand = Finger(0, 1300f, 700f)
        val pen = Finger(1, 950f, 420f)
        send(page, MotionEvent.ACTION_DOWN, hand)
        hand.size = HAND
        repeat(30) { send(page, MotionEvent.ACTION_MOVE, hand) }
        send(page, MotionEvent.ACTION_POINTER_DOWN, hand, pen, index = 1)
        repeat(40) {
            hand.x -= 5f
            pen.x -= 5f
            pen.y += if (it % 10 < 5) 12f else -12f
            send(page, MotionEvent.ACTION_MOVE, hand, pen)
        }
        shoot("hand")
        send(page, MotionEvent.ACTION_POINTER_UP, hand, pen, index = 1)
        // Another part of the hand touches: inside the area, so it writes nothing.
        val side = Finger(1, hand.x + 100f, hand.y + 150f)
        send(page, MotionEvent.ACTION_POINTER_DOWN, hand, side, index = 1)
        repeat(10) { side.x += 8f; send(page, MotionEvent.ACTION_MOVE, hand, side) }
        send(page, MotionEvent.ACTION_POINTER_UP, hand, side, index = 1)
        send(page, MotionEvent.ACTION_UP, hand)
        idle(1000)
        eventually("one stroke") { laptop.strokes().size == 1 }
        assertEquals(950f / 1.92f, laptop.strokes().single().points.first().x, 1f)
    }

    @Test
    fun `a pen without a hand writes from its first point, and so does a dot`() {
        tap("سطر مكبّر")
        draw(page, 1200f to 300f, 800f to 300f)
        eventually("line") { laptop.strokes().size == 1 }
        assertEquals(1200f / 1.92f, laptop.strokes().single().points.first().x, 1f)
        idle(3000)
        val dot = Finger(0, 1000f, 600f)
        send(page, MotionEvent.ACTION_DOWN, dot)
        send(page, MotionEvent.ACTION_MOVE, dot)
        send(page, MotionEvent.ACTION_UP, dot)
        idle(200)
        eventually("dot") { laptop.strokes().size == 2 }
        assertEquals(600f / 1.92f, laptop.strokes().last().points.single().y, 1f)
    }

    @Test
    fun `moving and zooming the page tells the laptop what is on screen`() {
        tap("سطر مكبّر")
        eventually("first view") { laptop.view?.let { it.pageId == "p" && it.top == 0f && it.height > 500f } == true }
        tap("تحريك")
        draw(page, 700f to 700f, 700f to 316f)
        eventually("moved") { kotlin.math.abs(laptop.view!!.top - 200f) < 1f }
        assertEquals(1000f, laptop.view!!.width, 0.5f)
        tap("كبّر")
        eventually("zoomed") { kotlin.math.abs(laptop.view!!.width - 1000f / 1.4f) < 1f }
    }

    @Test
    fun `page takes the size that was typed and keeps the writing by the right edge`() {
        tap("سطر مكبّر")
        draw(page, 1800f to 300f, 1500f to 300f)
        eventually("stroke") { laptop.strokes().size == 1 }
        tap("المزيد")
        tap("حجم الصفحة")
        idle(100)
        val dialog = ShadowDialog.getLatestDialog() as android.app.AlertDialog
        val inside = all(dialog.window!!.decorView)
        inside.filterIsInstance<android.widget.TextView>().single { it.text.toString() == "مربعة" }.performClick()
        val sides = inside.filterIsInstance<android.widget.EditText>()
        assertEquals(listOf("1000", "1000"), sides.map { it.text.toString() })
        shoot("page size", dialog.window!!.decorView)
        val ok = dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
        sides[0].setText("20")
        assertFalse("20 is too small", ok.isEnabled)
        sides[0].setText("1500")
        sides[1].setText("800")
        ok.performClick()
        idle(200)
        eventually("resized") { laptop.state.page.width == 1500f && laptop.state.page.height == 800f }
        assertEquals(1800f / 1.92f + 500f, laptop.strokes().single().points.first().x, 1f)
        eventually("whole width in view") { laptop.view!!.width == 1500f }
        shoot("wide page")
        // The pen still lands where it touches.
        draw(page, 960f to 300f, 700f to 300f)
        eventually("second stroke") { laptop.strokes().size == 2 }
        assertEquals(750f, laptop.strokes().last().points.first().x, 1f)
        tap("تراجع")
        tap("تراجع")
        eventually("old size") { laptop.state.page.width == 1000f }
        assertEquals(1800f / 1.92f, laptop.strokes().single().points.first().x, 1f)
    }

    @Test
    fun `held shape becomes clean only when that is turned on`() {
        tap("سطر مكبّر")
        fun circle(x: Float) {
            val pen = Finger(0, x + 200f, 500f)
            send(page, MotionEvent.ACTION_DOWN, pen)
            for (i in 1..60) {
                val a = 2 * Math.PI * i / 60
                val r = 200 + 8 * sin(5 * a)
                pen.x = x + (r * cos(a)).toFloat()
                pen.y = 500f + (r * sin(a)).toFloat()
                send(page, MotionEvent.ACTION_MOVE, pen)
            }
            repeat(50) { send(page, MotionEvent.ACTION_MOVE, pen) }
            // Moving off after it has become clean changes nothing.
            pen.y += 30f
            send(page, MotionEvent.ACTION_MOVE, pen)
            send(page, MotionEvent.ACTION_UP, pen)
            idle(200)
        }
        fun unevenness(): Double {
            val p = laptop.strokes().last().points
            val mx = (p.maxOf { it.x } + p.minOf { it.x }) / 2
            val my = (p.maxOf { it.y } + p.minOf { it.y }) / 2
            val r = p.map { kotlin.math.hypot((it.x - mx).toDouble(), (it.y - my).toDouble()) }
            return r.max() - r.min()
        }
        circle(1500f)
        eventually("ink") { laptop.strokes().size == 1 }
        assertTrue("left as drawn", unevenness() > 3)
        tap("المزيد")
        tap("تعرّف على الأشكال")
        assertTrue(ShadowToast.getTextOfLatestToast().startsWith("ارسم دايرة"))
        circle(700f)
        eventually("circle") { laptop.strokes().size == 2 }
        assertTrue("round: ${unevenness()}", unevenness() < 0.1)
        shoot("held circle")
        // Writing goes on as usual.
        draw(page, 1200f to 900f, 800f to 940f)
        eventually("line") { laptop.strokes().size == 3 }
    }

    @Test
    fun `two fingers zoom and the pen then writes in the right place`() {
        tap("سطر مكبّر")
        pinch(page, 400f)
        assertEquals(2f, page.zoom, 0.1f)
        assertTrue("no stray ink", laptop.strokes().isEmpty())
        assertNotNull(text("200%"))
        // The point between the fingers, (960, 500), stayed where it was.
        draw(page, 960f to 500f, 700f to 500f)
        eventually("stroke") { laptop.strokes().size == 1 }
        val start = laptop.strokes().single().points.first()
        assertEquals(500f, start.x, 3f)
        assertEquals(500f / 1.92f, start.y, 3f)
        shoot("zoomed")

        tap("تحريك")
        draw(page, 700f to 500f, 900f to 700f)
        assertEquals("moving writes nothing", 1, laptop.strokes().size)
        all(app.get().window.decorView).first { it.contentDescription == "رجّع الصفحة لعرض الشاشة" }.performClick()
        assertEquals(1f, page.zoom, 0.001f)
        tap("صغّر")
        idle(200)
        shoot("whole page")
        assertTrue(page.zoom < 1f)
    }

    @Test
    fun `hand resting on the page does not disturb moving it`() {
        tap("سطر مكبّر")
        val hand = Finger(0, 1500f, 800f, HAND)
        send(page, MotionEvent.ACTION_DOWN, hand)
        repeat(5) { send(page, MotionEvent.ACTION_MOVE, hand) }
        tap("تحريك")
        val finger = Finger(1, 600f, 600f)
        send(page, MotionEvent.ACTION_POINTER_DOWN, hand, finger, index = 1)
        repeat(20) { finger.y -= 10f; send(page, MotionEvent.ACTION_MOVE, hand, finger) }
        send(page, MotionEvent.ACTION_POINTER_UP, hand, finger, index = 1)
        assertEquals("only the finger counts", 1f, page.zoom, 0.001f)

        tap("قلم")
        val pen = Finger(1, 1200f, 400f)
        send(page, MotionEvent.ACTION_POINTER_DOWN, hand, pen, index = 1)
        repeat(20) { pen.x -= 10f; send(page, MotionEvent.ACTION_MOVE, hand, pen) }
        send(page, MotionEvent.ACTION_POINTER_UP, hand, pen, index = 1)
        send(page, MotionEvent.ACTION_UP, hand)
        idle(200)
        eventually("hand is still known as the hand") { laptop.strokes().size == 1 }
        assertEquals("page moved up by 200 px", (400f + 200f) / 1.92f, laptop.strokes().single().points.first().y, 2f)
    }

    @Test
    fun `bar docks on every edge and stays usable`() {
        tap("سطر مكبّر")
        for ((name, file) in listOf("تحت" to "bar bottom", "يمين" to "bar right", "شمال" to "bar left", "فوق" to "bar top")) {
            tap("المزيد")
            tap(name)
            idle(300)
            shoot(file)
            val bar = all(app.get().window.decorView).filterIsInstance<android.widget.TextView>()
            for (label in listOf("قلم", "تحريك", "المزيد", "متصل")) {
                val b = bar.single { it.text.toString() == label }
                val at = IntArray(2).also(b::getLocationInWindow)
                assertTrue("$label is on screen at $file: ${at.toList()}", at[0] >= 0 && at[0] + b.width <= 1920 && at[1] >= 0 && at[1] + b.height <= 1200)
            }
            assertTrue(if (file in listOf("bar right", "bar left")) page.width < 1800 && page.height == 1200 else page.width == 1920)
        }
        tap("المزيد")
        tap("خبّي الشريط")
        idle(300)
        assertEquals(1200, page.height)
        shoot("bar hidden")
        tap("أظهر الشريط")
        idle(300)
        assertTrue(page.height < 1200)
    }

    @Test
    fun `hand resting on the bar presses nothing`() {
        val root = app.get().window.decorView
        val button = text("المسند شغال")!!
        val at = IntArray(2).also(button::getLocationInWindow)
        val finger = Finger(0, at[0] + 20f, at[1] + 20f)
        send(root, MotionEvent.ACTION_DOWN, finger)
        finger.size = HAND
        repeat(5) { send(root, MotionEvent.ACTION_MOVE, finger) }
        send(root, MotionEvent.ACTION_UP, finger)
        idle(100)
        assertTrue(button.isSelected)
        // A pen pressed hard and still grows larger than a hand, but it landed small.
        finger.size = PEN
        send(root, MotionEvent.ACTION_DOWN, finger)
        repeat(4) { send(root, MotionEvent.ACTION_MOVE, finger) }
        finger.size = 2 * HAND
        repeat(5) { send(root, MotionEvent.ACTION_MOVE, finger) }
        send(root, MotionEvent.ACTION_UP, finger)
        idle(100)
        assertFalse(button.isSelected)
    }

    @Test
    fun `hand rest button says what it is and works at once`() {
        tap("سطر مكبّر")
        val hand = Finger(0, 1400f, 800f, HAND)
        send(page, MotionEvent.ACTION_DOWN, hand)
        repeat(3) { send(page, MotionEvent.ACTION_MOVE, hand) }
        shoot("hand rest on")
        // Off, while the hand still lies there: the pen writes right beside it.
        tap("المسند شغال")
        assertTrue(ShadowToast.getTextOfLatestToast().startsWith("المسند مقفول"))
        shoot("hand rest off")
        val pen = Finger(1, 1300f, 700f)
        send(page, MotionEvent.ACTION_POINTER_DOWN, hand, pen, index = 1)
        for (i in 1..30) {
            pen.x -= 8f
            send(page, MotionEvent.ACTION_MOVE, hand, pen)
        }
        send(page, MotionEvent.ACTION_POINTER_UP, hand, pen, index = 1)
        send(page, MotionEvent.ACTION_UP, hand)
        idle(200)
        eventually("stroke") { laptop.strokes().size == 1 }
        assertEquals(1300f / 1.92f, laptop.strokes().single().points.first().x, 1f)
        tap("المسند مقفول")
        assertTrue(ShadowToast.getTextOfLatestToast().startsWith("المسند شغال"))
        assertTrue(text("المسند شغال")!!.isSelected)
    }

    @Test
    fun `shapes really held on the tablet become clean`() {
        val recording = javaClass.getResource("/sm-t585-holds.csv")
        assumeTrue("not published", recording != null)
        tap("سطر مكبّر")
        tap("المزيد")
        tap("تعرّف على الأشكال")
        val real = recording!!.readText().lines().map { it.split(',') }.filter { it.size == 7 }
        val shapes = ArrayList<Int>()
        var last = real.first()[0].toLong()
        fun check() {
            idle(400)
            eventually("held shape ${shapes.size + 1}") { laptop.strokes().size == 1 }
            shapes += corners(laptop.strokes().single().points)
            shoot("held shape ${shapes.size}")
        }
        for (r in real) {
            val t = r[0].toLong()
            if (t - last > 700) {
                check()
                tap("المزيد")
                tap("امسح الصفحة")
                eventually("cleared") { laptop.strokes().isEmpty() }
                last = t - 20
            }
            idle((t - last).coerceAtLeast(0))
            last = t
            touch(page, r[1][0], Finger(0, r[3].toFloat(), r[4].toFloat(), r[5].toFloat()))
        }
        check()
        assertEquals("corners of each shape", List(6) { 4 }, shapes)
    }

    /** Sharp turns in a closed outline. */
    private fun corners(line: List<InkPoint>) = (0 until line.size - 1).count { i ->
        val a = line[if (i == 0) line.size - 2 else i - 1]
        val b = line[i]
        val c = line[i + 1]
        val turn = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
        abs(turn) > 0.25f * hypot(b.x - a.x, b.y - a.y) * hypot(c.x - b.x, c.y - b.y)
    }

    @Test
    fun `changing the tool halfway through a shape leaves nothing behind`() {
        tap("سطر مكبّر")
        tap("أشكال")
        tap("دايرة")
        val pen = Finger(0, 1200f, 300f)
        send(page, MotionEvent.ACTION_DOWN, pen)
        repeat(10) { pen.x -= 20f; pen.y += 10f; send(page, MotionEvent.ACTION_MOVE, pen) }
        tap("قلم")
        send(page, MotionEvent.ACTION_UP, pen)
        idle(200)
        draw(page, 1200f to 700f, 800f to 700f)
        eventually("only the line") { laptop.strokes().isNotEmpty() }
        assertEquals(1, laptop.strokes().size)
        assertEquals(700f / 1.92f, laptop.strokes().single().points.first().y, 2f)
    }

    @Test
    fun `shapes are drawn clean`() {
        tap("سطر مكبّر")
        for ((i, name) in listOf("خط", "سهم", "مربع", "دايرة").withIndex()) {
            tap("أشكال")
            if (i == 0) shoot("shapes panel")
            tap(name)
            val x = 1700f - i * 420f
            draw(page, x to 300f, x - 300f to 500f)
            eventually(name) { laptop.strokes().size == i + 1 }
        }
        shoot("shapes")
        val box = laptop.strokes()[2].points
        assertEquals(300f / 1.92f, box.maxOf { it.x } - box.minOf { it.x }, 2f)
        assertEquals(200f / 1.92f, box.maxOf { it.y } - box.minOf { it.y }, 2f)
    }

    @Test
    fun `selected writing moves, recolours, copies and deletes`() {
        tap("سطر مكبّر")
        draw(page, 1200f to 300f, 1000f to 340f)
        draw(page, 600f to 300f, 400f to 340f)
        eventually("two strokes") { laptop.strokes().size == 2 }
        val before = laptop.strokes().first()

        tap("تحديد")
        loop(page, 1100f, 320f, 180f)
        shoot("selected")
        draw(page, 1100f to 320f, 1100f to 620f)
        eventually("moved") { laptop.strokes().first().points.first().y > before.points.first().y + 100f }
        val moved = laptop.strokes().first()
        assertEquals(before.points.first().y + 300f / 1.92f, moved.points.first().y, 1f)
        assertEquals(before.points.first().x, moved.points.first().x, 1f)

        all(app.get().window.decorView).first { it.contentDescription == "لون 3" }.performClick()
        eventually("recoloured") { laptop.strokes().first().color == 0xFFC0392BL }
        tap("نسخة")
        eventually("copied") { laptop.strokes().size == 3 }
        tap("امسح")
        eventually("copy deleted") { laptop.strokes().size == 2 }
        repeat(4) { tap("تراجع") }
        eventually("all undone") { laptop.strokes().first() == before }
    }

    @Test
    fun `eraser can take only what it touches`() {
        tap("سطر مكبّر")
        draw(page, 1400f to 300f, 600f to 300f)
        eventually("stroke") { laptop.strokes().size == 1 }
        tap("ممحاة")
        tap("ممحاة")
        tap("اللي ألمسه بس")
        shoot("eraser panel")
        closePanel()
        draw(page, 1000f to 200f, 1000f to 400f)
        eventually("cut in two") { laptop.strokes().size == 2 }
        shoot("cut")
        tap("تراجع")
        eventually("whole again") { laptop.strokes().size == 1 }
        tap("المزيد")
        tap("امسح الصفحة")
        eventually("clear") { laptop.strokes().isEmpty() }
        tap("تراجع")
        eventually("back") { laptop.strokes().size == 1 }
    }

    @Test
    fun `lift that is only a dropout does not end a shape`() {
        tap("سطر مكبّر")
        tap("أشكال")
        tap("خط")
        val pen = Finger(0, 1200f, 300f)
        send(page, MotionEvent.ACTION_DOWN, pen)
        repeat(10) { pen.x -= 20f; send(page, MotionEvent.ACTION_MOVE, pen) }
        send(page, MotionEvent.ACTION_UP, pen)
        pen.x -= 20f
        send(page, MotionEvent.ACTION_DOWN, pen)
        repeat(10) { pen.x -= 20f; send(page, MotionEvent.ACTION_MOVE, pen) }
        send(page, MotionEvent.ACTION_UP, pen)
        idle(200)
        eventually("line") { laptop.strokes().isNotEmpty() }
        val line = laptop.strokes().single().points
        assertEquals(420f / 1.92f, line.maxOf { it.x } - line.minOf { it.x }, 2f)
    }

    @Test
    fun `width and colour panels change the pen`() {
        tap("سطر مكبّر")
        tap("سُمك")
        shoot("width panel")
        all(app.get().window.decorView).filterIsInstance<android.widget.SeekBar>().single().progress = 100
        closePanel()
        tap("ألوان")
        shoot("colour panel")
        val panel = all(app.get().window.decorView).filter { it.contentDescription == "لون 15" }
        panel.single().performClick()
        draw(page, 1200f to 300f, 800f to 300f)
        eventually("stroke") { laptop.strokes().size == 1 }
        assertEquals(14f, laptop.strokes().single().width, 0.01f)
        assertEquals(0xFFD6336CL, laptop.strokes().single().color)
    }
}
