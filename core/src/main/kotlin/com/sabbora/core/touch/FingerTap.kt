package com.sabbora.core.touch

import kotlin.math.hypot

private const val TOGETHER_MS = 150L
private const val TAP_MS = 350L
private const val STILL_MM = 2.5f

/** Two fingertips cannot be closer. A pen that the panel sees twice is. */
private const val APART_MM = 11f

/** Recognises two or three fingers that tap the glass together. Positions are millimetres, times milliseconds. */
class FingerTap(private val maxPenMm: Float) {
    private class Finger(val x: Float, val y: Float, maxPenMm: Float) {
        val size = ContactSize(maxPenMm)
    }

    private val fingers = HashMap<Int, Finger>()
    private val down = HashSet<Int>()
    private var began = 0L
    private var possible = false

    /** [free]: no hand has rested here just now. It counts for the first finger on an empty glass. */
    fun onDown(id: Int, x: Float, y: Float, sizeMm: Float, t: Long, free: Boolean) {
        if (down.isEmpty()) {
            fingers.clear()
            began = t
            possible = free
        }
        val apart = fingers.values.all { hypot(it.x - x, it.y - y) >= APART_MM }
        if (id in fingers || !apart || t - began > TOGETHER_MS) possible = false
        down += id
        fingers[id] = Finger(x, y, maxPenMm)
        onMove(id, x, y, sizeMm)
    }

    fun onMove(id: Int, x: Float, y: Float, sizeMm: Float) {
        val finger = fingers[id] ?: return
        finger.size.add(sizeMm)
        if (finger.size.isHand || hypot(x - finger.x, y - finger.y) > STILL_MM) possible = false
    }

    /** How many fingers tapped, once the last of them has left. Otherwise 0. */
    fun onUp(id: Int, t: Long): Int {
        down -= id
        if (down.isNotEmpty() || !possible || t - began > TAP_MS) return 0
        possible = false
        return fingers.size.takeIf { it in 2..3 } ?: 0
    }

    /** The system took the touches away. */
    fun cancel() {
        down.clear()
        possible = false
    }
}
