package com.sabbora.core.doc

import com.sabbora.core.ink.InkPoint
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import java.time.Duration
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MM = 4.6f

class ShapeGuessTest {
    /** Slow waves, as a hand makes them, up to [size] units off. */
    private fun shaky(points: List<Pair<Float, Float>>, seed: Int, size: Float): List<InkPoint> {
        val r = Random(seed)
        val a = List(4) { r.nextFloat() * 6.28f }
        return points.mapIndexed { i, (x, y) ->
            val s = i.toFloat() / points.size * 6.28f
            InkPoint(x + size * (sin(2 * s + a[0]) + sin(5 * s + a[1])) / 2, y + size * (sin(3 * s + a[2]) + sin(4 * s + a[3])) / 2, i * 11L)
        }
    }

    /** Straight sides with corners cut by [round] units, starting partway along the first side. */
    private fun sides(vararg c: Pair<Float, Float>, round: Float = 10f, beyond: Float = 0f): List<Pair<Float, Float>> {
        val out = ArrayList<Pair<Float, Float>>()
        val n = c.size
        for (i in c.indices) {
            val (ax, ay) = c[i]
            val (bx, by) = c[(i + 1) % n]
            val length = hypot(bx - ax, by - ay)
            var d = round
            while (d <= length - round) { out += ax + (bx - ax) * d / length to ay + (by - ay) * d / length; d += 4f }
        }
        val more = (beyond / 4).toInt()
        return out + out.take(more)
    }

    private fun oval(rx: Float, ry: Float, tilt: Double = 0.0, turns: Double = 1.0) = (0..100).map {
        val a = 2 * PI * turns * it / 100 + 1
        val u = rx * cos(a)
        val v = ry * sin(a)
        (500 + u * cos(tilt) - v * sin(tilt)).toFloat() to (500 + u * sin(tilt) + v * cos(tilt)).toFloat()
    }

    private fun corners(shape: List<InkPoint>): Int = (0 until shape.size - 1).count { i ->
        val a = shape[if (i == 0) shape.size - 2 else i - 1]
        val b = shape[i]
        val c = shape[i + 1]
        val turn = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
        abs(turn) > 0.25f * hypot(b.x - a.x, b.y - a.y) * hypot(c.x - b.x, c.y - b.y)
    }

    private fun wide(s: List<InkPoint>) = s.maxOf { it.x } - s.minOf { it.x }
    private fun high(s: List<InkPoint>) = s.maxOf { it.y } - s.minOf { it.y }

    @Test
    fun `shaky circle becomes a round one, open or overrun`() {
        for (seed in 1..20) for (turns in listOf(0.94, 1.0, 1.12)) {
            val shape = assertNotNull(ShapeGuess.of(shaky(oval(100f, 96f, turns = turns), seed, 5f), MM), "$seed $turns")
            assertEquals(0, corners(shape), "$seed $turns")
            assertEquals(wide(shape), high(shape), 0.5f)
            assertEquals(196f, wide(shape), 14f)
        }
    }

    @Test
    fun `long oval stays an oval and keeps its tilt`() {
        for (seed in 1..20) {
            val level = assertNotNull(ShapeGuess.of(shaky(oval(150f, 70f, tilt = 0.08), seed, 5f), MM))
            assertEquals(300f, wide(level), 20f)
            assertEquals(140f, high(level), 16f)
            val tilted = assertNotNull(ShapeGuess.of(shaky(oval(150f, 60f, tilt = 0.8), seed, 5f), MM))
            assertEquals(0, corners(tilted))
            assertTrue(high(tilted) > 200f)
        }
    }

    @Test
    fun `shaky box becomes a level one and a nearly square one a square`() {
        for (seed in 1..20) for (beyond in listOf(0f, 40f)) {
            val box = assertNotNull(ShapeGuess.of(shaky(sides(100f to 100f, 400f to 108f, 396f to 260f, 98f to 254f, beyond = beyond), seed, 5f), MM), "$seed")
            assertEquals(4, corners(box), "$seed")
            assertEquals(4, box.dropLast(1).count { p -> minOf(p.x - box.minOf { it.x }, box.maxOf { it.x } - p.x) < 0.01f && minOf(p.y - box.minOf { it.y }, box.maxOf { it.y } - p.y) < 0.01f }, "$seed")
            assertEquals(298f, wide(box), 14f)
            val square = assertNotNull(ShapeGuess.of(shaky(sides(100f to 100f, 300f to 104f, 302f to 290f, 98f to 294f, beyond = beyond), seed, 5f), MM), "$seed")
            assertEquals(wide(square), high(square), 0.5f)
            assertEquals(4, corners(square))
        }
    }

