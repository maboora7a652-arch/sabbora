package com.sabbora.desktop

import java.io.Closeable
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val APP = "com.sabbora.tablet"

enum class Usb { NO_ADB, NO_TABLET, NOT_ALLOWED, READY }

/** Makes the laptop's port reachable from a tablet on the USB cable, through adb. */
class AdbBridge(
    private val port: Int,
    /** Version code of the app on the tablet: 0 when it has none, null when that is not known. */
    private val onApp: (Int?) -> Unit = {},
    private val onChange: (Usb) -> Unit,
) : Closeable {
    private val adb: File? = find()
    @Volatile
    private var linked = emptySet<String>()

    @Volatile
    private var closed = false

    fun start() {
        if (adb == null) {
            onChange(Usb.NO_ADB)
            return
        }
        thread(isDaemon = true, name = "adb") {
            var last: Usb? = null
            while (!closed) {
                val now = runCatching { poll() }.getOrDefault(Usb.NO_TABLET)
                if (now != last) onChange(now)
                last = now
                Thread.sleep(3_000)
            }
        }
    }

    /** Installs [apk] on the connected tablet. Returns null on success, else adb's message. */
    fun install(apk: File): String? {
        val tablet = linked.singleOrNull() ?: return "لازم التابلت بس يكون متوصل بالكابل"
        val (code, text) = run("-s", tablet, "install", "-r", apk.absolutePath, seconds = 120)
        if (code != 0) return text.trim().lines().last()
        // Without this the app is slow for the first days, until Android gets round to it. Android 6 cannot.
        run("-s", tablet, "shell", "cmd", "package", "compile", "-m", "speed", "-f", APP, seconds = 120)
        onApp(appOn(tablet))
        return null
    }

    override fun close() {
        closed = true
    }

    private fun appOn(tablet: String): Int? {
        val (code, text) = run("-s", tablet, "shell", "dumpsys", "package", APP)
        return if (code == 0) parseVersionCode(text) else null
    }

    private fun poll(): Usb {
        val devices = parseUsbDevices(run("devices").second)
        val ready = devices.filterValues { it == "device" }.keys
        // The link is lost when the cable is pulled, so every newly seen tablet is linked again.
        val fresh = ready - linked
        linked = ready.filterTo(HashSet()) { it !in fresh || run("-s", it, "reverse", "tcp:$port", "tcp:$port").first == 0 }
        if (linked.isEmpty()) onApp(null) else if (fresh.isNotEmpty()) onApp(linked.singleOrNull()?.let(::appOn))
        return when {
            linked.isNotEmpty() -> Usb.READY
            devices.values.any { it == "unauthorized" } -> Usb.NOT_ALLOWED
            else -> Usb.NO_TABLET
        }
    }

    private fun run(vararg args: String, seconds: Long = 15): Pair<Int, String> {
        val process = ProcessBuilder(adb!!.path, *args).redirectErrorStream(true).start()
        var text = ""
        val reader = thread(isDaemon = true) { text = process.inputStream.bufferedReader().readText() }
        if (!process.waitFor(seconds, TimeUnit.SECONDS)) {
            process.destroy()
            return -1 to "adb took too long"
        }
        // The first call starts adb's background server, which can keep the output open.
        reader.join(1_000)
        return process.exitValue() to text
    }

    private fun find(): File? {
        val sdk = listOfNotNull(System.getenv("ANDROID_HOME"), System.getenv("LOCALAPPDATA")?.let { "$it\\Android\\Sdk" })
            .map { File(it, "platform-tools/adb.exe") }
        val path = System.getenv("PATH").orEmpty().split(File.pathSeparator).map { File(it, "adb.exe") }
        return (sdk + path).firstOrNull { it.isFile } ?: Program.adb()
    }
}

/** From the output of `dumpsys package`, which says nothing of an app that is not there. */
internal fun parseVersionCode(output: String): Int = Regex("versionCode=(\\d+)").find(output)?.groupValues?.get(1)?.toIntOrNull() ?: 0

/**
 * Serial number to state for devices on a cable, from the output of `adb devices`.
 * Phones paired over Wi-Fi and emulators are left out: they are not the tablet.
 */
internal fun parseUsbDevices(output: String): Map<String, String> = output.lines()
    .filter { '\t' in it }
    .associate { it.substringBefore('\t') to it.substringAfter('\t').trim() }
    .filterKeys { ':' !in it && "._tcp" !in it && !it.startsWith("emulator-") }
