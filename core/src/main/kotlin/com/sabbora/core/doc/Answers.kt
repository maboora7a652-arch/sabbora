package com.sabbora.core.doc

import com.sabbora.core.ink.InkPoint
import com.sabbora.core.ink.Stroke
import com.sabbora.core.ink.Tool

private const val SUPERSCRIPTS = "⁰¹²³⁴⁵⁶⁷⁸⁹⁻"
private const val SUBSCRIPTS = "₀₁₂₃₄₅₆₇₈₉"
private const val PLAIN = "0123456789−"

/** Small digits: how large, and how far above and below the line, in ems. */
private const val SMALL = 0.62f
private const val RAISED = 0.38f
private const val LOWERED = 0.16f

/** Between pieces of text, and for a space at the end of one, in ems. */
private const val APART = 0.05f
private const val SPACE = 0.28f

/** How many lines below a problem are tried for a free place. */
private const val TRIES = 8

/** Writes the calculator's answers on the page. */
object Answers {
    /** An answer starts with an equals sign, unless the problem it goes behind ends with one. */
    fun behind(lines: List<String>, answer: String): String =
        if (lines.lastOrNull()?.trimEnd()?.endsWith("=") == true) answer.removePrefix("=").trim() else answer

    /** [answer] beside the last line of [problem], or below it where there is no room. Null if there is nothing to draw. */
    fun beside(problem: List<Stroke>, answer: String, page: Page, letters: Letters, newId: () -> String): Stroke? {
        val ink = ProblemLines.ink(problem)
        val line = ProblemLines.split(ink).lastOrNull() ?: return null
        val letter = ProblemLines.letterHeight(line)
        val all = Bounds.of(ink)!!
        val last = Bounds.of(line)!!
        val pen = ink.first()
        val text = Text.of(answer, letters, letter.coerceIn(page.width / 100, page.width / 12), page.width * 0.96f) ?: return null
        val mine = problem.mapTo(HashSet()) { it.id }
        val others = page.strokes.filter { it.id !in mine && it.picture == null }.map { Bounds.of(it) }
        val right = last.right + 0.6f * letter to (last.top + last.bottom) / 2
        val below = List(TRIES) { all.left to all.bottom + (1.1f + 1.4f * it) * letter }
        val fits = { (x, middle): Pair<Float, Float> ->
            val box = text.box(x, middle)
            box.right <= page.width && box.bottom <= page.height && others.none { it.overlaps(box) }
        }
        val (x, middle) = (listOf(right) + below).firstOrNull(fits) ?: below.first()
        return text.stroke(
            x.coerceIn(0f, maxOf(0f, page.width - text.width)),
            middle.coerceAtMost(page.height - letter),
            pen.color, pen.width, newId(),
        )
    }

    /** [answer] with its middle here. [high] is the height of its digits. */
    fun at(x: Float, y: Float, answer: String, high: Float, color: Long, width: Float, page: Page, letters: Letters, newId: () -> String): Stroke? {
        val text = Text.of(answer, letters, high, page.width * 0.96f) ?: return null
        return text.stroke((x - text.width / 2).coerceIn(0f, maxOf(0f, page.width - text.width)), y, color, width, newId())
    }

    /** Text laid out from 0 to [width], with the middle of its digits at 0. */
    private class Text(private val outlines: List<List<Pair<Float, Float>>>, val width: Float) {
        private val top = outlines.minOf { o -> o.minOf { it.second } }
        private val bottom = outlines.maxOf { o -> o.maxOf { it.second } }

        fun box(x: Float, middle: Float) = Bounds(x, middle + top, x + width, middle + bottom)

        fun stroke(x: Float, middle: Float, color: Long, pen: Float, id: String): Stroke {
            val points = outlines.flatMapIndexed { k, outline ->
                outline.mapIndexed { n, p -> InkPoint(x + p.first, middle + p.second, 0, jump = n == 0 && k > 0) }
            }
            // As strong as clean words are.
            return Stroke(id, Tool.PEN, color or 0xFF000000L, pen * 0.25f, points, fill = true)
        }

        companion object {
            fun of(text: String, letters: Letters, high: Float, widest: Float): Text? {
                val digit = letters.outlines("0").flatten()
                if (digit.isEmpty()) return null
                val digitTop = digit.minOf { it.second }
                val digitHigh = digit.maxOf { it.second } - digitTop
                val out = ArrayList<List<Pair<Float, Float>>>()
                var x = 0f
                for ((piece, size, down) in pieces(text)) {
                    val drawn = letters.outlines(piece.trim()).filter { it.isNotEmpty() }
                    if (piece.startsWith(" ")) x += SPACE
                    if (drawn.isNotEmpty()) {
                        val left = drawn.minOf { o -> o.minOf { it.first } }
                        out += drawn.map { o -> o.map { x + (it.first - left) * size to it.second * size + down } }
                        x += (drawn.maxOf { o -> o.maxOf { it.first } } - left) * size + APART
                    }
                    if (piece.endsWith(" ")) x += SPACE
                }
                if (out.isEmpty()) return null
                val wide = x - APART
                val em = minOf(high / digitHigh, widest / wide)
                return Text(out.map { o -> o.map { it.first * em to (it.second - digitTop - digitHigh / 2) * em } }, wide * em)
            }

            /** Small digits are drawn from large ones: not every font has them. */
            private fun pieces(text: String): List<Triple<String, Float, Float>> {
                val out = ArrayList<Triple<StringBuilder, Float, Float>>()
                for (c in text) {
                    val up = SUPERSCRIPTS.indexOf(c)
                    val low = SUBSCRIPTS.indexOf(c)
                    val size = if (up >= 0 || low >= 0) SMALL else 1f
                    val down = if (up >= 0) -RAISED else if (low >= 0) LOWERED else 0f
                    val plain = if (up >= 0) PLAIN[up] else if (low >= 0) PLAIN[low] else c
                    if (out.isEmpty() || out.last().third != down) out += Triple(StringBuilder(), size, down)
                    out.last().first.append(plain)
                }
                return out.map { Triple(it.first.toString(), it.second, it.third) }
            }
        }
    }
}
