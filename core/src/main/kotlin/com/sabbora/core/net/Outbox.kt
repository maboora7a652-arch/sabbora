package com.sabbora.core.net

import com.sabbora.core.doc.Edit
import java.io.File

/**
 * Edits the laptop has not confirmed yet, oldest first, kept in [file] so they survive
 * the app being closed. Lines are "+<edit>" and "-<id>". Whoever holds [disk] may wait for
 * [waiting], never the other way round, so that [hold] and [all] never wait for the disk.
 */
class Outbox(private val file: File) {
    private val waiting = LinkedHashMap<String, Edit>()
    private val disk = Any()

    init {
        if (file.exists()) {
            for (line in file.readLines()) {
                when {
                    line.startsWith("+") -> {
                        // The last line may be cut off if the app was killed while writing it.
                        val edit = runCatching { json.decodeFromString(Edit.serializer(), line.substring(1)) }.getOrNull()
                        if (edit != null) waiting[edit.id] = edit
                    }
                    line.startsWith("-") -> waiting.remove(line.substring(1))
                }
            }
            rewrite()
        }
    }

    fun all(): List<Edit> = synchronized(waiting) { waiting.values.toList() }

    /** Takes [edit] in at once. It is not on disk before [write]. */
    fun hold(edit: Edit) {
        synchronized(waiting) { waiting[edit.id] = edit }
    }

    /** Puts an edit that is held on disk. A large one takes a moment. */
    fun write(edit: Edit) {
        val line = "+" + json.encodeToString(Edit.serializer(), edit) + "\n"
        synchronized(disk) {
            // It may have been confirmed already. Then the file must not bring it back.
            if (synchronized(waiting) { edit.id in waiting }) file.appendText(line)
        }
    }

    fun confirm(id: String) {
        synchronized(disk) {
            val left = synchronized(waiting) { if (waiting.remove(id) == null) return else waiting.size }
            if (left == 0) file.writeText("") else file.appendText("-$id\n")
        }
    }

    private fun rewrite() {
        file.writeText(waiting.values.joinToString("") { "+" + json.encodeToString(Edit.serializer(), it) + "\n" })
    }
}
