package com.sabbora.tablet

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import com.sabbora.core.doc.Edit
import com.sabbora.core.doc.Page
import com.sabbora.core.doc.PageState
import com.sabbora.core.doc.PictureFiles
import com.sabbora.core.net.Msg
import com.sabbora.core.net.NavKind
import com.sabbora.core.net.ServerHost
import com.sabbora.core.net.SplitTo
import com.sabbora.core.net.SyncServer
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowBuild
import org.robolectric.shadows.ShadowChoreographer
import java.io.File
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.math.cos
import kotlin.math.sin

/** Contact sizes in pixels, as the SM-T585 reports them. */
const val PEN = 2f
const val HAND = 9f

/** The real app on simulated Android 12, as on the user's tablet, with the SM-T585's screen, linked to a real server. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "ar-w1280dp-h800dp-land-hdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class Rig {
    /** A laptop with two of its pages known: "p" is open, "q" can be shown below it. */
    protected inner class Laptop : ServerHost {
        val state = PageState(Page("p"))
        val second = PageState(Page("q"))
        val heard = CopyOnWriteArrayList<Msg>()
        val pictures = PictureFiles(File("build/tmp/laptop-pictures/${UUID.randomUUID()}"))

        @Volatile
        var lives = 0
        override fun snapshot() = synchronized(state) { Msg.Snapshot("n", 0, 3, state.page) }
        override fun applyEdit(edit: Edit) = synchronized(state) { (if (edit.pageId == "q") second else state).apply(edit); Unit }
        override fun live(live: Msg.Live) { lives++ }
        override fun liveEnd(strokeId: String) = Unit
        override fun laser(laser: Msg.Laser) = Unit

        @Volatile
        var view: Msg.View? = null
        override fun view(view: Msg.View) { this.view = view }
        override fun nav(kind: NavKind) = Unit
        override fun connection(device: String?) = Unit
        override fun message(msg: Msg) {
            heard += msg
            when (msg) {
                is Msg.Split -> server.push(Msg.Beside(if (msg.to == SplitTo.CLOSE) null else synchronized(state) { Msg.Snapshot("n", 1, 3, second.page) }))
                is Msg.Want -> pictures.pack(msg.id)?.let { server.push(Msg.Picture(msg.id, it)) }
                is Msg.Picture -> pictures.unpack(msg.id, msg.data)
                else -> Unit
            }
        }
        fun strokes() = synchronized(state) { state.page.strokes }
        fun lower() = synchronized(state) { second.page.strokes }
    }
    protected val laptop = Laptop()
    protected lateinit var server: SyncServer
    protected lateinit var app: ActivityController<MainActivity>
    protected lateinit var strip: StripView
    protected lateinit var page: PageView
    protected lateinit var lowerPage: PageView

    /** The laptop cannot be reached. */
    protected open val away = false

    /** The tablet that this was made for. It reports small sizes, and so do these tests. */
    protected open val model = "SM-T585"

    /** Runs before the app starts. */
    protected open fun prepare() = Unit

    @Before
    fun open() {
        // Without this, simulated frames take no time and a repeating frame callback never ends.
        ShadowChoreographer.setPaused(true)
        ShadowBuild.setModel(model)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        server = SyncServer(0, "123456", openToNetwork = false, host = laptop).also { it.start() }
        RuntimeEnvironment.getApplication().getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit().putInt("port", if (away) 1 else server.localPort).commit()
        prepare()
        app = Robolectric.buildActivity(MainActivity::class.java).setup()
        val views = all(app.get().window.decorView)
        strip = views.filterIsInstance<StripView>().single()
        page = views.filterIsInstance<PageView>().first()
        lowerPage = views.filterIsInstance<PageView>().last()
        eventually("layout and page") { strip.window != null && (away || text("1 / 3") != null) }
    }

    @After
    fun close() {
        app.pause().stop().destroy()
        server.close()
    }

    protected class Finger(val id: Int, var x: Float, var y: Float, var size: Float = PEN)

    private var downAt = 0L

    protected fun touch(view: View, action: Char, finger: Finger) {
        val code = when (action) { 'D' -> MotionEvent.ACTION_DOWN; 'M' -> MotionEvent.ACTION_MOVE; else -> MotionEvent.ACTION_UP }
        send(view, code, finger, wait = 0)
    }

    protected fun send(view: View, action: Int, vararg fingers: Finger, index: Int = 0, wait: Long = 12) {
        if (action == MotionEvent.ACTION_DOWN) downAt = SystemClock.uptimeMillis()
        val properties = Array(fingers.size) { i ->
            MotionEvent.PointerProperties().apply { id = fingers[i].id; toolType = MotionEvent.TOOL_TYPE_FINGER }
        }
        val at = Array(fingers.size) { i ->
            MotionEvent.PointerCoords().apply { x = fingers[i].x; y = fingers[i].y; touchMajor = fingers[i].size; pressure = 1f }
        }
        val full = action or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        val e = MotionEvent.obtain(downAt, SystemClock.uptimeMillis(), full, fingers.size, properties, at, 0, 0, 1f, 1f, 0, 0, 0, 0)
        view.dispatchTouchEvent(e)
        e.recycle()
        idle(wait)
    }

    protected fun draw(view: View, from: Pair<Float, Float>, to: Pair<Float, Float>, size: Float = PEN) {
        val finger = Finger(0, from.first, from.second, size)
        send(view, MotionEvent.ACTION_DOWN, finger)
        for (i in 1..30) {
            finger.x = from.first + (to.first - from.first) * i / 30f
            finger.y = from.second + (to.second - from.second) * i / 30f
            send(view, MotionEvent.ACTION_MOVE, finger)
        }
        send(view, MotionEvent.ACTION_UP, finger)
        idle(200)
    }

    protected fun loop(view: View, x: Float, y: Float, radius: Float) {
        val finger = Finger(0, x + radius, y)
        send(view, MotionEvent.ACTION_DOWN, finger)
        for (i in 1..30) {
            finger.x = x + radius * cos(2 * Math.PI * i / 30).toFloat()
            finger.y = y + radius * sin(2 * Math.PI * i / 30).toFloat()
            send(view, MotionEvent.ACTION_MOVE, finger)
        }
        send(view, MotionEvent.ACTION_UP, finger)
        idle(200)
    }

    /** Two fingers around (960, 500) move from 200 px to twice [half] apart. */
    protected fun pinch(view: View, half: Float) {
        val a = Finger(0, 760f, 500f)
        val b = Finger(1, 1160f, 500f)
        send(view, MotionEvent.ACTION_DOWN, a)
        send(view, MotionEvent.ACTION_POINTER_DOWN, a, b, index = 1)
        // A tenth of a second shows that neither of them is a hand.
        repeat(9) { send(view, MotionEvent.ACTION_MOVE, a, b) }
        for (i in 1..20) {
            a.x = 960f - 200f - (half - 200f) * i / 20f
            b.x = 960f + 200f + (half - 200f) * i / 20f
            send(view, MotionEvent.ACTION_MOVE, a, b)
        }
        send(view, MotionEvent.ACTION_POINTER_UP, a, b, index = 1)
        send(view, MotionEvent.ACTION_UP, a)
        idle(300)
    }

    protected fun closePanel() {
        all(app.get().window.decorView).filterIsInstance<ViewGroup>()
            .last { it.isClickable && it.width == 1920 && it.height == 1200 && it.visibility == View.VISIBLE }.performClick()
        idle(50)
    }

    protected fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    protected fun eventually(what: String, check: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!check()) {
            assertTrue("timed out: $what", System.nanoTime() < end)
            Thread.sleep(10)
            idle(16)
        }
    }

    protected fun all(view: View): List<View> =
        listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { all(view.getChildAt(it)) } else emptyList()

    protected fun text(text: String) = all(app.get().window.decorView)
        .filterIsInstance<android.widget.TextView>().firstOrNull { it.text.toString() == text }

    protected fun tap(text: String) {
        val button = text(text)!!
        val seen = Rect()
        assertTrue("$text can be seen", button.isShown && button.getGlobalVisibleRect(seen))
        assertTrue("$text is not cut off: $seen", seen.width() == button.width && seen.height() == button.height && seen.width() >= 40)
        button.performClick()
        idle(50)
    }

    protected fun shoot(name: String, view: View = app.get().window.decorView) {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val out = File("build/screens").apply { mkdirs() }.resolve("$name.png")
        out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
