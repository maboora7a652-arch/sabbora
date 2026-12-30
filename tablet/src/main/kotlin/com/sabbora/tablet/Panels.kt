package com.sabbora.tablet

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.sabbora.core.doc.Background
import com.sabbora.core.doc.Shape
import com.sabbora.core.ink.InkPoint
import com.sabbora.core.ink.Stroke
import com.sabbora.core.ink.Tool
import com.sabbora.core.net.Thumb
import kotlin.math.sin

private val PALETTE = listOf(
    0x111111L, 0x5B6770L, 0x7A4B2AL, 0xC0392BL, 0xE8590CL, 0xE0A100L,
    0x1B2A6BL, 0x1C7ED6L, 0x0C8599L, 0x1E7D4FL, 0x66A80FL, 0xF2C94CL,
    0x6741D9L, 0xAE3EC9L, 0xD6336CL, 0xF783ACL, 0x4DABF7L, 0x8CE99AL,
)
private const val THINNEST = 1.5f
private const val THICKEST = 14f
private const val SHAPES_IN_ROW = 7
private const val THUMB_DP = 132

/** Small panels that open beside a button of the bar. Touching anywhere else closes them. */
class Panels(private val ui: Ui, private val desk: Desk, private val prefs: Prefs, private val changed: () -> Unit) {
    /** Covers the screen while a panel is open. */
    val layer = FrameLayout(ui.context).apply {
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        visibility = View.GONE
        setOnClickListener { close() }
    }

    fun close() {
        layer.removeAllViews()
        layer.visibility = View.GONE
    }

    /** Puts [content] next to [button], on the side away from the edge that holds the bar. */
    private fun open(button: View, content: View) {
        close()
        val panel = ui.panel(content)
        val space = ui.dp(6)
        panel.measure(
            View.MeasureSpec.makeMeasureSpec(layer.rootView.width - 2 * space, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(layer.rootView.height - 2 * space, View.MeasureSpec.AT_MOST),
        )
        val w = panel.measuredWidth
        val h = panel.measuredHeight
        val at = IntArray(2).also(button::getLocationInWindow)
        val middleX = at[0] + (button.width - w) / 2
        val middleY = at[1] + (button.height - h) / 2
        val (x, y) = when (prefs.side) {
            Side.TOP -> middleX to at[1] + button.height + space
            Side.BOTTOM -> middleX to at[1] - h - space
            Side.RIGHT -> at[0] - w - space to middleY
            Side.LEFT -> at[0] + button.width + space to middleY
        }
        val place = FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.LEFT)
        place.leftMargin = x.coerceIn(space, (layer.rootView.width - w - space).coerceAtLeast(space))
        place.topMargin = y.coerceIn(space, (layer.rootView.height - h - space).coerceAtLeast(space))
        layer.addView(panel, place)
        layer.visibility = View.VISIBLE
    }

