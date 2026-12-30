package com.sabbora.desktop.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sabbora.desktop.AppState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Pages to put in the PDF, picked by hand. They come out in the notebook's order. */
@Composable
fun ExportPanel(state: AppState, export: (List<String>) -> Unit, close: () -> Unit) {
    val pages = state.notebook.pages
    var picked by remember(state.notebook.id) { mutableStateOf(setOf(state.page.id)) }
    val small = remember(state.notebook.id) { mutableStateMapOf<String, ImageBitmap>() }
    LaunchedEffect(state.notebook.id, pages.size) {
        val all = state.thumbs().iterator()
        while (true) {
            val (id, image) = withContext(Dispatchers.Default) { if (all.hasNext()) all.next() else null } ?: break
            small[id] = image
        }
    }
    val chosen = pages.filter { it in picked }
    Column(
        Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Tone.paper).padding(horizontal = 14.dp, vertical = 10.dp),
        Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Label("اختار الصفحات", Tone.ink, Modifier.weight(1f))
            Key("كل الصفحات", { picked = pages.toSet() }, selected = chosen.size == pages.size)
            Key("الصفحة دي بس", { picked = setOf(state.page.id) }, selected = chosen == listOf(state.page.id))
            Key(if (chosen.size == 1) "صدّر صفحة واحدة" else "صدّر ${chosen.size} صفحات", {
                close()
                export(chosen)
            }, enabled = chosen.isNotEmpty())
            Key("اقفل", close)
        }
        LazyRow(state = rememberLazyListState((state.pageIndex - 2).coerceAtLeast(0)), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            itemsIndexed(pages, key = { _, id -> id }) { i, id ->
                val on = id in picked
                Column(
                    Modifier.clip(RoundedCornerShape(8.dp)).clickable { picked = if (on) picked - id else picked + id }
                        .background(if (on) Tone.yellow else Tone.deskRaised).padding(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(Modifier.size(96.dp, 128.dp), Alignment.Center) {
                        small[id]?.let { Image(it, "صفحة ${i + 1}", Modifier.border(1.dp, Color(0x22000000))) }
                    }
                    Label("${i + 1}", Tone.ink, size = 13.sp)
                }
            }
        }
    }
}
