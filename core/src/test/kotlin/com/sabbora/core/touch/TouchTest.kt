package com.sabbora.core.touch

import com.sabbora.core.touch.TouchRoles.Action.IGNORE
import com.sabbora.core.touch.TouchRoles.Action.PEN_CANCEL
import com.sabbora.core.touch.TouchRoles.Action.PEN_DOWN
import com.sabbora.core.touch.TouchRoles.Action.PEN_LOST
import com.sabbora.core.touch.TouchRoles.Action.PEN_MOVE
import com.sabbora.core.touch.TouchRoles.Action.PEN_TAP
import com.sabbora.core.touch.TouchRoles.Action.PEN_UP
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val SMALL = 0.2f
private const val BIG = 0.9f

class TouchTest {
    private val resting = TouchRoles(HandRules(restingHand = true, maxPenMm = 0.62f))
    private val noHand = TouchRoles(HandRules(restingHand = false, maxPenMm = 0.62f))

    @Test
    fun `first touch is the hand and the second one writes`() {
        assertEquals(IGNORE, resting.onDown(0, 150f, 90f, SMALL, 0))
        assertEquals(PEN_DOWN, resting.onDown(1, 120f, 50f, SMALL, 400))
        assertEquals(PEN_MOVE, resting.onMove(1, 118f, 52f, SMALL, 411))
        assertEquals(IGNORE, resting.onMove(0, 151f, 90f, BIG, 411))
        assertEquals(PEN_UP, resting.onUp(1, 500))
        assertEquals(PEN_DOWN, resting.onDown(1, 110f, 50f, SMALL, 600))
    }

    @Test
    fun `hand area follows the hand and nothing writes inside it`() {
        resting.onDown(0, 150f, 60f, SMALL, 0)
        val before = resting.area(0)!!
        for (t in 1..60) resting.onMove(0, 150f - t, 60f + t / 2f, BIG, t * 11L)
        val after = resting.area(660)!!
        assertEquals(-60f, after.left - before.left, 4f)
        assertEquals(30f, after.top - before.top, 2f)
        assertEquals(IGNORE, resting.onDown(1, 80f, 110f, SMALL, 670))
        assertEquals(IGNORE, resting.onMove(1, 79f, 109f, SMALL, 681))
        assertEquals(PEN_DOWN, resting.onDown(2, 45f, 60f, SMALL, 700))
    }

    @Test
    fun `other parts of the hand write nothing, on any side of it`() {
        resting.onDown(0, 150f, 90f, BIG, 0)
        // Where they really landed, from the hand's main contact.
        val parts = listOf(-3f to -7f, -11f to -11f, -5f to -17f, -7f to -19f, -22f to -6f, -8f to -23f, -29f to -7f, 19f to 10f, 11f to 19f)
        for ((i, p) in parts.withIndex()) {
            val t = 500L + i * 100
            assertEquals(IGNORE, resting.onDown(1, 150f + p.first, 90f + p.second, SMALL, t), "$p")
            assertEquals(IGNORE, resting.onMove(1, 151f + p.first, 91f + p.second, SMALL, t + 11))
            assertEquals(IGNORE, resting.onUp(1, t + 40))
        }
    }

    @Test
    fun `hand area ends before the places the pen really landed`() {
        resting.onDown(0, 150f, 90f, BIG, 0)
        val pens = listOf(-37f to -13f, -8f to -39f, -20f to -38f, -46f to -11f, -31f to -35f, -18f to -45f, -14f to -51f, -66f to -18f)
        for ((i, p) in pens.withIndex()) {
            assertEquals(PEN_DOWN, resting.onDown(1, 150f + p.first, 90f + p.second, SMALL, 500L + i * 100), "$p")
            resting.onUp(1, 550L + i * 100)
        }
    }

    @Test
    fun `when the main part of the hand lifts, the part still down stays the hand`() {
        resting.onDown(0, 150f, 90f, BIG, 0)
        resting.onDown(1, 140f, 80f, SMALL, 300)
        resting.onUp(0, 600)
        assertTrue(resting.area(2000)!!.contains(140f, 80f))
        assertEquals(IGNORE, resting.onMove(1, 143f, 82f, SMALL, 2000))
        assertEquals(PEN_DOWN, resting.onDown(2, 95f, 60f, SMALL, 2100))
    }

    @Test
    fun `hand can shift for a moment`() {
        resting.onDown(0, 150f, 90f, BIG, 0)
        resting.onUp(0, 1000)
        assertNotNull(resting.area(1300))
        assertEquals(PEN_DOWN, resting.onDown(1, 105f, 60f, SMALL, 1300))
        assertEquals(IGNORE, resting.onDown(2, 152f, 92f, SMALL, 1400))
        assertEquals(PEN_UP, resting.onUp(1, 1500))
        resting.onUp(2, 1600)
        assertNull(resting.area(2400))
    }

