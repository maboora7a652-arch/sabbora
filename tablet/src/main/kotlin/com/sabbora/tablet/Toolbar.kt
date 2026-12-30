package com.sabbora.tablet

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.sabbora.core.doc.Shape
import com.sabbora.core.net.NavKind
import kotlin.math.roundToInt

/** Always in the bar. The last place there holds the colour picked most recently from the rest. */
private val QUICK_COLORS = listOf(0x1B2A6BL, 0x111111L, 0xC0392BL, 0x1E7D4FL)
private const val ZOOM_STEP = 1.4f
private const val HEIGHT_DP = 50
private const val FLAT_DP = 56
private const val UPRIGHT_DP = 116
private const val PADDING_DP = 3
private const val GAP_DP = 6

val SHAPE_LOOKS = mapOf(
    Shape.LINE to (R.string.line to R.drawable.ic_line),
    Shape.ARROW to (R.string.arrow to R.drawable.ic_arrow),
    Shape.RECTANGLE to (R.string.rectangle to R.drawable.ic_rectangle),
    Shape.ELLIPSE to (R.string.ellipse to R.drawable.ic_ellipse),
    Shape.TWO_WAY to (R.string.two_way to R.drawable.ic_two_way),
    Shape.DASHED to (R.string.dashed to R.drawable.ic_dashed),
    Shape.WAVE to (R.string.wave to R.drawable.ic_wave),
    Shape.TRIANGLE to (R.string.triangle to R.drawable.ic_triangle),
    Shape.RIGHT_TRIANGLE to (R.string.right_triangle to R.drawable.ic_right_triangle),
    Shape.DIAMOND to (R.string.diamond to R.drawable.ic_diamond),
    Shape.PARALLELOGRAM to (R.string.parallelogram to R.drawable.ic_parallelogram),
    Shape.TRAPEZOID to (R.string.trapezoid to R.drawable.ic_trapezoid),
    Shape.HEXAGON to (R.string.hexagon to R.drawable.ic_hexagon),
    Shape.CUBE to (R.string.cube to R.drawable.ic_cube),
    Shape.CYLINDER to (R.string.cylinder to R.drawable.ic_cylinder),
    Shape.CONE to (R.string.cone to R.drawable.ic_cone),
    Shape.RESISTOR to (R.string.resistor to R.drawable.ic_resistor),
    Shape.CAPACITOR to (R.string.capacitor to R.drawable.ic_capacitor),
    Shape.COIL to (R.string.coil to R.drawable.ic_coil),
    Shape.SOURCE to (R.string.source to R.drawable.ic_source),
    Shape.GROUND to (R.string.ground to R.drawable.ic_ground),
    Shape.SUM to (R.string.sum to R.drawable.ic_sum),
    Shape.AXES to (R.string.axes to R.drawable.ic_axes),
    Shape.GRAPH to (R.string.graph to R.drawable.ic_graph),
    Shape.TABLE to (R.string.table to R.drawable.ic_table),
)

/** What the bar's buttons do. The view passed along is the button, so a panel can open next to it. */
interface ToolbarActions {
    fun pick(mode: Mode, button: View)
    fun color(color: Long)
    fun openColors(button: View)
    fun openWidths(button: View)
    fun toggleHand()
    fun zoomBy(factor: Float)
    fun fitWidth()
    fun go(kind: NavKind)
    fun toggleStrip()
    fun toggleCalculator()
    fun explainLink()
    fun openMore(button: View)
}

/** The bar of tools. It can sit on any edge of the screen. */
class Toolbar(private val ui: Ui, private val desk: Desk, private val prefs: Prefs, private val actions: ToolbarActions) {
    private class Item(val view: View, val widthDp: Int)

    /** Buttons that stay together. On a side edge they fill rows of [perRow]. */
    private class Group(val perRow: Int, val items: List<Item>) {
        val widthDp get() = items.sumOf { it.widthDp + 2 }
    }

    val view = HandProof(ui.context).apply { setBackgroundColor(ui.color(R.color.board)) }

