package com.sabbora.desktop

import com.sabbora.core.ink.Stroke
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.time.measureTimedValue

@Serializable
class Written(val name: String, val strokes: List<Stroke>)

/**
 * Reads problems from a file and prints what they say: gradlew :desktop:readProblems --args="problems.json"
 * The file is a JSON list of `{"name": "...", "strokes": [...]}` with strokes as a page keeps them.
 */
fun main(args: Array<String>) {
    val problems = Json { ignoreUnknownKeys = true }.decodeFromString<List<Written>>(File(args[0]).readText())
    MathHelper(File(System.getProperty("sabbora.models"), "math")).use { reader ->
        for (p in problems) {
            val (reading, took) = measureTimedValue { reader.read(p.strokes) }
            println("${p.name}\t${"%.2f".format(java.util.Locale.ROOT, reading.sure)}\t${"%.2f".format(java.util.Locale.ROOT, reading.likely)}\t${took.inWholeMilliseconds} ms\t${reading.lines.joinToString(" | ")}")
        }
        val pid = ProcessHandle.current().children().findFirst().get().pid()
        println(ProcessBuilder("powershell", "-NoProfile", "-c", "\$p=Get-Process -Id $pid;'{0} MB now, {1} MB at most' -f [int](\$p.PrivateMemorySize64/1MB),[int](\$p.PeakWorkingSet64/1MB)").start().inputStream.reader().readText().trim())
    }
}
