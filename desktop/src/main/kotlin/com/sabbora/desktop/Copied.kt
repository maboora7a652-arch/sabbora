package com.sabbora.desktop

import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import javax.swing.ImageIcon

private const val TRIES = 10
private const val TRY_AGAIN_MS = 50L

/** What was copied in another program. */
sealed interface Copied {
    class Files(val files: List<File>) : Copied
    class Picture(val image: BufferedImage) : Copied
    class Text(val text: String) : Copied

    companion object {
        /** Null if nothing was copied that a page can show. Can take a moment, so it is not for the window's thread. */
        fun now(): Copied? {
            repeat(TRIES) {
                try {
                    return Toolkit.getDefaultToolkit().systemClipboard.getContents(null)?.let(::of)
                } catch (_: IllegalStateException) {
                    // Another program is using the clipboard right now.
                    Thread.sleep(TRY_AGAIN_MS)
                }
            }
            return null
        }

        fun of(content: Transferable): Copied? {
            val files = content.take(DataFlavor.javaFileListFlavor) as? List<*>
            if (!files.isNullOrEmpty()) return Files(files.filterIsInstance<File>())
            val text = (content.take(DataFlavor.stringFlavor) as? String)?.takeIf(String::isNotBlank)
            // Word gives a picture of the words as well, and the words are better. With cells
            // of a sheet and pictures of a web page it is the other way round.
            if (text == null || '\t' in text || isAddress(text)) {
                (content.take(DataFlavor.imageFlavor) as? java.awt.Image)?.let(::pixels)?.let { return Picture(it) }
            }
            return text?.let(::Text)
        }

        private fun isAddress(text: String) = Regex("(https?|file|data):\\S+").matches(text.trim())
    }
}

private fun Transferable.take(flavor: DataFlavor): Any? = try {
    if (isDataFlavorSupported(flavor)) getTransferData(flavor) else null
} catch (_: IOException) {
    null
} catch (_: UnsupportedFlavorException) {
    null
}

/** The picture with see-through parts only if it really has some. Null if it is empty. */
private fun pixels(image: java.awt.Image): BufferedImage? {
    // Waits until all of it is there.
    val icon = ImageIcon(image)
    val width = icon.iconWidth
    val height = icon.iconHeight
    if (width <= 0 || height <= 0) return null
    val source = image as? BufferedImage ?: BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB).also { copy ->
        copy.createGraphics().apply { drawImage(icon.image, 0, 0, null); dispose() }
    }
    val all = source.getRGB(0, 0, width, height, null, 0, width)
    // Some programs leave the transparency of every point at zero without meaning it.
    val meant = all.any { it ushr 24 != 0 }
    val clear = meant && all.any { it ushr 24 != 255 }
    return BufferedImage(width, height, if (clear) BufferedImage.TYPE_INT_ARGB else BufferedImage.TYPE_INT_RGB)
        .apply { setRGB(0, 0, width, height, all, 0, width) }
}
