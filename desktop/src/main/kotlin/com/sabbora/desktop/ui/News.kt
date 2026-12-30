package com.sabbora.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sabbora.desktop.ReaderFiles
import com.sabbora.desktop.Updates

/** What there is to fetch: a newer version of the program, and the reader of handwritten problems. */
@Composable
internal fun News(updates: Updates?, reader: ReaderFiles?, install: () -> Unit) {
    val offer = updates?.offer
    if (offer != null) {
        Card("فيه نسخة جديدة: ${offer.version}") {
            if (offer.notes.isNotBlank()) Label(offer.notes.trim(), Tone.chalkDim, size = 13.sp, maxLines = 6)
            Fetching(updates.progress, updates.failed) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Key("حدّث دلوقتي", install, Modifier.weight(1f), onBoard = true, selected = true)
                    Key("بعدين", updates::putOff, onBoard = true)
                }
            }
        }
    }
    if (reader != null && reader.wanted) {
        Card("قراية المسائل المكتوبة") {
            Label("محتاجة ملفات حجمها 318 ميجا، بتنزل مرة واحدة. بعدها بتشتغل من غير نت.", Tone.chalkDim, size = 13.sp)
            Fetching(reader.progress, reader.failed) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Key("نزّلها", { reader.fetch() }, Modifier.weight(1f), onBoard = true, selected = true)
                    Key("بعدين", { reader.wanted = false }, onBoard = true)
                }
            }
        }
    }
}

@Composable
private fun Card(title: String, content: @Composable () -> Unit) = Column(
    Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Tone.boardSunk).padding(14.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    Label(title, Tone.yellow, weight = FontWeight.SemiBold)
    content()
}

/** How far it is, or what to press. */
@Composable
private fun Fetching(progress: Float?, failed: Boolean, buttons: @Composable () -> Unit) {
    if (progress == null) {
        if (failed) Label("التنزيل ما كملش. جرّب تاني، وهيكمّل من مكانه.", Tone.chalk, size = 13.sp)
        return buttons()
    }
    Label("بينزل: ${(progress * 100).toInt()}%", Tone.chalk, size = 13.sp)
    Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(Tone.boardRaised)) {
        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(6.dp).background(Tone.yellow))
    }
}
