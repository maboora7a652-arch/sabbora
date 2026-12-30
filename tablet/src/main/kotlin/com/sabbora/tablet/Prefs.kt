package com.sabbora.tablet

import android.content.Context
import android.os.Build
import com.sabbora.core.doc.Shape
import com.sabbora.core.ink.GapRepair
import com.sabbora.core.ink.Smoothing
import com.sabbora.core.net.PORT

val ZOOMS = listOf(2.5f, 3.5f, 4.5f)

/**
 * Largest contact, in millimetres, that still counts as the pen. The SM-T585 and its sisters report
 * sizes about ten times too small: pen and finger up to 0.55, a resting hand 0.67 to 1.35. Other
 * tablets are taken at their word. One that also reports too little sees no hands, but it writes.
 */
fun largestPenMm(model: String = Build.MODEL): Float = if (model.startsWith("SM-T58")) 0.62f else 13f

/** Scales the hand area. */
val HAND_REACHES = listOf(0.75f, 1f, 1.35f)

val ERASERS_MM = listOf(1.5f, 3f, 6f)

/** Edge of the screen that holds the toolbar. */
enum class Side { TOP, BOTTOM, RIGHT, LEFT }

/** Which way up the picture is. AUTO follows how the tablet is held, between the two wide ways. */
enum class Turn { AUTO, NORMAL, FLIPPED, UPRIGHT, UPRIGHT_FLIPPED }

/** Settings kept between runs. List settings are stored as their position in the list. */
class Prefs(context: Context) {
    private val store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var repair: GapRepair
        get() = GapRepair.entries[number("repair", GapRepair.MEDIUM.ordinal)]
        set(value) = keep("repair", value.ordinal)
    var smoothing: Smoothing
        get() = Smoothing.entries[number("smoothing", Smoothing.MEDIUM.ordinal)]
        set(value) = keep("smoothing", value.ordinal)
    var rtl: Boolean
        get() = store.getBoolean("rtl", true)
        set(value) = store.edit().putBoolean("rtl", value).apply()
    var strip: Boolean
        get() = store.getBoolean("strip", true)
        set(value) = store.edit().putBoolean("strip", value).apply()
    var zoom: Int
        get() = number("zoom", 1)
        set(value) = keep("zoom", value)

    /** The hand may rest on the page while the pen writes. */
    var restingHand: Boolean
        get() = store.getBoolean("restingHand", true)
        set(value) = store.edit().putBoolean("restingHand", value).apply()
    var handReach: Int
        get() = number("handReach", 1)
        set(value) = keep("handReach", value)
    var rightHanded: Boolean
        get() = store.getBoolean("rightHanded", true)
        set(value) = store.edit().putBoolean("rightHanded", value).apply()
    var side: Side
        get() = Side.entries[number("side", Side.TOP.ordinal)]
        set(value) = keep("side", value.ordinal)
    var turn: Turn
        get() = Turn.entries[number("turn", Turn.NORMAL.ordinal)]
        set(value) = keep("turn", value.ordinal)

    var shape: Shape
        get() = Shape.entries[number("shape", Shape.LINE.ordinal)]
        set(value) = keep("shape", value.ordinal)

    /** Cells of the ready-made table. */
    var rows: Int
        get() = number("rows", 3)
        set(value) = keep("rows", value.coerceIn(1, 20))
    var columns: Int
        get() = number("columns", 3)
        set(value) = keep("columns", value.coerceIn(1, 12))

    /** Clean letters in place of what a bad pen wrote. */
    var weakPen: WeakPen
        get() = WeakPen.entries[number("weakPen", WeakPen.OFF.ordinal)]
        set(value) = keep("weakPen", value.ordinal)

    /** A tap with two fingers undoes, one with three takes the eraser. */
    var fingerTaps: Boolean
        get() = store.getBoolean("fingerTaps", true)
        set(value) = store.edit().putBoolean("fingerTaps", value).apply()

    /** Holding the pen still at the end of a shape makes it clean. */
    var smartShapes: Boolean
        get() = store.getBoolean("smartShapes", false)
        set(value) = store.edit().putBoolean("smartShapes", value).apply()

    /** The eraser takes only what it touches, not the whole stroke. */
    var erasePart: Boolean
        get() = store.getBoolean("erasePart", false)
        set(value) = store.edit().putBoolean("erasePart", value).apply()
    var eraser: Int
        get() = number("eraser", 1)
        set(value) = keep("eraser", value)

    /** The colour in the last place of the quick row, 0xRRGGBB. */
    var extraColor: Long
        get() = store.getLong("extraColor", 0xE0A100L)
        set(value) = store.edit().putLong("extraColor", value).apply()

    var wifi: Boolean
        get() = store.getBoolean("wifi", false)
        set(value) = store.edit().putBoolean("wifi", value).apply()
    var address: String
        get() = store.getString("address", null).orEmpty()
        set(value) = store.edit().putString("address", value).apply()
    var pin: String
        get() = store.getString("pin", null).orEmpty()
        set(value) = store.edit().putString("pin", value).apply()

    /** Not in the settings screen; tests use it to stay clear of a running laptop app. */
    val port: Int get() = number("port", PORT)

    private fun number(name: String, default: Int) = store.getInt(name, default)
    private fun keep(name: String, value: Int) = store.edit().putInt(name, value).apply()
}
