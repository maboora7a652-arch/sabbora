package com.sabbora.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.SystemFont
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A green classroom board beside a sheet of paper on a desk. */
object Tone {
    val board = Color(0xFF1F3A34)
    val boardRaised = Color(0xFF2C4C44)
    val boardSunk = Color(0xFF172D28)
    val chalk = Color(0xFFF4F2E8)
    val chalkDim = Color(0xFFB4C6BE)
    val desk = Color(0xFFDFE5E1)
    val deskRaised = Color(0xFFF2F5F3)
    val ink = Color(0xFF1C2B28)
    val inkDim = Color(0xFF5A6B66)
    val yellow = Color(0xFFF0B83F)
    val paper = Color.White
    val rule = Color(0xFFD5DEE3)
}

@OptIn(ExperimentalTextApi::class)
private val family = FontFamily(
    SystemFont("Segoe UI", FontWeight.Normal),
    SystemFont("Segoe UI", FontWeight.SemiBold),
)

fun type(size: TextUnit, color: Color, weight: FontWeight = FontWeight.Normal) =
    TextStyle(color = color, fontSize = size, lineHeight = size * 1.5f, fontWeight = weight, fontFamily = family)

@Composable
fun Label(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    size: TextUnit = 14.sp,
    weight: FontWeight = FontWeight.Normal,
    maxLines: Int = Int.MAX_VALUE,
) = BasicText(text, modifier, type(size, color, weight), maxLines = maxLines, overflow = TextOverflow.Ellipsis)

/** The app's one button. [onBoard] is for the dark side of the window. */
@Composable
fun Key(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    onBoard: Boolean = false,
) {
    val touch = remember { MutableInteractionSource() }
    val hovered by touch.collectIsHoveredAsState()
    val focused by touch.collectIsFocusedAsState()
    val face = when {
        selected -> Tone.yellow
        onBoard -> if (hovered && enabled) Tone.board else Tone.boardRaised
        else -> if (hovered && enabled) Tone.paper else Tone.deskRaised
    }
    val text1 = when {
        selected -> Tone.ink
        onBoard -> Tone.chalk
        else -> Tone.ink
    }
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier
            .heightIn(min = 36.dp)
            .clip(shape)
            .background(face)
            .border(2.dp, if (focused) (if (onBoard) Tone.chalk else Tone.ink) else Color.Transparent, shape)
            .clickable(touch, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Label(text, text1.copy(alpha = if (enabled) 1f else 0.4f), maxLines = 1)
    }
}
