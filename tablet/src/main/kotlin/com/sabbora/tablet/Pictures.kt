package com.sabbora.tablet

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import com.sabbora.core.doc.LARGEST_PICTURE
import com.sabbora.core.doc.LARGEST_SIDE
import com.sabbora.core.doc.NewPage
import com.sabbora.core.doc.PAGE_WIDTH
import com.sabbora.core.doc.PictureFiles
import com.sabbora.core.doc.SMALLEST_SIDE
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

private const val LONGEST = 2000

/** With more pictures than this on screen they are kept at half their size. */
private const val MANY = 8

/** Points across an A4 sheet, the unit that PDF files are measured in. */
private const val A4_POINTS = 595f

/**
 * The pages' pictures: their files, and the ones on screen ready to draw. [onScreen] names the
 * pictures of the open pages, as they are at that moment.
 */
class Pictures(folder: File, private val onScreen: () -> Collection<String>, private val ready: () -> Unit) {
    class Saved(val id: String, val shape: Float)

    val files = PictureFiles(folder)

    /** Grows when a picture can be drawn that could not be before. */
    var version = 0
        private set

    private val worker = Worker(2)
    private val loaded = HashMap<String, Bitmap>()
    private val loading = HashSet<String>()

    /** Pictures that are on no open page leave the memory. */
    fun tidy() {
        loaded.keys.retainAll(onScreen().toSet())
    }

    /** Null until it has been read. Then [ready] is called. */
    fun get(id: String): Bitmap? {
        loaded[id]?.let { return it }
        val file = files.find(id) ?: return null
        if (!loading.add(id)) return null
        val half = onScreen().size > MANY
        later({
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
                if (half) inSampleSize = 2
                // Half the memory, for pictures that nothing shines through.
                if (id.endsWith(".jpg")) inPreferredConfig = Bitmap.Config.RGB_565
            })
        }) { read ->
            loading -= id
            val bitmap = read.getOrNull()
            if (bitmap != null && id in onScreen()) {
                loaded[id] = bitmap
                version++
                ready()
            }
        }
        return null
    }

    fun arrived() {
        version++
        ready()
    }

    /** For work with files. */
    fun <T> later(work: () -> T, done: (Result<T>) -> Unit) = worker.later(work, done)

    fun close() = worker.close()

    // From the tablet's own files, in the background

    /** Copies an image file in. A photo comes out the way it was held. */
    fun saveImage(from: ContentResolver, uri: Uri): Saved {
        val bitmap = if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(from, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val scale = LONGEST.toFloat() / maxOf(info.size.width, info.size.height)
                if (scale < 1) decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
            }
        } else {
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            from.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, size) }
            val options = BitmapFactory.Options().apply { inSampleSize = (maxOf(size.outWidth, size.outHeight) / LONGEST).coerceAtLeast(1) }
            from.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: throw IOException("not a picture")
        }
        return Saved(store(bitmap), bitmap.width.toFloat() / bitmap.height)
    }

    /** One new page for every page of the PDF. */
    fun savePdf(from: ContentResolver, uri: Uri): List<NewPage> {
        val file = from.openFileDescriptor(uri, "r") ?: throw IOException("cannot open")
        return file.use {
            PdfRenderer(it).use { pdf ->
                List(pdf.pageCount) { i ->
                    pdf.openPage(i).use { page ->
                        val scale = LONGEST.toFloat() / maxOf(page.width, page.height)
                        val bitmap = Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1), (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bitmap.setHasAlpha(false)
                        val id = store(bitmap)
                        bitmap.recycle()
                        val units = PAGE_WIDTH / A4_POINTS
                        val fit = (LARGEST_SIDE / (maxOf(page.width, page.height) * units)).coerceAtMost(1f)
                            .coerceAtLeast(SMALLEST_SIDE / (minOf(page.width, page.height) * units))
                        NewPage(page.width * units * fit, page.height * units * fit, id)
                    }
                }
            }
        }
    }

    private fun store(bitmap: Bitmap): String {
        val png = bitmap.hasAlpha()
        var picture = bitmap
        while (true) {
            val out = ByteArrayOutputStream()
            picture.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 88, out)
            if (out.size() <= LARGEST_PICTURE) return PictureFiles.newId(png).also { files.save(it, out.toByteArray()) }
            picture = Bitmap.createScaledBitmap(picture, picture.width * 2 / 3, picture.height * 2 / 3, true)
        }
    }
}
