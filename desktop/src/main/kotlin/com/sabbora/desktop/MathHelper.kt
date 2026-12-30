package com.sabbora.desktop

import com.sabbora.core.ink.Stroke
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.io.PrintStream
import java.util.Timer
import java.util.concurrent.TimeUnit
import kotlin.concurrent.schedule

/** The reader takes hundreds of megabytes, so it goes when it has not been needed for this long. */
private const val KEEP_MS = 120_000L

/** A page full of writing takes a few seconds. Longer than this, something is wrong. */
private const val PATIENCE_MS = 60_000L

/**
 * Runs [MathReader] as a program of its own. It is large and made of somebody else's machine code: if it
 * falls over, the notebooks and the link to the tablet must not go with it, and when it ends Windows has
 * all of its memory back.
 */
class MathHelper(private val folder: File) : ProblemReader {
    private var running: Process? = null
    private val timer = Timer("math-helper", true)
    private var uses = 0
    private var closed = false

    override val present get() = MathReader.isIn(folder)

    @Synchronized
    override fun read(strokes: List<Stroke>): Reading {
        if (closed) throw IOException("closed")
        val use = ++uses
        val helper = running?.takeIf { it.isAlive } ?: start().also { running = it }
        val alarm = timer.schedule(PATIENCE_MS) { helper.destroyForcibly() }
        try {
            helper.outputStream.run {
                write((json.encodeToString(strokes) + "\n").toByteArray())
                flush()
            }
            val answer = helper.inputStream.readLine() ?: throw IOException("the reader ended")
            return json.decodeFromString(answer)
        } catch (e: IllegalArgumentException) {
            helper.destroyForcibly()
            throw IOException("not an answer", e)
        } finally {
            alarm.cancel()
            timer.schedule(KEEP_MS) { rest(use) }
        }
    }

    private fun start(): Process {
        val java = File(System.getProperty("java.home"), "bin/java").path
        val builder = ProcessBuilder(java, "-Xmx256m", "-XX:+UseSerialGC", "-Dfile.encoding=UTF-8", "com.sabbora.desktop.MathHelperKt", folder.path)
        // Not on the command line, which has room for only so much.
        builder.environment()["CLASSPATH"] = System.getProperty("java.class.path")
        return builder.redirectError(ProcessBuilder.Redirect.DISCARD).start()
    }

    @Synchronized
    private fun rest(use: Int) {
        if (use == uses) stop()
    }

    /** It ends by itself when nobody can ask it anything any more. */
    private fun stop() {
        val helper = running ?: return
        running = null
        runCatching { helper.outputStream.close() }
        if (!helper.waitFor(1, TimeUnit.SECONDS)) helper.destroyForcibly()
    }

    @Synchronized
    override fun close() {
        closed = true
        timer.cancel()
        stop()
    }
}

private val json = Json { ignoreUnknownKeys = true }

/** One line of JSON each way: strokes in, a [Reading] out. */
fun main(args: Array<String>) {
    // Whatever else is printed must not be taken for an answer.
    val out = PrintStream(java.io.FileOutputStream(java.io.FileDescriptor.out), true, "UTF-8")
    System.setOut(System.err)
    unpackLibraries()
    MathReader(File(args[0])).use { reader ->
        while (true) {
            val line = System.`in`.readLine() ?: break
            out.println(json.encodeToString(reader.read(json.decodeFromString<List<Stroke>>(line))))
        }
    }
}

/**
 * Without this, every start leaves another copy of the libraries in the temporary folder: Windows cannot
 * delete them while they are in use.
 */
private fun unpackLibraries() {
    val folder = File(System.getProperty("java.io.tmpdir"), "sabbora-reader")
    for (name in listOf("onnxruntime.dll", "onnxruntime4j_jni.dll")) {
        val packed = MathHelper::class.java.getResource("/ai/onnxruntime/native/win-x64/$name") ?: return
        val file = File(folder, name)
        if (file.length() == packed.openConnection().contentLengthLong) continue
        folder.mkdirs()
        packed.openStream().use { from -> file.outputStream().use(from::copyTo) }
    }
    System.setProperty("onnxruntime.native.path", folder.path)
}

/** Reads bytes up to the end of the line. Null at the end of the stream. */
private fun java.io.InputStream.readLine(): String? {
    val line = java.io.ByteArrayOutputStream()
    while (true) {
        val b = read()
        if (b < 0) return null
        if (b == '\n'.code) return line.toString(Charsets.UTF_8).trimEnd('\r')
        line.write(b)
    }
}