    @Test
    fun `a pen without a hand writes, and from its first point`() {
        assertEquals(IGNORE, resting.onDown(0, 100f, 40f, SMALL, 0))
        var t = 0L
        while (t < 110) { t += 11; assertEquals(IGNORE, resting.onMove(0, 100f - t / 10f, 40f, SMALL, t)) }
        assertNull(resting.shownArea(t), "no hand is shown while it is not clear that there is one")
        assertEquals(PEN_DOWN, resting.onMove(0, 88f, 40f, SMALL, 121))
        assertEquals(100f, resting.path(0).first().x)
        assertEquals(PEN_UP, resting.onUp(0, 300))
        assertEquals(PEN_DOWN, resting.onDown(0, 80f, 40f, SMALL, 500), "the next letter does not wait")
    }

    @Test
    fun `a dot without a hand is written and a long still touch is not`() {
        resting.onDown(0, 100f, 40f, SMALL, 0)
        assertEquals(PEN_TAP, resting.onUp(0, 60))
        assertEquals(100f, resting.path(0).first().x)
        resting.onDown(0, 100f, 40f, SMALL, 5000)
        for (t in 5011L..5600 step 11) assertEquals(IGNORE, resting.onMove(0, 100.5f, 40f, SMALL, t))
        assertEquals(IGNORE, resting.onUp(0, 5600))
    }

    @Test
    fun `hand that lands while the pen writes alone does not disturb it`() {
        resting.onDown(0, 100f, 40f, SMALL, 0)
        resting.onMove(0, 95f, 40f, SMALL, 130)
        assertEquals(IGNORE, resting.onDown(1, 140f, 70f, SMALL, 500))
        for (t in 1..5) assertEquals(IGNORE, resting.onMove(1, 140f, 70f, BIG, 500 + t * 11L))
        assertEquals(PEN_MOVE, resting.onMove(0, 90f, 40f, SMALL, 600))
        assertTrue(resting.area(600)!!.contains(140f, 70f))
    }

    @Test
    fun `quick stroke that starts before the last one has ended is written`() {
        resting.onDown(0, 144f, 65f, SMALL, 0)
        assertEquals(PEN_DOWN, resting.onMove(0, 135f, 64f, SMALL, 130))
        assertEquals(IGNORE, resting.onDown(1, 123f, 28f, SMALL, 176))
        assertEquals(PEN_UP, resting.onUp(0, 198))
        assertEquals(PEN_DOWN, resting.onMove(1, 125f, 27f, SMALL, 209))
        assertEquals(123f, resting.path(1).first().x)
    }

    @Test
    fun `pen that lands just before the hand gets its ink back`() {
        assertEquals(IGNORE, resting.onDown(0, 100f, 40f, SMALL, 0))
        assertEquals(IGNORE, resting.onDown(1, 135f, 80f, BIG, 60))
        assertEquals(PEN_DOWN, resting.onMove(0, 99f, 40f, SMALL, 71))
        assertEquals(100f, resting.path(0).first().x)
        assertTrue(resting.area(144)!!.contains(135f, 80f))
    }

    @Test
    fun `without a resting hand a hand that lands first loses its ink and the pen writes`() {
        assertEquals(PEN_DOWN, noHand.onDown(0, 150f, 90f, SMALL, 0))
        assertEquals(IGNORE, noHand.onDown(1, 100f, 50f, SMALL, 200))
        noHand.onMove(0, 150f, 90f, BIG, 300)
        noHand.onMove(0, 150f, 90f, BIG, 311)
        assertEquals(PEN_CANCEL, noHand.onMove(0, 150f, 90f, BIG, 322))
        assertEquals(PEN_DOWN, noHand.onMove(1, 99f, 50f, SMALL, 333))
    }

    @Test
    fun `one large reading does not cancel the pen`() {
        noHand.onDown(0, 50f, 50f, SMALL, 0)
        assertEquals(PEN_MOVE, noHand.onMove(0, 51f, 50f, BIG, 11))
        assertEquals(PEN_MOVE, noHand.onMove(0, 52f, 50f, BIG, 22))
        assertEquals(PEN_MOVE, noHand.onMove(0, 53f, 50f, SMALL, 33))
        assertEquals(PEN_MOVE, noHand.onMove(0, 54f, 50f, BIG, 44))
    }

