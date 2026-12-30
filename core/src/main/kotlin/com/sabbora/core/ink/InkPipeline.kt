package com.sabbora.core.ink

import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot

private const val FLICKER_MS = 35L
private const val FLICKER_MM = 1.5f

// Measured on an SM-T585, which scans every 11 ms. A hand needs 33 ms or more to lift the pen and
// land again, so a touch lost for one scan is always the panel's fault. After two scans it
// nearly always is, unless the pen also turned back. Real dropouts were up to 12 mm long.
private const val ONE_SCAN_MS = 17L
private const val TWO_SCANS_MS = 28L
private const val DROPOUT_MM = 20f

// With a hand on the glass it scans every 12.6 ms and loses the pen for longer: 29 times for 36 to
// 91 ms in three recordings, while the quickest real lift took 118 ms. The later ones count only
// if the pen went on faster than it could have lifted and landed, or had shown up only for a blink.
private const val HAND_DROPOUT_MS = 56L
private const val HAND_LONG_DROPOUT_MS = 95L
private const val TOO_FAST_TO_LIFT = 0.14f
private const val BLINK_MS = 30L

private const val MIN_LIFT_SPEED = 0.02f
private const val BASE_ERROR_MM = 1.5f
private const val ERROR_PER_TRAVEL = 0.6f
private const val MAX_TURN_COS = 0.5f // 60 degrees
private const val VELOCITY_WINDOW_MS = 50L
private const val REST_BEFORE_LIFT_MS = 40L
private const val BURST_MS = 20L
private const val CONFIRM_MM = 1.5f
private const val JUMP_MM = 8f
private const val JUMP_SPEED = 1f
private const val SAME_POINT_MM = 0.05f
private const val BRIDGE_STEP_MM = 0.5f

/**
 * Turns one pen's touch events into strokes.
 *
 * When the panel loses the pen, the stroke stays open for a moment. A touch that is back
 * sooner than a hand could lift is bridged. After that, only a touch that continues the
 * motion is; anything else starts a new stroke. A bridge that is not [Bridge.sure] is
 * provisional until the pen has moved on in a matching direction, so a dot or a new
 * letter that happens to land ahead of the pen is split off again.
 *
 * Coordinates are page units, times are milliseconds. [unitsPerMm] says how many page
 * units one millimetre of glass covers, so the thresholds hold at any zoom.
 */
