package com.sabbora.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.sabbora.core.doc.PictureFiles
import org.jetbrains.skia.Image
import java.io.File

/** Enough for the pages on screen. */
private const val KEPT = 12

/** The notebooks' pictures: their files, and the ones used last ready to draw. */
class Pictures(folder: File) {
    val files = PictureFiles(folder)

    /** Grows when a picture arrives, so pages that show it are drawn again. */
    var version by mutableStateOf(0)
        private set

    private val ready = object : LinkedHashMap<String, ImageBitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, ImageBitmap>) = size > KEPT
    }

    /** Null while the picture has not arrived from the tablet. */
    @Synchronized
    fun get(id: String): ImageBitmap? {
        ready[id]?.let { return it }
        val file = files.find(id) ?: return null
        return runCatching { Image.makeFromEncoded(file.readBytes()).toComposeImageBitmap() }.getOrNull()?.also { ready[id] = it }
    }

    fun arrived() {
        version++
    }
}
