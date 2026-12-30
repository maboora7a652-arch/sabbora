package com.sabbora.tablet

import org.junit.Assert.assertEquals
import org.junit.Test

/** A tablet that reports the true sizes of touches. */
class OtherTabletTest : Rig() {
    override val model = "Pixel Tablet"

    @Test
    fun `thick pen writes and a hand does not`() {
        tap("سطر مكبّر")
        val perMm = page.resources.displayMetrics.xdpi / 25.4f
        draw(page, 500f to 400f, 700f to 450f, size = 8 * perMm)
        eventually("ink") { laptop.strokes().size == 1 }
        draw(page, 500f to 600f, 700f to 650f, size = 25 * perMm)
        assertEquals(1, laptop.strokes().size)
    }
}
