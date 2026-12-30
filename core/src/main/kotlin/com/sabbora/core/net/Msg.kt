package com.sabbora.core.net

import com.sabbora.core.doc.Edit
import com.sabbora.core.doc.NewPage
import com.sabbora.core.doc.Page
import com.sabbora.core.ink.InkPoint
import com.sabbora.core.ink.Tool
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

const val PORT = 47800
const val PROTOCOL = 4

@Serializable
enum class Refusal { PIN, BLOCKED, VERSION }

@Serializable
enum class NavKind { NEXT, PREVIOUS, NEW }

/** Which page to put beside the open one. OPEN is the page after it, or a new one at the end. */
@Serializable
enum class SplitTo { OPEN, NEXT, PREVIOUS, NEW, PAGE, CLOSE }

/** A small picture of a page. [data] is a JPEG in Base64. */
@Serializable
data class Thumb(val pageId: String, val data: String)

@Serializable
sealed interface Msg {
    @Serializable @SerialName("hello")
    data class Hello(val version: Int, val device: String, val pin: String? = null) : Msg

    @Serializable @SerialName("welcome")
    data class Welcome(val name: String) : Msg

    @Serializable @SerialName("rejected")
    data class Rejected(val reason: Refusal) : Msg

    /** Tablet: my unsent edits are through, send me the page. */
    @Serializable @SerialName("ready")
    data object Ready : Msg

    @Serializable @SerialName("page")
    data class Snapshot(val notebook: String, val index: Int, val count: Int, val page: Page) : Msg

    @Serializable @SerialName("edit")
    data class EditMsg(val edit: Edit) : Msg

    /** Laptop: this edit is on disk. */
    @Serializable @SerialName("ack")
    data class Ack(val id: String) : Msg

    /** The stroke being written. [points] replace everything from index [from]. */
    @Serializable @SerialName("live")
    data class Live(
        val strokeId: String,
        val tool: Tool,
        val color: Long,
        val width: Float,
        val from: Int,
        val points: List<InkPoint>,
        val pageId: String,
    ) : Msg

    @Serializable @SerialName("liveEnd")
    data class LiveEnd(val strokeId: String) : Msg

    @Serializable @SerialName("laser")
    data class Laser(val x: Float, val y: Float, val on: Boolean, val pageId: String) : Msg

    /** The part of the page on the tablet's screen, in page units. It can reach past the page's edges. */
    @Serializable @SerialName("view")
    data class View(val pageId: String, val left: Float, val top: Float, val width: Float, val height: Float) : Msg

    @Serializable @SerialName("nav")
    data class Nav(val kind: NavKind) : Msg

    /** Send me this picture. Both sides ask for the ones they lack. */
    @Serializable @SerialName("want")
    data class Want(val id: String) : Msg

    /** The file of a picture, in Base64. */
    @Serializable @SerialName("picture")
    data class Picture(val id: String, val data: String) : Msg

    /** Tablet: show another page beside the open one. The laptop answers with [Beside]. */
    @Serializable @SerialName("split")
    data class Split(val to: SplitTo, val pageId: String? = null) : Msg

    /** The page beside the open one, or null when there is none. */
    @Serializable @SerialName("beside")
    data class Beside(val page: Snapshot?) : Msg

    @Serializable @SerialName("askThumbs")
    data object AskThumbs : Msg

    @Serializable @SerialName("thumbs")
    data class Thumbs(val pages: List<Thumb>) : Msg

    /** Tablet: make a PDF of these pages, in this order. The laptop answers with [Pdf]. */
    @Serializable @SerialName("export")
    data class Export(val pageIds: List<String>) : Msg

    /** The finished PDF in Base64, or null if it could not be made. */
    @Serializable @SerialName("pdf")
    data class Pdf(val name: String, val data: String?) : Msg

    /** Tablet: add these after the open page and go to the first. */
    @Serializable @SerialName("insert")
    data class Insert(val pages: List<NewPage>) : Msg

    /** Tablet: read the problem that these strokes are. The laptop answers with a [Problem] with the same [id]. */
    @Serializable @SerialName("calculate")
    data class Calculate(val id: String, val pageId: String, val strokeIds: List<String>) : Msg

    /**
     * What was read, one LaTeX text per line. Empty if it could not be read, null if the laptop has nothing to
     * read it with. [sure] is how sure the reader is, up to 1.
     */
    @Serializable @SerialName("problem")
    data class Problem(val id: String, val lines: List<String>?, val sure: Float = 0f) : Msg

    @Serializable @SerialName("ping")
    data object Ping : Msg
}

internal val json = Json { ignoreUnknownKeys = true }

/** One JSON message per line. */
internal object Wire {
    fun write(out: OutputStream, msg: Msg) {
        out.write((json.encodeToString(Msg.serializer(), msg) + "\n").toByteArray(Charsets.UTF_8))
        out.flush()
    }

    /** Returns null at the end of the stream. Throws [IOException] for a line over [limit] bytes or not a message. */
    fun read(input: InputStream, limit: Int): Msg? {
        val line = java.io.ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return null
            if (b == '\n'.code) break
            if (line.size() >= limit) throw IOException("line too long")
            line.write(b)
        }
        return try {
            json.decodeFromString(Msg.serializer(), line.toByteArray().toString(Charsets.UTF_8))
        } catch (e: IllegalArgumentException) {
            throw IOException("not a message", e)
        }
    }
}
