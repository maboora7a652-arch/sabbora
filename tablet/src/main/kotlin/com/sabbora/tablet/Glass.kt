package com.sabbora.tablet

import com.sabbora.core.touch.FingerTap
import com.sabbora.core.touch.HandRules
import com.sabbora.core.touch.TouchRoles

/**
 * Tells the pen from hands and fingers. Two pages on screen share one, so a hand that rests on
 * one page is known while the pen writes on the other. Places are in millimetres of the window.
 */
class Glass(private val desk: Desk) {
    private var rules = wanted()
    var roles = TouchRoles(rules)
        private set
    val taps = FingerTap(largestPenMm())

    /** The page that has the pen, and the number of its touch. */
    var pen: InkView? = null
        private set
    var penId = -1
        private set

    private fun wanted() = HandRules(
        // Pointing is done with one finger, so the laser never waits for a hand.
        restingHand = desk.prefs.restingHand && desk.mode != Mode.LASER,
        maxPenMm = largestPenMm(),
        reach = HAND_REACHES[desk.prefs.handReach],
        rightHanded = desk.prefs.rightHanded,
    )

    /** Follows the settings at once, also while a hand lies on the glass. */
    fun followRules() {
        val wanted = wanted()
        if (wanted == rules) return
        cancelPen()
        rules = wanted
        roles = TouchRoles(wanted)
        desk.onInk()
    }

    /** How far down the window the pen last landed, in pixels. */
    var penY = 0f
        private set

    fun penOn(view: InkView, id: Int, y: Float) {
        pen = view
        penId = id
        penY = y
    }

    fun penGone() {
        pen = null
        penId = -1
    }

    /** What the pen has just written was no writing. */
    fun cancelPen() {
        val view = pen ?: return
        penGone()
        view.board.penCancel()
    }
}
