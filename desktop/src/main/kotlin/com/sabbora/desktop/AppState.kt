package com.sabbora.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import com.sabbora.core.doc.Background
import com.sabbora.core.doc.Bounds
import com.sabbora.core.doc.Edit
import com.sabbora.core.doc.NewPage
import com.sabbora.core.doc.Page
import com.sabbora.core.doc.PageSize
import com.sabbora.core.doc.Selection
import com.sabbora.core.doc.pictureStroke
import com.sabbora.core.doc.pictures
import com.sabbora.core.doc.resized
import com.sabbora.core.doc.size
import com.sabbora.core.net.Msg
import com.sabbora.core.net.NavKind
import com.sabbora.core.net.PORT
import com.sabbora.core.net.ServerHost
import com.sabbora.core.net.SplitTo
import com.sabbora.core.net.SyncServer
import com.sabbora.core.net.Thumb
import com.sabbora.desktop.store.Notebook
import com.sabbora.desktop.store.NotebookStore
import com.sabbora.desktop.store.PdfExport
import com.sabbora.desktop.ui.TextPicture
import com.sabbora.desktop.ui.packed
import com.sabbora.desktop.ui.thumbnail
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.io.encoding.Base64
import kotlin.math.abs

/** The tablet does not take longer messages, and has little memory. */
private const val LARGEST_PDF = 24 * 1024 * 1024

/** Page units for each pixel of a copied picture, when it is small: about as large as it was on the screen. */
private const val PIXEL = 1.26f

/** Copied words fill at most this much of what the tablet shows, and their letters are this high. */
private const val WORDS_WIDE = 0.8f
private const val WORDS_HIGH = 0.028f

/** About fifty pages. */
private const val LONGEST_TEXT = 100_000

/** Between a new picture and the one above it, and how far it moves aside where there is no room below. */
private const val GAP = 24f
private const val ASIDE = 40f

