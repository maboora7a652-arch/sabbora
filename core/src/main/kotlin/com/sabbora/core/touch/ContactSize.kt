package com.sabbora.core.touch

/** Large readings in a row that prove a hand. */
private const val HAND_SAMPLES = 3

// Measured on the user's SM-T585: in 41 hand rests the largest of the first four readings was 4
// or more, in 654 of 656 pen touches it was 3 or less. A pen held still grows to 22 later on,
// larger than any hand, so only the start of a touch tells the two apart.
private const val FIRST_READINGS = 4
private const val LIGHT = 0.65f

/** Tells a hand from a pen by the sizes the panel reports for one touch. */
class ContactSize(private val maxPenMm: Float) {
    private var readings = 0
    private var largestFirst = 0f

    /** Readings over the size of a pen since the last one that was not. */
    var bigInARow = 0
        private set

    /** The touch is a hand. A pen that has grown while held still is not. */
    var isHand = false
        private set

    fun add(sizeMm: Float) {
        if (readings++ < FIRST_READINGS) largestFirst = maxOf(largestFirst, sizeMm)
        bigInARow = if (sizeMm > maxPenMm) bigInARow + 1 else 0
        val landedLight = largestFirst <= LIGHT * maxPenMm
        if (readings == 1 && bigInARow == 1 || bigInARow >= HAND_SAMPLES && !landedLight) isHand = true
    }

    /** It has just become as large as a hand, whatever it was before. */
    val hasJustGrown get() = bigInARow == HAND_SAMPLES
}
