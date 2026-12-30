package com.sabbora.core.doc

import com.sabbora.core.ink.Stroke
import kotlinx.serialization.Serializable

const val PAGE_WIDTH = 1000f
const val PAGE_HEIGHT = 1414f

/** Distance between ruled lines, and the size of a grid square. */
const val LINE_SPACING = 44f
const val FIRST_LINE = 110f

@Serializable
enum class Background { BLANK, LINES, GRID }

/** A picture under all ink that cannot be picked up, such as a page of a PDF. */
@Serializable
data class Backdrop(val picture: String, val width: Float, val height: Float, val x: Float = 0f)

@Serializable
data class Page(
    val id: String,
    val width: Float = PAGE_WIDTH,
    val height: Float = PAGE_HEIGHT,
    val background: Background = Background.LINES,
    val strokes: List<Stroke> = emptyList(),
    val backdrop: Backdrop? = null,
)

/** Every picture this page needs. */
val Page.pictures: List<String> get() = listOfNotNull(backdrop?.picture) + strokes.mapNotNull { it.picture }

@Serializable
data class PageSize(val width: Float, val height: Float)

/** A stroke and its place in the page's drawing order. */
@Serializable
data class PlacedStroke(val index: Int, val stroke: Stroke)

@Serializable
enum class EditKind { DO, UNDO, REDO }

/** The only way a page changes. Writing, erasing, undo and redo all use it. */
@Serializable
data class Edit(
    val id: String,
    val pageId: String,
    val kind: EditKind = EditKind.DO,
    val remove: List<String> = emptyList(),
    val add: List<PlacedStroke> = emptyList(),
    val background: Background? = null,
    val size: PageSize? = null,
    /** Moves all ink sideways, so a page can grow on its left. */
    val shiftX: Float = 0f,
)

/** A page to add, covered by a picture. */
@Serializable
data class NewPage(val width: Float, val height: Float, val picture: String)
