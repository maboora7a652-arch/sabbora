package com.sabbora.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.Timer
import kotlin.concurrent.schedule
import kotlin.concurrent.thread

private const val INSTALLER = "Sabbora.msi"
private const val LOOK_EVERY_MS = 6 * 60 * 60 * 1000L

/** The news of a release: update.json beside its files, made by .github/workflows/release.yml. */
@Serializable
class Release(val version: String, val notes: String = "", val size: Long, val sha256: String)

/**
 * Looks for a newer version on the project's page, fetches it when the user says so, and hands it to
 * Windows to install. Nothing is sent but the request for the page.
 */
class Updates(private val folder: File, private val current: String = Program.version, private val home: String = Program.RELEASES) : Closeable {
    /** A newer version that the user has not put off. */
    var offer by mutableStateOf<Release?>(null)
        private set

    /** How much of it is here, from 0 to 1. Null when it is not being fetched. */
    var progress by mutableStateOf<Float?>(null)
        private set
    var failed by mutableStateOf(false)
        private set
    private var later: String? = null
    private val timer = Timer("updates", true)

    fun start() {
        // The one that was installed last is not needed any more.
        File(folder, INSTALLER).delete()
        timer.schedule(0, LOOK_EVERY_MS) { look() }
    }

    /** No network, or no release yet, is nothing to talk about: it looks again later. */
    fun look() {
        if (progress != null) return
        val release = try {
            json.decodeFromString<Release>(fetchText("$home/latest/download/update.json"))
        } catch (_: IOException) {
            return
        } catch (_: SerializationException) {
            return
        }
        if (isNewer(release.version, current) && release.version != later) offer = release
    }

    /** Until the program is opened again. */
    fun putOff() {
        later = offer?.version
        offer = null
        failed = false
    }

    /** Fetches the offered version, then calls [ready] with its installer. */
    fun fetch(ready: (File) -> Unit) {
        val release = offer ?: return
        if (progress != null) return
        progress = 0f
        failed = false
        thread(name = "update") {
            val file = File(folder, INSTALLER)
            try {
                download(Remote("$home/download/v${release.version}/$INSTALLER", release.size, release.sha256), file) {
                    progress = it.toFloat() / release.size
                }
                ready(file)
            } catch (_: IOException) {
                failed = true
            } finally {
                progress = null
            }
        }
    }

    override fun close() = timer.cancel()

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        internal fun isNewer(version: String, current: String): Boolean =
            (versionCode(version) ?: return false) > (versionCode(current) ?: return false)

        /**
         * Installs once this program has ended, since Windows does not replace files that are in use, and
         * opens the program again. The caller ends it right after.
         */
        fun install(installer: File, exe: File): Process {
            val folder = installer.absoluteFile.parentFile
            val script = File(folder, "update.cmd").apply { writeBytes(Updates::class.java.getResource("/update.cmd")!!.readBytes()) }
            val builder = ProcessBuilder("cmd.exe", "/d", "/c", ".\\${script.name}").directory(folder)
                .redirectErrorStream(true).redirectOutput(File(folder, "update.log"))
            // Names of people are in these paths, in any alphabet, which a script cannot hold.
            builder.environment() += mapOf(
                "SABBORA_PID" to ProcessHandle.current().pid().toString(),
                "SABBORA_MSI" to installer.path,
                "SABBORA_EXE" to exe.path,
            )
            return builder.start()
        }
    }
}
