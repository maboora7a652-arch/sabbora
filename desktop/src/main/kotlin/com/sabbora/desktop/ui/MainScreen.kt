package com.sabbora.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sabbora.core.doc.Background
import com.sabbora.core.net.NavKind
import com.sabbora.core.net.SplitTo
import com.sabbora.desktop.AppState
import com.sabbora.desktop.Program
import com.sabbora.desktop.ReaderFiles
import com.sabbora.desktop.Updates
import com.sabbora.desktop.Usb
import com.sabbora.desktop.versionCode

class WindowActions(
    /** Pages to put in the PDF, by id. */
    val exportPdf: (List<String>) -> Unit = {},
    val addFiles: () -> Unit = {},
    val paste: () -> Unit = {},
    val calculator: () -> Unit = {},
    val installApp: () -> Unit = {},
    /** Fetches the newer version and installs it. */
    val update: () -> Unit = {},
    val present: (Boolean) -> Unit = {},
)

@Composable
fun MainScreen(
    state: AppState,
    actions: WindowActions,
    presenting: Boolean,
    updates: Updates? = null,
    reader: ReaderFiles? = null,
) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        if (presenting) {
            Desks(state, Modifier.fillMaxSize(), widest = 2400)
            return@CompositionLocalProvider
        }
        Row(Modifier.fillMaxSize().background(Tone.desk)) {
            Board(state, actions, updates, reader)
            Column(Modifier.weight(1f).fillMaxHeight()) {
                TopBar(state, actions)
                Desks(state, Modifier.weight(1f).fillMaxWidth(), widest = 940)
            }
        }
    }
}

/** The open page, and the one beside it when there is one: above each other, as on the tablet. */
@Composable
private fun Desks(state: AppState, modifier: Modifier, widest: Int) = Column(modifier.leavesTitle()) {
    val beside = state.beside
    Desk(state.main, state.pictures, state.follow, Modifier.weight(1f).fillMaxWidth(), widest)
    if (beside != null) {
        Box(Modifier.fillMaxWidth().height(6.dp).background(Tone.board))
        Desk(beside, state.pictures, state.follow, Modifier.weight(1f).fillMaxWidth(), widest)
    }
}

/** A click on the page ends typing the notebook's name. */
@Composable
private fun Modifier.leavesTitle(): Modifier {
    val focus = LocalFocusManager.current
    return pointerInput(focus) { detectTapGestures { focus.clearFocus() } }
}

