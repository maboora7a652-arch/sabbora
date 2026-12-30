package com.sabbora.core.touch

import kotlin.math.abs
import kotlin.math.hypot

// Everything below is measured on the user's SM-T585, in 24 hand rests with 82 touches beside them.

/** A lone touch that is still small after this long, and moves, is the pen. */
private const val DECIDE_MS = 120L
private const val STILL_MM = 1.5f

/** A lone touch shorter than this is a dot. A longer one that never moved is something resting. */
private const val TAP_MS = 400L

/** After writing without a hand, the next touch is taken for the pen at once. */
private const val LONE_MS = 1500L

private const val PINCH_MS = 150L
private const val PINCH_SURE_MS = 90L

/** The panel sometimes reports a moving pen as a new touch shortly before it lets go of the old one. */
private const val HANDOVER_MS = 60L
private const val HAND_AWAY_MS = 700L

/** The panel can hand the pen's touch over to the hand: the hand's own touch ends at that moment, or the touch jumps. */
private const val SWAP_MS = 60L
private const val SWAP_MM = 8f
private const val FOLLOW_MS = 25f
private const val REMEMBERED = 200

// Other parts of the hand touched up to 30 mm from its main contact, the pen from 39 mm on.
private const val NEAR_MM = 34.5f
private const val ARM_SIDE_MM = 50f
private const val BELOW_MM = 70f

/** Part of the glass where the hand rests, in millimetres: a box with round corners. */
data class HandArea(val left: Float, val top: Float, val right: Float, val bottom: Float, val corner: Float) {
    fun contains(x: Float, y: Float): Boolean {
        if (x !in left..right || y !in top..bottom) return false
        val dx = maxOf(left + corner - x, x - (right - corner), 0f)
        val dy = maxOf(top + corner - y, y - (bottom - corner), 0f)
        return dx * dx + dy * dy <= corner * corner
    }
}

/**
 * [restingHand]: a hand may rest beside the pen, so a lone touch waits until it is clear which of
 * the two it is, and nothing writes around the hand. Without it a hand still writes nothing itself,
 * but the pen may write anywhere. [reach] scales the hand area.
 */
data class HandRules(
    val restingHand: Boolean,
    val maxPenMm: Float,
    val reach: Float = 1f,
    val rightHanded: Boolean = true,
)

/**
 * Decides which touch is the pen, which is the hand, and which are two fingers moving the page.
 * Positions are millimetres on the glass, times are milliseconds.
 */
class TouchRoles(private val rules: HandRules) {
    /**
     * PEN_DOWN and PEN_TAP: the touch was the pen from its start, see [path]. A tap is over already.
     * PEN_LOST: the touch was the pen until [lostAt] and is the hand since then.
     */
    enum class Action { IGNORE, PEN_DOWN, PEN_MOVE, PEN_UP, PEN_TAP, PEN_LOST, PEN_CANCEL }

    class Sample(val x: Float, val y: Float, val t: Long)

    private class Contact(val downAt: Long, maxPenMm: Float) {
        val size = ContactSize(maxPenMm)
        var provenHand = false

        /** The last sample that was as small as a pen. */
        var small: Sample? = null

        /** Landed beside the hand's main contact. */
        var part = false

        /** Farthest it has been from where it landed. */
        var moved = 0f
        val path = ArrayList<Sample>()
        private var x0 = 0f
        private var y0 = 0f

        fun add(x: Float, y: Float, sizeMm: Float, t: Long) {
            size.add(sizeMm)
            if (size.bigInARow == 0) small = Sample(x, y, t)
            if (path.isEmpty()) {
                x0 = x
                y0 = y
            }
            moved = maxOf(moved, hypot(x - x0, y - y0))
            path += Sample(x, y, t)
            if (path.size > REMEMBERED) path.removeAt(0)
        }
    }

    private val contacts = HashMap<Int, Contact>()
    private var pen: Int? = null
    private var hand: Int? = null

    /** The held "hand" is a lone touch that may still turn out to be the pen. */
    private var undecided = false

    /** Its size has proved the hand. */
    private var sure = false

    /** Touches that write as soon as the pen is gone or turns out to be the hand. */
    private val waiting = HashSet<Int>()

    private var handX = 0f
    private var handY = 0f
    private var handTime = 0L
    private var handHasArea = false
    private var handLeftAt: Long? = null

    private var loneAt: Long? = null
    private var pinchAt: Long? = null
    private var ended: Pair<Int, Contact>? = null