    /** Puts [content] in the middle of the screen. */
    private fun center(content: View) {
        close()
        val margin = ui.dp(16)
        layer.addView(ui.panel(content), FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER).apply { setMargins(margin, margin, margin, margin) })
        layer.visibility = View.VISIBLE
    }

    fun shapes(button: View) {
        fun take(shape: Shape) {
            prefs.shape = shape
            changed()
        }
        val tools = SHAPE_LOOKS.map { (shape, look) ->
            ui.tool(look.first, look.second) {
                close()
                take(shape)
            }.also { ui.select(it, shape == prefs.shape) }
        }
        fun cells(name: Int, now: Int, set: (Int) -> Unit): Array<View> {
            fun step(sign: String, by: Int) = ui.button(sign) {
                set(now + by)
                take(Shape.TABLE)
                shapes(button)
            }.apply { contentDescription = "${context.getString(name)} $sign" }
            val count = ui.label(now.toString(), R.color.chalk, 16f).apply {
                gravity = Gravity.CENTER
                minWidth = ui.dp(28)
            }
            return arrayOf(heading(name), step("−", -1), count, step("+", 1))
        }
        open(
            button,
            ui.column(
                *tools.chunked(SHAPES_IN_ROW).map { ui.row(*it.toTypedArray()) }.toTypedArray(),
                ui.row(
                    *cells(R.string.table_rows, prefs.rows) { prefs.rows = it },
                    *cells(R.string.table_columns, prefs.columns) { prefs.columns = it },
                ),
            ),
        )
    }

    /** After a turn of the screen, to turn it further. */
    fun turning(again: () -> Unit) = center(
        ui.row(ui.button(R.string.rotate_more, again), ui.button(R.string.done) { close() }),
    )

    /** All pages, to take one of them. */
    fun choosePage(thumbs: List<Thumb>, now: String?, take: (String) -> Unit) = center(
        ui.column(
            heading(R.string.choose_page),
            sheet(thumbs, setOf(now)) { id, _ ->
                close()
                take(id)
            },
        ),
    )

    /** All pages, to tick those that go into a PDF. [open] is ticked already. */
    fun exportPages(thumbs: List<Thumb>, open: String?, export: (List<String>) -> Unit) {
        val ticked = thumbs.map { it.pageId }.filterTo(LinkedHashSet()) { it == open }
        val go = ui.button("") {
            if (ticked.isEmpty()) return@button
            close()
            // In the order of the notebook, not of the ticks.
            export(thumbs.map { it.pageId }.filter { it in ticked })
        }
        fun count() {
            go.text = ui.context.resources.getQuantityString(R.plurals.export_pages, ticked.size, ticked.size)
            go.alpha = if (ticked.isEmpty()) 0.4f else 1f
        }
        val pages = HashMap<String, View>()
        val sheet = sheet(thumbs, ticked, pages) { id, view ->
            if (!ticked.remove(id)) ticked += id
            mark(view, id in ticked)
            count()
        }
        fun tick(which: (String) -> Boolean) {
            ticked.clear()
            thumbs.map { it.pageId }.filterTo(ticked, which)
            for ((id, view) in pages) mark(view, id in ticked)
            count()
        }
        count()
        ui.select(go, true)
        center(
            ui.column(
                ui.row(
                    ui.button(R.string.all_pages) { tick { true } },
                    ui.button(R.string.this_page) { tick { it == open } },
                    go,
                    ui.button(R.string.close) { close() },
                ),
                sheet,
            ),
        )
    }

    private fun mark(page: View, on: Boolean) {
        page.background = ui.face(on)
        val name = (page as ViewGroup).getChildAt(1) as TextView
        name.setTextColor(ui.color(if (on) R.color.ink else R.color.chalk))
    }

    /** Small pictures of the pages in rows. [views] is filled with the box of each page. */
    private fun sheet(thumbs: List<Thumb>, marked: Set<String?>, views: MutableMap<String, View> = HashMap(), onClick: (String, View) -> Unit): View {
        val perRow = ((layer.rootView.width - ui.dp(80)) / ui.dp(THUMB_DP + 16)).coerceIn(2, 7)
        val boxes = thumbs.mapIndexed { i, thumb ->
            val name = ui.context.getString(R.string.page_number, i + 1)
            val picture = ImageView(ui.context).apply {
                val bytes = Base64.decode(thumb.data, Base64.DEFAULT)
                setImageBitmap(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
                contentDescription = name
                layoutParams = LinearLayout.LayoutParams(ui.dp(THUMB_DP), ui.dp(THUMB_DP))
            }
            ui.column(picture, ui.label(name, R.color.chalk, 13f).apply { gravity = Gravity.CENTER }).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(ui.dp(5), ui.dp(5), ui.dp(5), ui.dp(5))
                layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { setMargins(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3)) }
                mark(this, thumb.pageId in marked)
                setOnClickListener { onClick(thumb.pageId, it) }
                views[thumb.pageId] = this
            }
        }
        return ScrollView(ui.context).apply {
            // Gives way to what is above it when there are many pages.
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, 1f)
            addView(ui.column(*boxes.chunked(perRow).map { ui.row(*it.toTypedArray()) }.toTypedArray()))
        }
    }

    fun eraser(button: View) {
        fun kind(name: Int, part: Boolean) = ui.button(name) {
            prefs.erasePart = part
            eraser(button)
        }.also { ui.select(it, prefs.erasePart == part) }
        val sizes = ERASERS_MM.indices.map { i ->
            ui.dot(ui.dp(10 + 8 * i), ui.color(R.color.chalk), ui.context.getString(R.string.eraser_size, i + 1)) {
                prefs.eraser = i
                eraser(button)
            }.also { it.background = if (prefs.eraser == i) ui.face(true) else null }
        }
        open(button, ui.column(ui.row(kind(R.string.erase_stroke, false), kind(R.string.erase_part, true)), ui.row(*sizes.toTypedArray())))
    }

    fun colors(button: View, pick: (Long) -> Unit) = open(
        button,
        ui.column(
            *PALETTE.chunked(6).mapIndexed { r, colors ->
                ui.row(
                    *colors.mapIndexed { i, color ->
                        ui.dot(ui.dp(30), opaque(color), ui.context.getString(R.string.color_label, r * 6 + i + 1)) {
                            close()
                            pick(color)
                        }.also { it.background = if (color == desk.color) ui.face(true) else null }
                    }.toTypedArray(),
                )
            }.toTypedArray(),
        ),
    )

    /** [pxPerUnit] is the page's zoom, so the sample is as thick as the writing will be. */
    fun widths(button: View, pxPerUnit: Float) {
        val sample = Sample(ui.context, desk, pxPerUnit)
        sample.layoutParams = LinearLayout.LayoutParams(ui.dp(280), ui.dp(72))
        val slider = SeekBar(ui.context).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(ui.color(R.color.yellow))
            thumbTintList = progressTintList
            progressBackgroundTintList = ColorStateList.valueOf(ui.color(R.color.chalk))
            contentDescription = context.getString(R.string.width)
            progress = ((desk.width - THINNEST) / (THICKEST - THINNEST) * 100).toInt()
            layoutParams = LinearLayout.LayoutParams(ui.dp(280), ui.dp(48))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, byUser: Boolean) {
                    desk.width = THINNEST + (THICKEST - THINNEST) * value / 100
                    sample.invalidate()
                }

                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        }
        open(button, ui.column(sample, slider))
    }

    /** What the buttons of the panel under «more» do. */
    interface MoreActions {
        fun dock(side: Side)
        fun toggleSmartShapes()
        fun weakPen(pen: WeakPen)
        fun rotate()
        fun toggleSplit()
        fun addFile()
        fun exportPdf()
        fun pageSize()
        fun clearPage()
        fun hideBar()
        fun openSettings()
    }

    fun more(button: View, actions: MoreActions) {
        val papers = listOf(R.string.paper_lines to Background.LINES, R.string.paper_grid to Background.GRID, R.string.paper_blank to Background.BLANK)
        val sides = listOf(R.string.top to Side.TOP, R.string.bottom to Side.BOTTOM, R.string.right to Side.RIGHT, R.string.left to Side.LEFT)
        fun <T> choices(options: List<Pair<Int, T>>, now: T?, choose: (T) -> Unit) = ui.row(
            *options.map { (name, value) ->
                ui.button(name) {
                    close()
                    choose(value)
                }.also { ui.select(it, value == now) }
            }.toTypedArray(),
        )
        val pens = listOf(R.string.weak_pen_off to WeakPen.OFF, R.string.weak_pen_english to WeakPen.ENGLISH, R.string.weak_pen_arabic to WeakPen.ARABIC)
        fun big(name: Int, icon: Int, action: () -> Unit) = ui.tool(name, icon) {
            close()
            action()
        }.apply {
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(0, ui.dp(56), 1f).apply { setMargins(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3)) }
        }
        val rows = listOf(
            listOf(
                big(R.string.rotate, R.drawable.ic_rotate, actions::rotate),
                big(R.string.two_pages, R.drawable.ic_split, actions::toggleSplit).also { ui.select(it, desk.split) },
                big(R.string.add_file, R.drawable.ic_picture, actions::addFile),
                big(R.string.export_pdf, R.drawable.ic_export, actions::exportPdf),
            ),
            listOf(
                big(R.string.page_size, R.drawable.ic_size, actions::pageSize),
                big(R.string.clear_page, R.drawable.ic_delete, actions::clearPage),
                big(R.string.hide_bar, R.drawable.ic_hide, actions::hideBar),
                big(R.string.settings, R.drawable.ic_settings, actions::openSettings),
            ),
        ).map { row -> ui.row(*row.toTypedArray()).apply { layoutParams = LinearLayout.LayoutParams(ui.dp(372), WRAP_CONTENT) } }
        open(
            button,
            ui.column(
                *rows.toTypedArray(),
                heading(R.string.weak_pen), choices(pens, prefs.weakPen, actions::weakPen),
                heading(R.string.drawing),
                ui.row(
                    ui.button(R.string.smart_shapes) {
                        close()
                        actions.toggleSmartShapes()
                    }.also { ui.select(it, prefs.smartShapes) },
                ),
                heading(R.string.paper), choices(papers, desk.active.page?.background, desk.active::setBackground),
                heading(R.string.bar_side), choices(sides, prefs.side, actions::dock),
            ),
        )
    }

    private fun heading(text: Int): TextView = ui.label(ui.context.getString(text), R.color.chalk_dim, 13f).apply {
        setPadding(ui.dp(6), ui.dp(6), ui.dp(6), 0)
    }
}

/** A wavy line in the current colour and thickness. */
private class Sample(context: Context, private val desk: Desk, private val pxPerUnit: Float) : View(context) {
    private val renderer = InkRenderer { null }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(context.getColor(R.color.chalk))
        val w = width / pxPerUnit
        val h = height / pxPerUnit
        val points = (0..60).map { InkPoint(w * (0.1f + 0.8f * it / 60), h * (0.5f + 0.2f * sin(it / 6f)), 0) }
        canvas.scale(pxPerUnit, pxPerUnit)
        renderer.stroke(canvas, Stroke("", Tool.PEN, 0xFF000000L or desk.color, desk.width, points))
    }
}
