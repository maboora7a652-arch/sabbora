package com.sabbora.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.sabbora.core.doc.Background
import com.sabbora.core.doc.Bounds
import com.sabbora.core.doc.Change
import com.sabbora.core.doc.FIRST_LINE
import com.sabbora.core.doc.LINE_SPACING
import com.sabbora.core.doc.Page
import com.sabbora.core.ink.Stroke
import com.sabbora.core.ink.Tool
import com.sabbora.core.net.Msg
import com.sabbora.desktop.Pictures
import kotlinx.coroutines.delay
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import kotlin.io.encoding.Base64
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A page that stands still this long gets a sharp picture. */
private const val SETTLE_MS = 150L

/** Largest picture of a whole page. A longer page is kept at a lower resolution. */
private const val MOST_PIXELS = 20_000_000f

/** The part of the page that [camera] sees, with the stroke being written and the laser dot on top. */
@Composable
fun PageCanvas(page: Page, live: Stroke?, laser: Msg.Laser?, pictures: Pictures, camera: Camera, plainScale: Float, modifier: Modifier = Modifier) {
    val whole = remember { Sheet() }
    val sharp = remember { Sheet() }
    var settled by remember { mutableStateOf(camera) }
    LaunchedEffect(camera) {
        delay(SETTLE_MS)
        settled = camera
    }
    val wholeScale = minOf(settled.scale, plainScale, sqrt(MOST_PIXELS / (page.width * page.height)))
    Box(modifier) {
        Canvas(Modifier.fillMaxSize().graphicsLayer()) {
            val at = Offset(-camera.left * camera.scale, -camera.top * camera.scale)
            val sheet = Size(page.width * camera.scale, page.height * camera.scale)
            for (edge in 1..5) {
                drawRect(Color(0x09000000), at - Offset(edge * density, (edge - 2) * density), Size(sheet.width + 2 * edge * density, sheet.height + 2 * edge * density))
            }
            if (settled == camera && camera.scale > wholeScale * 1.001f) {
                drawImage(sharp.render(page, pictures, camera, size.width.toInt(), size.height.toInt()))
                return@Canvas
            }
            val image = whole.render(page, pictures, Camera(0f, 0f, wholeScale), (page.width * wholeScale).toInt(), (page.height * wholeScale).toInt())
            // Whole pixels, so that a page that only scrolls stays sharp.
            drawImage(
                image,
                dstOffset = IntOffset(at.x.roundToInt(), at.y.roundToInt()),
                dstSize = if (camera.scale == wholeScale) IntSize(image.width, image.height) else IntSize(sheet.width.roundToInt(), sheet.height.roundToInt()),
                filterQuality = if (camera.scale == wholeScale) FilterQuality.None else FilterQuality.Medium,
            )
        }
        Canvas(Modifier.fillMaxSize()) {
            translate(-camera.left * camera.scale, -camera.top * camera.scale) {
                drawIntoCanvas { canvas -> live?.let { canvas.ink(it, camera.scale, pictures) } }
                laser?.let {
                    val at = Offset(it.x * camera.scale, it.y * camera.scale)
                    // As large as on the page at its full width, whatever the zoom.
                    val dot = size.width.coerceAtMost(page.width * plainScale) / 1000f
                    drawCircle(Color(0x55E5322D), 14f * dot, at)
                    drawCircle(Color(0xFFE5322D), 6f * dot, at)
                }
            }
        }
    }
}

/** Keeps the finished strokes as a picture. After a change only that place is painted again. */
internal class Sheet {
    private var image = ImageBitmap(1, 1)
    private var drawn: Page? = null
    private var seen: Camera? = null
    private var version = 0

    fun render(page: Page, pictures: Pictures, camera: Camera, wide: Int, high: Int): ImageBitmap {
        val width = wide.coerceAtLeast(1)
        val height = high.coerceAtLeast(1)
        val before = drawn
        val same = before != null && version == pictures.version && camera == seen && image.width == width && image.height == height
        if (same && page === before) return image
        val change = if (same && before.copy(strokes = emptyList()) == page.copy(strokes = emptyList())) Change.between(before.strokes, page.strokes) else null
        if (change == null) image = ImageBitmap(width, height)
        val canvas = Canvas(image)
        val whole = Bounds(camera.left, camera.top, camera.left + width / camera.scale, camera.top + height / camera.scale)
        when {
            change == null -> canvas.part(page, page.strokes, pictures, camera, whole, afresh = true)
            change.isEmpty -> Unit
            change.onTop -> canvas.part(page, change.new, pictures, camera, whole, afresh = false)
            else -> for (place in change.places) canvas.part(page, page.strokes, pictures, camera, place.grown(1 / camera.scale), afresh = true)
        }
        drawn = page
        seen = camera
        version = pictures.version
        return image
    }

    /** Paints [strokes] within [place] only, over what is there or [afresh] on new paper. */
    private fun Canvas.part(page: Page, strokes: List<Stroke>, pictures: Pictures, camera: Camera, place: Bounds, afresh: Boolean) {
        save()
        clipRect(
            floor((place.left - camera.left) * camera.scale), floor((place.top - camera.top) * camera.scale),
            ceil((place.right - camera.left) * camera.scale), ceil((place.bottom - camera.top) * camera.scale),
        )
        translate(-camera.left * camera.scale, -camera.top * camera.scale)
        clipRect(0f, 0f, page.width * camera.scale, page.height * camera.scale)
        if (afresh) paper(page, camera.scale, pictures)
        for (stroke in strokes) if (stroke.box.overlaps(place)) ink(stroke, camera.scale, pictures)
        restore()
    }
}