    @Test
    fun `pen held still stays the pen however large it gets`() {
        for (roles in listOf(resting, noHand)) {
            roles.onDown(0, 100f, 40f, SMALL, 0)
            var t = 0L
            while (t < 400) { t += 11; roles.onMove(0, 100f - t / 10f, 40f, SMALL, t) }
            repeat(100) { t += 11; assertEquals(PEN_MOVE, roles.onMove(0, 60f, 41f, 3 * BIG, t)) }
            assertNull(roles.shownArea(t))
            assertEquals(PEN_UP, roles.onUp(0, t + 11))
        }
    }

    @Test
    fun `pen held still beside a hand stays the pen too`() {
        resting.onDown(0, 150f, 90f, BIG, 0)
        assertEquals(PEN_DOWN, resting.onDown(1, 100f, 50f, SMALL, 500))
        for (i in 1..20) resting.onMove(1, 100f - i, 50f, SMALL, 500 + i * 13L)
        for (i in 21..60) assertEquals(PEN_MOVE, resting.onMove(1, 80f, 50f, BIG, 500 + i * 13L))
        assertTrue(resting.shownArea(1300)!!.contains(150f, 90f))
    }

    @Test
    fun `when the panel gives the pen's touch to the hand, the ink before that stays`() {
        // As recorded: the hand's own touch ends while the pen's touch jumps to the hand and grows.
        resting.onDown(0, 182f, 68f, BIG, 0)
        assertEquals(PEN_DOWN, resting.onDown(1, 175f, 20f, SMALL, 100))
        for (i in 1..36) assertEquals(PEN_MOVE, resting.onMove(1, 175f - i * 20 / 36f, 20f + i * 19 / 36f, SMALL, 100 + i * 13L))
        assertEquals(PEN_MOVE, resting.onMove(1, 159f, 43f, BIG, 581))
        resting.onUp(0, 594)
        assertEquals(PEN_MOVE, resting.onMove(1, 165f, 48f, BIG, 594))
        assertEquals(PEN_LOST, resting.onMove(1, 168f, 50f, BIG, 606))
        assertEquals(568L, resting.lostAt)
        assertTrue(resting.shownArea(606)!!.contains(168f, 50f), "it is the hand now")
        assertEquals(PEN_DOWN, resting.onDown(2, 120f, 20f, SMALL, 660))
    }

    @Test
    fun `with the hand rest off no part of the screen is closed to the pen`() {
        noHand.onDown(0, 150f, 90f, BIG, 0)
        assertNull(noHand.area(10))
        assertNull(noHand.shownArea(10))
        assertEquals(PEN_DOWN, noHand.onDown(1, 145f, 85f, SMALL, 500))
        assertEquals(IGNORE, noHand.onMove(0, 151f, 90f, BIG, 511), "the hand itself still writes nothing")
    }

    @Test
    fun `hand is shown only once its size proves it`() {
        resting.onDown(0, 100f, 40f, SMALL, 0)
        resting.onDown(1, 40f, 40f, SMALL, 300)
        assertNull(resting.shownArea(310))
        resting.onDown(2, 150f, 90f, BIG, 400)
        assertNotNull(resting.shownArea(410))
    }

    @Test
    fun `only a touch that lands heavy is a hand`() {
        // First readings of real touches, in pixels, 8.9 to the millimetre.
        fun hand(vararg px: Int) = ContactSize(0.62f).also { s -> px.forEach { s.add(it / 8.889f) } }.isHand
        assertTrue(hand(3, 5, 5, 6, 7, 7))
        assertTrue(hand(1, 5, 6, 7, 7))
        assertTrue(hand(9))
        assertFalse(hand(4, 5, 5, 4, 5, 5))
        assertFalse(hand(1, 1, 1, 1, 1, 6, 9, 12, 15, 22))
        assertFalse(hand(2, 3, 2, 2, 7, 7, 7, 7))
    }

    @Test
    fun `two fingers together move the page and write nothing`() {
        assertEquals(PEN_DOWN, noHand.onDown(0, 50f, 50f, SMALL, 0))
        assertEquals(PEN_CANCEL, noHand.onDown(1, 90f, 50f, SMALL, 80))
        assertEquals(IGNORE, resting.onDown(0, 50f, 50f, SMALL, 0))
        assertEquals(IGNORE, resting.onDown(1, 90f, 50f, SMALL, 80))
        for (roles in listOf(noHand, resting)) {
            assertEquals(IGNORE, roles.onMove(0, 40f, 50f, SMALL, 180))
            assertTrue(roles.pinching)
            assertEquals(IGNORE, roles.onUp(1, 500))
            assertTrue(!roles.pinching)
            assertEquals(IGNORE, roles.onMove(0, 30f, 50f, SMALL, 511))
            assertEquals(IGNORE, roles.onUp(0, 600))
        }
        assertEquals(PEN_DOWN, noHand.onDown(0, 50f, 50f, SMALL, 700))
    }

