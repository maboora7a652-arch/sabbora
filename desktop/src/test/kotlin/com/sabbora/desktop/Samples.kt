package com.sabbora.desktop

import com.sabbora.core.doc.Edit
import com.sabbora.core.net.ClientListener
import com.sabbora.core.net.Msg
import com.sabbora.core.net.Outbox
import com.sabbora.core.net.Refusal
import com.sabbora.core.net.SyncClient
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import javax.imageio.ImageIO

/** A picture with a red left half and a blue right half. */
fun samplePicture(file: File, width: Int = 3000, height: Int = 1500, type: Int = BufferedImage.TYPE_INT_RGB): File {
    val image = BufferedImage(width, height, type)
    val g = image.createGraphics()
    g.color = Color(0xC0, 0x39, 0x2B)
    g.fillRect(0, 0, width / 2, height)
    g.color = Color(0x1C, 0x7E, 0xD6)
    g.fillRect(width / 2, 0, width / 2, if (type == BufferedImage.TYPE_INT_ARGB) height / 2 else height)
    g.dispose()
    ImageIO.write(image, file.extension, file)
    return file
}

/** As if taken from the screen: small print, which must stay readable. */
fun sampleScreen(width: Int, height: Int): BufferedImage = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB).apply {
    createGraphics().apply {
        color = Color(0xF7, 0xF7, 0xFA)
        fillRect(0, 0, width, height)
        color = Color(0x22, 0x22, 0x22)
        for (y in 24 until height step 22) drawString("Line at $y: small print of a program window, 0123456789", 12, y)
        dispose()
    }
}

/** A sheet of questions: a tall page and a wide one. */
fun samplePdf(file: File): File {
    PDDocument().use { doc ->
        for ((n, size) in listOf(PDRectangle.A4, PDRectangle(842f, 595f)).withIndex()) {
            val page = PDPage(size).also(doc::addPage)
            PDPageContentStream(doc, page).use { c ->
                c.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 18f)
                for (q in 1..5) {
                    c.beginText()
                    c.newLineAtOffset(60f, size.height - 60f - q * 80f)
                    c.showText("Q$q on sheet ${n + 1}: find the output power of the plant.")
                    c.endText()
                }
            }
        }
        doc.save(file)
    }
    return file
}

/** A tablet that only writes down what the laptop tells it. */
class Listener(outbox: File, port: Int) : ClientListener, AutoCloseable {
    val heard = CopyOnWriteArrayList<Msg>()
    val edits = CopyOnWriteArrayList<Edit>()
    val client = SyncClient("test", Outbox(outbox), this, retryMs = 50).also { it.connect("127.0.0.1", port, null) }

    override fun status(online: Boolean) = Unit
    override fun snapshot(snapshot: Msg.Snapshot, pending: List<Edit>) { heard += snapshot }
    override fun remoteEdit(edit: Edit) { edits += edit }
    override fun message(msg: Msg) { heard += msg }
    override fun refused(reason: Refusal) = error("refused: $reason")
    override fun close() = client.close()

    /** Waits for a message of this kind that fits. */
    inline fun <reified T : Msg> await(what: String, crossinline fits: (T) -> Boolean = { true }): T {
        val end = System.nanoTime() + 10_000_000_000
        while (true) {
            heard.filterIsInstance<T>().lastOrNull { fits(it) }?.let { return it }
            check(System.nanoTime() < end) { "timed out: $what" }
            Thread.sleep(10)
        }
    }
}
