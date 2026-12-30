package com.sabbora.desktop.store

import com.sabbora.core.doc.Backdrop
import com.sabbora.core.doc.Background
import com.sabbora.core.doc.Edit
import com.sabbora.core.doc.NewPage
import com.sabbora.core.doc.Page
import com.sabbora.core.doc.PageSize
import com.sabbora.core.doc.PageState
import com.sabbora.core.doc.Template
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.UUID

@Serializable
data class Notebook(
    val id: String,
    val title: String,
    val pages: List<String>,
    val updatedAt: Long,
)

/**
 * Notebooks on disk: `<root>/<notebook id>/notebook.json` and `pages/<page id>.json`.
 * Edits go to `pages/<page id>.journal` first, one per line, so each stroke is safe
 * at once without rewriting the page. [compact] folds the journal into the page.
 */
class NotebookStore(private val root: File, private val clock: () -> Long = System::currentTimeMillis) {
    private val json = Json { ignoreUnknownKeys = true }

    init {
        root.mkdirs()
    }

    fun list(): List<Notebook> = root.listFiles { f -> f.isDirectory }.orEmpty()
        .mapNotNull { dir -> runCatching { read(File(dir, "notebook.json"), Notebook.serializer()) }.getOrNull() }
        .sortedByDescending { it.updatedAt }

    fun create(title: String, background: Background): Notebook =
        addPage(Notebook(newId(), title, emptyList(), clock()), 0, background)

    fun rename(notebook: Notebook, title: String): Notebook = save(notebook.copy(title = title))

    fun addPage(notebook: Notebook, at: Int, background: Background, size: PageSize = Template.A4.size): Notebook {
        val page = Page(newId(), size.width, size.height, background)
        write(pageFile(notebook.id, page.id), Page.serializer(), page)
        return save(notebook.copy(pages = notebook.pages.toMutableList().apply { add(at, page.id) }))
    }

    /** Adds pages that are covered by a picture each. */
    fun addPages(notebook: Notebook, at: Int, new: List<NewPage>): Notebook {
        val pages = new.map { Page(newId(), it.width, it.height, Background.BLANK, backdrop = Backdrop(it.picture, it.width, it.height)) }
        for (page in pages) write(pageFile(notebook.id, page.id), Page.serializer(), page)
        return save(notebook.copy(pages = notebook.pages.toMutableList().apply { addAll(at, pages.map { it.id }) }))
    }

    fun load(notebookId: String, pageId: String): Page {
        val saved = read(pageFile(notebookId, pageId), Page.serializer())
        val journal = journalFile(notebookId, pageId)
        if (!journal.exists()) return saved
        val state = PageState(saved)
        for (line in journal.readLines()) {
            // A line can be cut off if the program was killed while writing it.
            runCatching { json.decodeFromString(Edit.serializer(), line) }.getOrNull()?.let(state::apply)
        }
        return state.page
    }

    /** The edit is on disk when this returns. */
    fun append(notebookId: String, edit: Edit) {
        FileOutputStream(journalFile(notebookId, edit.pageId), true).use {
            // Starting with a line break keeps this edit readable after a cut-off line.
            it.write(("\n" + json.encodeToString(Edit.serializer(), edit)).toByteArray())
            it.fd.sync()
        }
    }

    fun compact(notebook: Notebook, page: Page): Notebook {
        val journal = journalFile(notebook.id, page.id)
        if (!journal.exists()) return notebook
        write(pageFile(notebook.id, page.id), Page.serializer(), page)
        journal.delete()
        return save(notebook)
    }

    /** The notebook that holds [pageId], for edits that arrive after the laptop moved on. */
    fun owner(pageId: String): Notebook? = list().firstOrNull { pageId in it.pages }

    private fun save(notebook: Notebook): Notebook =
        notebook.copy(updatedAt = clock()).also { write(File(root, "${it.id}/notebook.json"), Notebook.serializer(), it) }

    private fun pageFile(notebookId: String, pageId: String) = File(root, "$notebookId/pages/$pageId.json")
    private fun journalFile(notebookId: String, pageId: String) = File(root, "$notebookId/pages/$pageId.journal")
    private fun newId() = UUID.randomUUID().toString()

    private fun <T> read(file: File, type: KSerializer<T>): T = json.decodeFromString(type, file.readText())

    private fun <T> write(file: File, type: KSerializer<T>, value: T) {
        file.parentFile.mkdirs()
        val temp = File(file.path + ".tmp")
        FileOutputStream(temp).use {
            it.write(json.encodeToString(type, value).toByteArray())
            it.fd.sync()
        }
        Files.move(temp.toPath(), file.toPath(), REPLACE_EXISTING, ATOMIC_MOVE)
    }
}
