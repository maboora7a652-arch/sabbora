package com.sabbora.desktop.ui

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextPainter
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import com.sabbora.core.doc.PAGE_HEIGHT
import com.sabbora.core.doc.PAGE_WIDTH
import org.jetbrains.skia.Image
import kotlin.math.ceil

/** Pixels for each page unit, so the words stay sharp when the page is zoomed. */
private const val SHARP = 4f

/** Longest side of the picture in pixels, as for other pictures. */
private const val LONGEST = 2000f
private const val PAGE_TEXT = 28f
private const val PAGE_MARGIN = 90f

/** Copied words as pictures, so they can be moved and resized on the tablet like any other picture. */
object TextPicture {
    /** [width] and [height] are in page units. */
    class Drawn(val image: Image, val width: Float, val height: Float)

    /** Lines [from] until [until] of one paragraph. */
    private class Piece(val paragraph: TextLayoutResult, val from: Int, val until: Int) {
        val top = paragraph.getLineTop(from)
        val bottom = paragraph.getLineBottom(until - 1)
        val height get() = bottom - top
    }

    private val measurer by lazy { TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Rtl, cacheSize = 0) }

    /** All of [text] in one picture, no wider than [widest]. [size] is the height of the letters. */
    fun one(text: String, size: Float, widest: Float): Drawn {
        val sharp = SHARP
        val limit = (widest * sharp).toInt()
        // As narrow as the longest line. Then lines that start on the right end up under each other.
        val width = lay(text, size * sharp, limit, fill = false).maxOf { ceil(it.multiParagraph.maxIntrinsicWidth).toInt() }.coerceIn(1, limit)
        val pieces = lay(text, size * sharp, width, fill = true).map { Piece(it, 0, it.lineCount) }
        val height = pieces.sumOf { it.height.toDouble() }.toFloat()
        val fit = (LONGEST / maxOf(width.toFloat(), height)).coerceAtMost(1f)
        return Drawn(draw(pieces, width * fit, height * fit, 0f, fit), width / sharp, height / sharp)
    }

    /** [text] on as many sheets of the usual size as it needs. */
    fun pages(text: String): Sequence<Drawn> {
        val sharp = LONGEST / PAGE_HEIGHT
        val inside = (PAGE_HEIGHT - 2 * PAGE_MARGIN) * sharp
        val pages = mutableListOf(mutableListOf<Piece>())
        var left = inside
        for (paragraph in lay(text, PAGE_TEXT * sharp, ((PAGE_WIDTH - 2 * PAGE_MARGIN) * sharp).toInt(), fill = true)) {
            var from = 0
            while (from < paragraph.lineCount) {
                val top = paragraph.getLineTop(from)
                var until = from
                while (until < paragraph.lineCount && paragraph.getLineBottom(until) - top <= left) until++
                // Whatever its height, a line on an empty page goes there.
                if (until == from && pages.last().isEmpty()) until++
                if (until > from) {
                    pages.last() += Piece(paragraph, from, until).also { left -= it.height }
                    from = until
                }
                if (from < paragraph.lineCount) {
                    pages += mutableListOf<Piece>()
                    left = inside
                }
            }
        }
        return pages.asSequence().map { Drawn(draw(it, PAGE_WIDTH * sharp, PAGE_HEIGHT * sharp, PAGE_MARGIN * sharp, 1f), PAGE_WIDTH, PAGE_HEIGHT) }
    }

    /** Each paragraph on its own, because each has its own direction. */
    private fun lay(text: String, size: Float, width: Int, fill: Boolean): List<TextLayoutResult> = synchronized(measurer) {
        tidy(text).lines().map { line ->
            val style = type(size.sp, Tone.ink).copy(textAlign = TextAlign.Start, textDirection = if (isArabic(line)) TextDirection.Rtl else TextDirection.Ltr)
            measurer.measure(line, style, constraints = Constraints(minWidth = if (fill) width else 0, maxWidth = width))
        }
    }

    private fun draw(pieces: List<Piece>, width: Float, height: Float, margin: Float, scale: Float): Image {
        val bitmap = ImageBitmap(ceil(width).toInt().coerceAtLeast(1), ceil(height).toInt().coerceAtLeast(1))
        val canvas = Canvas(bitmap)
        canvas.scale(scale, scale)
        canvas.translate(margin, margin)
        for (piece in pieces) {
            canvas.save()
            canvas.translate(0f, -piece.top)
            // Only when it goes on on another page: tall marks may reach out of their line.
            if (piece.until - piece.from < piece.paragraph.lineCount) {
                canvas.clipRect(Rect(-margin, piece.top, piece.paragraph.size.width + margin, piece.bottom))
            }
            TextPainter.paint(canvas, piece.paragraph)
            canvas.restore()
            canvas.translate(0f, piece.height)
        }
        return Image.makeFromBitmap(bitmap.asSkiaBitmap())
    }
}

/** Without empty lines around it, tabs, and marks that have no shape. */
internal fun tidy(text: String): String = text.replace("\r\n", "\n").replace('\r', '\n').replace("\t", "    ")
    .filter { it == '\n' || !it.isISOControl() }
    .lines().dropWhile(String::isBlank).dropLastWhile(String::isBlank).joinToString("\n", transform = String::trimEnd)

/** Which side a line starts on: that of most of its letters, so an Arabic line may begin with an English word. */
internal fun isArabic(line: String): Boolean {
    val arabic = line.count { Character.getDirectionality(it) == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC }
    return arabic > 0 && arabic >= line.count { Character.getDirectionality(it) == Character.DIRECTIONALITY_LEFT_TO_RIGHT }
}
