package com.sabbora.desktop

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.use
import com.sabbora.core.doc.Edit
import com.sabbora.core.doc.PageSize
import com.sabbora.core.doc.PlacedStroke
import com.sabbora.core.doc.Shape
import com.sabbora.core.doc.Shapes
import com.sabbora.core.ink.GapRepair
import com.sabbora.core.ink.InkPipeline
import com.sabbora.core.ink.InkPoint
import com.sabbora.core.ink.Smoothing
import com.sabbora.core.ink.Stroke
import com.sabbora.core.ink.Tool
import com.sabbora.core.net.Msg
import com.sabbora.core.net.NavKind
import com.sabbora.core.net.SplitTo
import com.sabbora.desktop.ui.ExportPanel
import com.sabbora.desktop.ui.MainScreen
import com.sabbora.desktop.ui.PageSizePanel
import com.sabbora.desktop.ui.WindowActions
import org.jetbrains.skia.EncodedImageFormat
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Draws the window to build/screens so a person or an agent can look at it without a tablet. */
class ScreenTest {
    @TempDir
    lateinit var root: File

    private val unitsPerMm = 4.6f
    private var count = 0

    /** Joined loops, as in cursive writing, with a shaky hand. */
    private fun loops(y: Float): (Long) -> Pair<Float, Float> {
        val random = Random(3)
        val shake = List(600) { (random.nextFloat() - 0.5f) * 3f }
        return { t ->
            val a = t * 0.012f
            900f - t * 0.16f + 26f * sin(a) + shake[(t / 12).toInt()] to y - 24f * cos(a) + shake[(t / 12).toInt() + 80]
        }
    }

    private fun AppState.write(y: Float, gap: GapRepair, smoothing: Smoothing, tool: Tool = Tool.PEN, color: Long = 0xFF1B2A6B, width: Float = 4.5f, path: (Long) -> Pair<Float, Float> = loops(y)) {
        val pipeline = InkPipeline(gap, smoothing, unitsPerMm) { points ->
            val stroke = Stroke("s${count++}", tool, color, width, points)
            applyEdit(Edit("e${stroke.id}", page.id, add = listOf(PlacedStroke(Int.MAX_VALUE, stroke))))
        }
        // Touch is lost for 60 ms in every 500.
        for (start in 0L until 4_000 step 500) {
            path(start).let { (x, py) -> pipeline.down(x, py, start) }
            for (t in start + 12..start + 432 step 12) path(t).let { (x, py) -> pipeline.move(x, py, t) }
            path(start + 432).let { (x, py) -> pipeline.up(x, py, start + 432) }
        }
        pipeline.tick(Long.MAX_VALUE)
    }

