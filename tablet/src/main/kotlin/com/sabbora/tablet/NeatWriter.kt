package com.sabbora.tablet

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.sabbora.core.doc.NeatWords
import com.sabbora.core.doc.Selection
import com.sabbora.core.ink.Stroke

/** Writing is read once the pen has been away for this long. */
private const val PAUSE_MS = 900L
private const val CHECK_MS = 60L
private const val CHOICES = 4

/** Help for a pen that writes badly: what language it writes, or no help. */
enum class WeakPen(val language: String?) { OFF(null), ENGLISH("en-US"), ARABIC("ar") }

/**
 * With a weak pen, reads what was written and puts clean letters in its place. What is not surely
 * words stays as it was written, and so does everything when the setting is off.
 */
class NeatWriter(context: Context, private val desk: Desk) {
    private class Done(val board: Board, val ink: List<Stroke>, val clean: List<Stroke>, val before: NeatWords.Line?, val readings: List<String>)

    private val main = Handler(Looper.getMainLooper())
    private val reader = makeReader(context)
    private val letters by lazy { FontLetters() }
    private val fresh = ArrayList<Stroke>()
    private var freshOn: Board? = null
    private var freshPage: String? = null
    private var line: NeatWords.Line? = null
    private var last: Done? = null
    private val read: Runnable = Runnable { if (freshOn?.live != null) readLater(CHECK_MS) else readFresh() }

    /** When the pen last touched or left the glass. A stroke is finished a little later than that. */
    private var penAt = 0L

    /** Other readings of the words written last. The first is the one on the page. */
    val choices: List<String> get() = last?.readings.orEmpty()
    var onChoices: () -> Unit = {}

    /** Gets the reader ready. The first time a language is used it is downloaded. */
    fun prepare(done: (Boolean) -> Unit) {
        forget()
        desk.prefs.weakPen.language?.let { reader.prepare(it, done) }
    }

    fun written(board: Board, stroke: Stroke) {
        if (desk.prefs.weakPen == WeakPen.OFF || desk.mode != Mode.PEN) return
        if (freshOn !== board || freshPage != board.page?.id) {
            readFresh()
            freshOn = board
            freshPage = board.page?.id
            line = null
        }
        fresh += stroke
        readLater()
    }

    /** Whoever writes on is content with the last word, and the readings must not cover the next one. */
    fun penDown() {
        dismiss()
        penChanged()
    }

    /** The pen touched or left the page, so the word may go on. */
    fun penChanged() {
        penAt = SystemClock.uptimeMillis()
        if (fresh.isNotEmpty()) readLater()
    }

    private fun readLater(atLeast: Long = 0) {
        main.removeCallbacks(read)
        main.postDelayed(read, maxOf(penAt + PAUSE_MS - SystemClock.uptimeMillis(), atLeast))
    }

    private fun readFresh() {
        main.removeCallbacks(read)
        val board = freshOn ?: return
        val here = board.page?.strokes.orEmpty().mapTo(HashSet()) { it.id }
        val ink = fresh.filter { it.id in here }
        fresh.clear()
        val language = desk.prefs.weakPen.language ?: return
        for (words in NeatWords.lines(ink)) {
            if (!NeatWords.mayBeWords(words, board.unitsPerMm)) continue
            reader.read(words, language) { readings -> replace(board, words, readings) }
        }
    }

    private fun replace(board: Board, ink: List<Stroke>, readings: List<String>) {
        val text = readings.firstOrNull() ?: return
        if (!NeatWords.isWords(text)) return
        val before = line
        val neat = NeatWords.place(ink, text, letters, before, board::newId) ?: return
        if (!swap(board, ink, neat.strokes)) return
        line = neat.line
        val fitting = readings.filter { NeatWords.isWords(it) && NeatWords.place(ink, it, letters, before, board::newId) != null }
        last = Done(board, ink, neat.strokes, before, fitting.take(CHOICES))
        onChoices()
    }

    /** Puts another reading on the page, or with null the handwriting itself. */
    fun choose(reading: String?) {
        val done = last ?: return
        val neat = reading?.let { NeatWords.place(done.ink, it, letters, done.before, done.board::newId) }
        // The same ink again needs new ids, because the page has seen these come and go.
        val new = neat?.strokes ?: done.ink.map { it.copy(id = done.board.newId()) }
        last = null
        if (swap(done.board, done.clean, new) && reading != null && neat != null) {
            line = neat.line
            last = Done(done.board, done.ink, neat.strokes, done.before, listOf(reading) + (done.readings - reading))
        }
        onChoices()
    }

    /** Drops what is waiting to be read, and the choices. */
    private fun forget() {
        main.removeCallbacks(read)
        fresh.clear()
        line = null
        dismiss()
    }

    /** Takes the choices away and leaves the page as it is. */
    fun dismiss() {
        if (last == null) return
        last = null
        onChoices()
    }

    /** The words on offer may have been erased or undone. */
    fun check() {
        val done = last ?: return
        val here = done.board.page?.strokes.orEmpty().mapTo(HashSet()) { it.id }
        if (done.clean.any { it.id !in here }) dismiss()
    }

    fun close() {
        main.removeCallbacks(read)
        reader.close()
    }

    /** One edit, so a single undo brings the handwriting back. False if some of [old] is gone. */
    private fun swap(board: Board, old: List<Stroke>, new: List<Stroke>): Boolean {
        val page = board.page ?: return false
        val ids = old.mapTo(HashSet()) { it.id }
        if (page.strokes.count { it.id in ids } != ids.size) return false
        var put = false
        board.submit(Selection.rewrite(board.newId(), page) { s ->
            when {
                s.id !in ids -> null
                put -> emptyList()
                else -> new.also { put = true }
            }
        })
        return true
    }

    companion object {
        /** Tests put a reader here that needs no download. */
        var makeReader: (Context) -> InkReader = { GoogleReader(it.applicationContext) }
    }
}
