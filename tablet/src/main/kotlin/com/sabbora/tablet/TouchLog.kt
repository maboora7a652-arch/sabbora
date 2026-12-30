package com.sabbora.tablet

import android.view.MotionEvent
import java.io.File
import java.io.Writer

/**
 * Records touches on the page while a file named "record" exists in the app's folder, so the
 * ink can be tuned on real handwriting. Lines: time,action,pointer,x,y,size,pixels per page unit.
 * Everything is in view pixels; action is D, M, U or C.
 */
class TouchLog(folder: File) {
    private val out: Writer? =
        if (File(folder, "record").exists()) File(folder, "touches.csv").bufferedWriter() else null

    fun add(e: MotionEvent, pxPerUnit: Float) {
        val out = out ?: return
        val action = when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> 'D'
            MotionEvent.ACTION_MOVE -> 'M'
            MotionEvent.ACTION_CANCEL -> 'C'
            else -> 'U'
        }
        val pointers = if (action == 'M' || action == 'C') 0 until e.pointerCount else e.actionIndex..e.actionIndex
        for (i in pointers) {
            val id = e.getPointerId(i)
            for (h in 0 until e.historySize) {
                out.write("${e.getHistoricalEventTime(h)},$action,$id,${e.getHistoricalX(i, h)},${e.getHistoricalY(i, h)},${e.getHistoricalTouchMajor(i, h)},$pxPerUnit\n")
            }
            out.write("${e.eventTime},$action,$id,${e.getX(i)},${e.getY(i)},${e.getTouchMajor(i)},$pxPerUnit\n")
        }
        if (action != 'M') out.flush()
    }
}
