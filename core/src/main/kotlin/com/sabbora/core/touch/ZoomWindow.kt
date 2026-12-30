package com.sabbora.core.touch

import com.sabbora.core.doc.LINE_SPACING
import com.sabbora.core.doc.PAGE_WIDTH

private const val ADVANCE_ZONE = 0.25f
private const val ADVANCE_STEP = 0.5f

/** The part of the page shown enlarged in the writing strip. Sizes are page units, except the view's. */
class ZoomWindow(
    private val pageWidth: Float,
    private val pageHeight: Float,
    private val viewWidth: Float,
    viewHeight: Float,
    zoom: Float,
    private val rtl: Boolean,
) {
    val width = (PAGE_WIDTH / zoom.coerceAtLeast(1f)).coerceAtMost(pageWidth)
    val height = (width * viewHeight / viewWidth).coerceAtMost(pageHeight)

    var left = startOfLine()
        private set
    var top = 0f
        private set

    /** Page units covered by one view pixel. */
    val unitsPerPixel = width / viewWidth

    fun toPageX(viewX: Float) = left + viewX * unitsPerPixel
    fun toPageY(viewY: Float) = top + viewY * unitsPerPixel

    fun moveTo(newLeft: Float, newTop: Float) {
        left = newLeft.coerceIn(0f, pageWidth - width)
        top = newTop.coerceIn(0f, pageHeight - height)
    }

    /** Moves along the writing direction; at the end of the line goes to the next one. */
    fun advance() {
        if (atLineEnd()) newLine() else moveTo(left + step(), top)
    }

    fun back() = moveTo(left - step(), top)

    fun newLine() = moveTo(startOfLine(), top + LINE_SPACING)

    /** Whether writing has reached the last quarter of the strip. */
    fun inAdvanceZone(pageX: Float): Boolean =
        if (rtl) pageX < left + width * ADVANCE_ZONE else pageX > left + width * (1 - ADVANCE_ZONE)

    private fun step() = width * ADVANCE_STEP * if (rtl) -1 else 1
    private fun startOfLine() = if (rtl) pageWidth - width else 0f
    private fun atLineEnd() = if (rtl) left <= 0.5f else left >= pageWidth - width - 0.5f
}
