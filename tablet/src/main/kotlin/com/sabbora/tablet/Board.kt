package com.sabbora.tablet

import android.graphics.PointF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import com.sabbora.core.doc.Background
import com.sabbora.core.doc.Edit
import com.sabbora.core.doc.Eraser
import com.sabbora.core.doc.Page
import com.sabbora.core.doc.PageSize
import com.sabbora.core.doc.PageState
import com.sabbora.core.doc.PlacedStroke
import com.sabbora.core.doc.Selection
import com.sabbora.core.doc.ShapeGuess
import com.sabbora.core.doc.Shapes
import com.sabbora.core.doc.pictureStroke
import com.sabbora.core.doc.resized
import com.sabbora.core.ink.GapRepair
import com.sabbora.core.ink.InkPipeline
import com.sabbora.core.ink.InkPoint
import com.sabbora.core.ink.Smoothing
import com.sabbora.core.ink.Stroke
import com.sabbora.core.ink.Tool
import com.sabbora.core.net.Msg
import java.util.UUID
import kotlin.math.hypot

private const val HIGHLIGHT_ALPHA = 0x66L
private const val HIGHLIGHT_WIDTH = 6f

/** A lift shorter than this is the panel losing the pen, so a drag goes on. */
private const val DROPOUT_MS = 28L

/** Enough points to look right while a shape is being dragged. */
private const val LIVE_SHAPE_STEP = 25f

/** A pen that stays within [HOLD_MM] for this long asks for its shape to be made clean. A soft tip creeps while it is held. */
private const val HOLD_MS = 350L
private const val HOLD_MM = 1.6f

/** One page on screen and what is being done on it. Main thread only. */
class Board(private val desk: Desk) {
    private val main = Handler(Looper.getMainLooper())
    private var state: PageState? = null
    val prefs get() = desk.prefs
    val mode get() = desk.mode
    val color get() = desk.color
    private val width get() = desk.width

    /** Place in the notebook, and how many pages that has. */
    var pageIndex = 0
        private set
    var pageCount = 0
    var laser: PointF? = null
        private set

    val page: Page? get() = state?.page
    val canUndo get() = state?.canUndo == true
    val canRedo get() = state?.canRedo == true

    /** The strokes caught with the selection tool. */
    val picked = Picked(this)

    /** Where the eraser is, for display. */
    val eraserAt: PointF? get() = lastErase
    val eraserMm get() = ERASERS_MM[prefs.eraser]

    /** Finished strokes, without those under the eraser or being dragged right now. */
    var strokes: List<Stroke> = emptyList()
        private set

    /** The stroke being written. */
    val live: Stroke?
        get() {
            snapped?.let { return styled(it) }
            val from = shapeFrom
            val to = shapeTo
            if (from != null && to != null) return styled(shapePoints(from, to, LIVE_SHAPE_STEP))
            return pipeline?.live?.takeIf { it.isNotEmpty() }?.let { styled(it) }
        }

    private var pipeline: InkPipeline? = null
    private var pipelineScale = 0f

    /** How much page a millimetre of glass covered when something was last written. */
    val unitsPerMm get() = pipelineScale
    private var liveId = newId()
    private var lastErase: PointF? = null
    private val erased = LinkedHashSet<String>()

    /** What the partial eraser has left of each stroke so far. */
    private val cut = HashMap<String, List<Stroke>>()
    private var shapeFrom: PointF? = null
    private var shapeTo: PointF? = null
    private var shapeMoved = false

    /** The clean shape that has taken the place of what the pen drew. */
    private var snapped: List<InkPoint>? = null
    private var stillAt: PointF? = null
    private val snap = Runnable(::snapShape)

    /** What the page view shows, and whether the laptop still has to hear about it. */
    private var view: Msg.View? = null
    val seen get() = view
    private var viewChanged = false

    /** When a tool other than the pen was lifted. The drag ends once this is no dropout. */
    private var liftedAt: Long? = null
    private var frameWaiting = false

    /** Another tool is about to be taken. */
    fun letGo() {
        finishStroke()
        // The old tool was still on the glass.
        if (shapeFrom != null || snapped != null || lastErase != null || laser != null) penCancel()
        picked.clear()
    }

    /** The page as it was when the app was last open. [pending] are edits the laptop has not had yet. */
    fun reopen(page: Page, pending: List<Edit>) {
        state = PageState(page).also { pending.forEach(it::apply) }
        refreshStrokes()
    }

