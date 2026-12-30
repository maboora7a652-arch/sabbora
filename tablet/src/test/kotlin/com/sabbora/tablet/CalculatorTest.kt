package com.sabbora.tablet

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.TextView
import com.sabbora.core.doc.Bounds
import com.sabbora.core.net.Msg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowToast

/** The page's side of the calculator, with a laptop that reads what it is told to read. */
class CalculatorTest : Rig() {
    private fun started(): Intent? = shadowOf(app.get()).nextStartedActivity
    private fun Intent.note() = getIntExtra(CalculatorActivity.NOTE, 0)
    private fun Intent.tell(what: Int, answer: String? = null) {
        @Suppress("DEPRECATION")
        val page = getParcelableExtra<Messenger>(CalculatorActivity.PAGE)!!
        page.send(Message.obtain().also { it.what = what; it.data = Bundle().apply { putString(CalculatorActivity.ANSWER, answer) } })
        idle(50)
    }

    /** Writes three lines and draws a loop around them. */
    private fun problem() {
        tap("سطر مكبّر")
        for (i in 0..2) draw(page, 500f + 60 * i to 400f, 500f + 60 * i to 450f)
        eventually("ink") { laptop.strokes().size == 3 }
        tap("تحديد")
        loop(page, 560f, 425f, 160f)
    }

    private fun asked(): Msg.Calculate {
        eventually("question") { laptop.heard.any { it is Msg.Calculate } }
        return laptop.heard.filterIsInstance<Msg.Calculate>().last()
    }

    @Test
    fun `button in the bar opens the calculator away from the writing hand`() {
        tap("سطر مكبّر")
        tap("حاسبة")
        val open = started()!!
        assertEquals(CalculatorActivity::class.java.name, open.component!!.className)
        assertTrue(open.getBooleanExtra(CalculatorActivity.LEFT, false))
        assertFalse(open.hasExtra(CalculatorActivity.LINES) || open.hasExtra(CalculatorActivity.NOTE))
        shoot("bar with calculator")

        // An answer without a problem goes to the middle of the screen and can be moved.
        open.tell(CalculatorActivity.WRITE, "= 7.884×10¹²")
        eventually("answer") { laptop.strokes().size == 1 }
        assertTrue(laptop.strokes().single().fill)
        assertTrue(ShadowToast.getTextOfLatestToast().startsWith("حرّك الناتج"))
        shoot("answer to be placed")
        tap("خلاص")
        draw(page, 300f to 450f, 700f to 450f)
        eventually("the pen is back") { laptop.strokes().size == 2 }
    }

    @Test
    fun `selected problem is read by the laptop and its answer goes beside it`() {
        problem()
        shoot("problem selected")
        tap("احسبها")
        val ids = laptop.strokes().map { it.id }
        val question = asked()
        assertEquals(ids.toSet(), question.strokeIds.toSet())
        assertEquals("p", question.pageId)
        val waiting = started()!!
        assertEquals(R.string.calculate_reading, waiting.note())

        server.push(Msg.Problem("another", listOf("1+1"), 1f))
        server.push(Msg.Problem(question.id, listOf("5+6="), 0.9f))
        var open: Intent? = null
        eventually("problem") { started()?.also { open = it } != null }
        assertEquals(listOf("5+6="), open!!.getStringArrayExtra(CalculatorActivity.LINES)!!.toList())
        assertEquals(0.9f, open!!.getFloatExtra(CalculatorActivity.SURE, 0f))
        assertNull(started())

        open!!.tell(CalculatorActivity.WRITE, "= 11")
        eventually("answer") { laptop.strokes().size == 4 }
        val ink = Bounds.of(laptop.strokes().take(3))!!
        val answer = Bounds.of(laptop.strokes().last())
        assertTrue("$answer beside $ink", answer.left > ink.right && answer.top < ink.bottom && answer.bottom > ink.top)
        // The problem ends with an equals sign already.
        assertEquals(2, laptop.strokes().last().points.count { it.jump } + 1)
        assertNull("still selected", text("احسبها")?.takeIf { it.isShown })
        shoot("answer beside the problem")
        tap("تراجع")
        eventually("answer undone") { laptop.strokes().map { it.id } == ids }
    }

    @Test
    fun `whatever goes wrong is said, and a closed calculator stays closed`() {
        problem()
        tap("احسبها")
        started()
        server.push(Msg.Problem(asked().id, null))
        var note = 0
        eventually("no reader") { started()?.also { note = it.note() } != null }
        assertEquals(R.string.calculate_no_reader, note)

        laptop.heard.clear()
        tap("احسبها")
        started()
        val second = asked()
        server.push(Msg.Problem(second.id, listOf("")))
        eventually("not read") { started()?.also { note = it.note() } != null }
        assertEquals(R.string.calculate_not_read, note)

        // Closed before the laptop was done.
        laptop.heard.clear()
        tap("احسبها")
        started()!!.tell(CalculatorActivity.CLOSED)
        server.push(Msg.Problem(asked().id, listOf("5+6"), 1f))
        Thread.sleep(300)
        idle(100)
        assertNull(started())

        tap("احسبها")
        started()
        server.close()
        eventually("link gone") { started()?.also { note = it.note() } != null }
        assertEquals(R.string.calculate_no_answer, note)
        tap("احسبها")
        assertNull(started())
        assertTrue(ShadowToast.getTextOfLatestToast().startsWith("لازم التابلت"))
    }

