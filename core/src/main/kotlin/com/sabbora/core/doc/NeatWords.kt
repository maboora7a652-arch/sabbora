package com.sabbora.core.doc

import com.sabbora.core.ink.InkPoint
import com.sabbora.core.ink.Stroke
import com.sabbora.core.ink.Tool
import kotlin.math.abs
import kotlin.math.hypot

private const val SMALLEST_MM = 2f
private const val LARGEST_MM = 30f

/** How much of a line's height a stroke must have to count as more than a dot or a comma. */
private const val MORE_THAN_A_DOT = 0.3f

/** How far letters may be squeezed or widened to fill the place of a word. */
private const val NARROWEST = 0.75f
private const val WIDEST = 1.3f

/** Writing more than this many times as wide as its reading was not read right. */
private const val MISREAD = 2f

/** The least space between two words, in ems. */
private const val WORD_GAP = 0.22f

/** The outlines of [text] in some font, 1 unit per em, on a baseline at y = 0 with y running down. */
fun interface Letters {
    fun outlines(text: String): List<List<Pair<Float, Float>>>
}

/** Puts clean letters in the place of handwriting that has been read. */
object NeatWords {
    /** The size and baseline of a line of clean words, so the next words can match it. */
    data class Line(val em: Float, val baseline: Float)

    class Result(val strokes: List<Stroke>, val line: Line)

    /** Splits ink into lines of writing, in the order it was written. */
    fun lines(strokes: List<Stroke>): List<List<Stroke>> {
        val lines = ArrayList<ArrayList<Stroke>>()
        var box: Bounds? = null
        for (stroke in strokes) {
            val b = Bounds.of(stroke)
            val line = box
            val high = line?.let { it.bottom - it.top } ?: 0f
            val apart = line != null && b.bottom - b.top > MORE_THAN_A_DOT * high &&
                (b.top > line.bottom - 0.15f * high || b.bottom < line.top + 0.15f * high)
            if (line == null || apart) {
                lines += arrayListOf(stroke)
                box = b
            } else {
                lines.last() += stroke
                box = line.plus(b)
            }
        }
        return lines
    }

    /** False for what is surely no word: a formula, a lone line, a drawing. */
    fun mayBeWords(line: List<Stroke>, unitsPerMm: Float): Boolean {
        val box = Bounds.of(line) ?: return false
        val high = box.bottom - box.top
        if (high / unitsPerMm !in SMALLEST_MM..LARGEST_MM) return false
        if (line.size == 1 && straight(line[0])) return false
        val flat = line.filter { flat(it) }.map { Bounds.of(it) }
        // A fraction bar, or a line under a word.
        if (flat.any { it.right - it.left > 2 * high }) return false
        return flat.indices.none { i -> (0 until i).any { j -> equalsSign(flat[i], flat[j], line) } }
    }

    /** Only letters, digits and plain punctuation. Anything else is a formula or a drawing that was read as text. */
    fun isWords(text: String): Boolean = text.any { it.isLetterOrDigit() } && text.all(::plain) &&
        // A capital right after a small letter or a digit, as in gQH, comes from a formula.
        text.zipWithNext().none { (a, b) -> b.isUpperCase() && (a.isLowerCase() || a.isDigit()) }

    private fun plain(c: Char) = c.isLetterOrDigit() || c.isWhitespace() || c in ".,'\"!?:;()-،؛؟" || Character.getType(c) == Character.NON_SPACING_MARK.toInt()