/** Everything the laptop app shows. Changed by the window and by the tablet's connection thread. */
class AppState(
    root: File,
    private val port: Int = PORT,
    private val reader: ProblemReader = MathHelper(Program.models),
) : ServerHost, Closeable {
    private val store = NotebookStore(root)
    private val lock = Any()
    private var server: SyncServer? = null
    val pictures = Pictures(File(root, "pictures"))
    private val imports = Imports(pictures.files)

    val pin: String = loadPin(File(root, "pin.txt"))

    var notebooks by mutableStateOf(emptyList<Notebook>())
        private set
    var notebook by mutableStateOf(store.list().firstOrNull() ?: store.create("كشكول جديد", Background.LINES))
        private set
    var pageIndex by mutableStateOf(notebook.pages.lastIndex)
        private set

    /** The page the window's buttons act on. */
    var main by mutableStateOf(OpenPage(store.load(notebook.id, notebook.pages[pageIndex])))
        private set

    /** A second page of the same notebook, shown below the first. */
    var beside by mutableStateOf<OpenPage?>(null)
        private set

    val page get() = main.page
    val canUndo get() = main.canUndo
    val canRedo get() = main.canRedo
    val live get() = main.live
    val laser get() = main.laser
    val view get() = main.view

    /** The laptop shows the same part of the page as the tablet. */
    var follow by mutableStateOf(true)
    var device by mutableStateOf<String?>(null)
        private set
    var wifi by mutableStateOf(false)
        private set
    var usb by mutableStateOf(Usb.NO_TABLET)

    /** Version code of the app on the tablet that is on the cable. 0 when it has none, null when that is not known. */
    var tabletApp by mutableStateOf<Int?>(null)

    /** A problem was selected on the tablet, and there is nothing here to read it with. */
    var onReaderMissing: () -> Unit = {}
    var notice by mutableStateOf<String?>(null)

    init {
        notebooks = store.list()
    }

    /** Port the server is on, for tests that ask for any free port. */
    val serverPort: Int get() = server?.localPort ?: 0

    fun startServer(openToNetwork: Boolean = false) {
        server?.close()
        try {
            server = SyncServer(port, pin, openToNetwork, this).also { it.start() }
            wifi = openToNetwork
        } catch (_: IOException) {
            notice = "البرنامج مفتوح في نافذة تانية. اقفلها وافتحه من جديد."
        }
    }

    fun addresses(): List<String> = NetworkInterface.getNetworkInterfaces().asSequence()
        .filter { it.isUp && !it.isLoopback && !it.isVirtual }
        .flatMap { it.inetAddresses.asSequence() }
        .filterIsInstance<Inet4Address>()
        .filter { it.isSiteLocalAddress }
        .map { it.hostAddress }
        .toList()

    // From the window

    fun open(book: Notebook) = moveAndTell { show(book, book.pages.lastIndex) }

    fun createNotebook(title: String) = moveAndTell { show(store.create(title, page.background), 0) }

    fun rename(title: String) = synchronized(lock) {
        notebook = store.rename(notebook, title)
        notebooks = store.list()
        server?.push(snapshot())
    }

    fun go(kind: NavKind) = moveAndTell { navigate(kind) }

    fun undo() = change { main.undo(newId()) }

    fun redo() = change { main.redo(newId()) }

    fun setBackground(background: Background) = change {
        Edit(newId(), page.id, background = background).takeIf(main::apply)
    }

    fun resize(size: PageSize) = change { resized(newId(), page, size)?.takeIf(main::apply) }

    /** Shows or hides a second page. */
    fun split(to: SplitTo, pageId: String? = null) = synchronized(lock) {
        val pages = notebook.pages
        val now = beside?.let { pages.indexOf(it.page.id) } ?: pageIndex
        when (to) {
            SplitTo.CLOSE -> closeBeside()
            SplitTo.OPEN -> if (beside == null) {
                if (pageIndex < pages.lastIndex) showBeside(pages[pageIndex + 1]) else newBeside()
            }
            SplitTo.NEXT -> (now + 1..pages.lastIndex).firstOrNull { it != pageIndex }?.let { showBeside(pages[it]) }
            SplitTo.PREVIOUS -> (now - 1 downTo 0).firstOrNull { it != pageIndex }?.let { showBeside(pages[it]) }
            SplitTo.NEW -> newBeside()
            SplitTo.PAGE -> if (pageId != null && pageId in pages && pageId != page.id) showBeside(pageId)
        }
        tellBeside()
    }

    /** Writes the pages with these ids, in this order. */
    fun exportPdf(out: File, pageIds: List<String> = notebook.pages) {
        val book = notebook
        PdfExport.write(pageIds.filter { it in book.pages }.asSequence().map { load(book, it) }, out, pictures.files::find)
    }

    /** Small pictures of every page of the open notebook, one by one. */
    fun thumbs(): Sequence<Pair<String, ImageBitmap>> {
        val book = notebook
        return book.pages.asSequence().map { it to thumbnail(load(book, it), pictures) }
    }

    /**
     * Puts images on the open page and adds the pages of PDF files after it. [at] is where on the
     * page the images were dropped. Takes a while, so it is not for the window's thread.
     */
    fun import(files: List<File>, at: Pair<Float, Float>? = null) {
        val failed = ArrayList<String>()
        for (file in files) {
            try {
                if (file.extension.equals("pdf", ignoreCase = true)) {
                    val pages = imports.pdf(file) { done, all -> notice = "بفتح ${file.name}: صفحة ${done + 1} من $all" }
                    insert(pages)
                } else {
                    val saved = imports.image(file)
                    synchronized(lock) { place(saved.id, saved.width.toFloat() / saved.height, at) }
                }
            } catch (_: IOException) {
                failed += file.name
            }
        }
        notice = if (failed.isEmpty()) null else "ما قدرتش أفتح ${failed.joinToString("، ")}. ينفع صورة أو PDF من غير كلمة سر."
    }

    /** Puts what was copied in another program on the open page. Takes a while, so it is not for the window's thread. */
    fun paste(copied: Copied?) {
        notice = try {
            when (copied) {
                null -> "مفيش صورة ولا كلام متاخدين كوبي. خد كوبي الأول، وبعدها الصق هنا."
                is Copied.Files -> return import(copied.files)
                is Copied.Picture -> {
                    val saved = imports.image(copied.image)
                    synchronized(lock) { place(saved.id, saved.width.toFloat() / saved.height, null, copied.image.width * PIXEL) }
                    null
                }
                is Copied.Text -> paste(copied.text)
            }
        } catch (_: IOException) {
            "ما قدرتش ألزقها. شوف لو مساحة اللابتوب خلصت."
        }
    }

    /** Returns what to tell about it. */
    private fun paste(text: String): String? {
        if (text.length > LONGEST_TEXT) return "الكلام طويل قوي. خد كوبي لجزء منه، أو احفظه PDF وضيفه."
        val seen = minOf(view?.width ?: page.width, page.width)
        val drawn = TextPicture.one(text, seen * WORDS_HIGH, seen * WORDS_WIDE)
        if (drawn.height <= page.height * 0.9f) {
            val picture = imports.image(drawn.image).id
            synchronized(lock) { put(picture, drawn.width, drawn.height, null) }
            return null
        }
        val pages = TextPicture.pages(text).map { NewPage(it.width, it.height, imports.image(it.image).id) }.toList()
        insert(pages)
        return "الكلام أطول من الصفحة، فاتحط في صفحات جديدة عددها ${pages.size}."
    }

    /** As large as fits well in what the tablet shows, and no wider than [widest]. */
    private fun place(picture: String, shape: Float, at: Pair<Float, Float>?, widest: Float = Float.MAX_VALUE) {
        val width = minOf(page.width * 0.6f, (view?.width ?: page.width) * 0.6f, widest)
        // Tall pictures are kept within sight too.
        val high = (width / shape).coerceAtMost((view?.height ?: page.width) * 0.8f)
        put(picture, high * shape, high, at)
    }

    /** In the middle of what the tablet shows, unless [at] says where. */
    private fun put(picture: String, wide: Float, high: Float, at: Pair<Float, Float>?) = change {
        val seen = view
        val x = at?.first ?: seen?.let { it.left + it.width / 2 } ?: (page.width / 2)
        // The beginning of something long is in sight.
        val y = at?.second ?: seen?.let { it.top + maxOf(it.height, high) / 2 } ?: (high / 2 + 60f)
        fun inside(v: Float, half: Float, size: Float) = if (2 * half >= size) size / 2 else v.coerceIn(half, size - half)
        val cx = inside(x, wide / 2, page.width)
        val cy = inside(y, high / 2, page.height)
        val taken = page.strokes.filter { it.picture != null }.map(Bounds::of)
        // Below the pictures that are there, as long as the tablet shows that place.
        var free = cy
        while (true) {
            val under = taken.filter { it.left < cx + wide / 2 && it.right > cx - wide / 2 && it.top < free + high / 2 && it.bottom > free - high / 2 }
            if (under.isEmpty()) break
            free = under.maxOf { it.bottom } + GAP + high / 2
        }
        val seenTo = seen?.let { it.top + it.height } ?: page.height
        val place = if (free <= seenTo && free + high / 2 <= page.height) cx to free else {
            // One that hides another completely looks as if nothing had come.
            val aside = List(20) { inside(x - it * ASIDE, wide / 2, page.width) to inside(y + it * ASIDE, high / 2, page.height) }
            aside.firstOrNull { (px, py) ->
                taken.none { abs((it.left + it.right) / 2 - px) < ASIDE / 2 && abs((it.top + it.bottom) / 2 - py) < ASIDE / 2 }
            } ?: aside.first()
        }
        Selection.addPicture(newId(), page, pictureStroke(newId(), picture, place.first, place.second, wide, high)).takeIf(main::apply)
    }

    private fun insert(pages: List<NewPage>) = moveAndTell {
        if (pages.isEmpty()) return@moveAndTell
        val first = pageIndex + 1
        show(store.addPages(notebook, first, pages), first)
    }

    private fun load(book: Notebook, pageId: String): Page = synchronized(lock) {
        listOfNotNull(main, beside).firstOrNull { it.page.id == pageId }?.page ?: store.load(book.id, pageId)
    }

    override fun close() {
        server?.close()
        reader.close()
        synchronized(lock) {
            fold(main)
            beside?.let(::fold)
        }
    }

    private fun moveAndTell(move: () -> Unit) = synchronized(lock) {
        move()
        server?.push(snapshot())
    }

    private fun change(make: () -> Edit?) = synchronized(lock) {
        val edit = make() ?: return@synchronized
        store.append(notebook.id, edit)
        server?.push(Msg.EditMsg(edit))
    }

    // From the tablet

    override fun snapshot() = synchronized(lock) { Msg.Snapshot(notebook.title, pageIndex, notebook.pages.size, page) }

    override fun applyEdit(edit: Edit) = synchronized(lock) {
        val open = shown(edit.pageId)
        if (open != null) {
            if (open.apply(edit)) store.append(notebook.id, edit)
        } else {
            // Written offline on a page the laptop has since left.
            store.owner(edit.pageId)?.let { store.append(it.id, edit) }
        }
        want(edit.add.mapNotNull { it.stroke.picture })
    }

    override fun live(live: Msg.Live) = synchronized(lock) { shown(live.pageId)?.live(live) ?: Unit }

    override fun liveEnd(strokeId: String) = synchronized(lock) {
        main.liveEnd(strokeId)
        beside?.liveEnd(strokeId) ?: Unit
    }

    override fun laser(laser: Msg.Laser) = synchronized(lock) { shown(laser.pageId)?.laser(laser) ?: Unit }

    /** It can be about a page the laptop has just left. */
    override fun view(view: Msg.View) = synchronized(lock) { shown(view.pageId)?.view(view) ?: Unit }

    override fun nav(kind: NavKind) = synchronized(lock) { navigate(kind) }

    override fun connection(device: String?) {
        this.device = device
        synchronized(lock) {
            main.forgetTablet()
            beside?.forgetTablet()
        }
    }

    override fun message(msg: Msg) {
        when (msg) {
            Msg.Ready -> synchronized(lock) {
                tellBeside()
                want(page.pictures + beside?.page?.pictures.orEmpty())
            }
            is Msg.Want -> pictures.files.pack(msg.id)?.let { server?.push(Msg.Picture(msg.id, it)) }
            is Msg.Picture -> if (pictures.files.unpack(msg.id, msg.data)) pictures.arrived()
            is Msg.Split -> split(msg.to, msg.pageId)
            is Msg.Insert -> {
                insert(msg.pages)
                want(msg.pages.map { it.picture })
            }
            // These take a while, and ink must keep coming in.
            Msg.AskThumbs -> thread { server?.push(Msg.Thumbs(thumbs().map { (id, image) -> Thumb(id, packed(image)) }.toList())) }
            is Msg.Export -> thread { server?.push(pdf(msg.pageIds)) }
            is Msg.Calculate -> thread { server?.push(problem(msg)) }
            else -> Unit
        }
    }

    private fun problem(asked: Msg.Calculate): Msg.Problem {
        if (!reader.present) {
            onReaderMissing()
            return Msg.Problem(asked.id, null)
        }
        val ids = asked.strokeIds.toHashSet()
        val strokes = synchronized(lock) { shown(asked.pageId)?.page?.strokes }.orEmpty().filter { it.id in ids }
        return try {
            reader.read(strokes).let { Msg.Problem(asked.id, it.lines, it.sure) }
        } catch (_: IOException) {
            Msg.Problem(asked.id, emptyList())
        }
    }

    private fun pdf(pageIds: List<String>): Msg.Pdf {
        val name = fileName(notebook.title)
        val file = File.createTempFile("sabbora", ".pdf")
        return try {
            exportPdf(file, pageIds)
            Msg.Pdf(name, if (file.length() <= LARGEST_PDF) Base64.encode(file.readBytes()) else null)
        } catch (_: IOException) {
            Msg.Pdf(name, null)
        } finally {
            file.delete()
        }
    }

    /** Asks the tablet for pictures that are only there. */
    private fun want(ids: List<String>) = pictures.files.missing(ids).forEach { server?.push(Msg.Want(it)) }

    // Holding the lock

    private fun navigate(kind: NavKind) = when (kind) {
        NavKind.NEXT -> if (pageIndex < notebook.pages.lastIndex) show(notebook, pageIndex + 1) else Unit
        NavKind.PREVIOUS -> if (pageIndex > 0) show(notebook, pageIndex - 1) else Unit
        NavKind.NEW -> show(store.addPage(notebook, pageIndex + 1, page.background, page.size), pageIndex + 1)
    }

    private fun show(book: Notebook, index: Int) {
        val left = page.id
        fold(main)
        val other = beside
        val target = book.pages[index]
        if (other != null && (book.id != notebook.id || other.page.id == target)) closeBeside()
        notebook = book
        pageIndex = index
        main = OpenPage(store.load(book.id, target))
        // Going to the page that was below brings the one from above down.
        if (other != null && other.page.id == target && left != target) showBeside(left)
        if (other !== beside) tellBeside()
        notebooks = store.list()
    }

    private fun shown(pageId: String): OpenPage? = if (pageId == page.id) main else beside?.takeIf { it.page.id == pageId }

    private fun showBeside(pageId: String) {
        closeBeside()
        beside = OpenPage(store.load(notebook.id, pageId))
    }

    private fun newBeside() {
        val like = beside?.page ?: page
        val at = notebook.pages.indexOf(like.id) + 1
        val keeps = page.id
        notebook = store.addPage(notebook, at, like.background, like.size)
        pageIndex = notebook.pages.indexOf(keeps)
        showBeside(notebook.pages[at])
        notebooks = store.list()
    }

    private fun closeBeside() {
        beside?.let(::fold)
        beside = null
    }

    private fun tellBeside() {
        val pages = notebook.pages
        server?.push(Msg.Beside(beside?.let { Msg.Snapshot(notebook.title, pages.indexOf(it.page.id), pages.size, it.page) }))
    }

    private fun fold(open: OpenPage) {
        store.compact(store.owner(open.page.id) ?: return, open.page)
    }

    /** The notebook's name as a file name. */
    fun fileName(title: String) = title.replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().ifEmpty { "سبورة" } + ".pdf"

    private fun newId() = UUID.randomUUID().toString()

    private fun loadPin(file: File): String {
        if (file.exists()) file.readText().trim().takeIf { it.length == 6 }?.let { return it }
        return "%06d".format(java.util.Locale.ROOT, SecureRandom().nextInt(1_000_000)).also(file::writeText)
    }
}