@Composable
private fun Board(state: AppState, actions: WindowActions, updates: Updates?, reader: ReaderFiles?) {
    Column(Modifier.width(268.dp).fillMaxHeight().background(Tone.board).padding(16.dp)) {
        Label("سبورة", Tone.chalk, size = 26.sp, weight = FontWeight.SemiBold)
        Spacer(Modifier.height(16.dp))
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(state.notebooks, key = { it.id }) { book ->
                val current = book.id == state.notebook.id
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .background(if (current) Tone.boardRaised else Tone.board)
                        .clickable(enabled = !current) { state.open(book) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Label(book.title, if (current) Tone.chalk else Tone.chalkDim, Modifier.weight(1f), maxLines = 1)
                    Label("${book.pages.size}", Tone.chalkDim, Modifier.padding(start = 8.dp), size = 13.sp)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Key("كشكول جديد", { state.createNotebook("كشكول جديد") }, Modifier.fillMaxWidth(), onBoard = true)
        Spacer(Modifier.height(16.dp))
        News(updates, reader, actions.update)
        Connection(state, actions)
    }
}

/** The tablet has the app, and this program came with a newer one. */
private fun isOld(app: Int?) = app != null && app != 0 && app < (versionCode(Program.version) ?: 0)

@Composable
private fun Connection(state: AppState, actions: WindowActions) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Tone.boardSunk).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val device = state.device
        if (device != null) {
            Label("التابلت متصل", Tone.yellow, weight = FontWeight.SemiBold)
            Label(device, Tone.chalkDim, size = 13.sp, maxLines = 1)
            if (isOld(state.tabletApp)) {
                Label("فيه نسخة أجدد لتطبيق التابلت.", Tone.chalk, size = 13.sp)
                Key("حدّث التابلت", actions.installApp, Modifier.fillMaxWidth(), onBoard = true, selected = true)
            }
            return@Column
        }
        Label("التابلت مش متصل", Tone.chalk, weight = FontWeight.SemiBold)
        Label(
            when (state.usb) {
                Usb.NO_ADB -> "أداة adb مش موجودة على اللابتوب. استخدم الواي فاي."
                Usb.NO_TABLET -> "وصّله بكابل USB، وفعّل «تصحيح USB» من خيارات المطوّر."
                Usb.NOT_ALLOWED -> "افتح شاشة التابلت واضغط «السماح» لتصحيح USB."
                Usb.READY -> when {
                    state.tabletApp == 0 -> "الكابل شغال، والتطبيق مش على التابلت."
                    isOld(state.tabletApp) -> "الكابل شغال، ونسخة التابلت قديمة."
                    else -> "الكابل شغال. افتح تطبيق سبورة على التابلت."
                }
            },
            Tone.chalkDim,
            size = 13.sp,
        )
        if (state.usb == Usb.READY) {
            val old = isOld(state.tabletApp)
            Key(if (old) "حدّث التابلت" else "تثبيت التطبيق على التابلت", actions.installApp, Modifier.fillMaxWidth(), onBoard = true, selected = old || state.tabletApp == 0)
        }
        if (state.wifi) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                state.addresses().forEach { Label(it, Tone.chalk, size = 16.sp) }
                Label("PIN ${state.pin}", Tone.yellow, size = 18.sp, weight = FontWeight.SemiBold)
            }
        }
        Key(
            if (state.wifi) "اقفل الواي فاي" else "اتصال بالواي فاي",
            { state.startServer(openToNetwork = !state.wifi) },
            Modifier.fillMaxWidth(),
            onBoard = true,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TopBar(state: AppState, actions: WindowActions) {
    var sizing by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Title(state, Modifier.weight(1f))
            Key("تابع التابلت", { state.follow = !state.follow }, selected = state.follow)
            Key("ضيف صورة أو PDF", actions.addFiles)
            Key("صفحتين", { state.split(if (state.beside == null) SplitTo.OPEN else SplitTo.CLOSE) }, selected = state.beside != null)
            Key("صدّر PDF", { exporting = !exporting; sizing = false }, selected = exporting)
            Key("عرض ملء الشاشة", { actions.present(true) })
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Group {
                Key("السابقة", { state.go(NavKind.PREVIOUS) }, enabled = state.pageIndex > 0)
                Label("صفحة ${state.pageIndex + 1} من ${state.notebook.pages.size}", Tone.ink)
                Key("التالية", { state.go(NavKind.NEXT) }, enabled = state.pageIndex < state.notebook.pages.lastIndex)
                Key("صفحة جديدة", { state.go(NavKind.NEW) })
            }
            Group {
                Key("تراجع", state::undo, enabled = state.canUndo)
                Key("إعادة", state::redo, enabled = state.canRedo)
                Key("الصق", actions.paste)
                Key("حاسبة", actions.calculator)
            }
            Group {
                for ((background, name) in listOf(Background.BLANK to "فاضية", Background.LINES to "سطور", Background.GRID to "مربعات")) {
                    Key(name, { state.setBackground(background) }, selected = state.page.background == background)
                }
                Key("حجم الصفحة", { sizing = !sizing; exporting = false }, selected = sizing)
            }
        }
        if (sizing) PageSizePanel(state) { sizing = false }
        if (exporting) ExportPanel(state, actions.exportPdf) { exporting = false }
        state.notice?.let {
            Row(
                Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Tone.deskRaised).padding(start = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Label(it, Tone.ink, Modifier.weight(1f))
                Key("تمام", { state.notice = null })
            }
        }
    }
}

/** Buttons that stay together when the bar wraps. */
@Composable
private fun Group(content: @Composable () -> Unit) =
    Row(Modifier.padding(end = 6.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) { content() }

/** The notebook's name, edited in place. */
@Composable
private fun Title(state: AppState, modifier: Modifier) {
    var text by remember(state.notebook.id) { mutableStateOf(state.notebook.title) }
    val focus = LocalFocusManager.current
    BasicTextField(
        value = text,
        onValueChange = { text = it },
        modifier = modifier.onFocusChanged {
            val name = text.trim()
            if (!it.isFocused && name.isNotEmpty() && name != state.notebook.title) state.rename(name)
            if (!it.isFocused && name.isEmpty()) text = state.notebook.title
        },
        singleLine = true,
        textStyle = type(22.sp, Tone.ink, FontWeight.SemiBold),
        cursorBrush = SolidColor(Tone.ink),
        keyboardActions = KeyboardActions { focus.clearFocus() },
    )
}