    @Test
    fun `finger left on the glass does not write after the pen lifts`() {
        noHand.onDown(0, 50f, 50f, SMALL, 0)
        noHand.onDown(1, 90f, 50f, SMALL, 500)
        assertEquals(PEN_UP, noHand.onUp(0, 600))
        assertEquals(IGNORE, noHand.onMove(1, 91f, 50f, SMALL, 611))
    }

    @Test
    fun `pen that gets a new number while moving keeps writing`() {
        resting.onDown(0, 150f, 90f, BIG, 0)
        assertEquals(PEN_DOWN, resting.onDown(1, 110f, 60f, SMALL, 500))
        assertEquals(IGNORE, resting.onDown(2, 90f, 50f, SMALL, 830))
        assertEquals(IGNORE, resting.onMove(2, 88f, 50f, SMALL, 841))
        assertEquals(PEN_UP, resting.onUp(1, 856))
        assertEquals(PEN_DOWN, resting.onMove(2, 86f, 50f, SMALL, 863))
        assertEquals(90f, resting.path(2).first().x)
    }

    @Test
    fun `rest zone counts as the hand but blocks nothing above it`() {
        assertEquals(IGNORE, resting.onDown(0, 100f, 120f, SMALL, 0, inRestZone = true))
        assertNull(resting.area(10))
        assertEquals(PEN_DOWN, resting.onDown(1, 100f, 115f, SMALL, 300))
    }

    @Test
    fun `pen that lands before the hand reaches the rest zone gets its ink back`() {
        assertEquals(IGNORE, resting.onDown(0, 100f, 40f, SMALL, 0))
        assertEquals(IGNORE, resting.onDown(1, 110f, 120f, SMALL, 90, inRestZone = true))
        assertEquals(PEN_DOWN, resting.onMove(0, 98f, 40f, SMALL, 101))
        assertEquals(PEN_UP, resting.onUp(0, 200))
        assertEquals(PEN_DOWN, resting.onDown(2, 90f, 40f, SMALL, 300))
    }

    @Test
    fun `left hand area reaches the other way`() {
        val left = TouchRoles(HandRules(restingHand = true, maxPenMm = 0.62f, rightHanded = false))
        left.onDown(0, 100f, 60f, BIG, 0)
        val area = left.area(0)!!
        assertTrue(area.contains(55f, 90f) && !area.contains(140f, 80f))
    }

    private fun pageWindow() = PageWindow(1000f, 1414f).apply { resize(1920f, 1116f) }

    @Test
    fun `zoom keeps the point between the fingers in place`() {
        val w = pageWindow()
        val x = w.left + 900f / w.pxPerUnit
        val y = w.top + 500f / w.pxPerUnit
        w.zoomBy(2.5f, 900f, 500f)
        assertEquals(2.5f, w.zoom, 0.001f)
        assertEquals(x, w.left + 900f / w.pxPerUnit, 0.01f)
        assertEquals(y, w.top + 500f / w.pxPerUnit, 0.01f)
    }

    @Test
    fun `page stays in reach at any zoom`() {
        val w = pageWindow()
        w.zoomBy(0.01f)
        assertEquals(1116f, 1414f * w.pxPerUnit, 0.5f)
        assertEquals((1000f - 1920f / w.pxPerUnit) / 2, w.left, 0.01f)
        w.zoomBy(1000f)
        assertEquals(6f, w.zoom, 0.001f)
        w.drag(-1e6f, -1e6f)
        assertEquals(1000f, w.left + 1920f / w.pxPerUnit, 0.01f)
        assertTrue(w.top < 1414f)
        w.drag(1e6f, 1e6f)
        assertEquals(0f, w.left)
        assertEquals(0f, w.top)
        w.fitWidth()
        assertEquals(1f, w.zoom, 0.001f)
    }

    @Test
    fun `last line can be moved up to leave room for the hand`() {
        val w = pageWindow()
        w.drag(0f, -1e6f)
        assertTrue((1414f - w.top) * w.pxPerUnit < 1116f * 0.65f)
    }

    private fun window(rtl: Boolean) = ZoomWindow(1000f, 1414f, 1900f, 480f, zoom = 4f, rtl = rtl)

    @Test
    fun `arabic strip starts at the right and moves left`() {
        val w = window(rtl = true)
        assertEquals(750f, w.left)
        assertTrue(w.inAdvanceZone(760f))
        assertTrue(!w.inAdvanceZone(990f))
        w.advance()
        assertEquals(625f, w.left)
    }

