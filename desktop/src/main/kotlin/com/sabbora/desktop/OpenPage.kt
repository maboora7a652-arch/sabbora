package com.sabbora.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sabbora.core.doc.Edit
import com.sabbora.core.doc.Page
import com.sabbora.core.doc.PageState
import com.sabbora.core.ink.Stroke
import com.sabbora.core.net.Msg

/** A page on screen with what the tablet is doing on it right now. Changed only while [AppState] holds its lock. */
class OpenPage(saved: Page) {
    private val state = PageState(saved)

    var page by mutableStateOf(saved)
        private set
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set
    var live by mutableStateOf<Stroke?>(null)
        private set
    var laser by mutableStateOf<Msg.Laser?>(null)
        private set

    /** What the tablet shows of this page, once it has said so. */
    var view by mutableStateOf<Msg.View?>(null)
        private set

    /** Returns whether the page changed. */
    fun apply(edit: Edit): Boolean {
        val changed = state.apply(edit)
        if (edit.add.any { it.stroke.id == live?.id }) live = null
        refresh()
        return changed
    }

    fun undo(newId: String): Edit? = state.undo(newId).also { refresh() }

    fun redo(newId: String): Edit? = state.redo(newId).also { refresh() }

    fun live(msg: Msg.Live) {
        val before = live?.takeIf { it.id == msg.strokeId }?.points.orEmpty()
        live = Stroke(msg.strokeId, msg.tool, msg.color, msg.width, before.take(msg.from) + msg.points)
    }

    fun liveEnd(strokeId: String) {
        if (live?.id == strokeId) live = null
    }

    fun laser(msg: Msg.Laser) {
        laser = msg.takeIf { it.on }
    }

    fun view(msg: Msg.View) {
        if (msg.width > 0 && msg.height > 0) view = msg
    }

    /** The tablet came or went. */
    fun forgetTablet() {
        live = null
        laser = null
        view = null
    }

    private fun refresh() {
        page = state.page
        canUndo = state.canUndo
        canRedo = state.canRedo
    }
}
