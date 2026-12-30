package com.sabbora.tablet

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.Surface
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.sabbora.core.doc.ProblemLines
import com.sabbora.core.doc.size
import com.sabbora.core.ink.GapRepair
import com.sabbora.core.ink.Smoothing
import com.sabbora.core.net.Msg
import com.sabbora.core.net.NavKind
import com.sabbora.core.net.Refusal
import com.sabbora.core.net.SplitTo
import com.sabbora.core.net.Thumb
import com.sabbora.core.touch.ZoomWindow

private const val ADD_FILE = 1
private const val PDF = "application/pdf"

/** Other readings of a word are offered for this long. */
private const val CHOICES_MS = 8_000L

/** How far the bar between two pages can go up and down. */
private val SHARES = 0.15f..0.8f

class MainActivity : Activity(), ToolbarActions, Panels.MoreActions {
    private lateinit var ui: Ui
    private lateinit var prefs: Prefs
    private lateinit var desk: Desk
    private lateinit var pageView: PageView
    private lateinit var lowerView: PageView
    private lateinit var strip: StripView
    private lateinit var stripRow: View
    private lateinit var splitBar: SplitBar
    private lateinit var toolbar: Toolbar
    private lateinit var panels: Panels
    private lateinit var hint: TextView
    private lateinit var calculations: Calculations

    /** Holds the bar and [content], in the order that puts the bar on its edge. */
    private lateinit var frame: LinearLayout
    private lateinit var content: View

    /** The pages above each other, or the page and the strip. */
    private lateinit var writing: LinearLayout
    private lateinit var upper: View
    private lateinit var lower: View
    private lateinit var selectionBar: View
    private lateinit var calculate: View
    private lateinit var choiceBar: View
    private lateinit var choiceRow: LinearLayout
    private lateinit var showBar: View
    private var selectingExplained = false
    private var shapesExplained = false
    private var share = 0.5f
    private var quick: Toast? = null

    /** What the small pages that were asked for are for. */
    private var onThumbs: (List<Thumb>) -> Unit = {}
    private val hideChoices = Runnable { desk.neat.dismiss() }
    private lateinit var glass: Glass

    private val activeView get() = if (desk.active === desk.beside) lowerView else pageView
    private val stripShown get() = prefs.strip && !desk.split

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        ui = Ui(this)
        prefs = Prefs(this)
        applyTurn()
        desk = Desk(this, prefs)
        glass = Glass(desk)
        calculations = Calculations(this, desk, prefs)
        pageView = PageView(this, desk, desk.open, glass)
        lowerView = PageView(this, desk, desk.beside, glass)
        strip = StripView(this, desk, desk.open)
        toolbar = Toolbar(ui, desk, prefs, this)
        panels = Panels(ui, desk, prefs, ::refresh)
        splitBar = SplitBar(ui, desk, ::split, ::choosePage, ::shareAt)
        setContentView(layout())