    /** When the pen of the last PEN_LOST was last seen. */
    var lostAt = 0L
        private set

    /** A hand is on the glass. The panel then loses the pen for longer. */
    val handDown: Boolean get() = hand != null && !undecided

    /** Two fingers are moving the page. */
    var pinching = false
        private set

    /**
     * Where nothing writes. With a resting hand the area stays for a moment after the hand
     * leaves, so the hand can shift.
     */
    fun area(now: Long): HandArea? {
        val left = handLeftAt
        val here = handHasArea && (hand != null || rules.restingHand && left != null && now - left <= HAND_AWAY_MS)
        return if (here) areaAround(handX, handY) else null
    }

    /** The area worth showing: only once it is certain that a hand is there. */
    fun shownArea(now: Long): HandArea? = if (sure) area(now) else null

    /** What a touch did before it became the pen, its newest sample last. */
    fun path(id: Int): List<Sample> = (contacts[id] ?: ended?.takeIf { it.first == id }?.second)?.path.orEmpty()

    fun onDown(id: Int, x: Float, y: Float, sizeMm: Float, t: Long, inRestZone: Boolean = false): Action {
        val contact = Contact(t, rules.maxPenMm).also { it.add(x, y, sizeMm, t) }
        val alone = contacts.keys.singleOrNull()
        contacts[id] = contact
        waiting -= id
        val area = area(t)
        when {
            inRestZone || contact.size.isHand -> {
                contact.provenHand = true
                takeHand(id, x, y, t, hasArea = !inRestZone)
            }
            // Before anything about hands: two small touches at the same moment are two fingers.
            alone != null && canPinch(alone, t) -> {
                pinchAt = t
                if (hand == alone) release()
                if (pen == alone) {
                    pen = null
                    return Action.PEN_CANCEL
                }
            }
            area != null && area.contains(x, y) -> {
                contact.part = true
                if (hand == null) {
                    // The hand has just left: this is the hand again, or the pen where the hand was.
                    hold(id, x, y, t)
                    undecided = rules.restingHand
                }
            }
            // One finger more. It must not write once the others move or leave.
            pinchAt?.let { t - it <= PINCH_MS } == true -> Unit
            hand != null || area != null -> {
                undecided = false
                if (pen == null) return startPen(id)
                waiting += id
            }
            pen == null && pinchAt == null -> {
                if (!rules.restingHand || loneAt?.let { t - it <= LONE_MS } == true) return startPen(id)
                hold(id, x, y, t)
                undecided = true
            }
            rules.restingHand && pen != null -> return beside(id, x, y, t)
            else -> waiting += id
        }
        return Action.IGNORE
    }

    /** A second touch while a lone pen is down. */
    private fun beside(id: Int, x: Float, y: Float, t: Long): Action {
        val first = pen ?: return Action.IGNORE
        val at = contacts.getValue(first).path.last()
        if (contacts.getValue(first).moved < STILL_MM && !areaAround(at.x, at.y).contains(x, y)) {
            // The first one only lay there, just where the hand of this one would be.
            pen = null
            hold(first, at.x, at.y, t)
            waiting += id
            return Action.PEN_CANCEL
        }
        // A hand proves itself by its size. A pen writes on once the first touch is gone.
        waiting += id
        return Action.IGNORE
    }

    fun onMove(id: Int, x: Float, y: Float, sizeMm: Float, t: Long): Action {
        val contact = contacts[id] ?: return Action.IGNORE
        contact.add(x, y, sizeMm, t)
        if (!contact.provenHand && contact.size.isHand) {
            contact.provenHand = true
            return proveHand(id, x, y, t)
        }
        if (id == pen && contact.size.hasJustGrown && isHandNow(contact, x, y)) {
            lostAt = contact.small?.t ?: contact.downAt
            contact.provenHand = true
            pen = null
            takeHand(id, x, y, t)
            return Action.PEN_LOST
        }
        if (pinchAt?.let { t - it >= PINCH_SURE_MS } == true) pinching = true
        if (id == hand) {
            if (undecided && t - contact.downAt >= DECIDE_MS && contact.moved > STILL_MM) {
                release()
                return startPen(id)
            }
            follow(x, y, t)
        }
        if (id == pen) return Action.PEN_MOVE
        if (contact.part && id != hand && contact.moved > STILL_MM && area(t)?.contains(x, y) == false) {
            contact.part = false
            waiting += id
        }
        if (pen == null && waiting.remove(id)) {
            waiting.clear()
            return startPen(id)
        }
        return Action.IGNORE
    }

