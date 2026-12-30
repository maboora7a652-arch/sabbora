package com.sabbora.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

/**
 * The model that reads handwritten problems. It is several times larger than the program and never changes,
 * so it is fetched once, when it is first wanted, and stays when the program is updated.
 */
class ReaderFiles(private val folder: File, private val files: Map<String, Remote> = FILES) {
    /** Somebody asked for a problem to be read, and it is not here. */
    var wanted by mutableStateOf(false)

    /** How much of it is here, from 0 to 1. Null when it is not being fetched. */
    var progress by mutableStateOf<Float?>(null)
        private set
    var failed by mutableStateOf(false)
        private set

    fun fetch(): Thread? {
        if (progress != null) return null
        progress = 0f
        failed = false
        return thread(name = "reader files") {
            val all = files.values.sumOf { it.size }.toFloat()
            var before = 0L
            try {
                for ((name, remote) in files) {
                    val file = File(folder, name)
                    if (file.length() != remote.size) download(remote, file) { progress = (before + it) / all }
                    before += remote.size
                }
                wanted = false
            } catch (_: IOException) {
                failed = true
            } finally {
                progress = null
            }
        }
    }

    companion object {
        /** In a release of their own, whose name changes only if the model does. */
        private const val PLACE = "${Program.RELEASES}/download/reader-1"

        val FILES = mapOf(
            "tokenizer.json" to Remote("$PLACE/tokenizer.json", 1_370_259, "ec4ca954798a092faf6fefcfa47fb5f85d76cdf6ab170b624ae1a683d53dae14"),
            "cross.onnx" to Remote("$PLACE/cross.onnx", 19_129_955, "591e88e703d44ca3fe9579561502036072b5d7697138e2f71b4748c17cf6c0bf"),
            "encoder.onnx" to Remote("$PLACE/encoder.onnx", 88_781_046, "acaae5dfc376514e0afb356f723f457a689289eb182a352225a984c7b44ad889"),
            "decoder.onnx" to Remote("$PLACE/decoder.onnx", 209_749_568, "ce7dc1f6ab8af2e3b1b8f80297b512ddffc9ac1dbcea1cf73f583f55682e94e8"),
        )
    }
}
