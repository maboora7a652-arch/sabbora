package com.sabbora.tablet

import android.annotation.SuppressLint
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout
import com.sabbora.core.net.SplitTo

/** Lies between the two pages. Its buttons turn the lower one, and dragging it shares out the screen. */
@SuppressLint("ClickableViewAccessibility") // Dragging only; there is nothing to press.
class SplitBar(private val ui: Ui, private val desk: Desk, turn: (SplitTo) -> Unit, choose: () -> Unit, drag: (Float) -> Unit) {
    private val grip = ui.label("", R.color.chalk, 14f).apply {
        gravity = Gravity.CENTER
        ui.setIcon(this, R.drawable.ic_drag)
        setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_MOVE) drag(e.rawY)
            true
        }
    }

    val view = HandProof(ui.context).apply {
        setBackgroundColor(ui.color(R.color.board))
        addView(
            ui.row(
                ui.button(R.string.previous) { turn(SplitTo.PREVIOUS) },
                ui.button(R.string.next) { turn(SplitTo.NEXT) },
                ui.button(R.string.new_page) { turn(SplitTo.NEW) },
                grip,
                ui.button(R.string.choose_page) { choose() },
                ui.button(R.string.close) { turn(SplitTo.CLOSE) },
            ),
            MATCH_PARENT, MATCH_PARENT,
        )
        grip.layoutParams = LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)
    }

    fun refresh() {
        val lower = desk.beside
        grip.say(ui.context.getString(R.string.page_of, lower.pageIndex + 1, lower.pageCount))
    }
}
