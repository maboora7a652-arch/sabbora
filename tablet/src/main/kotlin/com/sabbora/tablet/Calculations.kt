package com.sabbora.tablet

import android.app.Activity
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Messenger
import com.sabbora.core.doc.Answers
import com.sabbora.core.doc.Bounds
import com.sabbora.core.ink.Stroke
import com.sabbora.core.net.Msg

/** The laptop reads a line in a second or two, and a page of them in half a minute. */
private const val PATIENCE_MS = 60_000L

/**
 * The page's side of the calculator. [CalculatorActivity] is a program of its own, so that the browser it
 * needs takes nothing from the pen. Main thread only.
 */
class Calculations(private val activity: Activity, private val desk: Desk, private val prefs: Prefs) {
    /** A problem on the page that is being worked out. */
    private class Asked(val id: String, val board: Board, val pageId: String, val ink: List<Stroke>) {
        var lines: List<String> = emptyList()
    }

    private val main = Handler(Looper.getMainLooper())
    private val ears = Messenger(Handler(Looper.getMainLooper()) { hear(it); true })
    private val letters by lazy { FontLetters() }
    private var asked: Asked? = null
    private val giveUp = Runnable { explain(R.string.calculate_no_answer) }

    /** Opens the calculator, or closes it if it is open. */
    fun toggle() {
        asked = null
        show { putExtra(CalculatorActivity.LEFT, prefs.rightHanded) }
    }

    /** Has the selected writing read and worked out. False without the laptop, which does the reading. */
    fun calculate(): Boolean {
        val board = desk.active
        val pageId = board.page?.id ?: return true
        val ink = board.picked.strokes
        val id = board.newId()
        if (!desk.read(Msg.Calculate(id, pageId, ink.map { it.id }))) return false
        asked = Asked(id, board, pageId, ink)
        // Opened now, so that it is there when the laptop has read the problem.
        val box = Bounds.of(ink)
        show {
            putExtra(CalculatorActivity.NOTE, R.string.calculate_reading)
            // Where it does not cover the problem.
            putExtra(CalculatorActivity.LEFT, box != null && (board.across((box.left + box.right) / 2) ?: 0f) > 0.5f)
        }
        main.removeCallbacks(giveUp)
        main.postDelayed(giveUp, PATIENCE_MS)
        return true
    }

    /** The laptop has read a problem. */
    fun read(problem: Msg.Problem) {
        val asked = asked?.takeIf { it.id == problem.id } ?: return
        main.removeCallbacks(giveUp)
        val lines = problem.lines ?: return explain(R.string.calculate_no_reader)
        if (lines.all { it.isBlank() }) return explain(R.string.calculate_not_read)
        asked.lines = lines
        show {
            putExtra(CalculatorActivity.LINES, lines.toTypedArray())
            putExtra(CalculatorActivity.SURE, problem.sure)
        }
    }

    /** The link is gone, and with it the answer that was on its way. */
    fun offline() {
        if (asked?.lines?.isEmpty() == true) explain(R.string.calculate_no_answer)
    }

    fun close() = main.removeCallbacks(giveUp)

    private fun explain(note: Int) {
        // The calculator was closed in the meantime.
        if (asked == null) return
        main.removeCallbacks(giveUp)
        asked = null
        show { putExtra(CalculatorActivity.NOTE, note) }
    }

    private fun show(fill: Intent.() -> Unit) =
        activity.startActivity(Intent(activity, CalculatorActivity::class.java).putExtra(CalculatorActivity.PAGE, ears).apply(fill))

    private fun hear(message: Message) {
        when (message.what) {
            CalculatorActivity.WRITE -> message.data.getString(CalculatorActivity.ANSWER)?.let(::write)
            CalculatorActivity.CLOSED -> {
                asked = null
                main.removeCallbacks(giveUp)
            }
        }
    }

    /** Beside its problem, or in the middle of the screen, ready to be moved. */
    private fun write(answer: String) {
        val asked = asked
        val board = asked?.board ?: desk.active
        board.finishStroke()
        val page = board.page ?: return
        val ink = page.strokes.filter { s -> asked?.ink.orEmpty().any { it.id == s.id } }
        if (asked != null && asked.pageId == page.id && ink.isNotEmpty()) {
            val text = Answers.behind(asked.lines, answer)
            board.add(Answers.beside(ink, text, page, letters, board::newId) ?: return)
            board.picked.clear()
        } else {
            val seen = board.seen ?: return
            val high = minOf(seen.width, seen.height) * 0.05f
            val x = (seen.left + seen.width / 2).coerceIn(0f, page.width)
            val y = (seen.top + seen.height / 2).coerceIn(high, page.height - high)
            val stroke = Answers.at(x, y, answer, high, desk.penColor, desk.width, page, letters, board::newId) ?: return
            board.add(stroke)
            desk.place(board, stroke, R.string.place_answer)
        }
    }
}
