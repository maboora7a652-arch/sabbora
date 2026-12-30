package com.sabbora.core.ink

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** All shapes are described in millimetres on the glass; [U] converts to page units. */
class InkPipelineTest {
    private val U = 5f
    private val step = 12L
    private val commits = mutableListOf<List<InkPoint>>()

    private fun pipeline(gap: GapRepair = GapRepair.MEDIUM, smoothing: Smoothing = Smoothing.MEDIUM) =
        InkPipeline(gap, smoothing, U) { commits += it }

    /** Feeds [path] from [from] to [to] ms as one touch: down, moves, up. */
    private fun InkPipeline.touch(from: Long, to: Long, path: (Long) -> Pair<Float, Float>) = touch(from, to, false, path)

    private fun InkPipeline.touch(from: Long, to: Long, besideHand: Boolean, path: (Long) -> Pair<Float, Float>) {
        var t = from
        path(t).let { (x, y) -> down(x * U, y * U, t, besideHand) }
        while (t + step <= to) {
            t += step
            path(t).let { (x, y) -> move(x * U, y * U, t) }
        }
        path(t).let { (x, y) -> up(x * U, y * U, t) }
    }

    private fun InkPipeline.settle() = tick(1_000_000)

    private fun List<InkPoint>.largestStepMm() =
        zipWithNext { a, b -> hypot(b.x - a.x, b.y - a.y) / U }.maxOrNull() ?: 0f

    @Test
    fun `short dropout on a moving line is bridged`() {
        val line = { t: Long -> 0.08f * t to 20f }
        val p = pipeline()
        p.touch(0, 300, line)
        p.touch(360, 700, line)
        p.settle()

        assertEquals(1, commits.size)
        assertTrue(commits[0].any { it.guessed })
        assertTrue(commits[0].largestStepMm() <= 1f)
        assertTrue(commits[0].all { abs(it.y / U - 20f) < 0.2f })
    }

    @Test
    fun `bridge follows a curve`() {
        val r = 15f
        val circle = { t: Long ->
            val a = 0.08f * t / r
            30f + r * cos(a) to 30f + r * sin(a)
        }
        val p = pipeline()
        p.touch(0, 360, circle)
        p.touch(430, 900, circle)
        p.settle()

        assertEquals(1, commits.size)
        val worst = commits[0].filter { it.guessed }
            .maxOf { abs(hypot(it.x / U - 30f, it.y / U - 30f) - r) }
        assertTrue(worst < 1f, "bridge is $worst mm off the circle")
    }

    @Test
    fun `several dropouts in one line stay one stroke`() {
        val line = { t: Long -> 0.08f * t to 0.02f * t }
        val p = pipeline()
        p.touch(0, 200, line)
        p.touch(250, 450, line)
        p.touch(520, 800, line)
        p.settle()
        assertEquals(1, commits.size)
    }

    @Test
    fun `brief contacts inside a dropout are bridged through`() {
        val line = { t: Long -> 0.08f * t to 20f }
        val p = pipeline()
        p.touch(0, 300, line)
        p.touch(350, 350, line)
        p.touch(410, 700, line)
        p.settle()
        assertEquals(1, commits.size)
    }

    // The next three follow a recording from the user's SM-T585: the panel drops a pen that
    // speeds up, for one or two scans, and finds it again much farther on.

    @Test
    fun `pen that speeds up during a dropout is still one stroke`() {
        val p = pipeline()
        p.touch(0, 120) { t -> 0.07f * t to 20f }
        p.touch(131, 300) { t -> 8.4f + 7f + 0.2f * (t - 131) to 20f }
        p.settle()
        assertEquals(1, commits.size)
        assertTrue(commits[0].largestStepMm() <= 1f)
    }

    @Test
    fun `dropout of one scan at a sharp corner is still one stroke`() {
        val p = pipeline()
        p.touch(0, 120) { t -> 0.12f * t to 20f }
        p.touch(131, 300) { t -> 13f to 28f + 0.15f * (t - 131) }
        p.settle()
        assertEquals(1, commits.size)
    }

    @Test
    fun `dropout of two scans around a loop is still one stroke`() {
        val r = 6f
        val circle = { t: Long ->
            val a = 0.2f * t / r
            30f + r * cos(a) to 30f + r * sin(a)
        }
        val p = pipeline()
        p.touch(0, 108, circle)
        p.touch(131, 240, circle)
        p.settle()
        assertEquals(1, commits.size)
    }

