package com.sabbora.tablet

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

private const val URL = "file:///android_asset/calculator.html"

/** The calculator's own proportions, width by height, upright and with its halves side by side. */
private const val UPRIGHT = 356f / 708f
private const val WIDE = 1026f / 617f
private const val BAR_DP = 54
private const val MARGIN_DP = 14
private const val TALLEST_DP = 860
private const val WIDEST_DP = 1040

/** Notes are smaller than the answer. */
private const val NOTE_SIZE = 0.85f

/** The reader's own doubt. Below this, many lines had a wrong sign; above it, some still did. */
private const val DOUBTFUL = 0.6f

/**
 * The scientific calculator (Calcios, see the calculator folder) in a small window over the page. The page
 * beside it can still be written on. It runs in a process of its own and keeps nothing but its own numbers.
 */
class CalculatorActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var web: WebView
    private lateinit var said: TextView
    private lateinit var write: View
    private lateinit var size: TextView
    private val store by lazy { getSharedPreferences("calculator", Context.MODE_PRIVATE) }

    /** The page has started and hears what it is told. */
    private var ready = false
    private var lines: Array<String>? = null
    private var sure = 1f
    private var answer = ""
    private var note = ""

    /** The laptop is still reading. */
    private var waiting = false

    /** [answer] is to what is asked for now, not left from before. */
    private var fresh = true

    /** The next answer is to the problem that [note] is about. */
    private var expected = false
    private var wide = false
    private var movedTo: Pair<Int, Int>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        wide = store.getBoolean("wide", false)
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideBars()
        setFinishOnTouchOutside(false)
        setContentView(layout())
        place()
        take(intent)
        web.loadUrl(URL)
    }

    /** It is open already. Opening it again without anything to show closes it. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.hasExtra(LINES) || intent.hasExtra(NOTE)) take(intent) else finish()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        movedTo = null
        place()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    override fun onDestroy() {
        if (isFinishing) send(CLOSED)
        web.destroy()
        super.onDestroy()
    }

    private fun take(intent: Intent) {
        lines = intent.getStringArrayExtra(LINES)
        sure = intent.getFloatExtra(SURE, 1f)
        note = intent.getIntExtra(NOTE, 0).let { if (it == 0) "" else getString(it) }
        waiting = intent.getIntExtra(NOTE, 0) == R.string.calculate_reading
        fresh = lines == null && note.isEmpty()
        expected = false
        show()
        solve()
    }

    /** Puts the problem into the calculator once both are here. */
    private fun solve() {
        val problem = lines ?: return
        if (!ready) return
        lines = null
        web.evaluateJavascript("sabboraSolve(${JSONArray(problem)})", null)
    }

    /** What the calculator tells, as `src/host.ts` there writes it. */
    private fun hear(news: JSONObject) {
        if (news.has("answer")) {
            answer = news.getString("answer")
            if (ready && !waiting && lines == null) {
                fresh = true
                if (!expected) note = ""
                expected = false
            }
        } else {
            val names = news.getJSONArray("names").let { all -> List(all.length(), all::getString) }.joinToString("، ")
            val kind = news.getString("kind")
            expected = kind != "missing" && kind != "nothing"
            note = when (kind) {
                "missing" -> getString(R.string.calculate_missing, "\u2066$names\u2069")
                "nothing" -> getString(R.string.calculate_nothing)
                else -> if (sure < DOUBTFUL) getString(R.string.calculate_doubt) else ""
            }
        }
        if (!ready) {
            ready = true
            solve()
        }
        show()
    }

    private fun show() {
        // Numbers run from left to right, also between Arabic words.
        val shown = if (fresh) answer else ""
        val words = SpannableStringBuilder(if (shown.isEmpty()) "" else "\u2066$shown\u2069")
        if (shown.isNotEmpty() && note.isNotEmpty()) words.append("\n")
        words.append(note, RelativeSizeSpan(NOTE_SIZE), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        said.text = words.ifEmpty { getString(R.string.calculator) }
        write.visibility = if (shown.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun send(what: Int, text: String? = null) {
        @Suppress("DEPRECATION") // The replacement needs Android 13.
        val page = intent.getParcelableExtra<Messenger>(PAGE) ?: return
        try {
            page.send(Message.obtain().also { it.what = what; it.data = Bundle().apply { putString(ANSWER, text) } })
        } catch (_: RemoteException) {
            // The page's side is gone, so there is nothing to write on.
        }
    }

    // Window

    private fun layout(): View {
        said = ui.label("", R.color.chalk, 15f).apply {
            maxLines = 3
            gravity = Gravity.CENTER_VERTICAL
            textDirection = View.TEXT_DIRECTION_RTL
            setPadding(ui.dp(8), 0, ui.dp(8), 0)
            setCompoundDrawablesRelative(getDrawable(R.drawable.ic_drag)?.mutate()?.apply { setBounds(0, 0, ui.dp(20), ui.dp(20)); setTint(ui.color(R.color.chalk_dim)) }, null, null, null)
            compoundDrawablePadding = ui.dp(4)
            contentDescription = getString(R.string.calculator_move)
        }
        said.setOnTouchListener(Drag())
        write = ui.button(R.string.write_answer) {
            send(WRITE, answer)
            finish()
        }.also { ui.select(it, true) }
        size = ui.tool(R.string.zoom_in, R.drawable.ic_size) {
            wide = !wide
            store.edit().putBoolean("wide", wide).apply()
            movedTo = null
            place()
        }
        val bar = ui.row(ui.tool(R.string.close, R.drawable.ic_close) { finish() }, size).apply {
            addView(said, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
            addView(write)
            for (i in 0..1) getChildAt(i).layoutParams = LinearLayout.LayoutParams(ui.dp(50), ui.dp(BAR_DP - 6)).apply { setMargins(ui.dp(2), 0, ui.dp(2), 0) }
        }
        web = page()
        // A hand resting on it presses nothing.
        return HandProof(this).apply {
            setBackgroundColor(ui.color(R.color.board))
            addView(ui.column().apply {
                addView(bar, MATCH_PARENT, ui.dp(BAR_DP))
                addView(web, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            }, MATCH_PARENT, MATCH_PARENT)
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private fun page() = WebView(this).apply {
        setBackgroundColor(Color.rgb(20, 23, 28))
        overScrollMode = View.OVER_SCROLL_NEVER
        isHapticFeedbackEnabled = false
        setOnLongClickListener { true }
        settings.apply {
            javaScriptEnabled = true
            // It keeps its memory and its settings.
            domStorageEnabled = true
            blockNetworkLoads = true
            allowFileAccess = false
            allowContentAccess = false
            textZoom = 100
        }
        addJavascriptInterface(Ears(), "SabboraHost")
        webViewClient = object : WebViewClient() {
            /** It is one page and leads nowhere. */
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

            /** Android took its memory back. Without this, it would take the calculator's process with it. */
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                finish()
                return true
            }
        }
    }

    private inner class Ears {
        @JavascriptInterface
        fun tell(news: String) = runOnUiThread { if (!isDestroyed) hear(JSONObject(news)) }
    }

    /** As large as fits, at the side that [LEFT] says, or where it was moved to. */
    private fun place() {
        val screen = resources.configuration
        val wideScreen = ui.dp(screen.screenWidthDp)
        val highScreen = ui.dp(screen.screenHeightDp)
        val edge = ui.dp(8)
        val around = ui.dp(MARGIN_DP)
        var high = minOf(highScreen - 2 * edge, ui.dp(TALLEST_DP))
        var across = ((high - ui.dp(BAR_DP) - around) * UPRIGHT).toInt() + around
        if (wide) {
            across = minOf(wideScreen - 2 * edge, ui.dp(WIDEST_DP))
            high = minOf(high, ((across - around) / WIDE).toInt() + ui.dp(BAR_DP) + around)
            across = minOf(across, ((high - ui.dp(BAR_DP) - around) * WIDE).toInt() + around)
        }
        val left = if (intent.getBooleanExtra(LEFT, true)) edge else wideScreen - across - edge
        val (x, y) = movedTo ?: (left to maxOf(edge, (highScreen - high) / 2))
        window.attributes = window.attributes.also {
            it.gravity = Gravity.TOP or Gravity.LEFT
            it.width = across
            it.height = high
            it.x = x.coerceIn(0, maxOf(0, wideScreen - across))
            it.y = y.coerceIn(0, maxOf(0, highScreen - high))
        }
        size.text = getString(if (wide) R.string.zoom_out else R.string.zoom_in)
    }

    /** The words on the bar are its handle. */
    private inner class Drag : View.OnTouchListener {
        private var fromX = 0f
        private var fromY = 0f
        private var x = 0
        private var y = 0

        @SuppressLint("ClickableViewAccessibility") // There is nothing to click.
        override fun onTouch(view: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    fromX = e.rawX
                    fromY = e.rawY
                    x = window.attributes.x
                    y = window.attributes.y
                }
                MotionEvent.ACTION_MOVE -> {
                    movedTo = x + (e.rawX - fromX).toInt() to y + (e.rawY - fromY).toInt()
                    place()
                }
            }
            return true
        }
    }

    @Suppress("DEPRECATION") // The replacement needs Android 11; this also covers older tablets.
    private fun hideBars() {
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    companion object {
        /** A [Messenger] to the page. */
        const val PAGE = "page"

        /** Words to show: a string's id. */
        const val NOTE = "note"

        /** A problem, one LaTeX text per line, and how sure its reader was. */
        const val LINES = "lines"
        const val SURE = "sure"

        /** Whether it opens at the left side of the screen. */
        const val LEFT = "left"

        /** What the page is told, with [ANSWER]. */
        const val WRITE = 1
        const val CLOSED = 2
        const val ANSWER = "answer"
    }
}