        desk.onInk = ::redraw
        desk.onChange = ::refresh
        desk.onRefused = ::explain
        desk.onStroke = { board, stroke -> if (stripShown && board === desk.open) strip.strokeFinished(stroke) }
        desk.onPlacing = ::toast
        desk.onQuick = ::sayShortly
        desk.onThumbs = { onThumbs(it) }
        desk.onPdf = ::savePdf
        desk.onProblem = calculations::read
        desk.neat.onChoices = ::showChoices
        strip.onMoved = pageView::follow
        for (view in listOf(pageView, lowerView)) view.onZoom = { toolbar.showZoom(activeView.zoom) }
        refresh()
        desk.start()
        if (prefs.weakPen != WeakPen.OFF) desk.neat.prepare { ready -> if (!ready) toast(R.string.weak_pen_failed) }
    }

    override fun onStop() {
        desk.save()
        super.onStop()
    }

    override fun onDestroy() {
        calculations.close()
        desk.close()
        super.onDestroy()
    }

    /** The screen was turned. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        dock(prefs.side)
    }

    @Suppress("DEPRECATION") // The replacement needs Android 11; this also covers older tablets.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
    }

    // Layout

    private fun layout(): View {
        hint = ui.label("", R.color.ink, 20f).apply { gravity = Gravity.CENTER }
        calculate = ui.tool(R.string.calculate, R.drawable.ic_calculator) { if (!calculations.calculate()) toast(R.string.needs_link) }
        selectionBar = ui.panel(
            ui.row(
                calculate,
                ui.tool(R.string.copy, R.drawable.ic_copy) { desk.active.picked.copy() },
                ui.tool(R.string.delete, R.drawable.ic_delete) { desk.active.picked.delete() },
                ui.tool(R.string.done_selecting, R.drawable.ic_check) { desk.placed() },
            ),
        )
        showBar = ui.tool(R.string.show_bar, R.drawable.ic_more) { showBar(true) }.apply { visibility = View.GONE }
        choiceRow = ui.row()
        choiceBar = HandProof(this).apply {
            addView(ui.panel(choiceRow))
            visibility = View.GONE
        }
        stripRow = stripRow()
        upper = FrameLayout(this).apply {
            addView(pageView, MATCH_PARENT, MATCH_PARENT)
            addView(hint, MATCH_PARENT, MATCH_PARENT)
        }
        lower = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(splitBar.view, MATCH_PARENT, ui.dp(50))
            addView(lowerView, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }
        writing = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            for (part in listOf(upper, lower, stripRow)) addView(part, LinearLayout.LayoutParams(MATCH_PARENT, 0, 0.5f))
        }
        content = FrameLayout(this).apply {
            addView(writing, MATCH_PARENT, MATCH_PARENT)
            for (bar in listOf(selectionBar, choiceBar)) {
                addView(bar, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = ui.dp(8) })
            }
        }
        frame = LinearLayout(this).apply { layoutDirection = View.LAYOUT_DIRECTION_LTR }
        dock(prefs.side)
        return FrameLayout(this).apply {
            addView(frame, MATCH_PARENT, MATCH_PARENT)
            addView(showBar)
            addView(panels.layer, MATCH_PARENT, MATCH_PARENT)
        }
    }

    override fun dock(side: Side) {
        prefs.side = side
        val flat = side == Side.TOP || side == Side.BOTTOM
        val rest = if (flat) LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f) else LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)
        frame.removeAllViews()
        frame.orientation = if (flat) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        val thick = ui.dp(toolbar.dock(side))
        val bar = if (flat) LinearLayout.LayoutParams(MATCH_PARENT, thick) else LinearLayout.LayoutParams(thick, MATCH_PARENT)
        frame.addView(content, rest)
        frame.addView(toolbar.view, if (side == Side.TOP || side == Side.LEFT) 0 else 1, bar)
        val corner = when (side) {
            Side.TOP -> Gravity.TOP or Gravity.LEFT
            Side.BOTTOM -> Gravity.BOTTOM or Gravity.LEFT
            Side.RIGHT -> Gravity.TOP or Gravity.RIGHT
            Side.LEFT -> Gravity.TOP or Gravity.LEFT
        }
        showBar.layoutParams = FrameLayout.LayoutParams(ui.dp(76), ui.dp(50), corner).apply { setMargins(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(6)) }
    }

    private fun showBar(show: Boolean) {
        toolbar.view.visibility = if (show) View.VISIBLE else View.GONE
        showBar.visibility = if (show) View.GONE else View.VISIBLE
    }

    override fun hideBar() = showBar(false)

    private fun stripRow(): View {
        val side = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getColor(R.color.board))
            setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4))
        }
        fun step(name: Int, move: ZoomWindow.() -> Unit) = side.addView(
            ui.button(name) { strip.step(move) },
            LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { setMargins(0, ui.dp(2), 0, ui.dp(2)) },
        )
        step(R.string.strip_on) { advance() }
        step(R.string.strip_back) { back() }
        step(R.string.new_line) { newLine() }
        return LinearLayout(this).apply {
            addView(strip, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
            addView(HandProof(context).apply { addView(side, MATCH_PARENT, MATCH_PARENT) }, ui.dp(92), MATCH_PARENT)
        }
    }

    // State to screen

    private fun redraw() {
        pageView.invalidate()
        if (desk.split) lowerView.invalidate()
        if (stripShown) strip.invalidate()
    }

    private fun refresh() {
        redraw()
        desk.neat.check()
        val split = desk.split
        lower.visibility = if (split) View.VISIBLE else View.GONE
        stripRow.visibility = if (stripShown) View.VISIBLE else View.GONE
        shareOut(if (split) share else 0.5f)
        pageView.refresh()
        lowerView.refresh()
        strip.refresh()
        pageView.strip = if (stripShown) strip else null
        hint.visibility = if (desk.open.page == null) View.VISIBLE else View.GONE
        hint.say(getString(if (desk.opening) R.string.opening else R.string.connect_first))
        val picked = desk.active.picked.strokes
        selectionBar.visibility = if (picked.isEmpty()) View.GONE else View.VISIBLE
        calculate.visibility = if (ProblemLines.ink(picked).isEmpty()) View.GONE else View.VISIBLE
        if (!desk.online) calculations.offline()
        splitBar.refresh()
        toolbar.refresh(activeView.zoom)
    }

    /** Gives the upper page this part of the height. */
    private fun shareOut(part: Float) {
        val top = upper.layoutParams as LinearLayout.LayoutParams
        if (top.weight == part) return
        top.weight = part
        (lower.layoutParams as LinearLayout.LayoutParams).weight = 1 - part
        writing.requestLayout()
    }

    private fun shareAt(screenY: Float) {
        val at = IntArray(2).also(writing::getLocationOnScreen)
        share = ((screenY - at[1] - splitBar.view.height / 2) / writing.height).coerceIn(SHARES.start, SHARES.endInclusive)
        shareOut(share)
    }

    private fun showStrip(show: Boolean) {
        prefs.strip = show
        refresh()
    }

    /** Other readings of the word that was just replaced, and the way back to the handwriting. */
    private fun showChoices() {
        val readings = desk.neat.choices
        choiceBar.removeCallbacks(hideChoices)
        choiceBar.visibility = if (readings.isEmpty()) View.GONE else View.VISIBLE
        choiceRow.removeAllViews()
        if (readings.isEmpty()) return
        readings.forEachIndexed { i, reading ->
            choiceRow.addView(ui.button(reading) { if (i > 0) desk.neat.choose(reading) }.also { ui.select(it, i == 0) })
        }
        choiceRow.addView(ui.button(R.string.as_written) { desk.neat.choose(null) })
        // In the half of the screen where the pen is not writing.
        val low = glass.penY < window.decorView.height / 2
        choiceBar.layoutParams = (choiceBar.layoutParams as FrameLayout.LayoutParams).apply {
            gravity = (if (low) Gravity.BOTTOM else Gravity.TOP) or Gravity.CENTER_HORIZONTAL
            bottomMargin = ui.dp(8)
        }
        choiceBar.postDelayed(hideChoices, CHOICES_MS)
    }

    private fun explain(reason: Refusal) = toast(
        when (reason) {
            Refusal.PIN -> R.string.refused_pin
            Refusal.BLOCKED -> R.string.refused_blocked
            Refusal.VERSION -> R.string.refused_version
        },
    )

    private fun toast(text: Int) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    /** Says what a gesture did. Quick ones follow each other, so the last one wins. */
    private fun sayShortly(text: Int) {
        quick?.cancel()
        quick = Toast.makeText(this, text, Toast.LENGTH_SHORT).also { it.show() }
    }

    // The bar

    override fun pick(mode: Mode, button: View) {
        val again = desk.mode == mode
        if (!again) desk.mode = mode
        refresh()
        when {
            mode == Mode.SHAPE -> {
                panels.shapes(button)
                if (!shapesExplained) toast(R.string.how_to_shape)
                shapesExplained = true
            }
            mode == Mode.ERASER && again -> panels.eraser(button)
            (mode == Mode.PEN || mode == Mode.HIGHLIGHTER) && again -> openWidths(button)
            mode == Mode.SELECT && !selectingExplained -> {
                selectingExplained = true
                toast(R.string.how_to_select)
            }
        }
    }

    override fun color(color: Long) {
        if (!Toolbar.isQuick(color)) prefs.extraColor = color
        desk.color = color
        refresh()
    }

    override fun openColors(button: View) = panels.colors(button, ::color)

    override fun openWidths(button: View) = panels.widths(button, activeView.pxPerPageUnit)

    override fun toggleHand() {
        prefs.restingHand = !prefs.restingHand
        pageView.followRules()
        strip.followRules()
        toast(if (prefs.restingHand) R.string.hand_on_hint else R.string.hand_off_hint)
        refresh()
    }

    override fun zoomBy(factor: Float) = activeView.zoomBy(factor)

    override fun fitWidth() = activeView.fitWidth()

    override fun go(kind: NavKind) {
        if (!desk.go(kind)) toast(R.string.needs_link)
    }

    override fun toggleStrip() {
        // There is no room for a second page and the strip.
        val show = desk.split || !prefs.strip
        if (desk.split) desk.split(SplitTo.CLOSE)
        showStrip(show)
    }

    override fun explainLink() = toast(if (desk.online) R.string.online_hint else R.string.offline_hint)

    override fun toggleCalculator() = calculations.toggle()

    override fun openMore(button: View) = panels.more(button, this)

    // The panel under «more»

    override fun toggleSmartShapes() {
        prefs.smartShapes = !prefs.smartShapes
        toast(if (prefs.smartShapes) R.string.smart_shapes_on else R.string.smart_shapes_off)
    }

    override fun weakPen(pen: WeakPen) {
        prefs.weakPen = pen
        desk.settingsChanged()
        if (pen != WeakPen.OFF) sayShortly(R.string.weak_pen_loading)
        desk.neat.prepare { ready ->
            if (prefs.weakPen == pen) sayShortly(if (ready) R.string.weak_pen_ready else R.string.weak_pen_failed)
        }
        if (pen == WeakPen.OFF) sayShortly(R.string.weak_pen_stopped)
    }

    override fun pageSize() {
        desk.active.page?.let { askPageSize(ui, it.size, desk.active::resize) }
    }

    override fun clearPage() {
        desk.active.clearPage()
        toast(R.string.cleared)
    }

    override fun toggleSplit() = split(if (desk.split) SplitTo.CLOSE else SplitTo.OPEN)

    private fun split(to: SplitTo) {
        if (!desk.split(to)) toast(R.string.needs_link)
    }

    private fun askThumbs(use: (List<Thumb>) -> Unit) {
        onThumbs = use
        if (!desk.askThumbs()) toast(R.string.needs_link)
    }

    private fun choosePage() = askThumbs { thumbs ->
        panels.choosePage(thumbs, desk.beside.page?.id) { if (!desk.split(SplitTo.PAGE, it)) toast(R.string.needs_link) }
    }

    override fun exportPdf() = askThumbs { thumbs ->
        panels.exportPages(thumbs, desk.active.page?.id) { toast(if (desk.export(it)) R.string.pdf_coming else R.string.needs_link) }
    }

    private fun savePdf(pdf: Msg.Pdf) {
        val data = pdf.data ?: return toast(R.string.pdf_too_large)
        desk.pictures.later({ saveToDownloads(applicationContext, pdf.name, Base64.decode(data, Base64.DEFAULT)) }) { saved ->
            saved.onSuccess { Toast.makeText(this, getString(R.string.pdf_saved, it), Toast.LENGTH_LONG).show() }
                .onFailure { toast(R.string.pdf_not_saved) }
        }
    }

    override fun addFile() {
        val open = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", PDF))
        try {
            startActivityForResult(open, ADD_FILE)
        } catch (_: ActivityNotFoundException) {
            toast(R.string.no_files_app)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode == ADD_FILE && resultCode == RESULT_OK && uri != null) bringIn(uri)
    }

    /** An image goes on the page that is written on, a PDF becomes pages of its own. */
    private fun bringIn(uri: Uri) {
        val type = contentResolver.getType(uri)
        val pdf = type == PDF || type == null && uri.path.orEmpty().endsWith(".pdf", ignoreCase = true)
        // The laptop keeps the pages.
        if (pdf && !desk.online) return toast(R.string.needs_link)
        toast(R.string.file_coming)
        if (pdf) {
            desk.pictures.later({ desk.pictures.savePdf(contentResolver, uri) }) { pages ->
                pages.onSuccess { if (!desk.insert(it)) toast(R.string.needs_link) }.onFailure { toast(R.string.file_failed) }
            }
        } else {
            desk.pictures.later({ desk.pictures.saveImage(contentResolver, uri) }) { image ->
                image.onSuccess { desk.active.addPicture(it.id, it.shape) }.onFailure { toast(R.string.file_failed) }
            }
        }
    }

    /** A quarter turn. The screen then stays that way, however the tablet is held. */
    @Suppress("DEPRECATION") // The replacement needs Android 11.
    override fun rotate() {
        val rotation = windowManager.defaultDisplay.rotation
        val now = when {
            prefs.turn != Turn.AUTO -> prefs.turn
            rotation == Surface.ROTATION_180 || rotation == Surface.ROTATION_270 -> Turn.FLIPPED
            else -> Turn.NORMAL
        }
        prefs.turn = when (now) {
            Turn.NORMAL -> Turn.UPRIGHT_FLIPPED
            Turn.UPRIGHT_FLIPPED -> Turn.FLIPPED
            Turn.FLIPPED -> Turn.UPRIGHT
            else -> Turn.NORMAL
        }
        applyTurn()
        panels.turning(::rotate)
    }

    private fun applyTurn() {
        requestedOrientation = when (prefs.turn) {
            Turn.AUTO -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            Turn.NORMAL -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            Turn.FLIPPED -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
            Turn.UPRIGHT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            Turn.UPRIGHT_FLIPPED -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
        }
    }

    // Settings

    override fun openSettings() {
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(ui.dp(24), ui.dp(16), ui.dp(24), ui.dp(8))
        }
        fun choice(title: Int, options: Int, current: Int): Spinner {
            list.addView(heading(title))
            return Spinner(this).apply {
                adapter = ArrayAdapter.createFromResource(context, options, android.R.layout.simple_spinner_dropdown_item)
                setSelection(current)
                minimumHeight = ui.dp(48)
            }.also(list::addView)
        }
        fun field(title: Int, value: String): EditText {
            list.addView(heading(title))
            return EditText(this).apply {
                setText(value)
                inputType = InputType.TYPE_CLASS_PHONE
                textDirection = View.TEXT_DIRECTION_LTR
            }.also(list::addView)
        }

        val repair = choice(R.string.repair, R.array.repair_levels, prefs.repair.ordinal)
        val smoothing = choice(R.string.smoothing, R.array.repair_levels, prefs.smoothing.ordinal)
        val direction = choice(R.string.direction, R.array.directions, if (prefs.rtl) 0 else 1)
        val zoom = choice(R.string.zoom, R.array.zooms, prefs.zoom)
        val reach = choice(R.string.hand_reach, R.array.hand_reaches, prefs.handReach)
        val hand = choice(R.string.writing_hand, R.array.writing_hands, if (prefs.rightHanded) 0 else 1)
        val turn = choice(R.string.turn, R.array.turns, prefs.turn.ordinal)
        val taps = choice(R.string.finger_taps, R.array.finger_tap_choices, if (prefs.fingerTaps) 0 else 1)
        val connection = choice(R.string.connection, R.array.connections, if (prefs.wifi) 1 else 0)
        val address = field(R.string.address, prefs.address)
        val pin = field(R.string.pin, prefs.pin)

        AlertDialog.Builder(this)
            .setTitle(R.string.settings)
            .setView(ScrollView(this).apply { addView(list) })
            .setPositiveButton(R.string.done) { _, _ ->
                prefs.repair = GapRepair.entries[repair.selectedItemPosition]
                prefs.smoothing = Smoothing.entries[smoothing.selectedItemPosition]
                prefs.rtl = direction.selectedItemPosition == 0
                prefs.zoom = zoom.selectedItemPosition
                prefs.handReach = reach.selectedItemPosition
                prefs.rightHanded = hand.selectedItemPosition == 0
                prefs.turn = Turn.entries[turn.selectedItemPosition]
                prefs.fingerTaps = taps.selectedItemPosition == 0
                prefs.wifi = connection.selectedItemPosition == 1
                prefs.address = address.text.toString().trim()
                prefs.pin = pin.text.toString().trim()
                desk.settingsChanged()
                applyTurn()
                strip.rebuild()
                desk.connect()
                refresh()
            }
            .show()
    }

    private fun heading(text: Int) = ui.label(getString(text), R.color.ink, 15f).apply {
        textDirection = View.TEXT_DIRECTION_RTL
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
    }
}
