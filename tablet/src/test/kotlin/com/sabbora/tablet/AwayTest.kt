package com.sabbora.tablet

import com.sabbora.core.doc.Edit
import com.sabbora.core.doc.Page
import com.sabbora.core.doc.PlacedStroke
import com.sabbora.core.ink.InkPoint
import com.sabbora.core.ink.Stroke
import com.sabbora.core.ink.Tool
import com.sabbora.core.net.Outbox
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowToast
import java.io.File

/** The app is opened while the laptop is off. */
class AwayTest : Rig() {
    override val away = true
    private val files get() = RuntimeEnvironment.getApplication().filesDir

    private fun word(id: String, y: Float) = Stroke(id, Tool.PEN, 0xFF1B2A6B, 4.5f, List(40) { InkPoint(300f + it * 5, y, it * 11L) })

    override fun prepare() {
        File(files, "page.json").writeText(Json.encodeToString(Page.serializer(), Page("p", strokes = listOf(word("a", 200f)))))
        // Written last time, after the page had been kept.
        val edit = Edit("e", "p", add = listOf(PlacedStroke(1, word("unsent", 300f))))
        Outbox(File(files, "outbox.txt")).apply { hold(edit); write(edit) }
    }

    @Test
    fun `last page opens with what never reached the laptop, and new writing is kept`() {
        eventually("last page") { page.board.strokes.map { it.id } == listOf("a", "unsent") }
        draw(strip, 1500f to 100f, 1200f to 200f)
        eventually("on the page") { page.board.strokes.size == 3 }
        eventually("in the outbox") { Outbox(File(files, "outbox.txt").copyTo(File(files, "copy.txt"), overwrite = true)).all().size == 2 }

        tap("مش متصل")
        assertTrue(ShadowToast.getTextOfLatestToast().contains("محفوظ على التابلت"))

        app.pause().stop()
        // Windows takes a moment to swap the files; Android does it in one step.
        eventually("page is kept") { runCatching(::kept).getOrNull()?.strokes?.size == 3 }
        assertEquals(page.board.page, kept())
        assertFalse("no half written file is left", File(files, "page.json.new").exists())
        app.start().resume()
    }

    private fun kept() = Json.decodeFromString(Page.serializer(), File(files, "page.json").readText())
}