    @Test
    fun `quick lift between two letters stays a lift`() {
        val p = pipeline()
        p.touch(0, 200) { t -> 20f to 30f - 0.05f * t }
        p.touch(233, 400) { t -> 22f to 11f + 0.08f * (t - 233) }
        p.settle()
        assertEquals(2, commits.size)
    }

    @Test
    fun `beside a hand the pen is lost for longer, even at a turn`() {
        // Gaps in ms and mm as recorded, each back in another direction.
        for ((gap, distance) in listOf(38L to 15.1f, 51L to 19.1f, 51L to 5.2f, 76L to 12.2f, 84L to 13.1f)) {
            for (hand in listOf(true, false)) {
                commits.clear()
                val p = pipeline()
                p.touch(0, 300) { t -> 20f to 30f - 0.05f * t }
                p.touch(300 + gap, 700, besideHand = hand) { t -> 20f + distance to 15f + 0.08f * (t - 300 - gap) }
                p.settle()
                assertEquals(if (hand) 1 else 2, commits.size, "$gap ms, $distance mm, hand $hand")
            }
        }
    }

    @Test
    fun `beside a hand real lifts and dots stay separate`() {
        for ((gap, distance) in listOf(76L to 6f, 90L to 8f, 118L to 3.4f, 120L to 8.4f)) {
            commits.clear()
            val p = pipeline()
            p.touch(0, 300) { t -> 20f to 30f - 0.05f * t }
            p.touch(300 + gap, 360 + gap, besideHand = true) { 20f + distance to 15f }
            p.settle()
            assertEquals(2, commits.size, "$gap ms, $distance mm")
        }
    }

    @Test
    fun `beside a hand a blink of the pen belongs to the stroke around it`() {
        val p = pipeline()
        p.touch(0, 300) { t -> 20f to 30f - 0.02f * t }
        p.touch(348, 360, besideHand = true) { 24f to 24f }
        p.touch(421, 600, besideHand = true) { t -> 27f to 24f + 0.05f * (t - 421) }
        p.settle()
        assertEquals(1, commits.size)
    }

    @Test
    fun `pen whose touch went to the hand keeps its ink up to there`() {
        val p = pipeline()
        p.down(20f * U, 20f * U, 0)
        for (i in 1..40) p.move((20f + i * 0.5f) * U, 20f * U, i * step)
        p.move(45f * U, 25f * U, 41 * step)
        p.move(50f * U, 30f * U, 42 * step)
        p.lost(40 * step)
        assertTrue(p.isWaiting)
        assertEquals(40f, p.live.last().x / U, 0.5f)
        p.settle()
        assertEquals(1, commits.size)
        assertEquals(40f, commits[0].last().x / U, 0.1f)
        assertTrue(commits[0].all { abs(it.y / U - 20f) < 0.1f })
    }

    @Test
    fun `touch lost to the hand right after a bridge loses the bridge as well`() {
        val p = pipeline()
        p.touch(0, 300) { t -> 20f + 0.05f * t to 20f }
        p.down(37f * U, 20f * U, 338, besideHand = true)
        p.lost(330)
        p.settle()
        assertEquals(35f, commits.single().last().x / U, 0.1f)
        assertTrue(commits[0].none { it.guessed })
    }

    @Test
    fun `another finger landing far away is not a continuation`() {
        val p = pipeline()
        p.touch(0, 200) { t -> 0.05f * t to 20f }
        p.touch(211, 400) { t -> 90f + 0.05f * (t - 211) to 70f }
        p.settle()
        assertEquals(2, commits.size)
    }

    @Test
    fun `dot beside a letter stays separate`() {
        val p = pipeline()
        p.touch(0, 300) { t -> 40f - 0.04f * t to 20f }
        p.touch(360, 384) { _ -> 30f to 24f }
        p.settle()
        assertEquals(2, commits.size)
    }

    @Test
    fun `dot ahead of a letter stays separate`() {
        val p = pipeline()
        p.touch(0, 300) { t -> 40f - 0.05f * t to 20f }
        p.touch(380, 404) { _ -> 21f to 20f }
        p.settle()
        assertEquals(2, commits.size)
    }

    @Test
    fun `next letter that turns back stays separate`() {
        val p = pipeline()
        p.touch(0, 300) { t -> 40f - 0.06f * t to 20f }
        p.touch(380, 600) { t -> 17f + 0.05f * (t - 380) to 20f }
        p.settle()
        assertEquals(2, commits.size)
    }

