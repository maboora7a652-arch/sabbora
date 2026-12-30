package com.sabbora.core.doc

import com.sabbora.core.ink.Stroke

/** The smallest box around some ink, line width included. */
data class Bounds(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun overlaps(o: Bounds) = left <= o.right && o.left <= right && top <= o.bottom && o.top <= bottom
    fun plus(o: Bounds) = Bounds(minOf(left, o.left), minOf(top, o.top), maxOf(right, o.right), maxOf(bottom, o.bottom))
    fun contains(x: Float, y: Float) = x in left..right && y in top..bottom
    fun grown(by: Float) = Bounds(left - by, top - by, right + by, bottom + by)

    companion object {
        fun of(stroke: Stroke): Bounds {
            // The heaviest point is a dot at 1.3 times the line's width.
            val pad = stroke.width * 0.65f
            var l = Float.MAX_VALUE
            var t = Float.MAX_VALUE
            var r = -Float.MAX_VALUE
            var b = -Float.MAX_VALUE
            for (p in stroke.points) {
                if (p.x < l) l = p.x
                if (p.x > r) r = p.x
                if (p.y < t) t = p.y
                if (p.y > b) b = p.y
            }
            return Bounds(l - pad, t - pad, r + pad, b + pad)
        }

        fun of(strokes: List<Stroke>): Bounds? = strokes.map { it.box }.reduceOrNull(Bounds::plus)
    }
}

private const val MOSTLY = 0.6f
private const val BANDS = 64

/** A closed loop. Its sides are sorted into level bands, so a point is only compared with the few beside it. */
private class Loop(points: List<Pair<Float, Float>>) {
    private val x = FloatArray(points.size) { points[it].first }
    private val y = FloatArray(points.size) { points[it].second }
    val box = Bounds(x.min(), y.min(), x.max(), y.max())
    private val high = ((box.bottom - box.top) / BANDS).coerceAtLeast(Float.MIN_VALUE)
    private val sides = Array(BANDS) { ArrayList<Int>() }

    init {
        for (i in x.indices) {
            val j = before(i)
            for (b in band(minOf(y[i], y[j]))..band(maxOf(y[i], y[j]))) sides[b] += i
        }
    }

    private fun before(i: Int) = if (i == 0) x.lastIndex else i - 1
    private fun band(at: Float) = ((at - box.top) / high).toInt().coerceIn(0, BANDS - 1)

    fun contains(px: Float, py: Float): Boolean {
        if (!box.contains(px, py)) return false
        var inside = false
        for (i in sides[band(py)]) {
            val j = before(i)
            if ((y[i] > py) != (y[j] > py) && px < (x[j] - x[i]) * (py - y[i]) / (y[j] - y[i]) + x[i]) inside = !inside
        }
        return inside
    }
}

object Selection {
    /** Ids of the strokes that lie mostly inside the loop drawn around them. */
    fun inside(strokes: List<Stroke>, loop: List<Pair<Float, Float>>): List<String> {
        if (loop.size < 3) return emptyList()
        val area = Loop(loop)
        return strokes.filter { s ->
            s.box.overlaps(area.box) && s.points.count { area.contains(it.x, it.y) } >= s.points.size * MOSTLY
        }.map { it.id }
    }

    /** The picture at this place, the topmost if there are several. */
    fun pictureAt(strokes: List<Stroke>, x: Float, y: Float): String? = strokes.lastOrNull { it.picture != null && it.box.contains(x, y) }?.id

    /** The edit that adds a picture above the other pictures and under all ink. */
    fun addPicture(id: String, page: Page, picture: Stroke): Edit =
        Edit(id, page.id, add = listOf(PlacedStroke(page.strokes.indexOfLast { it.picture != null } + 1, picture)))

    /** [strokes] scaled around ([aroundX], [aroundY]) and then moved. */
    fun moved(strokes: List<Stroke>, dx: Float, dy: Float, scale: Float = 1f, aroundX: Float = 0f, aroundY: Float = 0f) = strokes.map { s ->
        s.copy(
            width = s.width * scale,
            points = s.points.map { it.copy(x = aroundX + (it.x - aroundX) * scale + dx, y = aroundY + (it.y - aroundY) * scale + dy) },
        )
    }

    /** One edit that puts [new] in place of the strokes with the same position in [old]. */
    fun replace(id: String, page: Page, old: List<Stroke>, new: List<Stroke>): Edit {
        val by = old.map { it.id }.zip(new).toMap()
        return rewrite(id, page) { s -> by[s.id]?.let(::listOf) }
    }

    /** One edit that swaps strokes for the ones [change] returns. Null keeps a stroke as it is. */
    fun rewrite(id: String, page: Page, change: (Stroke) -> List<Stroke>?): Edit {
        val remove = ArrayList<String>()
        val add = ArrayList<PlacedStroke>()
        var index = 0
        for (s in page.strokes) {
            val swap = change(s)
            if (swap == null) {
                index++
            } else {
                remove += s.id
                for (n in swap) add += PlacedStroke(index++, n)
            }
        }
        return Edit(id, page.id, remove = remove, add = add)
    }
}
