package com.sabbora.tablet

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.sabbora.core.touch.ContactSize

/** The buttons, dots and labels that the whole app is built from. */
class Ui(val context: Context) {
    fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()

    fun color(id: Int) = context.getColor(id)

    fun label(text: String, color: Int, size: Float) = TextView(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, size)
        setTextColor(color(color))
    }

    fun face(selected: Boolean) = GradientDrawable().apply {
        cornerRadius = dp(8).toFloat()
        setColor(color(if (selected) R.color.yellow else R.color.board_raised))
    }

    /** A button with words only. */
    fun button(name: Int, onClick: () -> Unit) = button(context.getString(name), onClick)

    fun button(name: String, onClick: () -> Unit): TextView = label(name, R.color.chalk, 15f).apply {
        gravity = Gravity.CENTER
        minWidth = dp(48)
        setPadding(dp(12), 0, dp(12), 0)
        layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, dp(44)).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
        background = face(false)
        setOnClickListener { onClick() }
    }

    /** A picture with its name underneath. */
    fun tool(name: Int, icon: Int, onClick: (View) -> Unit): TextView = label(context.getString(name), R.color.chalk, 10f).apply {
        gravity = Gravity.CENTER
        maxLines = 1
        setPadding(0, dp(5), 0, dp(3))
        layoutParams = LinearLayout.LayoutParams(dp(60), dp(50)).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
        background = face(false)
        setIcon(this, icon)
        setOnClickListener(onClick)
    }

    fun setIcon(view: TextView, icon: Int) {
        val picture = context.getDrawable(icon)?.mutate() ?: return
        picture.setBounds(0, 0, dp(24), dp(24))
        picture.setTint(view.currentTextColor)
        view.setCompoundDrawables(null, picture, null, null)
    }

    fun select(view: TextView, selected: Boolean) {
        if (view.isSelected == selected) return
        view.isSelected = selected
        view.background = face(selected)
        view.setTextColor(color(if (selected) R.color.ink else R.color.chalk))
        view.compoundDrawables[1]?.setTint(view.currentTextColor)
    }

    fun dot(size: Int, color: Int, name: String, onClick: (View) -> Unit) = FrameLayout(context).apply {
        contentDescription = name
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        addView(View(context).apply { background = circle(color) }, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
        setOnClickListener(onClick)
    }

    fun recolor(dot: FrameLayout, color: Int) {
        dot.getChildAt(0).background = circle(color)
    }

    private fun circle(color: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
        setStroke(dp(1), color(R.color.chalk))
    }

    fun row(vararg views: View) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        views.forEach(::addView)
    }

    fun column(vararg views: View) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        views.forEach(::addView)
    }

    /** The box around a floating group of buttons. */
    fun panel(content: View) = FrameLayout(context).apply {
        background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(color(R.color.board))
        }
        elevation = dp(6).toFloat()
        isClickable = true
        setPadding(dp(8), dp(8), dp(8), dp(8))
        addView(content, WRAP_CONTENT, WRAP_CONTENT)
    }
}

/** Setting the same text again would lay out the whole screen again, and this runs after every stroke. */
fun TextView.say(words: String) {
    if (text.toString() != words) text = words
}

/** Holds buttons that a hand resting on them does not press. */
class HandProof(context: Context) : FrameLayout(context) {
    private val pxPerMm = resources.displayMetrics.xdpi / 25.4f
    private val largestPenMm = largestPenMm()
    private val sizes = HashMap<Int, ContactSize>()

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) sizes.clear()
        for (i in 0 until e.pointerCount) {
            val size = sizes.getOrPut(e.getPointerId(i)) { ContactSize(largestPenMm) }
            for (h in 0 until e.historySize) size.add(e.getHistoricalTouchMajor(i, h) / pxPerMm)
            size.add(e.getTouchMajor(i) / pxPerMm)
        }
        return sizes.values.any { it.isHand }
    }
}

/** Colours are 0xRRGGBB everywhere except on screen. */
fun opaque(color: Long) = color.toInt() or (0xFF shl 24)
