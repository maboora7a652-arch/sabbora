package com.sabbora.core.ink

import com.sabbora.core.doc.Bounds
import kotlinx.serialization.Serializable

/**
 * One point of a stroke in page units.
 * [t] is milliseconds since the stroke began, [w] multiplies the stroke width,
 * [guessed] marks points the gap repair invented. [jump] says the pen was up on the way here,
 * so no line leads to this point.
 */
@Serializable
data class InkPoint(
    val x: Float,
    val y: Float,
    val t: Long,
    val w: Float = 1f,
    val guessed: Boolean = false,
    val jump: Boolean = false,
)

@Serializable
enum class Tool { PEN, HIGHLIGHTER }

/**
 * [color] is 0xAARRGGBB. [width] is in page units.
 * [fill]: the points are the outlines of letters, to be filled in.
 * [picture] names a file that is shown in the box around the points, which are its corners.
 */
@Serializable
data class Stroke(
    val id: String,
    val tool: Tool,
    val color: Long,
    val width: Float,
    val points: List<InkPoint>,
    val fill: Boolean = false,
    val picture: String? = null,
) {
    /** The box around it. Worked out once: erasing, selecting and drawing ask every stroke of the page for it. */
    val box: Bounds by lazy(LazyThreadSafetyMode.PUBLICATION) { Bounds.of(this) }
}

/** How long a lost touch may last and still be repaired. */
enum class GapRepair(val maxGapMs: Long) { OFF(0), LIGHT(50), MEDIUM(90), STRONG(150) }

/** [sigmaMm] is the spread of the final smoothing pass, on the glass. */
enum class Smoothing(val sigmaMm: Float) { OFF(0f), LIGHT(0.3f), MEDIUM(0.6f), STRONG(1.1f) }