    @Test
    fun `strip wraps to the next line at the page edge`() {
        for (rtl in listOf(true, false)) {
            val w = window(rtl)
            val start = w.left
            repeat(6) { w.advance() }
            assertEquals(if (rtl) 0f else 750f, w.left)
            assertEquals(0f, w.top)
            w.advance()
            assertEquals(start, w.left)
            assertEquals(44f, w.top)
        }
    }

    @Test
    fun `strip never leaves the page`() {
        val w = window(rtl = true)
        repeat(1000) { w.advance() }
        assertTrue(w.top + w.height <= 1414.01f)
        repeat(1000) { w.back() }
        assertTrue(w.left >= 0f && w.left + w.width <= 1000.01f)
    }

    @Test
    fun `strip corners map to the window corners`() {
        val w = window(rtl = false)
        assertEquals(0f, w.toPageX(0f))
        assertEquals(250f, w.toPageX(1900f), 0.01f)
        assertEquals(w.height, w.toPageY(480f), 0.01f)
    }

    @Test
    fun `page with a new size is shown at its full width`() {
        val w = pageWindow()
        w.zoomBy(3f)
        assertTrue(!w.setPage(1000f, 1414f))
        assertEquals(3f, w.zoom, 0.001f)
        assertTrue(w.setPage(3000f, 800f))
        assertEquals(1920f, 3000f * w.pxPerUnit, 0.5f)
        w.zoomBy(1000f)
        assertEquals(1.92f * 6, w.pxPerUnit, 0.01f, "the writing grows as large as on a usual page")
    }

    @Test
    fun `strip shows writing at the same size on every page`() {
        assertEquals(250f, ZoomWindow(3000f, 1414f, 1900f, 480f, zoom = 4f, rtl = true).width)
        assertEquals(200f, ZoomWindow(200f, 300f, 1900f, 480f, zoom = 4f, rtl = true).width)
    }

    @Test
    fun `a third finger that comes with a pinch writes nothing`() {
        for (roles in listOf(resting, noHand)) {
            roles.onDown(0, 60f, 60f, SMALL, 0)
            roles.onDown(1, 90f, 50f, SMALL, 20)
            assertEquals(IGNORE, roles.onDown(2, 120f, 55f, SMALL, 45))
            for (t in 50L..130 step 11) assertEquals(IGNORE, roles.onMove(2, 120f, 55f, SMALL, t))
            for (id in 0..2) assertEquals(IGNORE, roles.onUp(id, 140L + id * 10))
        }
    }

    private class Tap(val x: Float, val down: Long = 0, val up: Long = 120, val slide: Float = 0f, val size: Float = SMALL)

    private fun tapped(vararg fingers: Tap, free: Boolean = true): Int {
        val taps = FingerTap(0.62f)
        var result = 0
        for (t in 0L..600L) for ((id, f) in fingers.withIndex()) {
            when {
                t == f.down -> taps.onDown(id, f.x, 50f, f.size, t, free)
                t == f.up -> result = maxOf(result, taps.onUp(id, t))
                t in f.down..f.up && t % 11 == 0L -> taps.onMove(id, f.x + f.slide * (t - f.down) / (f.up - f.down), 50f, f.size)
            }
        }
        return result
    }

    @Test
    fun `two and three fingers that tap together are recognised`() {
        assertEquals(2, tapped(Tap(60f), Tap(85f, 30, 160)))
        assertEquals(3, tapped(Tap(60f), Tap(85f, 30, 160), Tap(105f, 60, 110)))
    }

    @Test
    fun `everything else is no tap`() {
        assertEquals(0, tapped(Tap(60f)), "one finger")
        assertEquals(0, tapped(Tap(60f), Tap(80f), Tap(100f), Tap(120f)), "four fingers")
        assertEquals(0, tapped(Tap(60f, up = 500), Tap(85f, up = 500)), "held")
        assertEquals(0, tapped(Tap(60f), Tap(85f, slide = 9f)), "a pinch")
        assertEquals(0, tapped(Tap(60f, up = 90), Tap(85f, 200, 300)), "one after the other")
        assertEquals(0, tapped(Tap(60f, up = 300), Tap(85f, 200, 300)), "a late second one")
        assertEquals(0, tapped(Tap(60f), Tap(66f)), "a pen seen twice")
        assertEquals(0, tapped(Tap(60f), Tap(85f, size = BIG)), "a hand")
        assertEquals(0, tapped(Tap(60f), Tap(85f), free = false), "where the hand has just been")
    }
}