    /** The laptop sent this page. [pending] are edits it may not have had yet. */
    fun show(snapshot: Msg.Snapshot, pending: List<Edit>) {
        finishStroke()
        val fresh = PageState(snapshot.page)
        pending.distinctBy { it.id }.forEach(fresh::apply)
        // Keep the undo history when the laptop has the same page already.
        if (fresh.page != state?.page) {
            picked.clear()
            state = fresh
        }
        pageIndex = snapshot.index
        pageCount = snapshot.count
        refreshStrokes()
        // The laptop does not remember it from before.
        viewChanged = true
        nextFrame()
    }

    fun close() {
        finishStroke()
        picked.clear()
        state = null
        view = null
        refreshStrokes()
    }

    /** An edit made on the laptop. */
    fun follow(edit: Edit) {
        if (edit.size != null) picked.clear()
        state?.apply(edit)
        picked.check()
        refreshStrokes()
    }

    // The pen, in page units. unitsPerMm is how much page one millimetre of glass covers.

    /** [besideHand]: a hand rests on the glass too. */
    fun penDown(x: Float, y: Float, t: Long, unitsPerMm: Float, besideHand: Boolean) {
        if (state == null) return
        desk.active = this
        if (liftedAt?.let { t - it <= DROPOUT_MS } == true) {
            liftedAt = null
            return penMove(x, y, t, unitsPerMm)
        }
        endDrag()
        when (mode) {
            Mode.PEN, Mode.HIGHLIGHTER -> {
                if (pipeline == null || pipelineScale != unitsPerMm) {
                    finishStroke()
                    pipelineScale = unitsPerMm
                    // A weak pen gets all the help there is.
                    val weak = prefs.weakPen != WeakPen.OFF
                    pipeline = InkPipeline(if (weak) GapRepair.STRONG else prefs.repair, if (weak) Smoothing.STRONG else prefs.smoothing, unitsPerMm) { commit(it, handwriting = true) }
                }
                pipeline?.down(x, y, t, besideHand)
                desk.neat.penDown()
                if (pipeline?.live?.size == 1) stillAt = null
                watchHold(x, y)
            }
            Mode.ERASER -> erase(x, y, unitsPerMm)
            Mode.SHAPE -> {
                shapeFrom = PointF(x, y)
                shapeTo = null
            }
            Mode.SELECT -> picked.down(x, y, unitsPerMm)
            Mode.LASER -> point(PointF(x, y))
            Mode.MOVE -> return
        }
        nextFrame()
    }

    fun penMove(x: Float, y: Float, t: Long, unitsPerMm: Float) {
        when (mode) {
            Mode.PEN, Mode.HIGHLIGHTER -> if (snapped == null) {
                pipeline?.move(x, y, t)
                watchHold(x, y)
            }
            Mode.ERASER -> erase(x, y, unitsPerMm)
            Mode.SHAPE -> {
                shapeTo = PointF(x, y)
                shapeMoved = true
            }
            Mode.SELECT -> picked.move(x, y)
            Mode.LASER -> point(PointF(x, y))
            Mode.MOVE -> return
        }
        nextFrame()
    }

    fun penUp(x: Float, y: Float, t: Long) {
        when (mode) {
            Mode.PEN, Mode.HIGHLIGHTER -> {
                if (snapped == null) pipeline?.up(x, y, t) else liftedAt = t
                desk.neat.penChanged()
            }
            Mode.MOVE -> return
            else -> liftedAt = t
        }
        nextFrame()
    }

    /** The panel gave the pen's touch to the hand at [since]. What was written before that stays. */
    fun penLost(since: Long) {
        when (mode) {
            Mode.PEN, Mode.HIGHLIGHTER -> if (snapped == null) pipeline?.lost(since) else liftedAt = since
            Mode.MOVE -> return
            else -> liftedAt = since
        }
        nextFrame()
    }

    private fun endDrag() {
        if (liftedAt == null) return
        liftedAt = null
        when (mode) {
            Mode.ERASER -> finishErase()
            Mode.SHAPE -> finishShape()
            Mode.SELECT -> picked.up()
            Mode.LASER -> point(null)
            Mode.PEN, Mode.HIGHLIGHTER -> snapped?.let {
                snapped = null
                commit(it, handwriting = false)
            }
            Mode.MOVE -> Unit
        }
    }

