package com.sabbora.desktop

import java.awt.GraphicsEnvironment
import java.io.File
import java.io.IOException

/** Room around the calculator itself: the window's title and edges. */
private const val TITLE = 40

/**
 * The scientific calculator (Calcios, see the calculator folder) in a small window of its own. It is a page,
 * so Chrome or Edge shows it, with a profile that has nothing to do with the user's browsing.
 */
object CalculatorWindow {
    private val folder = File(Program.data, "calculator")

    /** Throws [IOException] if it cannot be shown. Opened again, the page closes the window it had before. */
    fun open() {
        val browser = browsers().firstOrNull(File::isFile) ?: throw IOException("no browser")
        val high = minOf(900, GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds.height - 20)
        start(browser, folder, (high - TITLE) * 356 / 708 + 20, high)
    }

    internal fun start(browser: File, folder: File, width: Int, height: Int): Process {
        folder.mkdirs()
        val page = File(folder, "calculator.html")
        page.writeBytes(CalculatorWindow::class.java.getResource("/calculator.html")!!.readBytes())
        return ProcessBuilder(
            browser.path, "--app=${page.toURI()}", "--user-data-dir=${File(folder, "profile")}", "--window-size=$width,$height",
            "--no-first-run", "--no-default-browser-check", "--disable-extensions", "--disable-sync", "--disable-background-networking",
            "--disable-component-update", "--disable-default-apps", "--disable-features=OptimizationGuideModelDownloading,OptimizationHints",
        ).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
    }

    /** Every Windows has one of them. */
    internal fun browsers(): List<File> = listOf("ProgramFiles", "ProgramFiles(x86)", "LOCALAPPDATA").mapNotNull(System::getenv)
        .let { places -> listOf("Google/Chrome/Application/chrome.exe", "Microsoft/Edge/Application/msedge.exe").flatMap { name -> places.map { File(it, name) } } }
}
