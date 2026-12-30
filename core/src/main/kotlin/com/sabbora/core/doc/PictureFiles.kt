package com.sabbora.core.doc

import com.sabbora.core.ink.InkPoint
import com.sabbora.core.ink.Stroke
import com.sabbora.core.ink.Tool
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.io.encoding.Base64

/** Larger files are not taken. The other side refuses messages much longer than this. */
const val LARGEST_PICTURE = 5 * 1024 * 1024

private val NAME = Regex("[0-9a-f-]{36}\\.(jpg|png)")

/** The pictures on pages, each a file in [folder] named by its id. A picture never changes. */
class PictureFiles(private val folder: File) {
    /** The picture's file, or null if it is not here. The id may come from the other side, so it is checked. */
    fun find(id: String): File? = place(id)?.takeIf { it.isFile }

    fun missing(ids: List<String>): List<String> = ids.distinct().filter { place(it)?.isFile == false }

    /** Returns whether it was taken. */
    fun save(id: String, bytes: ByteArray): Boolean {
        val file = place(id) ?: return false
        if (bytes.size > LARGEST_PICTURE) return false
        if (file.isFile) return true
        folder.mkdirs()
        val temp = File(folder, "$id.tmp")
        temp.writeBytes(bytes)
        if (!temp.renameTo(file)) throw IOException("cannot save $id")
        return true
    }

    /** The file as text, for sending. */
    fun pack(id: String): String? = find(id)?.let { Base64.encode(it.readBytes()) }

    /** Takes what [pack] made on the other side. Returns whether it was good. */
    fun unpack(id: String, data: String): Boolean {
        val bytes = try {
            Base64.decode(data)
        } catch (_: IllegalArgumentException) {
            return false
        }
        return save(id, bytes)
    }

    private fun place(id: String) = if (NAME.matches(id)) File(folder, id) else null

    companion object {
        fun newId(png: Boolean) = UUID.randomUUID().toString() + if (png) ".png" else ".jpg"
    }
}

/** The stroke that shows a picture: [width] by [height] page units around ([x], [y]). */
fun pictureStroke(id: String, picture: String, x: Float, y: Float, width: Float, height: Float): Stroke {
    val l = x - width / 2
    val t = y - height / 2
    val corners = listOf(l to t, l + width to t, l + width to t + height, l to t + height)
    return Stroke(
        id, Tool.PEN, 0xFF000000L, 0f, corners.map { InkPoint(it.first, it.second, 0) }, picture = picture,
    )
}
