package com.sabbora.core.touch

import com.sabbora.core.doc.PAGE_WIDTH

/** For a page of the usual width. A wider one can be enlarged more, up to the same size of writing. */
private const val MAX_ZOOM = 6f

/** Empty space below the page, as a part of the view, so the hand has room at the last lines. */
private const val ROOM_BELOW = 0.4f

/** The part of the page on screen. At zoom 1 the page is as wide as the view. */
class PageWindow(private var pageWidth: Float, private var pageHeight: Float) {
    private var viewWidth = 1f
    private var viewHeight = 1f

    var zoom = 1f
        private set

    /** Page position of the view's top left corner. */
    var left = 0f
        private set
    var top = 0f
        private set

    val pxPerUnit get() = viewWidth / pageWidth * zoom

    /** Small enough to see the whole page. */
    private val minZoom get() = minOf(1f, viewHeight / pageHeight / (viewWidth / pageWidth))

    private val maxZoom get() = MAX_ZOOM * maxOf(1f, pageWidth / PAGE_WIDTH)

    /** Another page, or the same one with a new size. Returns whether the size is new; then all its width is shown. */
    fun setPage(width: Float, height: Float): Boolean {
        if (width == pageWidth && height == pageHeight) return false
        pageWidth = width
        pageHeight = height
        zoom = 1f
        moveTo(left, top)
        return true
    }

    fun resize(width: Float, height: Float) {
        if (width <= 0 || height <= 0) return
        viewWidth = width
        viewHeight = height
        zoom = zoom.coerceIn(minZoom, maxZoom)
        moveTo(left, top)
    }

    fun moveTo(newLeft: Float, newTop: Float) {
        val wide = viewWidth / pxPerUnit
        val high = viewHeight / pxPerUnit
        left = if (wide >= pageWidth) (pageWidth - wide) / 2 else newLeft.coerceIn(0f, pageWidth - wide)
        top = newTop.coerceIn(0f, (pageHeight - high * (1 - ROOM_BELOW)).coerceAtLeast(0f))
    }

    /** Drags the page by view pixels. */
    fun drag(dx: Float, dy: Float) = moveTo(left - dx / pxPerUnit, top - dy / pxPerUnit)

    /** Zooms so that the page point under view position ([x], [y]) stays there. */
    fun zoomBy(factor: Float, x: Float = viewWidth / 2, y: Float = viewHeight / 2) {
        val pageX = left + x / pxPerUnit
        val pageY = top + y / pxPerUnit
        zoom = (zoom * factor).coerceIn(minZoom, maxZoom)
        moveTo(pageX - x / pxPerUnit, pageY - y / pxPerUnit)
    }

    /** Back to the page's full width, keeping the place on the page. */
    fun fitWidth() = zoomBy(1 / zoom)
}
