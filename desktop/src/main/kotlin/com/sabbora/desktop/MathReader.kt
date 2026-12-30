package com.sabbora.desktop

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.sabbora.core.doc.ProblemLines
import com.sabbora.core.ink.Stroke
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.awt.BasicStroke
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import java.awt.image.DataBufferByte
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.exp
import kotlin.math.ln

/** [lines] are LaTeX. [sure] is how sure the reader was of the sign it doubted most, and [likely] of all of them, up to 1. */
@Serializable
class Reading(val lines: List<String>, val sure: Float, val likely: Float = sure)

/** Someone who selects a whole page does not wait minutes for it. */
private const val MOST_LINES = 12

/** Writing that was turned the wrong way is read as something else, with less than this. */
private const val DOUBTFUL = 0.85f

/** The picture the reader takes. The writing fills its top left corner. */
private const val SIDE = 448

/** The proportions the reader was tried with: a line this high, this wide at most, with this pen and this margin. */
private const val LINE_HIGH = 100f
private const val LINE_WIDE = 1400f
private const val PEN = 3.2f
private const val MARGIN = 12f

/** The mean and spread of the pictures the reader has learned from. */
private const val MEAN = 0.9545467f
private const val SPREAD = 0.15394445f

private const val START = 0
private const val END = 2
private const val LONGEST = 200

/** Reads handwritten problems. */
interface ProblemReader : Closeable {
    /** Whether there is anything to read with. */
    val present: Boolean

    /** Takes seconds. Throws [java.io.IOException] if it fails. */
    fun read(strokes: List<Stroke>): Reading
}

/** Reads handwritten problems with a model on this laptop. Nothing leaves it. */
class MathReader(folder: File) : Closeable {
    private val model = Model(folder)

    fun read(strokes: List<Stroke>): Reading {
        val ink = ProblemLines.ink(strokes)
        if (ink.isEmpty()) return Reading(emptyList(), 0f)
        if (!ProblemLines.mayBeSideways(ink)) return readLines(ink)
        val turned = listOf(true, false).map { readLines(ProblemLines.turned(ink, it)) }.maxBy { it.likely }
        return if (turned.likely >= DOUBTFUL) turned else maxOf(turned, readLines(ink), compareBy { it.likely })
    }

    private fun readLines(ink: List<Stroke>): Reading {
        val lines = ProblemLines.split(ink).take(MOST_LINES).map { model.read(picture(it)) }
        return Reading(lines.map { it.lines.single() }, lines.minOf { it.sure }, lines.map { it.likely }.average().toFloat())
    }

    override fun close() = model.close()

