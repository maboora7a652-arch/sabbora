package com.sabbora.desktop.store

import com.sabbora.core.doc.Background
import com.sabbora.core.doc.Bounds
import com.sabbora.core.doc.FIRST_LINE
import com.sabbora.core.doc.LINE_SPACING
import com.sabbora.core.doc.PAGE_WIDTH
import com.sabbora.core.doc.Page
import com.sabbora.core.ink.Stroke
import com.sabbora.core.ink.Tool
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.graphics.blend.BlendMode
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import org.apache.pdfbox.util.Matrix
import java.awt.Color
import java.io.File

private const val ROUND = 1

object PdfExport {
    /** [picture] finds the file of a picture by its id. */
    fun write(pages: Sequence<Page>, out: File, picture: (String) -> File? = { null }) {
        PDDocument().use { doc ->
            val images = HashMap<String, PDImageXObject?>()
            fun image(id: String) = images.getOrPut(id) { picture(id)?.let { PDImageXObject.createFromFileByContent(it, doc) } }
            for (page in pages) {
                // The same for every page, so ink is equally thick on all of them.
                val scale = PDRectangle.A4.width / PAGE_WIDTH
                val sheet = PDPage(PDRectangle(page.width * scale, page.height * scale))
                doc.addPage(sheet)
                PDPageContentStream(doc, sheet).use { c ->
                    // Page units run down from the top left; PDF runs up from the bottom left.
                    c.transform(Matrix(scale, 0f, 0f, -scale, 0f, page.height * scale))
                    c.setLineCapStyle(ROUND)
                    c.setLineJoinStyle(ROUND)
                    page.backdrop?.let { b -> image(b.picture)?.let { draw(c, it, b.x, 0f, b.width, b.height) } }
                    background(c, page)
                    for (s in page.strokes) {
                        val id = s.picture
                        if (id == null) stroke(c, s) else image(id)?.let { p -> Bounds.of(s).let { draw(c, p, it.left, it.top, it.right - it.left, it.bottom - it.top) } }
                    }
                }
            }
            doc.save(out)
        }
    }

    private fun draw(c: PDPageContentStream, image: PDImageXObject, x: Float, y: Float, width: Float, height: Float) {
        c.saveGraphicsState()
        // Pictures are drawn upwards, against the page's own direction.
        c.transform(Matrix(1f, 0f, 0f, -1f, x, y + height))
        c.drawImage(image, 0f, 0f, width, height)
        c.restoreGraphicsState()
    }

    private fun background(c: PDPageContentStream, page: Page) {
        if (page.background == Background.BLANK) return
        c.setStrokingColor(Color(0xD5, 0xDE, 0xE3))
        c.setLineWidth(1f)
        val grid = page.background == Background.GRID
        var y = if (grid) LINE_SPACING else FIRST_LINE
        while (y < page.height) {
            c.moveTo(0f, y); c.lineTo(page.width, y)
            y += LINE_SPACING
        }
        if (grid) {
            var x = LINE_SPACING
            while (x < page.width) {
                c.moveTo(x, 0f); c.lineTo(x, page.height)
                x += LINE_SPACING
            }
        }
        c.stroke()
    }

    private fun stroke(c: PDPageContentStream, s: Stroke) {
        val points = s.points
        if (points.isEmpty()) return
        val highlighter = s.tool == Tool.HIGHLIGHTER
        c.setGraphicsStateParameters(PDExtendedGraphicsState().apply {
            strokingAlphaConstant = (s.color shr 24 and 0xFF) / 255f
            nonStrokingAlphaConstant = strokingAlphaConstant
            blendMode = if (highlighter) BlendMode.MULTIPLY else BlendMode.NORMAL
        })
        c.setStrokingColor(Color((s.color and 0xFFFFFF).toInt()))

        if (s.fill) {
            c.setNonStrokingColor(Color((s.color and 0xFFFFFF).toInt()))
            c.setLineWidth(s.width)
            points.forEachIndexed { i, p ->
                if (i > 0 && p.jump) c.closePath()
                if (i == 0 || p.jump) c.moveTo(p.x, p.y) else c.lineTo(p.x, p.y)
            }
            c.closePath()
            c.fillAndStroke()
        } else if (points.size == 1) {
            val p = points[0]
            c.setLineWidth(s.width * p.w)
            c.moveTo(p.x, p.y); c.lineTo(p.x + 0.01f, p.y)
            c.stroke()
        } else if (highlighter) {
            c.setLineWidth(s.width)
            c.moveTo(points[0].x, points[0].y)
            for (i in 1 until points.size) c.lineTo(points[i].x, points[i].y)
            c.stroke()
        } else {
            for (i in 1 until points.size) {
                val a = points[i - 1]
                val b = points[i]
                if (b.jump) continue
                c.setLineWidth(s.width * (a.w + b.w) / 2)
                c.moveTo(a.x, a.y); c.lineTo(b.x, b.y)
                c.stroke()
            }
        }
    }
}
