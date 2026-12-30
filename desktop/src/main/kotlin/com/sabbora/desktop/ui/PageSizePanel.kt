package com.sabbora.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sabbora.core.doc.LARGEST_SIDE
import com.sabbora.core.doc.PageSize
import com.sabbora.core.doc.SMALLEST_SIDE
import com.sabbora.core.doc.Template
import com.sabbora.core.doc.sideOf
import com.sabbora.core.doc.size
import com.sabbora.desktop.AppState

private val NAMES = mapOf(
    Template.A4 to "A4 بالطول",
    Template.A4_WIDE to "A4 بالعرض",
    Template.SQUARE to "مربعة",
    Template.SCREEN to "شاشة",
    Template.LONG to "طويلة",
)

/** Ready sizes, and two fields for any other. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PageSizePanel(state: AppState, close: () -> Unit) {
    val now = state.page.size
    var width by remember(now) { mutableStateOf(now.width.toInt().toString()) }
    var height by remember(now) { mutableStateOf(now.height.toInt().toString()) }
    val typed = sideOf(width)?.let { w -> sideOf(height)?.let { h -> PageSize(w, h) } }
    fun use() {
        typed?.let(state::resize)
    }
    Column(
        Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Tone.paper).padding(horizontal = 14.dp, vertical = 8.dp),
        Arrangement.spacedBy(8.dp),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            for ((template, name) in NAMES) Key(name, { state.resize(template.size) }, selected = now == template.size)
            Label("العرض", Tone.ink)
            Side(width, { width = it }, ::use)
            Label("الطول", Tone.ink)
            Side(height, { height = it }, ::use)
            Key("طبّق", ::use, enabled = typed != null && typed != now)
            Key("اقفل", close)
        }
        if (typed == null) Label("اكتب رقم من ${SMALLEST_SIDE.toInt()} لحد ${LARGEST_SIDE.toInt()}.", Tone.ink, size = 13.sp)
        else Label("لو صغّرت الصفحة، الكتابة اللي برّه الحدود بتستخبى وما بتتمسحش.", Tone.inkDim, size = 13.sp)
    }
}

@Composable
private fun Side(text: String, change: (String) -> Unit, done: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    BasicTextField(
        text, change,
        Modifier.width(76.dp).clip(shape).background(Tone.paper)
            .border(1.dp, if (sideOf(text) == null) Color(0xFFC0392B) else Tone.rule, shape).padding(horizontal = 10.dp, vertical = 7.dp),
        singleLine = true,
        textStyle = type(14.sp, Tone.ink).copy(textDirection = TextDirection.Ltr, textAlign = TextAlign.Center),
        cursorBrush = SolidColor(Tone.ink),
        keyboardActions = KeyboardActions { done() },
    )
}