    private val tools = listOf(
        Mode.PEN to ui.tool(R.string.pen, R.drawable.ic_pen) { actions.pick(Mode.PEN, it) },
        Mode.HIGHLIGHTER to ui.tool(R.string.highlighter, R.drawable.ic_highlighter) { actions.pick(Mode.HIGHLIGHTER, it) },
        Mode.ERASER to ui.tool(R.string.eraser, R.drawable.ic_eraser) { actions.pick(Mode.ERASER, it) },
        Mode.SHAPE to ui.tool(R.string.shapes, R.drawable.ic_line) { actions.pick(Mode.SHAPE, it) },
        Mode.SELECT to ui.tool(R.string.select, R.drawable.ic_select) { actions.pick(Mode.SELECT, it) },
        Mode.LASER to ui.tool(R.string.laser, R.drawable.ic_laser) { actions.pick(Mode.LASER, it) },
        Mode.MOVE to ui.tool(R.string.move, R.drawable.ic_move) { actions.pick(Mode.MOVE, it) },
    )
    private val swatches = QUICK_COLORS.mapIndexed { i, color ->
        ui.dot(ui.dp(22), opaque(color), ui.context.getString(R.string.color_label, i + 1)) { actions.color(color) }
    }
    private val extra = ui.dot(ui.dp(22), opaque(prefs.extraColor), ui.context.getString(R.string.color_label, QUICK_COLORS.size + 1)) {
        actions.color(prefs.extraColor)
    }
    private val nib = ui.tool(R.string.width, R.drawable.ic_width) { actions.openWidths(it) }
    private val hand = ui.tool(R.string.hand_on, R.drawable.ic_hand) { actions.toggleHand() }
    private val undo = ui.tool(R.string.undo, R.drawable.ic_undo) { desk.active.undo() }
    private val redo = ui.tool(R.string.redo, R.drawable.ic_redo) { desk.active.redo() }
    private val zoom = ui.label("", R.color.chalk, 13f).apply {
        gravity = Gravity.CENTER
        contentDescription = context.getString(R.string.fit_width)
        setOnClickListener { actions.fitWidth() }
    }
    private val pageLabel = ui.label("", R.color.chalk, 13f).apply { gravity = Gravity.CENTER }
    private val strip = ui.tool(R.string.strip, R.drawable.ic_strip) { actions.toggleStrip() }
    private val status = ui.label("", R.color.chalk_dim, 11f).apply {
        gravity = Gravity.CENTER
        setOnClickListener { actions.explainLink() }
    }
    private var shownShape: Shape? = null

    private val groups = listOf(
        Group(2, tools.map { Item(it.second, 45) }),
        Group(3, (swatches + extra).map { Item(it, 32) } + Item(ui.tool(R.string.colors, R.drawable.ic_palette) { actions.openColors(it) }, 40)),
        Group(2, listOf(Item(nib, 40), Item(hand, 61))),
        Group(2, listOf(Item(undo, 46), Item(redo, 46))),
        Group(
            3,
            listOf(
                Item(ui.tool(R.string.zoom_out, R.drawable.ic_zoom_out) { actions.zoomBy(1 / ZOOM_STEP) }, 38),
                Item(zoom, 44),
                Item(ui.tool(R.string.zoom_in, R.drawable.ic_zoom_in) { actions.zoomBy(ZOOM_STEP) }, 38),
            ),
        ),
        Group(
            3,
            listOf(
                Item(ui.tool(R.string.previous, R.drawable.ic_previous) { actions.go(NavKind.PREVIOUS) }, 42),
                Item(pageLabel, 44),
                Item(ui.tool(R.string.next, R.drawable.ic_next) { actions.go(NavKind.NEXT) }, 42),
            ),
        ),
        Group(
            2,
            listOf(
                Item(ui.tool(R.string.new_page, R.drawable.ic_new_page) { actions.go(NavKind.NEW) }, 42),
                Item(strip, 50),
                Item(ui.tool(R.string.calculator, R.drawable.ic_calculator) { actions.toggleCalculator() }, 44),
                Item(ui.tool(R.string.more, R.drawable.ic_more) { actions.openMore(it) }, 44),
                Item(status, 46),
            ),
        ),
    )

