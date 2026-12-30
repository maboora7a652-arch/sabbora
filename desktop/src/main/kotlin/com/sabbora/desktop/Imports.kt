package com.sabbora.desktop

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.sabbora.core.doc.LARGEST_PICTURE
import com.sabbora.core.doc.LARGEST_SIDE
import com.sabbora.core.doc.NewPage
import com.sabbora.core.doc.PAGE_WIDTH
import com.sabbora.core.doc.PictureFiles
import com.sabbora.core.doc.SMALLEST_SIDE
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.rendering.ImageType
import org.apache.pdfbox.rendering.PDFRenderer
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.math.roundToInt

/** Longest side of a stored picture. Sharp on the tablet's screen, and small enough for its memory. */
private const val LONGEST = 2000

/** A copied picture is kept point for point up to this many bytes: most are of a screen, and small print suffers from JPEG. */
private const val LARGEST_EXACT = 2 * 1024 * 1024

/** Turns image and PDF files, and copied pictures, into the pictures that pages show. */
class Imports(private val files: PictureFiles) {
    /** [width] and [height] are in pixels. */
    class Saved(val id: String, val width: Int, val height: Int)

    /** Throws if the file is no picture. A photo comes out the way it was held. */
    fun image(file: File): Saved {
        val image = try {
            Image.makeFromEncoded(file.readBytes())
        } catch (e: IllegalArgumentException) {
            throw IOException("not a picture", e)
        }
        return store(image, clear = !image.imageInfo.isOpaque, exact = false)
    }

    fun image(copied: BufferedImage): Saved =
        store(Image.makeFromBitmap(copied.toComposeImageBitmap().asSkiaBitmap()), clear = copied.colorModel.hasAlpha(), exact = true)

    /** Words, or anything else that was drawn here. */
    fun image(drawn: Image): Saved = store(drawn, clear = true, exact = true)

    private fun store(image: Image, clear: Boolean, exact: Boolean): Saved {
        var longest = LONGEST
        while (true) {
            val scale = minOf(1f, longest.toFloat() / maxOf(image.width, image.height))
            val width = (image.width * scale).roundToInt().coerceAtLeast(1)
            val height = (image.height * scale).roundToInt().coerceAtLeast(1)
            val done = if (exact && scale == 1f) image else scaled(image, width, height)
            fun pack(format: EncodedImageFormat) = done.encodeToData(format, 88)?.bytes ?: throw IOException("cannot store the picture")
            val png = if (clear || exact) pack(EncodedImageFormat.PNG).takeIf { clear || it.size <= LARGEST_EXACT } else null
            val bytes = png ?: pack(EncodedImageFormat.JPEG)
            if (bytes.size <= LARGEST_PICTURE) {
                val id = PictureFiles.newId(png = png != null)
                files.save(id, bytes)
                return Saved(id, width, height)
            }
            longest = longest * 2 / 3
        }
    }

    private fun scaled(image: Image, width: Int, height: Int): Image {
        val surface = Surface.makeRasterN32Premul(width, height)
        surface.canvas.drawImageRect(
            image, Rect.makeWH(image.width.toFloat(), image.height.toFloat()), Rect.makeWH(width.toFloat(), height.toFloat()),
            SamplingMode.MITCHELL, null, true,
        )
        return surface.makeImageSnapshot()
    }

    /** One new page for every page of the PDF. [progress] is told how many are done. */
    fun pdf(file: File, progress: (Int, Int) -> Unit): List<NewPage> = Loader.loadPDF(file).use { doc ->
        val renderer = PDFRenderer(doc).apply { isSubsamplingAllowed = true }
        List(doc.numberOfPages) { i ->
            progress(i, doc.numberOfPages)
            val box = doc.getPage(i).cropBox
            val image = renderer.renderImage(i, (LONGEST / maxOf(box.width, box.height)).coerceAtMost(8f), ImageType.RGB)
            val id = PictureFiles.newId(png = false)
            if (!files.save(id, jpeg(image))) throw IOException("page ${i + 1} is too large")
            // As large as on paper, where a page of the usual width is an A4 sheet. The picture is already turned.
            val points = maxOf(box.width, box.height) / maxOf(image.width, image.height)
            val scale = PAGE_WIDTH / PDRectangle.A4.width * points
            val fit = (LARGEST_SIDE / (maxOf(image.width, image.height) * scale)).coerceAtMost(1f)
                .coerceAtLeast(SMALLEST_SIDE / (minOf(image.width, image.height) * scale))
            NewPage(image.width * scale * fit, image.height * scale * fit, id)
        }
    }

    private fun jpeg(image: BufferedImage): ByteArray {
        val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
        val out = ByteArrayOutputStream()
        try {
            ImageIO.createImageOutputStream(out).use { stream ->
                writer.output = stream
                val param = writer.defaultWriteParam.apply { compressionMode = ImageWriteParam.MODE_EXPLICIT; compressionQuality = 0.86f }
                writer.write(null, IIOImage(image, null, null), param)
            }
        } finally {
            writer.dispose()
        }
        return out.toByteArray()
    }
}