    // The calculator's side

    private val told = ArrayList<Pair<Int, String?>>()
    private val ears = Messenger(Handler(Looper.getMainLooper()) { told += it.what to it.data.getString(CalculatorActivity.ANSWER); true })

    private fun calculator(fill: Intent.() -> Unit = {}): ActivityController<CalculatorActivity> =
        Robolectric.buildActivity(CalculatorActivity::class.java, intent(fill)).setup()

    private fun intent(fill: Intent.() -> Unit = {}) =
        Intent(RuntimeEnvironment.getApplication(), CalculatorActivity::class.java).putExtra(CalculatorActivity.PAGE, ears).apply(fill)

    private fun ActivityController<CalculatorActivity>.web() = all(get().window.decorView).filterIsInstance<WebView>().single()
    private fun ActivityController<CalculatorActivity>.hears(news: String) {
        val host = shadowOf(web()).getJavascriptInterface("SabboraHost")
        host.javaClass.getMethod("tell", String::class.java).invoke(host, news)
        idle(20)
    }
    private fun ActivityController<CalculatorActivity>.shows(text: String) = all(get().window.decorView).filterIsInstance<TextView>()
        .any { it.isShown && it.text.contains(text) }

    @Test
    fun `calculator shows a problem once its page is there, and hands the answer over`() {
        val calculator = calculator { putExtra(CalculatorActivity.NOTE, R.string.calculate_reading) }
        assertEquals("file:///android_asset/calculator.html", shadowOf(calculator.web()).lastLoadedUrl)
        assertTrue(calculator.web().settings.blockNetworkLoads)
        assertTrue(calculator.shows("بقرا المسألة"))
        // What is left from last time is not the answer to this problem.
        calculator.hears("""{"answer":"= 7"}""")
        assertTrue(calculator.shows("بقرا المسألة") && !calculator.shows("= 7") && !calculator.shows("اكتبه"))

        calculator.newIntent(intent { putExtra(CalculatorActivity.LINES, arrayOf("\\frac{5}{6}", "a\"b")); putExtra(CalculatorActivity.SURE, 0.4f) })
        assertEquals("""sabboraSolve(["\\frac{5}{6}","a\"b"])""", shadowOf(calculator.web()).lastEvaluatedJavascript)
        calculator.hears("""{"kind":"sum","names":[]}""")
        calculator.hears("""{"answer":"= 5/6"}""")
        assertTrue(calculator.shows("= 5/6") && calculator.shows("مش متأكد"))
        val view = calculator.get().window.decorView
        view.measure(View.MeasureSpec.makeMeasureSpec(560, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1100, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 560, 1100)
        shoot("calculator bar", view)

        // Something else was typed.
        calculator.hears("""{"answer":""}""")
        calculator.hears("""{"answer":"= 9"}""")
        assertTrue(calculator.shows("= 9") && !calculator.shows("مش متأكد"))
        all(view).filterIsInstance<TextView>().first { it.text == "اكتبه" }.performClick()
        assertTrue(calculator.get().isFinishing)
        calculator.pause().stop().destroy()
        idle(20)
        assertEquals(listOf(CalculatorActivity.WRITE to "= 9", CalculatorActivity.CLOSED to null), told)
    }

    @Test
    fun `calculator says what is missing, grows, and closes when it is opened again`() {
        val calculator = calculator()
        val small = calculator.get().window.attributes.run { width to height }
        assertTrue("$small", small.first in 500..700 && small.second in 1000..1200)
        assertEquals("at the left", 12, calculator.get().window.attributes.x)
        calculator.hears("""{"answer":"= 7"}""")
        assertTrue(calculator.shows("= 7"))
        calculator.newIntent(intent { putExtra(CalculatorActivity.LINES, arrayOf("P=IV")) })
        calculator.hears("""{"kind":"missing","names":["I","V"]}""")
        assertTrue(calculator.shows("محتاج قيمة \u2066I، V\u2069") && !calculator.shows("= 7"))

        all(calculator.get().window.decorView).filterIsInstance<TextView>().first { it.text == "كبّر" }.performClick()
        val large = calculator.get().window.attributes
        assertTrue("${large.width} x ${large.height}", large.width > 1400 && large.width > large.height)
        assertTrue(large.x + large.width <= 1920 && large.y + large.height <= 1200)

        calculator.newIntent(intent())
        assertTrue(calculator.get().isFinishing)
    }
}