    /** Lays the buttons out for an edge of the screen. Returns how thick the bar is, in dp. */
    fun dock(side: Side): Int {
        for (item in groups.flatMap { it.items }) (item.view.parent as? ViewGroup)?.removeView(item.view)
        view.removeAllViews()
        if (side == Side.LEFT || side == Side.RIGHT) {
            view.addView(upright(), MATCH_PARENT, MATCH_PARENT)
            return UPRIGHT_DP
        }
        val rows = rows(ui.context.resources.configuration.screenWidthDp - 2 * PADDING_DP)
        view.addView(ui.column(*rows.map(::flat).toTypedArray()), MATCH_PARENT, MATCH_PARENT)
        return rows.size * FLAT_DP
    }

    /** One row where the screen is wide enough. Held upright, it takes two. */
    private fun rows(widthDp: Int): List<List<Group>> {
        val rows = arrayListOf(ArrayList<Group>())
        var used = 0
        for (group in groups) {
            if (used + group.widthDp > widthDp && used > 0) {
                rows += ArrayList<Group>()
                used = 0
            }
            rows.last() += group
            used += group.widthDp + GAP_DP
        }
        return rows
    }

    private fun flat(groups: List<Group>): View {
        val row = ui.row().apply { setPadding(ui.dp(PADDING_DP), 0, ui.dp(PADDING_DP), 0) }
        groups.forEachIndexed { i, group ->
            if (i > 0) row.addView(View(ui.context), ui.dp(GAP_DP), 1)
            for (item in group.items) row.addView(item.view, spaced(ui.dp(item.widthDp), ui.dp(HEIGHT_DP), 0f))
        }
        return HorizontalScrollView(ui.context).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(FLAT_DP))
            addView(row, WRAP_CONTENT, MATCH_PARENT)
        }
    }

    private fun upright(): View {
        val column = ui.column().apply { setPadding(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3)) }
        groups.forEachIndexed { i, group ->
            if (i > 0) column.addView(View(ui.context), 1, ui.dp(5))
            for (items in group.items.chunked(group.perRow)) {
                val row = ui.row()
                for (item in items) row.addView(item.view, spaced(0, ui.dp(HEIGHT_DP), 1f))
                column.addView(row, MATCH_PARENT, WRAP_CONTENT)
            }
        }
        return ScrollView(ui.context).apply {
            isVerticalScrollBarEnabled = false
            addView(column, MATCH_PARENT, WRAP_CONTENT)
        }
    }

    private fun spaced(width: Int, height: Int, weight: Float) =
        LinearLayout.LayoutParams(width, height, weight).apply { setMargins(ui.dp(1), ui.dp(1), ui.dp(1), ui.dp(1)) }

    /** Runs after every stroke, so it only touches what has changed. */
    fun refresh(zoomed: Float) {
        for ((mode, button) in tools) ui.select(button, mode == desk.mode)
        if (shownShape != prefs.shape) {
            shownShape = prefs.shape
            ui.setIcon(tools.first { it.first == Mode.SHAPE }.second, SHAPE_LOOKS.getValue(prefs.shape).second)
        }
        ui.recolor(extra, opaque(prefs.extraColor))
        (swatches + extra).forEachIndexed { i, dot ->
            dot.background = if ((QUICK_COLORS.getOrNull(i) ?: prefs.extraColor) == desk.color) ui.face(true) else null
        }
        ui.select(hand, prefs.restingHand)
        val context = ui.context
        hand.say(context.getString(if (prefs.restingHand) R.string.hand_on else R.string.hand_off))
        ui.select(strip, prefs.strip && !desk.split)
        undo.alpha = if (desk.active.canUndo) 1f else 0.4f
        redo.alpha = if (desk.active.canRedo) 1f else 0.4f
        showZoom(zoomed)
        val board = desk.open
        pageLabel.say(if (board.pageCount > 0) context.getString(R.string.page_of, board.pageIndex + 1, board.pageCount) else "")
        status.say(context.getString(if (desk.online) R.string.online else R.string.offline))
        status.setTextColor(ui.color(if (desk.online) R.color.yellow else R.color.chalk_dim))
    }

    fun showZoom(zoomed: Float) {
        zoom.say(ui.context.getString(R.string.percent, (zoomed * 100).roundToInt()))
    }

    companion object {
        fun isQuick(color: Long) = color in QUICK_COLORS
    }
}
