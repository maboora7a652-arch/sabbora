package com.sabbora.desktop

import com.sabbora.core.ink.GapRepair
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Parts of a recording made on a real SM-T585 on 2026-12-27. Times are milliseconds. It is somebody's own
 * writing, so it is not published, and without it there is nothing to test here.
 */
class ReplayTest {
    private fun recording(name: String): List<Touch> {
        val file = javaClass.getResource("/$name.csv")
        assumeTrue(file != null, "no recording")
        return readTouches(file!!.readText().lines())
    }

    @Test
    fun `real dropouts are repaired and real lifts between letters are kept`() {
        val touches = recording("sm-t585-touches")
        val strokes = replay(touches, GapRepair.MEDIUM)
        val strokeOf = strokes.flatMapIndexed { s, stroke -> stroke.touches.map { it to s } }.toMap()
        val downs = touches.filter { it.action == 'D' }
        val ups = touches.filter { it.action == 'U' }
        assertEquals(downs.size, strokeOf.size)

        val gaps = (1 until downs.size).associateWith { downs[it].t - ups[it - 1].t }
        val repaired = gaps.keys.filter { strokeOf[it] == strokeOf[it - 1] }
        assertEquals(gaps.filterValues { it < 30 }.keys.toList(), repaired)
        assertEquals(12, repaired.size)
    }

    @Test
    fun `resting hand never writes and the pen beside it always does`() {
        val touches = recording("sm-t585-hand")
        // Touch 0 is the hand. The rest were short touches close to it while the pen was writing.
        val pens = listOf(1, 2, 3, 4, 6, 7, 9, 10, 11, 14, 20)
        assertEquals(pens, replay(touches, GapRepair.MEDIUM).flatMap { it.touches }.sorted())
        // Without the hand rest only the hand itself is kept out, not its smaller parts.
        val all = replay(touches, GapRepair.MEDIUM, restingHand = false).flatMap { it.touches }
        assertEquals(emptyList(), pens - all.toSet())
        assertEquals(false, 0 in all)
    }

    @Test
    fun `parts of the hand that used to leave ink no longer do`() {
        val touches = recording("sm-t585-hand-2")
        // The hand itself, its other parts, and two fingers zooming.
        val hands = (0..5) + (7..10) + listOf(12) + (17..21) + listOf(24, 25, 29, 31, 38) + (46..61) + listOf(63, 68, 71)
        val wrote = replay(touches, GapRepair.OFF).flatMap { it.touches }
        assertEquals((0 until touches.count { it.action == 'D' }) - hands.toSet(), wrote.sorted())
    }

    @Test
    fun `writing beside a resting hand is not broken where the panel lost the pen`() {
        val touches = recording("sm-t585-hand-3")
        val strokes = replay(touches, GapRepair.MEDIUM)
        val strokeOf = strokes.flatMapIndexed { s, stroke -> stroke.touches.map { it to s } }.toMap()
        // Touches are numbered by when they landed; each pair is the pen lost and found again.
        val downs = touches.filter { it.action == 'D' }
        val ended = HashMap<Int, Long>()
        var number = -1
        val open = HashMap<Int, Int>()
        for (e in touches) if (e.action == 'D') open[e.id] = ++number else if (e.action == 'U') ended[open.getValue(e.id)] = e.t
        val pens = strokeOf.keys.sorted()
        val lost = pens.zipWithNext().filter { (a, b) -> downs[b].t - ended.getValue(a) in 0..56 }
        assertEquals(emptyList(), lost.filter { (a, b) -> strokeOf[a] != strokeOf[b] })
        assertEquals(23, lost.size)
    }

    @Test
    fun `pen held still at the end of a shape is never taken for a hand`() {
        val touches = recording("sm-t585-holds")
        assertTrue(touches.maxOf { it.size } > 20, "it did grow larger than a hand")
        for (restingHand in listOf(true, false)) {
            val wrote = replay(touches, GapRepair.MEDIUM, restingHand = restingHand).flatMap { it.touches }
            assertEquals((0 until touches.count { it.action == 'D' }).toList(), wrote.sorted())
        }
    }

    @Test
    fun `nothing in real writing is taken for a tap with two or three fingers`() {
        for (name in listOf("sm-t585-touches", "sm-t585-hand", "sm-t585-hand-2", "sm-t585-hand-3", "sm-t585-holds")) {
            assertEquals(emptyList(), replayTaps(recording(name)), name)
        }
    }
}
