package com.sabbora.desktop.ui

import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.sabbora.core.net.Msg
import com.sabbora.desktop.OpenPage
import com.sabbora.desktop.Pictures

/** What part of the page is shown: page position of the desk's top left corner, and pixels per page unit. */
data class Camera(val left: Float, val top: Float, val scale: Float)

/** Works out where the page goes on a desk of [width] by [height] pixels. */
data class DeskSpace(
    val width: Float,
    val height: Float,
    val margin: Float,
    val widest: Float,
    val pageWidth: Float,
    val pageHeight: Float,
) {
    private val sheet = minOf(width - 3 * margin, widest).coerceAtLeast(1f)

    /** The page at its full width. */
    val plain = sheet / pageWidth
    val start = clamp(Camera(0f, 0f, plain).let { it.copy(top = -margin / it.scale) })

    /** Shows all that the tablet shows, from the same line down. */
    fun following(view: Msg.View): Camera {
        val scale = minOf(sheet / view.width, (height - margin).coerceAtLeast(1f) / view.height)
        return clamp(Camera(view.left + (view.width - width / scale) / 2, view.top - margin / scale, scale))
    }

    /** Keeps the page on the desk. */
    fun clamp(c: Camera): Camera {
        val edge = margin / c.scale
        val wide = width / c.scale
        val high = height / c.scale
        return c.copy(
            left = if (wide >= pageWidth + 2 * edge) (pageWidth - wide) / 2 else c.left.coerceIn(-edge, pageWidth + edge - wide),
            top = c.top.coerceIn(-edge, (pageHeight + edge - high).coerceAtLeast(-edge)),
        )
    }

    /** Whether the line at [y] is comfortably in sight. */
    fun sees(c: Camera, y: Float) = (y - c.top) * c.scale in height * 0.1f..height * 0.8f

    fun lookAt(c: Camera, y: Float) = clamp(c.copy(top = y - height * 0.45f / c.scale))
}

/**
 * The sheet of paper. Moves and zooms with the tablet; without that it keeps the pen in view.
 * The mouse wheel scrolls it until the tablet moves again.
 */
@Composable
fun Desk(open: OpenPage, pictures: Pictures, follow: Boolean, modifier: Modifier, widest: Int) {
    BoxWithConstraints(modifier.background(Tone.desk).clipToBounds()) {
        val page = open.page
        val density = LocalDensity.current
        val space = with(density) {
            DeskSpace(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat(), 16.dp.toPx(), widest.dp.toPx(), page.width, page.height)
        }
        val view = open.view.takeIf { follow }
        var scrolled by remember(page.id, view, space) { mutableStateOf<Camera?>(null) }
        val base = if (view != null) space.following(view) else space.start
        val camera = scrolled ?: base

        val penY = open.live?.points?.lastOrNull()?.y ?: open.laser?.y
        LaunchedEffect(penY, space) {
            if (penY == null || space.sees(camera, penY)) return@LaunchedEffect
            if (view != null) {
                scrolled = null
                return@LaunchedEffect
            }
            val to = space.lookAt(camera, penY)
            animate(camera.top, to.top) { top, _ -> scrolled = to.copy(top = top) }
        }
        val wheel = rememberScrollableState { delta ->
            val now = scrolled ?: base
            val next = space.clamp(now.copy(top = now.top - delta / now.scale))
            scrolled = next
            (now.top - next.top) * now.scale
        }
        PageCanvas(page, open.live, open.laser, pictures, camera, space.plain, Modifier.fillMaxSize().scrollable(wheel, Orientation.Vertical))
    }
}
