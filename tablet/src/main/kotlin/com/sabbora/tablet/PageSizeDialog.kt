package com.sabbora.tablet

import android.app.AlertDialog
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import com.sabbora.core.doc.LARGEST_SIDE
import com.sabbora.core.doc.PageSize
import com.sabbora.core.doc.SMALLEST_SIDE
import com.sabbora.core.doc.Template
import com.sabbora.core.doc.sideOf

private val NAMES = mapOf(
    Template.A4 to R.string.size_a4,
    Template.A4_WIDE to R.string.size_a4_wide,
    Template.SQUARE to R.string.size_square,
    Template.SCREEN to R.string.size_screen,
    Template.LONG to R.string.size_long,
)

/** Asks for the page's size: a ready one fills the two fields, and either can be changed after that. */
fun askPageSize(ui: Ui, now: PageSize, use: (PageSize) -> Unit) {
    val context = ui.context
    fun side(name: Int, value: Float) = EditText(context).apply {
        setText(value.toInt().toString())
        contentDescription = context.getString(name)
        inputType = InputType.TYPE_CLASS_NUMBER
        textDirection = View.TEXT_DIRECTION_LTR
        textAlignment = View.TEXT_ALIGNMENT_CENTER
        layoutParams = LinearLayout.LayoutParams(ui.dp(110), WRAP_CONTENT)
        setSelectAllOnFocus(true)
    }
    val width = side(R.string.page_width, now.width)
    val height = side(R.string.page_height, now.height)
    fun name(text: Int) = ui.label(context.getString(text), R.color.ink, 15f).apply { setPadding(ui.dp(8), 0, ui.dp(8), 0) }

    val templates = NAMES.map { (template, name) ->
        ui.button(name) {
            width.setText(template.size.width.toInt().toString())
            height.setText(template.size.height.toInt().toString())
        }
    }
    val note = ui.label(context.getString(R.string.page_size_note, SMALLEST_SIDE.toInt(), LARGEST_SIDE.toInt()), R.color.ink, 13f)
    val content = ui.column(
        ui.row(*templates.toTypedArray()),
        ui.row(name(R.string.page_width), width, name(R.string.page_height), height),
        note.apply { setPadding(ui.dp(8), ui.dp(8), ui.dp(8), 0) },
    ).apply { setPadding(ui.dp(16), ui.dp(12), ui.dp(16), 0) }

    fun typed(): PageSize? = sideOf(width.text.toString())?.let { w -> sideOf(height.text.toString())?.let { h -> PageSize(w, h) } }
    val dialog = AlertDialog.Builder(context)
        .setTitle(R.string.page_size)
        .setView(content)
        .setPositiveButton(R.string.apply) { _, _ -> typed()?.let(use) }
        .setNegativeButton(R.string.cancel, null)
        .show()
    val check = object : TextWatcher {
        override fun afterTextChanged(s: Editable?) {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = typed() != null
        }

        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
    }
    width.addTextChangedListener(check)
    height.addTextChangedListener(check)
}