    companion object {
        private val PARTS = listOf("encoder.onnx", "cross.onnx", "decoder.onnx", "tokenizer.json")

        fun isIn(folder: File) = PARTS.all { File(folder, it).isFile }

        /** Black ink on white, as large as fits. */
        internal fun picture(line: List<Stroke>): BufferedImage {
            val all = line.flatMap { it.points }
            val left = all.minOf { it.x }
            val top = all.minOf { it.y }
            val wide = (all.maxOf { it.x } - left).coerceAtLeast(1f)
            val high = (all.maxOf { it.y } - top).coerceAtLeast(1f)
            val scale = minOf(LINE_HIGH / high, LINE_WIDE / wide)
            val fit = (SIDE - 1) / (maxOf(wide, high) * scale + 2 * MARGIN)
            val k = scale * fit
            val image = BufferedImage(
                ((wide * scale + 2 * MARGIN) * fit).toInt().coerceIn(1, SIDE),
                ((high * scale + 2 * MARGIN) * fit).toInt().coerceIn(1, SIDE),
                BufferedImage.TYPE_BYTE_GRAY,
            )
            val g = image.createGraphics()
            g.color = Color.WHITE
            g.fillRect(0, 0, image.width, image.height)
            g.color = Color.BLACK
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
            g.stroke = BasicStroke(PEN * fit, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            for (stroke in line) {
                val path = Path2D.Float(Path2D.WIND_NON_ZERO)
                stroke.points.forEachIndexed { i, p ->
                    val x = (p.x - left) * k + MARGIN * fit
                    val y = (p.y - top) * k + MARGIN * fit
                    if (i == 0 || p.jump) path.moveTo(x, y) else path.lineTo(x, y)
                    if (stroke.points.size == 1) path.lineTo(x, y)
                }
                if (stroke.fill) g.fill(path) else g.draw(path)
            }
            g.dispose()
            return image
        }
    }

    /** The three parts of the model: it looks at the picture once, then writes one sign after another. */
    private class Model(folder: File) : Closeable {
        private val env = OrtEnvironment.getEnvironment()
        private val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(maxOf(2, Runtime.getRuntime().availableProcessors() / 4))
            setCPUArenaAllocator(false)
        }
        private val encoder = env.createSession(File(folder, "encoder.onnx").path, options)
        private val cross = env.createSession(File(folder, "cross.onnx").path, options)
        private val decoder = env.createSession(File(folder, "decoder.onnx").path, options)
        private val signs = signs(File(folder, "tokenizer.json"))

        fun read(image: BufferedImage): Reading {
            val pixels = OnnxTensor.createTensor(env, FloatBuffer.wrap(numbers(image)), longArrayOf(1, 1, SIDE.toLong(), SIDE.toLong()))
            val seen = pixels.use { encoder.run(mapOf("pixels" to it)) }
            val looked = seen.use { cross.run(mapOf("encoded" to it[0] as OnnxTensor)) }
            return looked.use { write(it.associate { (name, value) -> name to value as OnnxTensor }) }
        }

        private fun write(looked: Map<String, OnnxTensor>): Reading {
            val written = ArrayList<Int>()
            val sure = ArrayList<Double>()
            var sign = START
            var before: OrtSession.Result? = null
            val nothing = OnnxTensor.createTensor(env, FloatBuffer.allocate(0), longArrayOf(1, HEADS, 0, HEAD_SIZE))
            val pasts = decoder.inputNames.filter { it.startsWith("past") }
            try {
                while (written.size < LONGEST) {
                    val past = before?.associate { (name, value) -> name.replace("present", "past") to value }
                    val id = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(sign.toLong())), longArrayOf(1, 1))
                    val at = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(written.size.toLong())), longArrayOf(1))
                    val inputs = looked + pasts.associateWith { (past?.get(it) ?: nothing) as OnnxTensor } + mapOf("input_ids" to id, "position" to at)
                    val next = id.use { at.use { decoder.run(inputs) } }
                    before?.close()
                    before = next
                    val scores = (next["logits"].get() as OnnxTensor).floatBuffer.let { b -> FloatArray(b.remaining()).also(b::get) }
                    sign = scores.indices.maxBy { scores[it] }
                    if (sign == END) break
                    // Some answers are wrapped in \[ \] and some are not. That says nothing about the writing.
                    if (signs[sign]?.contains(WRAPPER) == false) sure += 1 / scores.sumOf { exp((it - scores[sign]).toDouble()) }
                    written += sign
                }
            } finally {
                before?.close()
                nothing.close()
            }
            if (sure.isEmpty()) return Reading(listOf(""), 0f)
            return Reading(listOf(text(written)), sure.min().toFloat(), exp(sure.sumOf(::ln) / sure.size).toFloat())
        }

        private fun text(written: List<Int>): String {
            val bytes = written.joinToString("") { signs[it].orEmpty() }.mapNotNull { BYTES[it]?.toByte() }
            return bytes.toByteArray().toString(Charsets.UTF_8).replace(WRAPPER, " ").trim()
        }

        override fun close() {
            for (part in listOf(encoder, cross, decoder, options)) part.close()
        }

        private companion object {
            val WRAPPER = Regex("""\\[\[\]]""")
            const val HEADS = 16L
            const val HEAD_SIZE = 64L

            /** The signs are written with printable letters in place of bytes, as in GPT-2. */
            val BYTES: Map<Char, Int> = buildMap {
                val plain = (33..126) + (161..172) + (174..255)
                plain.forEach { put(it.toChar(), it) }
                (0..255).filter { it !in plain }.forEachIndexed { i, b -> put((256 + i).toChar(), b) }
            }

            fun signs(file: File): Map<Int, String> {
                val all = Json.parseToJsonElement(file.readText()).jsonObject
                val signs = all.getValue("model").jsonObject.getValue("vocab").jsonObject.entries.associateTo(HashMap()) { (sign, id) -> id.jsonPrimitive.int to sign }
                // Marks for the start and the end are not part of the text.
                all.getValue("added_tokens").jsonArray.forEach { signs.remove(it.jsonObject.getValue("id").jsonPrimitive.int) }
                return signs
            }

            fun numbers(image: BufferedImage): FloatArray {
                val out = FloatArray(SIDE * SIDE)
                val gray = (image.raster.dataBuffer as DataBufferByte).data
                for (y in 0 until image.height) {
                    for (x in 0 until image.width) out[y * SIDE + x] = ((gray[y * image.width + x].toInt() and 0xFF) / 255f - MEAN) / SPREAD
                }
                return out
            }
        }
    }
}
