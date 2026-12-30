package com.sabbora.desktop

import com.sabbora.core.net.Msg
import com.sabbora.desktop.ui.Camera
import com.sabbora.desktop.ui.DeskSpace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DeskTest {
    private fun window(pageWidth: Float = 1000f, pageHeight: Float = 1414f) = DeskSpace(1012f, 740f, 16f, 940f, pageWidth, pageHeight)
    private fun fullScreen() = DeskSpace(1920f, 1080f, 16f, 2400f, 1000f, 1414f)

    /** The SM-T585 at [zoom], with the bar on top. */
    private fun tablet(top: Float, zoom: Float = 1f, left: Float = 0f) = Msg.View("p", left, top, 1000f / zoom, 581f / zoom)

    private fun assertShows(desk: DeskSpace, v: Msg.View) {
        val c = desk.following(v)
        assertTrue(c.left <= v.left + 0.5f && c.left + desk.width / c.scale >= v.left + v.width - 0.5f, "sideways $v $c")
        assertTrue(c.top <= v.top + 0.5f && c.top + desk.height / c.scale >= minOf(v.top + v.height, desk.pageHeight) - 0.5f, "down $v $c")
    }

    @Test
    fun `all that the tablet shows is on the laptop`() {
        for (desk in listOf(window(), fullScreen())) for (zoom in listOf(0.55f, 1f, 1.4f, 3f, 6f)) for (top in listOf(0f, 200f, 833f)) {
            assertShows(desk, tablet(top, zoom, left = if (zoom > 1) 1000f - 1000f / zoom else (1000f - 1000f / zoom) / 2))
        }
    }

    @Test
    fun `scrolling on the tablet scrolls the laptop by as much`() {
        val desk = fullScreen()
        val a = desk.following(tablet(100f))
        val b = desk.following(tablet(250f))
        assertEquals(150f, b.top - a.top, 0.01f)
        assertEquals(a.scale, b.scale)
    }

    @Test
    fun `without the tablet the page fills the width and stays on the desk`() {
        val desk = window()
        assertEquals(0.94f, desk.start.scale, 0.001f)
        assertEquals((1000f - 1012f / 0.94f) / 2, desk.start.left, 0.01f)
        val end = desk.clamp(Camera(0f, 9999f, 0.94f))
        assertEquals(1414f + 16f / 0.94f, end.top + 740f / 0.94f, 0.01f)
        assertEquals(desk.start.top, desk.clamp(Camera(0f, -500f, 0.94f)).top)
        // A page shorter than the desk stays at the top.
        val short = window(pageHeight = 300f)
        assertEquals(short.start.top, short.clamp(Camera(0f, 100f, 0.94f)).top)
    }

    @Test
    fun `pen is brought into sight`() {
        val desk = window()
        assertTrue(desk.sees(desk.start, 300f))
        assertTrue(!desk.sees(desk.start, 900f))
        assertTrue(desk.sees(desk.lookAt(desk.start, 900f), 900f))
    }
}
