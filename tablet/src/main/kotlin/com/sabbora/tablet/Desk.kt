package com.sabbora.tablet

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.sabbora.core.doc.Edit
import com.sabbora.core.doc.EditKind
import com.sabbora.core.doc.NewPage
import com.sabbora.core.doc.Page
import com.sabbora.core.doc.pictures
import com.sabbora.core.ink.Stroke
import com.sabbora.core.net.ClientListener
import com.sabbora.core.net.Msg
import com.sabbora.core.net.NavKind
import com.sabbora.core.net.Outbox
import com.sabbora.core.net.Refusal
import com.sabbora.core.net.SplitTo
import com.sabbora.core.net.SyncClient
import com.sabbora.core.net.Thumb
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

enum class Mode { PEN, HIGHLIGHTER, ERASER, SHAPE, SELECT, LASER, MOVE }

/** The pages on screen, the tool in hand, and the link to the laptop. Main thread only. */
class Desk(private val context: Context, val prefs: Prefs) : ClientListener {
    private val main = Handler(Looper.getMainLooper())
    private val pageFile = File(context.filesDir, "page.json")
    val touches = TouchLog(context.filesDir)
    val pictures = Pictures(File(context.filesDir, "pictures"), { boards.flatMap { it.page?.pictures.orEmpty() } }) { onInk() }

    /** Paints full pages: one thread for the page, one for the strip or the page below. */
    val painter = Worker(2)
    private val outboxFile = File(context.filesDir, "outbox.txt")

    /** The link, once what was written last time has been read. Without it there is no page either, so nothing can be written. */
    @Volatile
    private var client: SyncClient? = null
    private var closed = false

    /** Whether the last page is still being read. */
    val opening get() = client == null

    /** The page that the bar's page buttons turn. */
    val open = Board(this)

    /** The page below it. Empty while only one page is shown. */
    val beside = Board(this)
    val split get() = beside.page != null
    private val boards = listOf(open, beside)
    val neat = NeatWriter(context, this)

    /** The page that undo, colours and the rest work on: the one touched last. */
    var active = open
        set(value) {
            if (field === value) return
            field.letGo()
            field = value
            onChange()
        }

    var mode = Mode.PEN
        set(value) {
            boards.forEach(Board::letGo)
            if (value != Mode.ERASER) beforeEraser = value
            placing = null
            field = value
        }
    private var beforeEraser = Mode.PEN

    /** The tool to go back to once something new is in its place. */
    private var placing: Mode? = null

    var penColor = 0x1B2A6BL
        private set
    private var highlightColor = 0xE0A100L

    /** 0xRRGGBB. The highlighter keeps its own. With strokes selected, setting it recolours them. */
    var color: Long
        get() = if (mode == Mode.HIGHLIGHTER) highlightColor else penColor
        set(value) {
            boards.forEach(Board::finishStroke)
            if (active.picked.strokes.isNotEmpty()) active.picked.recolor(value)
            if (mode == Mode.HIGHLIGHTER) highlightColor = value else penColor = value
        }
    var width = 4.5f
        set(value) {
            boards.forEach(Board::finishStroke)
            field = value
        }

    var online = false
        private set

    /** Only the picture changed. Runs on every frame while writing, so it must stay cheap. */
    var onInk: () -> Unit = {}

    /** A page, its history or the link changed. */
    var onChange: () -> Unit = {}
    var onRefused: (Refusal) -> Unit = {}

    /** A stroke was finished, for moving the writing strip along. */
    var onStroke: (Board, Stroke) -> Unit = { _, _ -> }

    /** Something new is waiting to be moved to its place. Says how. */
    var onPlacing: (Int) -> Unit = {}

    /** Something was done without a button, so say what. */
    var onQuick: (Int) -> Unit = {}
    var onThumbs: (List<Thumb>) -> Unit = {}
    var onPdf: (Msg.Pdf) -> Unit = {}
    var onProblem: (Msg.Problem) -> Unit = {}

    /** Reads what was written last time, which can take seconds, and then looks for the laptop. */
    fun start() = disk.execute {
        // First, so that nobody else has the link or changes the files.
        endOldCopies(context.packageName)
        val page = loadPage()
        val outbox = Outbox(outboxFile)
        onMain {
            if (closed) return@onMain
            client = SyncClient(Build.MODEL, outbox, this)
            page?.let { open.reopen(it, outbox.all()) }
            connect()
            onChange()
        }
    }

    fun connect() {
        val client = client ?: return
        if (prefs.wifi) client.connect(prefs.address, prefs.port, prefs.pin) else client.connect("127.0.0.1", prefs.port, null)
    }

    fun close() {
        save()
        closed = true
        neat.close()
        client?.close()
        pictures.close()
        painter.close()
    }

    /** Finishes what is being written and keeps the page. */
    fun save() {
        boards.forEach(Board::finishStroke)
        keep()
    }

    private var kept: Page? = null

    /** So the page is still here if the app is opened away from the laptop. */
    private fun keep() {
        val page = open.page ?: return
        if (page === kept) return
        kept = page
        disk.execute {
            try {
                // In one step, so that a page is never left half written.
                val new = File(pageFile.path + ".new")
                new.writeText(json.encodeToString(Page.serializer(), page))
                new.renameTo(pageFile)
            } catch (_: IOException) {
                // The disk is full. The laptop has the page, and the outbox has the rest.
            }
        }
    }