    fun onUp(id: Int, t: Long): Action {
        val contact = contacts.remove(id) ?: return Action.IGNORE
        ended = id to contact
        waiting -= id
        pinching = false
        pinchAt = null
        if (id == hand) {
            if (undecided) {
                release()
                if (t - contact.downAt > TAP_MS) return Action.IGNORE
                loneAt = t
                return Action.PEN_TAP
            }
            hand = null
            handLeftAt = t
            stayOn(t)
        }
        if (id != pen) return Action.IGNORE
        pen = null
        if (hand == null && area(t) == null) loneAt = t
        // A finger that was resting on the glass must not start writing now.
        waiting.removeAll { t - contacts.getValue(it).downAt > HANDOVER_MS }
        return Action.PEN_UP
    }

    /** The pen has grown as large as a hand. It is still the pen if it only stands still. */
    private fun isHandNow(contact: Contact, x: Float, y: Float): Boolean {
        val small = contact.small ?: return false
        val handLeft = handLeftAt
        return hypot(x - small.x, y - small.y) > SWAP_MM || hand == null && handLeft != null && abs(handLeft - small.t) <= SWAP_MS
    }

    /** Forgets every touch. */
    fun reset() {
        contacts.clear()
        waiting.clear()
        pen = null
        release()
        loneAt = null
        pinching = false
        pinchAt = null
    }

    private fun startPen(id: Int): Action {
        pen = id
        return Action.PEN_DOWN
    }

    private fun canPinch(other: Int, t: Long): Boolean {
        val first = contacts.getValue(other)
        val free = pinchAt == null && (hand == null && pen == other || hand == other && undecided)
        return free && area(t).let { it == null || undecided } && t - first.downAt <= PINCH_MS && first.size.bigInARow == 0
    }

    private fun proveHand(id: Int, x: Float, y: Float, t: Long): Action {
        waiting -= id
        val wasPinch = pinchAt != null
        takeHand(id, x, y, t)
        if (wasPinch) {
            // The other half of what looked like a pinch may be the pen.
            for ((other, contact) in contacts) if (other != id) giveBack(other, contact)
        }
        pinching = false
        pinchAt = null
        if (id != pen) return Action.IGNORE
        pen = null
        return Action.PEN_CANCEL
    }

    /** This touch is certainly a hand. It replaces one that was only taken for the hand. */
    private fun takeHand(id: Int, x: Float, y: Float, t: Long, hasArea: Boolean = true) {
        loneAt = null
        val before = hand
        val first = before?.let(contacts::get)
        if (first?.provenHand == true) {
            if (before == id) undecided = false
            return
        }
        val doubted = undecided
        hold(id, x, y, t, hasArea)
        sure = true
        if (before != null && first != null && doubted) giveBack(before, first)
    }

    private fun giveBack(id: Int, contact: Contact) {
        val last = contact.path.last()
        if (area(last.t)?.contains(last.x, last.y) != true) waiting += id
    }

    private fun hold(id: Int, x: Float, y: Float, t: Long, hasArea: Boolean = true) {
        hand = id
        handX = x
        handY = y
        handTime = t
        handHasArea = hasArea && rules.restingHand
        handLeftAt = null
        undecided = false
        sure = false
    }

    private fun release() {
        hand = null
        handHasArea = false
        handLeftAt = null
        undecided = false
    }

    /** The hand's main contact left. If another part of the hand is still down, the hand stays. */
    private fun stayOn(t: Long) {
        val area = area(t) ?: return
        val (id, contact) = contacts.entries.firstOrNull { (id, c) ->
            id != pen && id !in waiting && area.contains(c.path.last().x, c.path.last().y)
        } ?: return
        val last = contact.path.last()
        val known = sure
        hold(id, last.x, last.y, t)
        sure = known
    }

    private fun areaAround(x: Float, y: Float): HandArea {
        val near = NEAR_MM * rules.reach
        val arm = maxOf(ARM_SIDE_MM, near)
        return HandArea(
            left = x - if (rules.rightHanded) near else arm,
            top = y - near,
            right = x + if (rules.rightHanded) arm else near,
            bottom = y + BELOW_MM,
            corner = near,
        )
    }

    /** The panel reports the hand with some jitter, so the area follows it softly. */
    private fun follow(x: Float, y: Float, t: Long) {
        val dt = (t - handTime).coerceAtLeast(0)
        val a = dt / (dt + FOLLOW_MS)
        handX += a * (x - handX)
        handY += a * (y - handY)
        handTime = t
    }
}