class InkPipeline(
    private val gap: GapRepair,
    private val smoothing: Smoothing,
    private val unitsPerMm: Float,
    private val onCommit: (List<InkPoint>) -> Unit,
) {
    private enum class State { IDLE, DRAWING, LIFTED }

    /** Guessed points lie strictly between [from] and [to]. */
    private class Bridge(val from: Int, val to: Int, val vx: Float, val vy: Float, val sure: Boolean)

    private var state = State.IDLE
    private val raw = ArrayList<Raw>()
    private val shown = ArrayList<InkPoint>()
    private var filter = LiveFilter(smoothing, unitsPerMm)
    private var bridge: Bridge? = null
    private var held: Raw? = null
    private var touchStart = 0
    private var touchStartTime = 0L
    private var liftTime = 0L
    private var liftVx = 0f
    private var liftVy = 0f
    private var arrivalVx = 0f
    private var arrivalVy = 0f
    private var dirty = 0

    /** The stroke being written, for display. */
    val live: List<InkPoint> get() = shown

    /** Whether the pen is up and [tick] still has to close the stroke. */
    val isWaiting: Boolean get() = state == State.LIFTED

    /** First index of [live] that changed since the last call. */
    fun takeDirtyFrom(): Int = dirty.coerceAtMost(shown.size).also { dirty = shown.size }

    /** [besideHand]: a hand rests on the glass too. */
    fun down(x: Float, y: Float, t: Long, besideHand: Boolean = false) {
        if (state == State.DRAWING) raw.last().let { up(it.x, it.y, it.t) }
        if (state == State.LIFTED) {
            if (join(x, y, t, besideHand)) return
            commitAll()
        }
        state = State.DRAWING
        touchStart = 0
        touchStartTime = t
        arrivalVx = 0f
        arrivalVy = 0f
        filter = LiveFilter(smoothing, unitsPerMm)
        append(Raw(x, y, t))
    }

    fun move(x: Float, y: Float, t: Long) {
        if (state != State.DRAWING) return
        val sample = Raw(x, y, t)
        val last = raw.last()
        val waiting = held
        held = null
        if (isJump(last, sample)) {
            if (waiting == null) {
                held = sample
                return
            }
            append(waiting)
        }
        append(sample)
    }

    fun up(x: Float, y: Float, t: Long) {
        if (state != State.DRAWING) return
        held = null
        if (!isJump(raw.last(), Raw(x, y, t))) append(Raw(x, y, t))
        liftTime = t
        measureLift()
        state = State.LIFTED
        if (gap == GapRepair.OFF) commitAll()
    }

    /** The touch has not been the pen since [since]: forgets the ink after that and waits for the pen to come back. */
    fun lost(since: Long) {
        if (state != State.DRAWING) return
        held = null
        var end = raw.indexOfLast { it.t <= since && !it.guessed }.coerceAtLeast(0)
        // Half a bridge leads nowhere.
        bridge?.let { if (end < it.to) end = it.from }
        raw.subList(end + 1, raw.size).clear()
        shown.subList(end + 1, shown.size).clear()
        bridge = bridge?.takeIf { it.to <= end }
        touchStart = touchStart.coerceAtMost(raw.lastIndex)
        dirty = minOf(dirty, shown.lastIndex)
        liftTime = raw.last().t
        measureLift()
        state = State.LIFTED
        if (gap == GapRepair.OFF) commitAll()
    }

    /** Call regularly: closes a lifted stroke once it is too late to repair it. */
    fun tick(now: Long) {
        if (state == State.LIFTED && now - liftTime > gap.maxGapMs) commitAll()
    }

    fun cancel() = clear()

    private fun isJump(a: Raw, b: Raw): Boolean {
        val d = mm(a.x, a.y, b.x, b.y)
        return d > JUMP_MM && d / (b.t - a.t).coerceAtLeast(1) > JUMP_SPEED
    }

    private fun append(p: Raw) {
        val last = raw.lastOrNull()
        if (last != null && mm(last.x, last.y, p.x, p.y) < SAME_POINT_MM) return
        raw += p
        val (fx, fy) = filter.next(p.x, p.y, p.t)
        dirty = minOf(dirty, shown.size)
        shown += InkPoint(fx, fy, p.t - raw.first().t, weightForSpeed(filter.speedMmPerMs))
        checkBridge()
    }

    private fun measureLift() {
        val last = raw.last()
        liftVx = 0f
        liftVy = 0f
        if (liftTime - touchStartTime <= BURST_MS) {
            liftVx = arrivalVx
            liftVy = arrivalVy
            return
        }
        if (liftTime - last.t > REST_BEFORE_LIFT_MS) return
        var i = raw.lastIndex
        while (i > touchStart && last.t - raw[i].t < VELOCITY_WINDOW_MS) i--
        val dt = last.t - raw[i].t
        if (dt <= 0) return
        liftVx = (last.x - raw[i].x) / dt
        liftVy = (last.y - raw[i].y) / dt
    }

    private fun join(x: Float, y: Float, t: Long, besideHand: Boolean): Boolean {
        // The panel can report the new touch a little before it lets go of the old one.
        val wait = (t - liftTime).coerceAtLeast(0)
        if (gap == GapRepair.OFF || wait > gap.maxGapMs) return false
        val last = raw.last()
        val dx = x - last.x
        val dy = y - last.y
        val distance = hypot(dx, dy) / unitsPerMm
        val flicker = wait <= FLICKER_MS && distance <= FLICKER_MM
        val lostByHand = besideHand && distance <= DROPOUT_MM && isTooQuickBesideHand(wait, distance)
        val dropout = wait <= TWO_SCANS_MS && distance <= DROPOUT_MM || lostByHand
        if (!flicker && !dropout && !continues(dx, dy, distance, t - last.t)) return false

        val dt = (t - last.t).coerceAtLeast(1)
        arrivalVx = dx / dt
        arrivalVy = dy / dt
        val from = raw.lastIndex
        val count = ceil(distance / BRIDGE_STEP_MM).toInt() - 1
        val start = shown.last()
        for (k in 1..count) {
            raw += Raw(last.x, last.y, last.t + dt * k / (count + 1), guessed = true)
            shown += InkPoint(start.x, start.y, raw.last().t - raw.first().t, start.w, guessed = true)
        }
        raw += Raw(x, y, t)
        shown += InkPoint(x, y, t - raw.first().t, start.w)
        val made = Bridge(from, raw.lastIndex, liftVx, liftVy, sure = flicker || lostByHand || dropout && wait <= ONE_SCAN_MS)
        shape(made, arrivalVx, arrivalVy)
        bridge = made
        filter.reset(x, y, t)
        touchStart = raw.lastIndex
        touchStartTime = t
        state = State.DRAWING
        return true
    }

    private fun isTooQuickBesideHand(wait: Long, distance: Float) = wait <= HAND_DROPOUT_MS ||
        wait <= HAND_LONG_DROPOUT_MS && (distance / wait >= TOO_FAST_TO_LIFT || liftTime - touchStartTime <= BLINK_MS)

    private fun continues(dx: Float, dy: Float, distance: Float, sinceSample: Long): Boolean {
        val speed = hypot(liftVx, liftVy) / unitsPerMm
        if (speed < MIN_LIFT_SPEED) return false
        val miss = hypot(dx - liftVx * sinceSample, dy - liftVy * sinceSample) / unitsPerMm
        if (miss > BASE_ERROR_MM + ERROR_PER_TRAVEL * speed * sinceSample) return false
        return distance <= 1f || cosine(dx, dy, liftVx, liftVy) >= MAX_TURN_COS
    }

    /** Once the pen has moved on, either settle the bridge's curve or undo the join. */
    private fun checkBridge() {
        val b = bridge ?: return
        val back = raw[b.to]
        val now = raw.last()
        if (mm(back.x, back.y, now.x, now.y) < CONFIRM_MM) return
        bridge = null
        val before = raw[b.from]
        val turn = cosine(back.x - before.x, back.y - before.y, now.x - back.x, now.y - back.y)
        if (!b.sure && turn < cos(Math.toRadians(100.0)).toFloat()) {
            split(b)
        } else {
            val dt = (now.t - back.t).coerceAtLeast(1)
            shape(b, (now.x - back.x) / dt, (now.y - back.y) / dt)
        }
    }

    /** Lays the guessed points on a Hermite curve that leaves and arrives with the pen's motion. */
    private fun shape(b: Bridge, vx: Float, vy: Float) {
        curve(b, raw[b.from].x, raw[b.from].y, vx, vy) { i, x, y -> raw[i] = Raw(x, y, raw[i].t, guessed = true) }
        curve(b, shown[b.from].x, shown[b.from].y, vx, vy) { i, x, y -> shown[i] = shown[i].copy(x = x, y = y) }
        dirty = minOf(dirty, b.from + 1)
    }

    private inline fun curve(b: Bridge, x0: Float, y0: Float, vx: Float, vy: Float, put: (Int, Float, Float) -> Unit) {
        val end = raw[b.to]
        val dt = (end.t - raw[b.from].t).toFloat()
        val limit = 1.5f * hypot(end.x - x0, end.y - y0)
        val leave = scaleTo(b.vx * dt, b.vy * dt, limit)
        val arrive = scaleTo(vx * dt, vy * dt, limit)
        for (i in b.from + 1 until b.to) {
            val s = (i - b.from).toFloat() / (b.to - b.from)
            val s2 = s * s
            val s3 = s2 * s
            val h0 = 2 * s3 - 3 * s2 + 1
            val h1 = s3 - 2 * s2 + s
            val h2 = -2 * s3 + 3 * s2
            val h3 = s3 - s2
            put(
                i,
                h0 * x0 + h1 * leave.first + h2 * end.x + h3 * arrive.first,
                h0 * y0 + h1 * leave.second + h2 * end.y + h3 * arrive.second,
            )
        }
    }

    private fun split(b: Bridge) {
        val head = raw.subList(0, b.from + 1).toList()
        val tail = raw.subList(b.to, raw.size).toList()
        val shownTail = shown.subList(b.to, shown.size).toList()
        raw.clear()
        raw += tail
        shown.clear()
        shown += shownTail.map { it.copy(t = it.t - shownTail.first().t) }
        touchStart = 0
        dirty = 0
        onCommit(finishStroke(head, smoothing, unitsPerMm))
    }

    private fun commitAll() {
        bridge?.let {
            bridge = null
            if (!it.sure) split(it)
        }
        val points = raw.toList()
        clear()
        if (points.isNotEmpty()) onCommit(finishStroke(points, smoothing, unitsPerMm))
    }

    private fun clear() {
        state = State.IDLE
        raw.clear()
        shown.clear()
        bridge = null
        held = null
        dirty = 0
    }

    private fun mm(ax: Float, ay: Float, bx: Float, by: Float) = hypot(bx - ax, by - ay) / unitsPerMm
}

private fun cosine(ax: Float, ay: Float, bx: Float, by: Float): Float {
    val size = hypot(ax, ay) * hypot(bx, by)
    return if (size == 0f) 1f else (ax * bx + ay * by) / size
}

private fun scaleTo(x: Float, y: Float, limit: Float): Pair<Float, Float> {
    val size = hypot(x, y)
    return if (size <= limit || size == 0f) x to y else x * limit / size to y * limit / size
}