    @Test
    fun `page size panel`() {
        AppState(root).use { state ->
            val image = ImageComposeScene(1012, 160, Density(1f)) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { PageSizePanel(state) {} }
            }.use { it.render(0) }
            File("build/screens").apply { mkdirs() }.resolve("page size.png").writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    private fun shoot(name: String, state: AppState, presenting: Boolean = false, width: Int = 1264, updates: Updates? = null, reader: ReaderFiles? = null) {
        val image = ImageComposeScene(width, 860, Density(1f)) { MainScreen(state, WindowActions(), presenting, updates, reader) }
            .use { scene -> scene.render(0); scene.render(500_000_000) }
        val bytes = image.encodeToData(EncodedImageFormat.PNG)!!.bytes
        File("build/screens").apply { mkdirs() }.resolve("$name.png").writeBytes(bytes)
        assertTrue(bytes.size > 10_000)
    }

    @Test
    fun `new version, reader to fetch, and an old app on the tablet`() {
        val page = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        page.createContext("/latest/download/update.json") { call ->
            val news = """{"version":"1.1.0","notes":"- الحاسبة بتفتح أسرع\\n- الممحاة أدق","size":1,"sha256":""}""".toByteArray()
            call.sendResponseHeaders(200, news.size.toLong())
            call.responseBody.use { it.write(news) }
        }
        page.start()
        AppState(root).use { state ->
            Updates(root, "1.0.0", "http://127.0.0.1:${page.address.port}").use { updates ->
                updates.look()
                assertEquals("1.1.0", updates.offer?.version)
                state.usb = Usb.READY
                state.tabletApp = 0
                shoot("news", state, updates = updates, reader = ReaderFiles(root).also { it.wanted = true })
            }
        }
        page.stop(0)
    }

    @Test
    fun `window with ink`() {
        AppState(root).use { state ->
            state.rename("إلكترونيات - سكشن 4")
            state.createNotebook("رياضيات 3")
            state.open(state.notebooks.last())
            state.go(NavKind.NEW)
            state.write(190f, GapRepair.OFF, Smoothing.OFF)
            state.write(320f, GapRepair.MEDIUM, Smoothing.MEDIUM)
            state.write(450f, GapRepair.MEDIUM, Smoothing.STRONG)
            state.write(320f, GapRepair.MEDIUM, Smoothing.MEDIUM, Tool.HIGHLIGHTER, 0x66FFD400, 34f) { t -> 900f - t * 0.1f to 320f }
            shoot("offline", state)
            state.connection("SM-T585")
            state.live(Msg.Live("l", Tool.PEN, 0xFFC0392B, 6f, 0, List(60) { InkPoint(300f + it * 6f, 560f + 20f * sin(it * 0.3f), 0) }, state.page.id))
            state.laser(Msg.Laser(700f, 600f, true, state.page.id))
            shoot("online", state)
            shoot("presenting", state, presenting = true)
            state.view(Msg.View(state.page.id, 420f, 250f, 500f, 290f))
            shoot("following zoomed", state)
            shoot("following zoomed, presenting", state, presenting = true)
            state.view(Msg.View(state.page.id, 0f, 700f, 1000f, 581f))
            shoot("following further down", state)
            state.resize(PageSize(1600f, 900f))
            shoot("wide page", state)
            state.undo()
            state.connection(null)
            state.usb = Usb.READY
            state.notice = savedNotice(File("C:\\Users\\Documents\\سكشن 4.pdf"))
            shoot("narrow", state, width = 1000)
        }
    }

    @Test
    fun `copied things on the page`() {
        AppState(root).use { state ->
            state.connection("SM-T585")
            state.rename("كهربا 2")
            state.paste(Copied.Text("قانون أوم\nV = I × R\nVoltage هو فرق الجهد بين طرفين، ووحدته الفولت (V).\n\n1. Find the output power of the plant.\nη = Pout / Pin = 0.93 ⇒ Pout = 990 MW ✅"))
            state.paste(Copied.Picture(sampleScreen(640, 260)))
            shoot("copied", state)
            state.paste(Copied.Text(List(70) { "$it. السطر ده من ملزمة طويلة، وبيتقسم على أكتر من صفحة لما يتلزق مرة واحدة في الكشكول، with some English in it." }.joinToString("\n")))
            shoot("copied, long", state)
        }
    }

    @Test
    fun `two pages, a sheet of questions, a picture and shapes`() {
        AppState(root).use { state ->
            state.connection("SM-T585")
            state.import(listOf(samplePdf(File(root, "شيت.pdf"))))
            state.write(300f, GapRepair.MEDIUM, Smoothing.MEDIUM, color = 0xFFC0392B)
            shoot("pdf page", state)
            state.go(NavKind.NEXT)
            state.go(NavKind.NEW)
            state.import(listOf(samplePicture(File(root, "a.png"), 900, 450)))
            val shapes = listOf(Shape.GRAPH, Shape.TABLE, Shape.CUBE, Shape.CYLINDER, Shape.RESISTOR, Shape.CAPACITOR, Shape.COIL, Shape.SOURCE, Shape.GROUND)
            for ((i, shape) in shapes.withIndex()) {
                val x = 60f + (i % 3) * 310f
                val y = 520f + (i / 3) * 280f
                val low = if (i < 6 && i != 4 && i != 5) 240f else 0f
                val stroke = Stroke("shape$i", Tool.PEN, 0xFF1B2A6B, 4f, Shapes.points(shape, x, y, x + 260f, y + low, 4f, rows = 4, columns = 3))
                state.applyEdit(Edit("e-shape$i", state.page.id, add = listOf(PlacedStroke(Int.MAX_VALUE, stroke))))
            }
            state.view(Msg.View(state.page.id, 0f, 0f, 1000f, 1414f))
            shoot("picture and shapes", state, presenting = true)
            state.split(SplitTo.PREVIOUS)
            shoot("two pages", state)
            shoot("two pages, presenting", state, presenting = true)
            val image = ImageComposeScene(1012, 260, Density(1f)) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { ExportPanel(state, {}) {} }
            }.use { scene ->
                var t = 0L
                repeat(40) { scene.render(t); t += 50_000_000; Thread.sleep(25) }
                scene.render(t)
            }
            File("build/screens/export panel.png").writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }
}