private const val THUMB_WIDTH = 220
private const val THUMB_HEIGHT = 300

/** The whole page, small. */
fun thumbnail(page: Page, pictures: Pictures): ImageBitmap {
    val scale = minOf(THUMB_WIDTH / page.width, THUMB_HEIGHT / page.height)
    val image = ImageBitmap((page.width * scale).toInt().coerceAtLeast(1), (page.height * scale).toInt().coerceAtLeast(1))
    val canvas = Canvas(image)
    canvas.paper(page, scale, pictures)
    for (stroke in page.strokes) canvas.ink(stroke, scale, pictures)
    return image
}

/** A thumbnail as the tablet gets it: a JPEG in Base64. */
fun packed(image: ImageBitmap): String =
    Base64.encode(Image.makeFromBitmap(image.asSkiaBitmap()).encodeToData(EncodedImageFormat.JPEG, 80)!!.bytes)

private fun Canvas.picture(id: String, left: Float, top: Float, width: Float, height: Float, pictures: Pictures) {
    val image = pictures.get(id)
    if (image == null) {
        // Still on its way from the tablet.
        drawRect(left, top, left + width, top + height, Paint().apply { color = Tone.deskRaised })
        return
    }
    val paint = Paint().apply { filterQuality = FilterQuality.High }
    drawImageRect(image, dstOffset = IntOffset(left.roundToInt(), top.roundToInt()), dstSize = IntSize(width.roundToInt().coerceAtLeast(1), height.roundToInt().coerceAtLeast(1)), paint = paint)
}

private fun Canvas.paper(page: Page, scale: Float, pictures: Pictures) {
    val width = page.width * scale
    val height = page.height * scale
    drawRect(0f, 0f, width, height, Paint().apply { color = Tone.paper })
    page.backdrop?.let { picture(it.picture, it.x * scale, 0f, it.width * scale, it.height * scale, pictures) }
    if (page.background == Background.BLANK) return
    val rule = Paint().apply { color = Tone.rule; strokeWidth = maxOf(1f, scale) }
    val grid = page.background == Background.GRID
    var y = if (grid) LINE_SPACING else FIRST_LINE
    while (y < page.height) {
        drawLine(Offset(0f, y * scale), Offset(width, y * scale), rule)
        y += LINE_SPACING
    }
    if (grid) {
        var x = LINE_SPACING
        while (x < page.width) {
            drawLine(Offset(x * scale, 0f), Offset(x * scale, height), rule)
            x += LINE_SPACING
        }
    }
}

private fun Canvas.ink(stroke: Stroke, scale: Float, pictures: Pictures) {
    val points = stroke.points
    if (points.isEmpty()) return
    stroke.picture?.let { id ->
        val b = stroke.box
        return picture(id, b.left * scale, b.top * scale, (b.right - b.left) * scale, (b.bottom - b.top) * scale, pictures)
    }
    val paint = Paint().apply {
        isAntiAlias = true
        color = Color(stroke.color)
        strokeCap = StrokeCap.Round
        strokeJoin = StrokeJoin.Round
    }
    if (stroke.fill) {
        val path = Path()
        points.forEachIndexed { i, p ->
            if (i > 0 && p.jump) path.close()
            if (i == 0 || p.jump) path.moveTo(p.x * scale, p.y * scale) else path.lineTo(p.x * scale, p.y * scale)
        }
        path.close()
        drawPath(path, paint)
        paint.style = PaintingStyle.Stroke
        paint.strokeWidth = stroke.width * scale
        drawPath(path, paint)
        return
    }
    if (points.size == 1) {
        drawCircle(Offset(points[0].x * scale, points[0].y * scale), stroke.width * points[0].w * scale / 2, paint)
        return
    }
    paint.style = PaintingStyle.Stroke
    if (stroke.tool == Tool.HIGHLIGHTER) {
        paint.blendMode = BlendMode.Multiply
        paint.strokeWidth = stroke.width * scale
        val path = Path().apply {
            moveTo(points[0].x * scale, points[0].y * scale)
            for (i in 1 until points.size) lineTo(points[i].x * scale, points[i].y * scale)
        }
        drawPath(path, paint)
        return
    }
    if (points.any { it.jump }) {
        var from = 0
        for (i in 1..points.size) {
            if (i < points.size && !points[i].jump) continue
            val path = Path().apply { moveTo(points[from].x * scale, points[from].y * scale) }
            for (k in from + 1 until i) path.lineTo(points[k].x * scale, points[k].y * scale)
            paint.strokeWidth = stroke.width * points[from].w * scale
            drawPath(path, paint)
            from = i
        }
        return
    }
    for (i in 1 until points.size) {
        val a = points[i - 1]
        val b = points[i]
        paint.strokeWidth = stroke.width * (a.w + b.w) / 2 * scale
        drawLine(Offset(a.x * scale, a.y * scale), Offset(b.x * scale, b.y * scale), paint)
    }
}
