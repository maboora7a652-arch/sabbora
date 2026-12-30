package com.sabbora.tablet

import android.os.Process
import java.io.File

private const val LOOKS = 100
private const val LOOK_MS = 20L

/**
 * Ends copies of this app that Android has lost track of, and returns once they are gone.
 *
 * When Android restarts its own core without restarting the tablet, an app that was open can go on
 * running unseen. The next time the app is opened there are two. The laptop takes one tablet at a
 * time, so they push each other off the link every second, and both write the same files.
 */
internal fun endOldCopies(
    name: String,
    me: Int = Process.myPid(),
    running: File = File("/proc"),
    end: (Int) -> Unit = Process::killProcess,
) {
    copies(name, me, running).forEach(end)
    repeat(LOOKS) {
        if (copies(name, me, running).isEmpty()) return
        Thread.sleep(LOOK_MS)
    }
}

/** Android shows an app only its own processes here. */
private fun copies(name: String, me: Int, running: File): List<Int> = running.list().orEmpty()
    .mapNotNull(String::toIntOrNull)
    .filter { it != me && nameOf(File(running, "$it/cmdline")) == name }

/** Null if it has just ended. */
private fun nameOf(cmdline: File): String? = runCatching { cmdline.readText().substringBefore('\u0000') }.getOrNull()
