package com.sabbora.desktop

import com.sabbora.core.doc.Edit
import com.sabbora.core.doc.PageState
import com.sabbora.core.doc.PlacedStroke
import com.sabbora.core.ink.GapRepair
import com.sabbora.core.ink.InkPipeline
import com.sabbora.core.ink.Smoothing
import com.sabbora.core.ink.Stroke
import com.sabbora.core.ink.Tool
import com.sabbora.core.net.ClientListener
import com.sabbora.core.net.Msg
import com.sabbora.core.net.Outbox
import com.sabbora.core.net.PORT
import com.sabbora.core.net.Refusal
import com.sabbora.core.net.SyncClient
import java.io.Closeable
import java.io.File
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private const val STEP = 12L

/** The tablet app without a screen: real ink pipeline, outbox and link, fed with a shaky pen on a failing panel. */
class SimTablet(outbox: File, private val realTime: Boolean = false) : ClientListener, Closeable {
    private val client = SyncClient("محاكي التابلت", Outbox(outbox), this, retryMs = 50)
    private val random = Random(5)

    @Volatile
    var state: PageState? = null
        private set

    @Volatile
    var online = false
        private set

    fun connect(port: Int) = client.connect("127.0.0.1", port, null)

    fun ids() = state?.page?.strokes.orEmpty().map { it.id }

    /** Writes a row of joined loops. [halfway] runs in the middle of the stroke. */
    fun writeRow(y: Float, halfway: () -> Unit = {}) {
        var id = UUID.randomUUID().toString()
        val color = 0xFF1B2A6B
        val pipeline = InkPipeline(GapRepair.MEDIUM, Smoothing.MEDIUM, 4.6f) { points ->
            val page = state!!.page
            val stroke = Stroke(id, Tool.PEN, color, 4.5f, points)
            val edit = Edit(UUID.randomUUID().toString(), page.id, add = listOf(PlacedStroke(page.strokes.size, stroke)))
            state!!.apply(edit)
            client.submit(edit)
            id = UUID.randomUUID().toString()
        }
        fun shake() = (random.nextFloat() - 0.5f) * 3f
        fun x(t: Long) = 900f - t * 0.16f + 26f * sin(t * 0.012f) + shake()
        fun y(t: Long) = y - 24f * cos(t * 0.012f) + shake()

        val origin = 1_000L
        for (touch in 0L until 4_000 step 500) {
            if (touch == 2_000L) halfway()
            pipeline.down(x(touch), y(touch), origin + touch)
            for (t in touch + STEP..touch + 432 step STEP) {
                pipeline.move(x(t), y(t), origin + t)
                val from = pipeline.takeDirtyFrom()
                client.tell(Msg.Live(id, Tool.PEN, color, 4.5f, from, pipeline.live.drop(from), state!!.page.id))
                if (realTime) Thread.sleep(STEP)
            }
            pipeline.up(x(touch + 432), y(touch + 432), origin + touch + 432)
            if (realTime) Thread.sleep(68)
        }
        pipeline.tick(Long.MAX_VALUE)
    }

    fun awaitPage() {
        val end = System.nanoTime() + 10_000_000_000
        while (state == null) {
            check(System.nanoTime() < end) { "no page from the laptop" }
            Thread.sleep(10)
        }
    }

    override fun status(online: Boolean) {
        this.online = online
    }

    override fun snapshot(snapshot: Msg.Snapshot, pending: List<Edit>) {
        state = PageState(snapshot.page).apply { (pending + client.pending()).distinctBy { it.id }.forEach(::apply) }
    }

    override fun remoteEdit(edit: Edit) {
        state?.apply(edit)
    }

    override fun message(msg: Msg) = Unit

    override fun refused(reason: Refusal) = error("refused: $reason")

    override fun close() = client.close()
}

fun main() {
    val port = System.getenv("SABBORA_PORT")?.toInt() ?: PORT
    SimTablet(File.createTempFile("sim-outbox", ".txt").apply { deleteOnExit() }, realTime = true).use { tablet ->
        tablet.connect(port)
        tablet.awaitPage()
        for (row in 0 until 4) tablet.writeRow(200f + row * 132f)
        Thread.sleep(500)
        println("wrote ${tablet.ids().size} strokes")
    }
}