    private fun watchHold(x: Float, y: Float) {
        if (!prefs.smartShapes) return
        if (stillAt?.let { hypot(x - it.x, y - it.y) <= HOLD_MM * pipelineScale } == true) return
        stillAt = PointF(x, y)
        main.removeCallbacks(snap)
        main.postDelayed(snap, HOLD_MS)
    }

    private fun snapShape() {
        val ink = pipeline ?: return
        if (ink.isWaiting) {
            // The panel may have lost the pen for a moment.
            main.postDelayed(snap, DROPOUT_MS)
            return
        }
        snapped = ShapeGuess.of(ink.live, pipelineScale) ?: return
        ink.cancel()
        shapeMoved = true
        nextFrame()
    }

    /** The touch turned out to be the hand, or a second finger joined it. */
    fun penCancel() {
        liftedAt = null
        shapeFrom = null
        shapeTo = null
        snapped = null
        main.removeCallbacks(snap)
        picked.cancel()
        cut.clear()
        pipeline?.cancel()
        desk.tell(Msg.LiveEnd(liveId))
        liveId = newId()
        erased.clear()
        lastErase = null
        if (laser != null) point(null)
        refreshStrokes()
        nextFrame()
    }

    /** Settings that shape the ink take effect from the next stroke. */
    fun settingsChanged() {
        finishStroke()
        pipeline = null
    }

    fun undo() = change { it.undo(newId()) }

    fun redo() = change { it.redo(newId()) }

    /** Puts a picture in the middle of what is on screen, ready to be moved. [shape] is its width by its height. */
    fun addPicture(id: String, shape: Float) {
        val page = page ?: return
        val seen = view ?: Msg.View(page.id, 0f, 0f, page.width, page.width * 0.6f)
        val high = (minOf(page.width, seen.width) * 0.6f / shape).coerceAtMost(seen.height * 0.7f)
        val x = (seen.left + seen.width / 2).coerceIn(0f, page.width)
        val y = (seen.top + seen.height / 2).coerceIn(0f, page.height)
        val stroke = pictureStroke(newId(), id, x, y, high * shape, high)
        submit(Selection.addPicture(newId(), page, stroke))
        desk.place(this, stroke, R.string.place_picture)
    }

    /** Can be undone like any other edit. */
    fun clearPage() {
        finishStroke()
        picked.clear()
        val page = page ?: return
        if (page.strokes.isNotEmpty()) submit(Edit(newId(), page.id, remove = page.strokes.map { it.id }))
    }

    fun setBackground(background: Background) {
        val page = page ?: return
        if (page.background != background) submit(Edit(newId(), page.id, background = background))
    }

    fun resize(size: PageSize) {
        finishStroke()
        picked.clear()
        submit(resized(newId(), page ?: return, size) ?: return)
    }

    /** Puts something on the page that the pen did not write. */
    fun add(stroke: Stroke) {
        val page = page ?: return
        submit(Edit(newId(), page.id, add = listOf(PlacedStroke(page.strokes.size, stroke))))
    }

    /** How far across the screen this place on the page is, from 0 to 1. */
    fun across(x: Float): Float? = view?.let { (x - it.left) / it.width }

    /** The page view now shows this part of the page, in page units. */
    fun showing(left: Float, top: Float, width: Float, height: Float) {
        val now = Msg.View(page?.id ?: return, left, top, width, height)
        if (now == view) return
        view = now
        viewChanged = true
        nextFrame()
    }

    private fun change(make: (PageState) -> Edit?) {
        finishStroke()
        picked.clear()
        val edit = state?.let(make) ?: return
        desk.send(edit)
        refreshStrokes()
        desk.onChange()
    }

    fun finishStroke() {
        pipeline?.tick(Long.MAX_VALUE)
        endDrag()
    }

    private fun finishShape() {
        val from = shapeFrom
        val to = shapeTo
        shapeFrom = null
        shapeTo = null
        if (from == null || to == null || hypot(to.x - from.x, to.y - from.y) < 2 * width) {
            desk.tell(Msg.LiveEnd(liveId))
            return
        }
        commit(shapePoints(from, to), handwriting = false)
    }

    private fun shapePoints(from: PointF, to: PointF, step: Float? = null): List<InkPoint> =
        if (step == null) Shapes.points(prefs.shape, from.x, from.y, to.x, to.y, width, rows = prefs.rows, columns = prefs.columns)
        else Shapes.points(prefs.shape, from.x, from.y, to.x, to.y, width, step, prefs.rows, prefs.columns)

