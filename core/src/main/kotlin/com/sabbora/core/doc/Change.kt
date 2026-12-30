package com.sabbora.core.doc

import com.sabbora.core.ink.Stroke
import java.util.IdentityHashMap

/** With more places than this, one box around all of them is painted instead. */
private const val MOST_PLACES = 12

/**
 * What happened to a page's strokes between two pictures of it, so that only those places have to be
 * painted again. A stroke never changes, so the same stroke is the same object.
 */
class Change private constructor(val gone: List<Stroke>, val new: List<Stroke>, /** Whether [new] simply comes on top of the rest. */ val onTop: Boolean) {
    val isEmpty get() = gone.isEmpty() && new.isEmpty()

    /** The places that look different now. */
    val places: List<Bounds>
        get() {
            val all = (gone + new).map { it.box }
            return if (all.size <= MOST_PLACES) all else listOf(all.reduce(Bounds::plus))
        }

    companion object {
        /** Strokes that are in both lists have the same order in both, whatever edit it was. */
        fun between(before: List<Stroke>, after: List<Stroke>): Change {
            val most = minOf(before.size, after.size)
            var head = 0
            while (head < most && before[head] === after[head]) head++
            var tail = 0
            while (tail < most - head && before[before.lastIndex - tail] === after[after.lastIndex - tail]) tail++
            val old = before.subList(head, before.size - tail)
            val now = after.subList(head, after.size - tail)
            if (old.isEmpty()) return Change(emptyList(), now, onTop = tail == 0)
            return Change(old.without(now), now.without(old), onTop = false)
        }

        private fun List<Stroke>.without(others: List<Stroke>): List<Stroke> {
            if (others.isEmpty()) return this
            val known = IdentityHashMap<Stroke, Unit>(others.size)
            for (o in others) known[o] = Unit
            return filter { it !in known }
        }
    }
}
