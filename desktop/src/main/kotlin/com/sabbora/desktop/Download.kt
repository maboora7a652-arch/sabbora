package com.sabbora.desktop

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

private const val CONNECT_MS = 15_000
private const val SILENCE_MS = 30_000

/** A file on the project's page, and what it must be. */
class Remote(val url: String, val size: Long, val sha256: String)

/**
 * Fetches [remote] into [to], going on where an earlier try stopped. [progress] hears how many bytes are
 * there. The file appears only when all of it is there and is what it should be.
 */
@Throws(IOException::class)
fun download(remote: Remote, to: File, progress: (Long) -> Unit = {}) {
    val part = File(to.path + ".part")
    part.absoluteFile.parentFile.mkdirs()
    if (part.length() > remote.size) part.delete()
    if (part.length() < remote.size) fetch(remote, part, progress)
    if (part.length() != remote.size || sha256(part) != remote.sha256.lowercase()) {
        part.delete()
        throw IOException("not the file that was asked for")
    }
    to.delete()
    if (!part.renameTo(to)) throw IOException("cannot be put in its place")
}

private fun fetch(remote: Remote, part: File, progress: (Long) -> Unit) {
    val from = part.length()
    val connection = open(remote.url)
    try {
        if (from > 0) connection.setRequestProperty("Range", "bytes=$from-")
        val code = connection.responseCode
        if (code != 200 && code != 206) throw IOException("answer $code")
        var done = if (code == 206) from else 0L
        FileOutputStream(part, code == 206).use { out ->
            connection.inputStream.use { input ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    done += n
                    if (done > remote.size) throw IOException("longer than it should be")
                    out.write(buffer, 0, n)
                    progress(done)
                }
            }
        }
    } finally {
        connection.disconnect()
    }
}

/** A short text, such as the news of a release. */
@Throws(IOException::class)
internal fun fetchText(url: String, longest: Int = 1 shl 20): String {
    val connection = open(url)
    try {
        if (connection.responseCode != 200) throw IOException("answer ${connection.responseCode}")
        val bytes = connection.inputStream.use { it.readNBytes(longest + 1) }
        if (bytes.size > longest) throw IOException("too long")
        return bytes.toString(Charsets.UTF_8)
    } finally {
        connection.disconnect()
    }
}

private fun open(url: String) = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
    connectTimeout = CONNECT_MS
    readTimeout = SILENCE_MS
    setRequestProperty("User-Agent", "Sabbora")
}

internal fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(1 shl 16)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