    @Test
    fun `two dots are two strokes`() {
        val p = pipeline()
        p.touch(0, 24) { _ -> 20f to 20f }
        p.touch(104, 128) { _ -> 18f to 20f }
        p.settle()
        assertEquals(2, commits.size)
        assertTrue(commits.all { it.size == 1 && it[0].w > 0f })
    }

    @Test
    fun `long lift is a new stroke`() {
        val line = { t: Long -> 0.08f * t to 20f }
        val p = pipeline()
        p.touch(0, 300, line)
        p.touch(500, 700, line)
        p.settle()
        assertEquals(2, commits.size)
    }

    @Test
    fun `repair off never joins`() {
        val line = { t: Long -> 0.08f * t to 20f }
        val p = pipeline(gap = GapRepair.OFF)
        p.touch(0, 300, line)
        p.touch(324, 600, line)
        p.settle()
        assertEquals(2, commits.size)
    }

    @Test
    fun `flicker while the pen is still is one dot`() {
        val p = pipeline()
        p.touch(0, 60) { _ -> 20f to 20f }
        p.touch(80, 140) { _ -> 20.3f to 20f }
        p.settle()
        assertEquals(1, commits.size)
    }

    @Test
    fun `single wild sample is removed`() {
        val p = pipeline()
        p.touch(0, 600) { t -> if (t == 300L) 70f to 90f else 0.08f * t to 20f }
        p.settle()
        assertEquals(1, commits.size)
        assertTrue(commits[0].all { abs(it.y / U - 20f) < 0.5f })
    }

    @Test
    fun `fast real line is kept`() {
        val p = pipeline()
        p.touch(0, 120) { t -> 1.4f * t to 20f }
        p.settle()
        assertEquals(1, commits.size)
        assertTrue(commits[0].last().x / U > 160f)
    }

    @Test
    fun `jitter is reduced and ends stay put`() {
        val random = Random(7)
        val noise = List(200) { (random.nextFloat() - 0.5f) * 0.8f }
        val path = { t: Long -> 0.05f * t to 20f + noise[(t / step).toInt()] }
        val p = pipeline()
        p.touch(0, 1200, path)
        p.settle()

        fun roughness(ys: List<Float>) = ys.zipWithNext { a, b -> abs(b - a) }.sum()
        val before = roughness((0..100).map { path(it * step).second })
        val out = commits.single()
        assertTrue(roughness(out.map { it.y / U }) < before * 0.5f)
        assertTrue(hypot(out.first().x / U, out.first().y / U - path(0).second) < 0.5f)
        assertTrue(hypot(out.last().x / U - 60f, out.last().y / U - path(1200).second) < 0.5f)
    }

    @Test
    fun `fast circle comes out round`() {
        val r = 12f
        val circle = { t: Long ->
            val a = 0.6f * t / r
            30f + r * cos(a) to 30f + r * sin(a)
        }
        val p = pipeline()
        p.touch(0, 120, circle)
        p.settle()
        val worst = commits.single().maxOf { abs(hypot(it.x / U - 30f, it.y / U - 30f) - r) }
        assertTrue(worst < 0.35f, "$worst mm off the circle")
    }

    @Test
    fun `curve does not swing out past a sharp corner`() {
        val p = pipeline()
        p.touch(0, 240) { t -> if (t <= 120) 0.5f * t to 20f else 60f to 20f + 0.5f * (t - 120) }
        p.settle()
        val out = commits.single()
        assertTrue(out.maxOf { it.x / U } < 60.6f)
        assertTrue(out.minOf { it.y / U } > 19.4f)
    }

    @Test
    fun `cancel drops the stroke`() {
        val p = pipeline()
        p.down(10f, 10f, 0)
        p.move(20f, 10f, 12)
        p.cancel()
        p.settle()
        assertTrue(commits.isEmpty())
        assertTrue(p.live.isEmpty())
    }

    @Test
    fun `small circle keeps its size after smoothing`() {
        val r = 2.5f
        val turn = (2 * PI * r / 0.05).toLong()
        val p = pipeline()
        p.touch(0, turn) { t ->
            val a = 0.05f * t / r
            20f + r * cos(a) to 20f + r * sin(a)
        }
        p.settle()
        val mean = commits.single().map { hypot(it.x / U - 20f, it.y / U - 20f) }.average()
        assertTrue(mean > r * 0.9, "radius shrank to $mean")
    }
}
