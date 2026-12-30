package com.sabbora.core.doc

import kotlin.math.roundToInt

const val SMALLEST_SIDE = 300f
const val LARGEST_SIDE = 8000f

/** Sizes to start from. */
enum class Template(val size: PageSize) {
    A4(PageSize(PAGE_WIDTH, PAGE_HEIGHT)),
    A4_WIDE(PageSize(PAGE_HEIGHT, PAGE_WIDTH)),
    SQUARE(PageSize(1000f, 1000f)),
    SCREEN(PageSize(1600f, 900f)),
    LONG(PageSize(1000f, 4000f)),
}

val Page.size get() = PageSize(width, height)

/** What was typed as a side of the page, or null if it is not a number that makes a page. */
fun sideOf(text: String): Float? {
    // Arabic keyboards type their own digits.
    val digits = text.trim().map { if (it.isDigit()) Character.digit(it, 10).toString() else it }.joinToString("")
    return digits.toIntOrNull()?.toFloat()?.takeIf { it in SMALLEST_SIDE..LARGEST_SIDE }
}

/**
 * The edit that gives [page] a new size, or null if it has it already. Ink that no longer fits is
 * hidden, not deleted. Width is added or taken on the side with more empty space, so a page
 * written from the right grows on its left.
 */
fun resized(id: String, page: Page, size: PageSize): Edit? {
    if (size == page.size) return null
    val ink = Bounds.of(page.strokes)
    val grow = size.width - page.width
    val fromRight = ink != null && page.width - ink.right <= ink.left
    val shift = when {
        !fromRight -> 0f
        // Whole squares, so drawings stay on the grid.
        page.background == Background.GRID -> (grow / LINE_SPACING).roundToInt() * LINE_SPACING
        else -> grow
    }
    return Edit(id, page.id, size = size, shiftX = shift)
}
