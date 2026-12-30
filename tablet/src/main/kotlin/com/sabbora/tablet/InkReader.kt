package com.sabbora.tablet

import android.content.Context
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Typeface
import com.google.mlkit.common.MlKit
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizer
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.recognition.Ink
import com.google.mlkit.vision.digitalink.recognition.RecognitionContext
import com.google.mlkit.vision.digitalink.recognition.WritingArea
import com.sabbora.core.doc.Bounds
import com.sabbora.core.doc.Letters
import com.sabbora.core.ink.Stroke
import kotlin.math.abs
import kotlin.math.hypot

/** Reads handwriting. Answers come on the main thread. */
interface InkReader {
    fun prepare(language: String, done: (Boolean) -> Unit)

    /** What the ink may say, the most likely first. Nothing if it cannot be read now. */
    fun read(ink: List<Stroke>, language: String, done: (List<String>) -> Unit)
    fun close()
}

/** Google's reader (ML Kit). It runs on the tablet; only the first download of a language needs the internet. */
class GoogleReader(private val context: Context) : InkReader {
    private val ready = HashMap<String, DigitalInkRecognizer>()
    private var started = false

    override fun prepare(language: String, done: (Boolean) -> Unit) {
        if (language in ready) return done(true)
        if (!started) MlKit.initialize(context)
        started = true
        val model = DigitalInkRecognitionModel.builder(DigitalInkRecognitionModelIdentifier.fromLanguageTag(language)!!).build()
        RemoteModelManager.getInstance().download(model, DownloadConditions.Builder().build())
            .addOnSuccessListener {
                ready.getOrPut(language) { DigitalInkRecognition.getClient(DigitalInkRecognizerOptions.builder(model).setMaxResultCount(6).build()) }
                done(true)
            }
            .addOnFailureListener { done(false) }
    }

    override fun read(ink: List<Stroke>, language: String, done: (List<String>) -> Unit) {
        val reader = ready[language]
        if (reader == null) {
            // The app was started with the setting already on. The next words will be read.
            prepare(language) {}
            return done(emptyList())
        }
        val box = Bounds.of(ink) ?: return done(emptyList())
        val written = Ink.builder()
        var began = 0L
        for (stroke in ink) {
            val line = Ink.Stroke.builder()
            for (p in stroke.points) line.addPoint(Ink.Point.create(p.x - box.left, p.y - box.top, began + p.t))
            written.addStroke(line.build())
            began += stroke.points.last().t + BETWEEN_MS
        }
        val area = WritingArea(box.right - box.left, box.bottom - box.top)
        reader.recognize(written.build(), RecognitionContext.builder().setPreContext("").setWritingArea(area).build())
            .addOnSuccessListener { result -> done(result.candidates.map { it.text }) }
            .addOnFailureListener { done(emptyList()) }
    }

    override fun close() = ready.values.forEach(DigitalInkRecognizer::close)

    private companion object {
        /** Strokes do not remember the time between them. */
        const val BETWEEN_MS = 250L
    }
}

private const val EM = 200f
private const val STEP = 2f

/** Points this close to a straight line are left out. */
private const val STRAIGHT = 0.5f

/** Outlines of the tablet's own handwriting-like font. Arabic comes from its Naskh font. */
class FontLetters : Letters {
    private val paint = Paint().apply {
        textSize = EM
        typeface = Typeface.create("casual", Typeface.NORMAL)
    }

    override fun outlines(text: String): List<List<Pair<Float, Float>>> {
        val path = Path().also { paint.getTextPath(text, 0, text.length, 0f, 0f, it) }
        val measure = PathMeasure(path, true)
        val at = FloatArray(2)
        val out = ArrayList<List<Pair<Float, Float>>>()
        do {
            val length = measure.length
            if (length <= 0) continue
            val parts = (length / STEP).toInt().coerceAtLeast(4)
            val points = (0..parts).map { i ->
                measure.getPosTan(length * i / parts, at, null)
                at[0] to at[1]
            }
            out += fewer(points).map { it.first / EM to it.second / EM }
        } while (measure.nextContour())
        return out
    }

    private fun fewer(points: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
        val kept = arrayListOf(points[0])
        var from = 0
        for (i in 2 until points.size) {
            val (ax, ay) = points[from]
            val (bx, by) = points[i]
            val length = hypot(bx - ax, by - ay).coerceAtLeast(0.001f)
            val strays = (from + 1 until i).any { abs((bx - ax) * (points[it].second - ay) - (by - ay) * (points[it].first - ax)) / length > STRAIGHT }
            if (strays) {
                from = i - 1
                kept += points[from]
            }
        }
        kept += points.last()
        return kept
    }
}