    /** Two fingers tapped the glass. */
    fun quickUndo() {
        if (!active.canUndo) return
        active.undo()
        onQuick(R.string.undo)
    }

    /** Three fingers tapped the glass. The same again brings the tool back. */
    fun toggleEraser() {
        mode = if (mode == Mode.ERASER) beforeEraser else Mode.ERASER
        onChange()
        onQuick(if (mode == Mode.ERASER) R.string.eraser else R.string.tool_back)
    }

    /** Settings that shape the ink take effect from the next stroke. */
    fun settingsChanged() = boards.forEach(Board::settingsChanged)

    fun send(edit: Edit) {
        client?.submit(edit)
    }

    fun tell(msg: Msg) {
        client?.tell(msg)
    }

    /** [handwriting]: straight from the pen, not a shape. */
    fun written(board: Board, stroke: Stroke, handwriting: Boolean) {
        if (handwriting) neat.written(board, stroke)
        onStroke(board, stroke)
    }

    // The laptop keeps the pages, so these return false when it is not there.

    fun go(kind: NavKind) = ask(Msg.Nav(kind))

    fun split(to: SplitTo, pageId: String? = null): Boolean {
        if (ask(Msg.Split(to, pageId))) return true
        if (to != SplitTo.CLOSE) return false
        closeBeside()
        onChange()
        return true
    }

    private fun closeBeside() {
        beside.close()
        active = open
    }

    fun askThumbs() = ask(Msg.AskThumbs)

    fun export(pageIds: List<String>) = ask(Msg.Export(pageIds))

    fun insert(pages: List<NewPage>) = ask(Msg.Insert(pages))

    fun read(problem: Msg.Calculate) = ask(problem)

    private fun ask(msg: Msg): Boolean {
        if (!online) return false
        boards.forEach(Board::finishStroke)
        tell(msg)
        return true
    }

    /** Lets something new be moved and resized, then goes back to the tool that was in hand. [how] tells what to do. */
    fun place(board: Board, new: Stroke, how: Int) {
        val before = placing ?: mode
        active = board
        mode = Mode.SELECT
        placing = before
        board.picked.choose(new)
        onChange()
        onPlacing(how)
    }

    /** Nothing is selected any more. If that was something new, there is nothing left to place. */
    fun dropped() {
        val before = placing ?: return
        mode = before
        onChange()
    }

    /** The selected things are where they should be. */
    fun placed() {
        active.picked.clear()
        placing?.let { mode = it }
        onChange()
    }

    // The laptop, from background threads

    override fun status(online: Boolean) = onMain {
        this.online = online
        // From here on, what the laptop does not have yet is in the outbox.
        if (online) boards.forEach { it.page?.let { page -> want(page.pictures) } } else keep()
        onChange()
    }

    override fun snapshot(snapshot: Msg.Snapshot, pending: List<Edit>) = onMain {
        open.show(snapshot, pending + pending())
        beside.pageCount = snapshot.count
        want(snapshot.page.pictures)
        onChange()
    }

    override fun remoteEdit(edit: Edit) = onMain {
        val board = boards.firstOrNull { it.page?.id == edit.pageId } ?: return@onMain
        board.follow(edit)
        want(edit.add.mapNotNull { it.stroke.picture })
        val new = edit.add.singleOrNull()?.stroke
        // Not while something is being written.
        val busy = boards.any { it.live != null }
        if (new?.picture != null && edit.kind == EditKind.DO && edit.remove.isEmpty() && !busy) place(board, new, R.string.place_picture)
        onChange()
    }

    override fun message(msg: Msg) {
        when (msg) {
            is Msg.Want -> client?.tell { pictures.files.pack(msg.id)?.let { Msg.Picture(msg.id, it) } }
            is Msg.Picture -> if (pictures.files.unpack(msg.id, msg.data)) onMain { pictures.arrived() }
            is Msg.Beside -> {
                val pending = pending()
                onMain {
                    val page = msg.page
                    if (page == null) {
                        closeBeside()
                    } else {
                        beside.show(page, pending + pending())
                        open.pageCount = page.count
                        want(page.page.pictures)
                    }
                    onChange()
                }
            }
            is Msg.Thumbs -> onMain { onThumbs(msg.pages) }
            is Msg.Pdf -> onMain { onPdf(msg) }
            is Msg.Problem -> onMain { onProblem(msg) }
            else -> Unit
        }
    }

    override fun refused(reason: Refusal) = onMain { onRefused(reason) }

    /** Asks the laptop for pictures that are not here yet, and drops those of pages that are gone. */
    private fun want(ids: List<String>) {
        pictures.tidy()
        pictures.files.missing(ids).forEach { tell(Msg.Want(it)) }
    }

    private fun pending() = client?.pending().orEmpty()

    private fun onMain(action: () -> Unit) {
        main.post(action)
    }

    private fun loadPage(): Page? =
        if (pageFile.exists()) runCatching { json.decodeFromString(Page.serializer(), pageFile.readText()) }.getOrNull() else null

    private companion object {
        val json = Json { ignoreUnknownKeys = true }

        /** Shared by all desks, so that one that opens reads what the one before it has finished writing. */
        val disk = Executors.newSingleThreadExecutor()
    }
}
