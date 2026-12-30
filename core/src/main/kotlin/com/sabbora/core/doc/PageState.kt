package com.sabbora.core.doc

import com.sabbora.core.ink.Stroke

private const val HISTORY = 200

/**
 * A page plus its undo history. The laptop and the tablet each keep one and feed both the
 * same edits. Repeating an edit changes nothing, so resending after a dropped link is safe.
 */
class PageState(page: Page) {
    var page: Page = page
        private set

    private val undo = ArrayDeque<Edit>()
    private val redo = ArrayDeque<Edit>()
    private val seen = HashSet<String>()

    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()

    /** Returns whether the page changed. */
    fun apply(edit: Edit): Boolean {
        if (edit.pageId != page.id || !seen.add(edit.id)) return false
        val inverse = perform(edit) ?: return false
        when (edit.kind) {
            EditKind.DO -> {
                push(undo, inverse)
                redo.clear()
            }
            EditKind.UNDO -> {
                undo.removeLastOrNull()
                push(redo, inverse)
            }
            EditKind.REDO -> {
                redo.removeLastOrNull()
                push(undo, inverse)
            }
        }
        return true
    }

    /** Applies the undo and returns the edit to send to the other side. */
    fun undo(newId: String): Edit? = step(undo, newId, EditKind.UNDO)

    fun redo(newId: String): Edit? = step(redo, newId, EditKind.REDO)

    private fun step(from: ArrayDeque<Edit>, newId: String, kind: EditKind): Edit? {
        val edit = from.lastOrNull()?.copy(id = newId, kind = kind) ?: return null
        if (!apply(edit)) from.removeLastOrNull()
        return edit
    }

    /** Changes the page and returns the edit that reverts it, or null if nothing changed. */
    private fun perform(edit: Edit): Edit? {
        val gone = edit.remove.toHashSet()
        val removed = page.strokes.mapIndexedNotNull { i, s -> if (s.id in gone) PlacedStroke(i, s) else null }
        val strokes = page.strokes.filterTo(ArrayList()) { it.id !in gone }
        val present = strokes.mapTo(HashSet()) { it.id }
        val added = edit.add.filter { present.add(it.stroke.id) }
        for (p in added) strokes.add(p.index.coerceIn(0, strokes.size), p.stroke)
        val background = edit.background?.takeIf { it != page.background }
        val size = edit.size?.takeIf { it != page.size }
        if (removed.isEmpty() && added.isEmpty() && background == null && size == null) return null

        val inverse = Edit(
            id = "",
            pageId = page.id,
            remove = added.map { it.stroke.id },
            add = removed,
            background = background?.let { page.background },
            size = size?.let { page.size },
            shiftX = if (size == null) 0f else -edit.shiftX,
        )
        page = page.copy(
            width = size?.width ?: page.width,
            height = size?.height ?: page.height,
            strokes = if (size == null || edit.shiftX == 0f) strokes else strokes.map { it.shifted(edit.shiftX) },
            background = background ?: page.background,
            backdrop = if (size == null || edit.shiftX == 0f) page.backdrop else page.backdrop?.let { it.copy(x = it.x + edit.shiftX) },
        )
        return inverse
    }

    private fun Stroke.shifted(dx: Float) = copy(points = points.map { it.copy(x = it.x + dx) })

    private fun push(to: ArrayDeque<Edit>, edit: Edit) {
        to.addLast(edit)
        if (to.size > HISTORY) to.removeFirst()
    }
}
