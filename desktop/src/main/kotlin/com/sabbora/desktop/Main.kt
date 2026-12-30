package com.sabbora.desktop

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.sabbora.core.net.NavKind
import com.sabbora.core.net.PORT
import com.sabbora.desktop.ui.MainScreen
import com.sabbora.desktop.ui.WindowActions
import org.jetbrains.skia.Image
import java.awt.EventQueue
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.io.File
import java.io.IOException
import java.net.URI
import javax.swing.filechooser.FileSystemView
import kotlin.concurrent.thread
import kotlin.system.exitProcess

fun main() {
    // The two variables let tests run the real app away from the user's notebooks.
    val root = System.getenv("SABBORA_ROOT")?.let(::File)
        ?: File(FileSystemView.getFileSystemView().defaultDirectory, "Sabbora")
    val port = System.getenv("SABBORA_PORT")?.toInt() ?: PORT
    val state = AppState(root, port).also { it.startServer() }
    val adb = AdbBridge(port, onApp = { state.tabletApp = it }) { state.usb = it }.also { it.start() }
    // From the sources it is updated with the sources. The property lets a trial look elsewhere.
    val home = System.getProperty("sabbora.updates") ?: Program.RELEASES.takeIf { Program.exe != null }
    val updates = home?.let { Updates(File(Program.data, "update"), home = it) }?.also { it.start() }
    val reader = ReaderFiles(Program.models)
    state.onReaderMissing = { reader.wanted = true }

    application {
        val window = rememberWindowState(size = DpSize(1280.dp, 860.dp))
        var presenting by remember { mutableStateOf(false) }
        val keys = remember { PasteKeys(::wordsCopied) { thread { state.paste(Copied.now()) } } }
        fun present(on: Boolean) {
            presenting = on
            window.placement = if (on) WindowPlacement.Fullscreen else WindowPlacement.Floating
        }
        Window(
            onCloseRequest = {
                adb.close()
                updates?.close()
                state.close()
                exitApplication()
            },
            state = window,
            title = "سبورة",
            icon = remember { BitmapPainter(Image.makeFromEncoded(Program.javaClass.getResource("/icon.png")!!.readBytes()).toComposeImageBitmap()) },
            onPreviewKeyEvent = keys::before,
            onKeyEvent = { event ->
                val handled = event.type == KeyEventType.KeyDown
                when {
                    !handled -> return@Window false
                    keys.after(event) -> Unit
                    event.isCtrlPressed && event.key == Key.Z -> state.undo()
                    event.isCtrlPressed && event.key == Key.Y -> state.redo()
                    event.key == Key.PageDown -> state.go(NavKind.NEXT)
                    event.key == Key.PageUp -> state.go(NavKind.PREVIOUS)
                    event.key == Key.F11 -> present(!presenting)
                    event.key == Key.Escape && presenting -> present(false)
                    else -> return@Window false
                }
                true
            },
        ) {
            val actions = remember {
                WindowActions(
                    exportPdf = { exportPdf(state, this.window, it) },
                    addFiles = { addFiles(state, this.window) },
                    paste = keys.paste,
                    calculator = { openCalculator(state) },
                    installApp = { install(state, adb) },
                    update = {
                        updates?.fetch { installer ->
                            Program.exe?.let { Updates.install(installer, it) }
                            EventQueue.invokeLater {
                                adb.close()
                                state.close()
                                exitProcess(0)
                            }
                        }
                    },
                    present = ::present,
                )
            }
            Box(Modifier.fillMaxSize().acceptFiles(state)) { MainScreen(state, actions, presenting, updates, reader) }
        }
    }
}

/** Ctrl+V puts what was copied on the page, except words while a text field is being typed in: those are for the field. */
internal class PasteKeys(private val words: () -> Boolean, val paste: () -> Unit) {
    private var held = false

    /** Sees every key before the text fields do. */
    fun before(event: KeyEvent): Boolean {
        if (event.key == Key.V && event.type == KeyEventType.KeyUp) held = false
        return isPaste(event) && !words() && press()
    }

    /** Sees the keys that no text field took. */
    fun after(event: KeyEvent): Boolean = isPaste(event) && press()

    private fun isPaste(event: KeyEvent) = event.isCtrlPressed && event.key == Key.V && event.type == KeyEventType.KeyDown

    /** Once for each press, however long the keys are held. */
    private fun press(): Boolean {
        if (!held) paste()
        held = true
        return true
    }
}

private fun wordsCopied() = runCatching { Toolkit.getDefaultToolkit().systemClipboard.isDataFlavorAvailable(DataFlavor.stringFlavor) }.getOrDefault(true)

/** Pictures and PDF files dropped anywhere on the window go to the open page. */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
private fun Modifier.acceptFiles(state: AppState): Modifier {
    val target = remember {
        object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                val list = event.dragData() as? DragData.FilesList ?: return false
                val files = list.readFiles().map { File(URI(it)) }
                thread { state.import(files) }
                return true
            }
        }
    }
    return dragAndDropTarget({ it.dragData() is DragData.FilesList }, target)
}

private fun addFiles(state: AppState, owner: Frame) {
    val dialog = FileDialog(owner, "صورة أو PDF", FileDialog.LOAD).apply {
        isMultipleMode = true
        file = "*.pdf;*.jpg;*.jpeg;*.png;*.webp;*.bmp;*.gif"
        isVisible = true
    }
    val files = dialog.files.toList()
    if (files.isNotEmpty()) thread { state.import(files) }
}

private fun exportPdf(state: AppState, owner: Frame, pageIds: List<String>) {
    val dialog = FileDialog(owner, "صدّر PDF", FileDialog.SAVE).apply {
        file = state.fileName(state.notebook.title)
        isVisible = true
    }
    val name = dialog.file ?: return
    val out = File(dialog.directory, if (name.endsWith(".pdf", ignoreCase = true)) name else "$name.pdf")
    thread {
        state.notice = try {
            state.exportPdf(out, pageIds)
            savedNotice(out)
        } catch (_: IOException) {
            "ملف PDF ما اتحفظش. لو الملف مفتوح في برنامج تاني اقفله وجرب تاني."
        }
    }
}

/** The path is isolated so its slashes and names keep their order inside Arabic text. */
internal fun savedNotice(file: File) = "اتحفظ في \u2066${file.path}\u2069"

private fun openCalculator(state: AppState) {
    thread {
        try {
            CalculatorWindow.open()
        } catch (_: IOException) {
            state.notice = "الحاسبة محتاجة متصفح Chrome أو Edge على اللابتوب."
        }
    }
}

private fun install(state: AppState, adb: AdbBridge) {
    val apk = Program.apk
    if (apk == null) {
        state.notice = "ملف التطبيق لسه ما اتبناش. ابنيه الأول من مشروع tablet."
        return
    }
    state.notice = "بيتثبت على التابلت..."
    thread {
        val error = adb.install(apk)
        state.notice = if (error == null) "التطبيق اتثبت. افتح سبورة على التابلت." else "التثبيت ما نجحش: $error"
    }
}