    @Test
    fun `diamond stays a diamond`() {
        for (seed in 1..20) {
            val shape = assertNotNull(ShapeGuess.of(shaky(sides(300f to 100f, 420f to 300f, 300f to 500f, 180f to 300f), seed, 5f), MM), "$seed")
            assertEquals(4, corners(shape), "$seed")
            assertEquals(400f, high(shape), 25f)
        }
    }

    @Test
    fun `triangle keeps its three corners and gets a level base`() {
        for (seed in 1..20) {
            val shape = assertNotNull(ShapeGuess.of(shaky(sides(300f to 100f, 450f to 350f, 150f to 356f), seed, 5f), MM), "$seed")
            assertEquals(3, corners(shape), "$seed")
            val low = shape.maxOf { it.y }
            assertTrue(shape.count { abs(it.y - low) < 0.01f } > 60, "level base $seed")
        }
    }

    @Test
    fun `nearly straight line becomes straight`() {
        val shape = assertNotNull(ShapeGuess.of(shaky((0..60).map { 100f + it * 5 to 200f + it * 3 }, 2, 4f), MM))
        val a = shape.first()
        val b = shape.last()
        assertTrue(shape.all { abs((b.x - a.x) * (it.y - a.y) - (b.y - a.y) * (it.x - a.x)) / hypot(b.x - a.x, b.y - a.y) < 0.1f })
    }

    @Test
    fun `writing and open curves are left alone`() {
        val loops = (0..200).map { 500f - it * 1.5f + 26f * sin(it * 0.2f) to 300f - 24f * cos(it * 0.2f) }
        assertNull(ShapeGuess.of(shaky(loops, 1, 2f), MM))
        val bowl = (0..60).map { 300f + 100f * cos(it / 60f * PI.toFloat()) to 300f + 60f * sin(it / 60f * PI.toFloat()) }
        assertNull(ShapeGuess.of(shaky(bowl, 1, 2f), MM))
        val hook = (0..40).map { 200f to 100f + it * 5f } + (1..40).map { 200f + it * 4f to 300f }
        assertNull(ShapeGuess.of(shaky(hook, 1, 2f), MM))
        val eight = (0..100).map { 300f + 100f * sin(it * 0.0628f) to 300f + 80f * sin(it * 0.1257f) }
        assertNull(ShapeGuess.of(shaky(eight, 1, 2f), MM))
        assertNull(ShapeGuess.of(shaky(oval(8f, 8f), 1, 0f), MM), "a small letter")
    }

    /** Real ink like this kept the tablet's screen frozen until Android closed the app. */
    @Test
    fun `tangled and flat ink gets an answer too`() {
        assertTimeoutPreemptively(Duration.ofSeconds(20)) {
            for (seed in 1..200) {
                val r = java.util.Random(seed.toLong())
                val waves = List(4) { Triple(1 + r.nextInt(4), r.nextDouble() * 6.28, r.nextDouble()) }
                fun at(s: Double, i: Int) = waves[i].let { (f, a, size) -> (if (i % 2 == 0) 100 else 60) * size * sin(f * s + a) }
                val ink = (0..120).map {
                    val s = it / 120.0 * 2 * PI
                    InkPoint((500 + at(s, 0) + at(s, 1)).toFloat(), (500 + at(s, 2) + at(s, 3)).toFloat(), it * 11L)
                }
                val shape = ShapeGuess.of(ink, MM) ?: continue
                val ends = Bounds(ink.minOf { it.x }, ink.minOf { it.y }, ink.maxOf { it.x }, ink.maxOf { it.y })
                val room = maxOf(ends.right - ends.left, ends.bottom - ends.top)
                assertTrue(shape.all { ends.grown(room).contains(it.x, it.y) }, "scribble $seed becomes something far larger")
            }
        }
    }
}