    /**
     * Clean strokes for [text] where [ink] was written, one per word, or null if there is nothing to
     * draw or the text is far too short for the ink. Words keep their places and widths; [before] is the line written last, if any.
     */
    fun place(ink: List<Stroke>, text: String, letters: Letters, before: Line?, newId: () -> String): Result? {
        val rtl = text.firstOrNull { it.isLetter() }?.let { Character.getDirectionality(it) } in
            listOf(Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC)
        val words = text.trim().split(Regex("\\s+"))
        val places = split(ink, words.size, rtl)
        // Fewer groups of ink than words: the text goes in as a whole.
        val parts = if (places.size == words.size) words else listOf(text.trim())
        val drawn = parts.map { letters.outlines(it) }
        if (drawn.any { it.isEmpty() }) return null
        val boxes = drawn.map { box(it) }
        val inks = if (places.size == words.size) places else listOf(places.reduce(Bounds::plus))

        var em = middle(inks.indices.map { (inks[it].bottom - inks[it].top) / (boxes[it].bottom - boxes[it].top) })
        var baseline = middle(inks.indices.map { inks[it].bottom - boxes[it].bottom * em })
        if (before != null && abs(baseline - before.baseline) < 0.35f * before.em && em / before.em in 0.65f..1.5f) {
            em = before.em
            baseline = before.baseline
        }
        val asRead = boxes.map { (it.right - it.left) * em }.sum()
        if (inks.map { it.right - it.left }.sum() > MISREAD * asRead) return null
        // Words that are still too wide when squeezed make the whole line smaller, or they would run into the next.
        for (i in 0 until inks.lastIndex) {
            val room = if (rtl) inks[i].right - inks[i + 1].right else inks[i + 1].left - inks[i].left
            em = minOf(em, room / ((boxes[i].right - boxes[i].left) * NARROWEST + WORD_GAP))
        }
        val pen = ink.first()
        val strokes = drawn.indices.map { i ->
            val b = boxes[i]
            val stretch = ((inks[i].right - inks[i].left) / ((b.right - b.left) * em)).coerceIn(NARROWEST, WIDEST)
            val across = em * stretch
            val x = if (rtl) inks[i].right - b.right * across else inks[i].left - b.left * across
            val points = drawn[i].flatMapIndexed { k, outline ->
                outline.mapIndexed { n, p -> InkPoint(x + p.first * across, baseline + p.second * em, 0, jump = n == 0 && k > 0) }
            }
            // A little of the pen's thickness makes letters as strong as the ink around them.
            Stroke(newId(), Tool.PEN, pen.color, pen.width * 0.25f, points, fill = true)
        }
        return Result(strokes, Line(em, baseline))
    }

    /** Boxes of [count] words in reading order: the ink parts at its widest gaps. */
    private fun split(ink: List<Stroke>, count: Int, rtl: Boolean): List<Bounds> {
        val groups = ArrayList<Bounds>()
        for (b in ink.map { Bounds.of(it) }.sortedBy { it.left }) {
            val last = groups.lastOrNull()
            if (last != null && b.left <= last.right) groups[groups.lastIndex] = last.plus(b) else groups += b
        }
        while (groups.size > count) {
            val i = (1 until groups.size).minByOrNull { groups[it].left - groups[it - 1].right }!!
            groups[i - 1] = groups[i - 1].plus(groups[i])
            groups.removeAt(i)
        }
        return if (rtl) groups.reversed() else groups
    }

    private fun box(outlines: List<List<Pair<Float, Float>>>): Bounds {
        val all = outlines.flatten()
        return Bounds(all.minOf { it.first }, all.minOf { it.second }, all.maxOf { it.first }, all.maxOf { it.second })
    }

    private fun middle(values: List<Float>) = values.sorted()[values.size / 2]

    private fun flat(s: Stroke): Boolean {
        val b = Bounds.of(s)
        return b.right - b.left > 3 * (b.bottom - b.top - 1.3f * s.width).coerceAtLeast(0f) && b.right - b.left > 2 * s.width
    }

    private fun straight(s: Stroke): Boolean {
        val a = s.points.first()
        val b = s.points.last()
        val length = hypot(b.x - a.x, b.y - a.y)
        return length > 0 && s.points.all { abs((b.x - a.x) * (it.y - a.y) - (b.y - a.y) * (it.x - a.x)) / length < 0.08f * length }
    }

    /** Two flat strokes of one length, one above the other, with nothing else there. */
    private fun equalsSign(a: Bounds, b: Bounds, line: List<Stroke>): Boolean {
        val wide = maxOf(a.right - a.left, b.right - b.left)
        val shared = minOf(a.right, b.right) - maxOf(a.left, b.left)
        val gap = maxOf(a.top, b.top) - minOf(a.bottom, b.bottom)
        if (shared < 0.6f * wide || gap > wide) return false
        val both = a.plus(b)
        // The bars of an E or an F have a stroke that joins them.
        return line.none { s -> Bounds.of(s).let { it != a && it != b && it.overlaps(both) } }
    }
}
