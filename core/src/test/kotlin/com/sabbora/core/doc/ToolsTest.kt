package com.sabbora.core.doc

import com.sabbora.core.ink.InkPoint
import com.sabbora.core.ink.Stroke
import com.sabbora.core.ink.Tool
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ToolsTest {
    private var next = 0
    private val newId = { "n${next++}" }

    private fun line(id: String, y: Float) =
        Stroke(id, Tool.PEN, 0xFF000000, 4f, (0..100).map { InkPoint(it.toFloat(), y, 0) })

    private fun shape(shape: Shape, x: Float, y: Float) = Shapes.points(shape, 100f, 100f, x, y, 4f)

    @Test
    fun `nearly level line becomes level and a slanted one stays`() {
        assertTrue(shape(Shape.LINE, 300f, 108f).all { it.y == 100f })
        assertTrue(shape(Shape.LINE, 104f, 300f).all { it.x == 100f })
        assertEquals(160f, shape(Shape.LINE, 300f, 160f).last().y)
    }

    @Test
    fun `nearly square boxes become square and circles round`() {
        val box = shape(Shape.RECTANGLE, 300f, 290f)
        assertEquals(box.maxOf { it.x } - 100f, box.maxOf { it.y } - 100f, 0.01f)
        assertEquals(box.first(), box.last())
        val circle = shape(Shape.ELLIPSE, 200f, 196f)
        val r = circle.map { hypot(it.x - 149f, it.y - 149f) }
        assertTrue(r.max() - r.min() < 0.1f)
        assertEquals(40f, shape(Shape.ELLIPSE, 300f, 140f).let { s -> s.maxOf { it.y } - s.minOf { it.y } }, 0.1f)
    }

    @Test
    fun `shape can be dragged in any direction`() {
        val box = shape(Shape.RECTANGLE, 20f, 60f)
        assertEquals(20f, box.minOf { it.x })
        assertEquals(60f, box.minOf { it.y })
    }

    @Test
    fun `arrow ends at the finger with a head behind it`() {
        val arrow = shape(Shape.ARROW, 300f, 100f)
        assertEquals(300f, arrow.maxOf { it.x }, 0.01f)
        assertTrue(arrow.maxOf { it.y } > 105f && arrow.minOf { it.y } < 95f)
    }

    @Test
    fun `partial eraser leaves both ends`() {
        val pieces = Eraser.cut(line("a", 50f), 50f, 0f, 50f, 100f, 5f, newId)!!
        assertEquals(2, pieces.size)
        assertEquals(42f, pieces[0].points.last().x)
        assertEquals(58f, pieces[1].points.first().x)
        assertTrue(pieces.none { it.id == "a" })
    }

    @Test
    fun `partial eraser leaves other strokes and removes dots`() {
        assertNull(Eraser.cut(line("a", 50f), 0f, 80f, 100f, 80f, 5f, newId))
        val dot = Stroke("d", Tool.PEN, 0, 4f, listOf(InkPoint(10f, 10f, 0)))
        assertEquals(emptyList(), Eraser.cut(dot, 10f, 12f, 10f, 12f, 5f, newId))
    }

    @Test
    fun `cut strokes keep the drawing order and undo brings them back`() {
        val state = PageState(Page("p", strokes = listOf(line("a", 10f), line("b", 50f), line("c", 90f))))
        val before = state.page
        val edit = Selection.rewrite("e", state.page) { s ->
            if (s.id == "a") null else Eraser.cut(s, 50f, 40f, 50f, 100f, 5f, newId)
        }
        state.apply(edit)
        assertEquals(listOf(10f, 50f, 50f, 90f, 90f), state.page.strokes.map { it.points[0].y })
        state.undo("u")
        assertEquals(before, state.page)
    }

    @Test
    fun `loop selects what is mostly inside it`() {
        val strokes = listOf(line("in", 50f), line("out", 200f))
        val loop = listOf(-10f to 30f, 80f to 30f, 80f to 70f, -10f to 70f)
        assertEquals(listOf("in"), Selection.inside(strokes, loop))
        assertEquals(emptyList(), Selection.inside(strokes, listOf(-10f to 30f, 40f to 30f, 40f to 70f, -10f to 70f)))
        assertEquals(emptyList(), Selection.inside(strokes, loop.take(2)))
    }

    /** The quick way must catch what the plain rule catches: a point is inside if a line from it crosses the loop an odd number of times. */
    @Test
    fun `loops of any form select the same as the plain rule`() {
        val r = Random(3)
        val strokes = List(300) { i ->
            val x = r.nextFloat() * 1000
            val y = r.nextFloat() * 1000
            Stroke("s$i", Tool.PEN, 0, 4f, List(20) { InkPoint(x + it * 3 * r.nextFloat(), y + it * 2 * r.nextFloat(), 0) })
        }
        fun within(p: InkPoint, loop: List<Pair<Float, Float>>) = loop.indices.count { i ->
            val (ax, ay) = loop[i]
            val (bx, by) = loop[if (i == 0) loop.lastIndex else i - 1]
            (ay > p.y) != (by > p.y) && p.x < (bx - ax) * (p.y - ay) / (by - ay) + ax
        } % 2 == 1
        var caught = 0
        repeat(60) { n ->
            val turns = if (n % 3 == 0) 2 else 1
            val loop = List(80) {
                val a = 2 * Math.PI * turns * it / 80
                val reach = 80 + r.nextFloat() * 40 + n * 6
                (500 + reach * cos(a)).toFloat() to (500 + reach * sin(a + n % 5)).toFloat()
            }
            val plain = strokes.filter { s -> s.points.count { within(it, loop) } >= s.points.size * 0.6f }.map { it.id }
            assertEquals(plain, Selection.inside(strokes, loop), "loop $n")
            caught += plain.size
        }
        assertTrue(caught > 500, "the loops caught $caught")
    }

    @Test
    fun `eraser that comes near a stroke hits it wherever it is touched`() {
        val strokes = listOf(line("a", 50f), line("far", 500f))
        for (x in 0..100 step 5) assertEquals(listOf("a"), Eraser.hit(strokes, x.toFloat(), 40f, x.toFloat(), 46f, 5f), "at $x")
        assertEquals(emptyList(), Eraser.hit(strokes, 50f, 30f, 50f, 38f, 5f))
    }

    @Test
    fun `selection moves and grows in place in one undoable step`() {
        val state = PageState(Page("p", strokes = listOf(line("a", 10f), line("b", 50f), line("c", 90f))))
        val before = state.page
        val old = listOf(before.strokes[1])
        val new = Selection.moved(old, 30f, 5f, scale = 2f, aroundX = 0f, aroundY = 50f).map { it.copy(id = newId()) }
        state.apply(Selection.replace("e", before, old, new))
        val moved = state.page.strokes[1]
        assertEquals(230f, moved.points.last().x, 0.01f)
        assertEquals(55f, moved.points.last().y, 0.01f)
        assertEquals(8f, moved.width)
        assertEquals(listOf("a", moved.id, "c"), state.page.strokes.map { it.id })
        state.undo("u")
        assertEquals(before, state.page)
    }

    @Test
    fun `bounds cover the thickness of the line`() {
        val b = Bounds.of(line("a", 50f))
        assertTrue(b.top < 48f && b.bottom > 52f && abs(b.right - 102.6f) < 0.1f)
        assertTrue(b.overlaps(Bounds(90f, 40f, 95f, 48f)))
        assertTrue(!b.overlaps(Bounds(90f, 60f, 95f, 70f)))
    }

    @Test
    fun `every shape fills the box it is dragged over and nothing more`() {
        val along = setOf(Shape.LINE, Shape.ARROW, Shape.TWO_WAY, Shape.DASHED, Shape.RESISTOR, Shape.CAPACITOR, Shape.COIL, Shape.SOURCE, Shape.GROUND)
        for (shape in Shape.entries) for ((x, y) in listOf(500f to 380f, 500f to 100f, 20f to 30f)) {
            if (y == 100f && shape !in along) continue
            val points = Shapes.points(shape, 100f, 100f, x, y, 4f)
            assertTrue(points.all { it.x.isFinite() && it.y.isFinite() }, "$shape")
            assertTrue(!points[0].jump, "$shape starts with a jump")
            val room = if (shape in along) 60f else 0.6f
            val left = minOf(100f, x); val right = maxOf(100f, x)
            val top = minOf(100f, y); val bottom = maxOf(100f, y)
            assertTrue(points.all { it.x in left - room..right + room && it.y in top - room..bottom + room }, "$shape to $x,$y")
            // It really reaches across.
            assertTrue(points.maxOf { it.x } - points.minOf { it.x } > 0.6f * (right - left), "$shape is narrow")
        }
    }

    @Test
    fun `no shape is too long to send while it is dragged`() {
        for (shape in Shape.entries) assertTrue(Shapes.points(shape, 0f, 0f, 1000f, 1400f, 4f, rows = 20, columns = 12).size < 25_000, "$shape")
        assertTrue(Shapes.points(Shape.GRAPH, 0f, 0f, 1000f, 1400f, 4f, step = 25f).size < 2_500)
    }

    @Test
    fun `graph has its axes in the middle and squares of the page's size`() {
        val graph = Shapes.points(Shape.GRAPH, 100f, 100f, 628f, 628f, 4f)
        val lines = graph.fold(ArrayList<ArrayList<InkPoint>>()) { all, p -> all.apply { if (isEmpty() || p.jump) add(arrayListOf(p)) else last() += p } }
        val upright = lines.filter { l -> l.size > 50 && l.all { it.x == l[0].x } && l[0].w < 1f }.map { it[0].x }.sorted()
        assertTrue(upright.zipWithNext().all { (a, b) -> abs(b - a - LINE_SPACING) < 0.01f || abs(b - a - 2 * LINE_SPACING) < 0.01f }, "$upright")
        assertEquals(364f, (graph.maxOf { it.x } + graph.minOf { it.x }) / 2, 0.1f)
    }

    @Test
    fun `table has as many cells as asked for`() {
        val table = Shapes.points(Shape.TABLE, 0f, 0f, 400f, 300f, 4f, rows = 5, columns = 4)
        assertEquals(1 + 4 + 3, 1 + table.count { it.jump })
        assertTrue(table.any { abs(it.y - 60f) < 0.01f && it.x == 200f || abs(it.y - 60f) < 0.01f })
    }

    @Test
    fun `eraser does not hit the empty way between two parts of a shape`() {
        val parts = Stroke("a", Tool.PEN, 0xFF000000, 4f, listOf(InkPoint(0f, 0f, 0), InkPoint(10f, 0f, 0), InkPoint(100f, 0f, 0, jump = true), InkPoint(110f, 0f, 0)))
        assertEquals(emptyList(), Eraser.hit(listOf(parts), 50f, -20f, 50f, 20f, 5f))
        assertEquals(listOf("a"), Eraser.hit(listOf(parts), 105f, -20f, 105f, 20f, 5f))
    }

    @Test
    fun `eraser leaves pictures alone and takes clean letters whole`() {
        val picture = pictureStroke("p", "x.jpg", 100f, 50f, 200f, 100f)
        assertEquals(emptyList(), Eraser.hit(listOf(picture), 0f, 0f, 200f, 100f, 20f))
        assertNull(Eraser.cut(picture, 0f, 0f, 200f, 100f, 20f, newId))
        assertEquals(emptyList(), Eraser.cut(line("w", 50f).copy(fill = true), 50f, 0f, 50f, 100f, 5f, newId))
    }

    @Test
    fun `picture goes under the ink and is found where it is`() {
        val page = Page("p", strokes = listOf(pictureStroke("old", "a.jpg", 50f, 50f, 100f, 100f), line("ink", 50f)))
        val state = PageState(page)
        state.apply(Selection.addPicture("e", page, pictureStroke("new", "b.jpg", 80f, 50f, 100f, 100f)))
        assertEquals(listOf("old", "new", "ink"), state.page.strokes.map { it.id })
        assertEquals("new", Selection.pictureAt(state.page.strokes, 90f, 50f))
        assertEquals("old", Selection.pictureAt(state.page.strokes, 10f, 50f))
        assertNull(Selection.pictureAt(state.page.strokes, 500f, 50f))
        assertEquals(listOf("a.jpg", "b.jpg"), state.page.pictures)
    }

    @Test
    fun `backdrop moves with the ink when the page grows on its left`() {
        val state = PageState(Page("p", backdrop = Backdrop("a.jpg", 1000f, 1414f), strokes = listOf(line("a", 5f))))
        state.apply(Edit("e", "p", size = PageSize(1500f, 1414f), shiftX = 500f))
        assertEquals(500f, state.page.backdrop!!.x)
        state.undo("u")
        assertEquals(0f, state.page.backdrop!!.x)
    }

    @Test
    fun `picture files keep to their folder`() {
        val folder = kotlin.io.path.createTempDirectory().toFile()
        val files = PictureFiles(folder)
        val id = PictureFiles.newId(png = false)
        assertEquals(listOf(id), files.missing(listOf(id, id)))
        assertTrue(files.save(id, byteArrayOf(1, 2, 3)))
        assertEquals(emptyList(), files.missing(listOf(id)))
        val other = PictureFiles(kotlin.io.path.createTempDirectory().toFile())
        assertTrue(other.unpack(id, files.pack(id)!!))
        assertEquals(listOf<Byte>(1, 2, 3), other.find(id)!!.readBytes().toList())
        assertTrue(!other.unpack(PictureFiles.newId(true), "not base64!"))
        for (bad in listOf("../x.jpg", "x.jpg", "C:/x.png", "")) assertTrue(!files.save(bad, byteArrayOf(1)), bad)
        assertTrue(!files.save(PictureFiles.newId(true), ByteArray(LARGEST_PICTURE + 1)))
    }
}
