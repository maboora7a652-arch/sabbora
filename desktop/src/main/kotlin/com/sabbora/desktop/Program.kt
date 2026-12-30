package com.sabbora.desktop

import java.io.File

/** What this copy of the program is and where its files are. */
object Program {
    /** Where new versions and the reader's files are published. */
    const val RELEASES = "https://github.com/maboora7a652-arch/sabbora/releases"

    val version: String = System.getProperty("sabbora.version") ?: "0.0.0"

    /** The program's own .exe. Null when it runs from the sources. */
    val exe: File? = System.getProperty("jpackage.app-path")?.let(::File)

    /** For what can be fetched or made again. The notebooks are in the user's documents. */
    val data = File(System.getenv("LOCALAPPDATA") ?: System.getProperty("java.io.tmpdir"), "Sabbora")

    /** Files that came with the installer. */
    private val packed: File? = System.getProperty("compose.application.resources.dir")?.let(::File)

    /** The tablet app that belongs to this version. */
    val apk: File? = (System.getProperty("sabbora.apk")?.let(::File) ?: packed?.let { File(it, "Sabbora.apk") })?.takeIf(File::isFile)

    /** The reader of handwritten problems. */
    val models = File(System.getProperty("sabbora.models") ?: File(data, "models").path, "math")

    /**
     * The adb that came with the installer, for laptops without one. It runs from a copy: it stays running,
     * and Windows cannot replace a program that is running when there is an update.
     */
    fun adb(): File? {
        val from = packed?.let { File(it, "adb") }?.listFiles().orEmpty()
        if (from.none { it.name == "adb.exe" }) return null
        val folder = File(data, "adb").apply { mkdirs() }
        for (file in from) {
            val copy = File(folder, file.name)
            // One that is in use stays as it is. It still works.
            if (copy.length() != file.length()) runCatching { file.copyTo(copy, overwrite = true) }
        }
        return File(folder, "adb.exe").takeIf(File::isFile)
    }
}

/** 1.2.3 is 10203, as in tablet/build.gradle.kts. Null if it is not a version. */
internal fun versionCode(version: String): Int? {
    val parts = version.trim().removePrefix("v").split('.').map { it.toIntOrNull() ?: return null }
    if (parts.size != 3 || parts.any { it !in 0..99 }) return null
    return parts[0] * 10_000 + parts[1] * 100 + parts[2]
}