    private fun commit(points: List<InkPoint>, handwriting: Boolean) {
        val stroke = styled(points)
        liveId = newId()
        submit(Edit(newId(), page?.id ?: return, add = listOf(PlacedStroke(page?.strokes?.size ?: 0, stroke))))
        desk.written(this, stroke, handwriting)
    }

    fun submit(edit: Edit) {
        state?.apply(edit)
        desk.send(edit)
        refreshStrokes()
        desk.onChange()
    }

    private fun styled(points: List<InkPoint>): Stroke =
        if (mode == Mode.HIGHLIGHTER) {
            Stroke(liveId, Tool.HIGHLIGHTER, HIGHLIGHT_ALPHA shl 24 or color, width * HIGHLIGHT_WIDTH, points)
        } else {
            Stroke(liveId, Tool.PEN, 0xFFL shl 24 or color, width, points)
        }

    private fun erase(x: Float, y: Float, unitsPerMm: Float) {
        val from = lastErase ?: PointF(x, y)
        lastErase = PointF(x, y)
        val radius = eraserMm * unitsPerMm
        if (prefs.erasePart) {
            if (cutAlong(from.x, from.y, x, y, radius)) refreshStrokes()
            return
        }
        if (erased.addAll(Eraser.hit(strokes, from.x, from.y, x, y, radius))) refreshStrokes()
    }

    private fun cutAlong(x0: Float, y0: Float, x1: Float, y1: Float, radius: Float): Boolean {
        var changed = false
        for (stroke in page?.strokes.orEmpty()) {
            var touched = false
            val left = (cut[stroke.id] ?: listOf(stroke)).flatMap { piece ->
                Eraser.cut(piece, x0, y0, x1, y1, radius, ::newId)?.also { touched = true } ?: listOf(piece)
            }
            if (touched) {
                cut[stroke.id] = left
                changed = true
            }
        }
        return changed
    }

    private fun finishErase() {
        lastErase = null
        val page = page
        if (cut.isNotEmpty() && page != null) {
            val edit = Selection.rewrite(newId(), page) { cut[it.id] }
            cut.clear()
            submit(edit)
        }
        if (erased.isEmpty()) return
        val edit = Edit(newId(), page?.id ?: return, remove = erased.toList())
        erased.clear()
        submit(edit)
    }

    private fun point(at: PointF?) {
        laser = at
        desk.tell(Msg.Laser(at?.x ?: 0f, at?.y ?: 0f, at != null, page?.id ?: return))
    }

    fun refreshStrokes() {
        val all = state?.page?.strokes.orEmpty()
        val dragged = if (picked.dragging) picked.strokes.mapTo(HashSet()) { it.id } else emptySet()
        strokes = if (erased.isEmpty() && cut.isEmpty() && dragged.isEmpty()) all else {
            all.flatMap { cut[it.id] ?: if (it.id in erased || it.id in dragged) emptyList() else listOf(it) }
        }
    }

    /** Once per screen refresh: close a stroke that is really over, send new ink, redraw. */
    private fun nextFrame() {
        if (frameWaiting) return
        frameWaiting = true
        Choreographer.getInstance().postFrameCallback {
            frameWaiting = false
            val ink = pipeline
            if (ink != null) {
                ink.tick(SystemClock.uptimeMillis())
                val from = ink.takeDirtyFrom()
                if (from < ink.live.size) {
                    val style = styled(emptyList())
                    val fresh = ink.live.subList(from, ink.live.size).toList()
                    desk.tell(Msg.Live(liveId, style.tool, style.color, style.width, from, fresh, page?.id.orEmpty()))
                }
                if (ink.isWaiting) nextFrame()
            }
            val shape = if (shapeMoved) live else null
            shapeMoved = false
            if (shape != null) desk.tell(Msg.Live(liveId, shape.tool, shape.color, shape.width, 0, shape.points, page?.id.orEmpty()))
            if (viewChanged) {
                viewChanged = false
                view?.let(desk::tell)
            }
            liftedAt?.let { if (SystemClock.uptimeMillis() - it > DROPOUT_MS) endDrag() else nextFrame() }
            desk.onInk()
        }
    }

    fun changed() = desk.onChange()

    /** Whatever was selected is where it should be. */
    fun placed() = desk.placed()
    fun dropped() = desk.dropped()

    fun newId() = UUID.randomUUID().toString()
}
