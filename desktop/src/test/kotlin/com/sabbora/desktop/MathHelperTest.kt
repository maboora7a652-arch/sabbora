package com.sabbora.desktop

import com.sabbora.core.ink.InkPoint
import com.sabbora.core.ink.Stroke
import com.sabbora.core.ink.Tool
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MathHelperTest {
    @TempDir
    lateinit var folder: File

    private var next = 0
    private fun stroke(vararg at: Pair<Int, Int>) =
        Stroke("s${next++}", Tool.PEN, 0xFF1B2A6B, 4f, at.toList().zipWithNext().flatMap { (a, b) ->
            (0..9).map { InkPoint(a.first + (b.first - a.first) * it / 10f, a.second + (b.second - a.second) * it / 10f, 0) }
        } + InkPoint(at.last().first.toFloat(), at.last().second.toFloat(), 0))

    @Test
    fun `without the model it says so, and a reader that falls over is an error and nothing more`() {
        MathHelper(folder).use { assertFalse(it.present) }
        for (name in listOf("encoder.onnx", "cross.onnx", "decoder.onnx", "tokenizer.json")) File(folder, name).writeText("not a model")
        MathHelper(folder).use {
            assertTrue(it.present)
            repeat(2) { _ -> assertFailsWith<IOException> { it.read(listOf(stroke(0 to 0, 50 to 50))) } }
        }
    }

    /** Only where the model is, which is too large to come with the sources. */
    @Test
    fun `reads what is written, line by line, and nothing for a picture`() {
        val model = File("../models/math")
        assumeTrue(MathReader.isIn(model))
        val seven = arrayOf(0 to 0, 40 to 0, 15 to 70)
        fun at(x: Int, y: Int, vararg p: Pair<Int, Int>) = stroke(*p.map { it.first + x to it.second + y }.toTypedArray())
        val first = listOf(at(0, 0, *seven), at(70, 35, 0 to 0, 40 to 0), at(90, 15, 0 to 0, 0 to 40), at(140, 0, 20 to 0, 20 to 70))
        val second = listOf(at(0, 160, *seven), at(60, 160, *seven))
        MathHelper(model).use {
            val read = it.read(second + first)
            assertEquals(listOf("7+1", "77"), read.lines.map { line -> line.replace(" ", "") })
            assertTrue(read.sure > 0.3f, "${read.sure}")
            assertEquals(emptyList(), it.read(listOf(stroke(0 to 0, 1 to 1).copy(picture = "p"))).lines)
        }
    }
}
