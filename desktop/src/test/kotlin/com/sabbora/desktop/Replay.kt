package com.sabbora.desktop

import com.sabbora.core.ink.GapRepair
import com.sabbora.core.ink.InkPipeline
import com.sabbora.core.ink.InkPoint
import com.sabbora.core.ink.Smoothing
import com.sabbora.core.touch.FingerTap
import com.sabbora.core.touch.HandRules
import com.sabbora.core.touch.TouchRoles
import java.awt.BasicStroke
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.Line2D
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs

private const val PX_PER_MM = 225.8f / 25.4f

/** One line of the tablet's touch recording, in view pixels. */
class Touch(val t: Long, val action: Char, val id: Int, val x: Float, val y: Float, val size: Float, val scale: Float)

/** A finished stroke in view pixels, and the number of every touch that went into it. */
class Replayed(val points: List<InkPoint>, val touches: List<Int>)

fun readTouches(lines: List<String>): List<Touch> = lines.map { it.split(',') }.filter { it.size == 7 }.map {
    Touch(it[0].toLong(), it[1][0], it[2].toInt(), it[3].toFloat(), it[4].toFloat(), it[5].toFloat(), it[6].toFloat())
}

/** Times at which a recording would have counted as a tap with two or three fingers. */
fun replayTaps(all: List<Touch>): List<Pair<Long, Int>> {
    val roles = TouchRoles(HandRules(restingHand = true, maxPenMm = 0.62f))
    val taps = FingerTap(0.62f)
    return all.mapNotNull { e ->
        val x = e.x / PX_PER_MM
        val y = e.y / PX_PER_MM
        val size = e.size / PX_PER_MM
        val fingers = when (e.action) {
            'D' -> { taps.onDown(e.id, x, y, size, e.t, roles.area(e.t) == null); roles.onDown(e.id, x, y, size, e.t); 0 }
            'M' -> { taps.onMove(e.id, x, y, size); roles.onMove(e.id, x, y, size, e.t); 0 }
            else -> { roles.onUp(e.id, e.t); taps.onUp(e.id, e.t) }
        }
        if (fingers > 0) e.t to fingers else null
    }
}

/** Runs a recording through the ink code as the tablet app does. */
fun replay(all: List<Touch>, gap: GapRepair, smoothing: Smoothing = Smoothing.MEDIUM, restingHand: Boolean = true): List<Replayed> {
    val out = ArrayList<Replayed>()
    val roles = TouchRoles(HandRules(restingHand, maxPenMm = 0.62f))
    val numbers = HashMap<Int, Int>()
    var scale = 0f
    var pipeline: InkPipeline? = null
    val open = ArrayDeque<Pair<Int, Touch>>()
    var number = -1
    var clock = 0L

    // While a touch is landing, a stroke that ends was written by the touches before it.
    var landing: Pair<Int, Touch>? = null

    fun commit(points: List<InkPoint>) {
        // A stroke starts exactly where its first touch landed, so later touches still open belong to the next one.
        val first = points.first()
        while (open.size > 1 && !(abs(open.first().second.x - first.x) < 0.02f && abs(open.first().second.y - first.y) < 0.02f)) open.removeFirst()
        val length = points.last().t
        val start = open.first().second.t
        val mine = ArrayList<Int>()
        while (open.isNotEmpty() && (mine.isEmpty() || open.first() !== landing && open.first().second.t <= start + length)) mine += open.removeFirst().first
        out += Replayed(points, mine)
    }

    for (e in all) {
        // The app checks for a finished stroke once per frame.
        while (clock + 16 < e.t) {
            clock = if (pipeline?.isWaiting == true) clock + 16 else e.t - 1
            pipeline?.tick(clock)
        }
        val action = when (e.action) {
            'D' -> { numbers[e.id] = ++number; roles.onDown(e.id, e.x / PX_PER_MM, e.y / PX_PER_MM, e.size / PX_PER_MM, e.t) }
            'M' -> roles.onMove(e.id, e.x / PX_PER_MM, e.y / PX_PER_MM, e.size / PX_PER_MM, e.t)
            else -> roles.onUp(e.id, e.t)
        }
        when (action) {
            TouchRoles.Action.PEN_DOWN, TouchRoles.Action.PEN_TAP -> {
                if (scale != e.scale) {
                    pipeline?.tick(Long.MAX_VALUE)
                    scale = e.scale
                    pipeline = InkPipeline(gap, smoothing, PX_PER_MM, ::commit)
                }
                val path = roles.path(e.id)
                val start = path.first()
                open.addLast(numbers.getValue(e.id) to Touch(start.t, 'D', e.id, start.x * PX_PER_MM, start.y * PX_PER_MM, e.size, e.scale))
                landing = open.last()
                pipeline!!.down(start.x * PX_PER_MM, start.y * PX_PER_MM, start.t, roles.handDown)
                landing = null
                for (p in path.drop(1)) pipeline.move(p.x * PX_PER_MM, p.y * PX_PER_MM, p.t)
                if (action == TouchRoles.Action.PEN_TAP) pipeline.up(e.x, e.y, e.t)
            }
            TouchRoles.Action.PEN_MOVE -> pipeline?.move(e.x, e.y, e.t)
            TouchRoles.Action.PEN_UP -> pipeline?.up(e.x, e.y, e.t)
            TouchRoles.Action.PEN_LOST -> pipeline?.lost(roles.lostAt)
            TouchRoles.Action.PEN_CANCEL -> { pipeline?.cancel(); open.removeLastOrNull() }
            TouchRoles.Action.IGNORE -> Unit
        }
    }
    pipeline?.tick(Long.MAX_VALUE)
    return out
}

/** gradlew :desktop:replayTouches --args="touches.csv out-folder" draws what the ink code makes of a recording. */
fun main(args: Array<String>) {
    val touches = readTouches(File(args[0]).readLines())
    val folder = File(args[1]).apply { mkdirs() }
    println("taps with two or three fingers: ${replayTaps(touches)}")
    for (gap in GapRepair.entries) {
        val strokes = replay(touches, gap)
        println("$gap: ${strokes.size} strokes from ${strokes.sumOf { it.touches.size }} touches")
        if (gap == GapRepair.OFF) println("touches that wrote nothing: ${(0 until touches.count { it.action == 'D' }) - strokes.flatMap { it.touches }.toSet()}")
        strokes.chunked(25).forEachIndexed { i, part -> draw(part, File(folder, "$gap-${i + 1}.png")) }
    }
}

/** Real ink dark, guessed ink orange. */
fun draw(strokes: List<Replayed>, file: File) {
    val image = BufferedImage(1920, 1116, BufferedImage.TYPE_INT_RGB)
    val g = image.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    g.color = Color.WHITE
    g.fillRect(0, 0, image.width, image.height)
    for (s in strokes) for ((a, b) in s.points.zipWithNext()) {
        g.color = if (b.guessed) Color(0xE0, 0x70, 0x00) else Color(0x1B, 0x2A, 0x6B)
        g.stroke = BasicStroke(6f * (a.w + b.w) / 2, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g.draw(Line2D.Float(a.x, a.y, b.x, b.y))
    }
    g.dispose()
    ImageIO.write(image, "png", file)
}
