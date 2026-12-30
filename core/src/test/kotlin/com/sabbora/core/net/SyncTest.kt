package com.sabbora.core.net

import com.sabbora.core.doc.Edit
import com.sabbora.core.doc.Page
import com.sabbora.core.doc.PageState
import com.sabbora.core.doc.PlacedStroke
import com.sabbora.core.ink.InkPoint
import com.sabbora.core.ink.Stroke
import com.sabbora.core.ink.Tool
import java.io.File
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SyncTest {
    private class Laptop : ServerHost {
        val state = PageState(Page("p"))
        val received = CopyOnWriteArrayList<String>()
        val lives = CopyOnWriteArrayList<Msg.Live>()
        val devices = CopyOnWriteArrayList<String?>()
        var afterSave: () -> Unit = {}

        override fun snapshot() = Msg.Snapshot("n", 0, 1, state.page)
        override fun applyEdit(edit: Edit) {
            received += edit.id
            synchronized(state) { state.apply(edit) }
            afterSave()
        }
        override fun live(live: Msg.Live) { lives += live }
        override fun liveEnd(strokeId: String) = Unit
        override fun laser(laser: Msg.Laser) = Unit
        override fun view(view: Msg.View) = Unit
        override fun nav(kind: NavKind) = Unit
        val messages = CopyOnWriteArrayList<Msg>()
        override fun message(msg: Msg) { messages += msg }
        override fun connection(device: String?) { devices += device }
        fun ids() = synchronized(state) { state.page.strokes.map { it.id } }
    }

    private class Tablet : ClientListener {
        val online = CopyOnWriteArrayList<Boolean>()
        val pages = CopyOnWriteArrayList<Page>()
        val refusals = CopyOnWriteArrayList<Refusal>()
        val messages = CopyOnWriteArrayList<Msg>()
        override fun message(msg: Msg) { messages += msg }
        override fun status(online: Boolean) { this.online += online }
        override fun snapshot(snapshot: Msg.Snapshot, pending: List<Edit>) {
            pages += PageState(snapshot.page).apply { pending.forEach(::apply) }.page
        }
        override fun remoteEdit(edit: Edit) = Unit
        override fun refused(reason: Refusal) { refusals += reason }
    }

    private val open = mutableListOf<AutoCloseable>()
    private val file = File.createTempFile("outbox", ".txt")

    @AfterTest
    fun cleanUp() {
        open.forEach { it.close() }
        file.delete()
    }

    private fun serve(host: ServerHost, port: Int = 0, trusted: Boolean = true, clock: () -> Long = System::currentTimeMillis) =
        SyncServer(port, "123456", openToNetwork = false, host = host, trusted = { trusted }, clock = clock)
            .also { it.start(); open += AutoCloseable(it::close) }

    private fun client(tablet: ClientListener) =
        SyncClient("test", Outbox(file), tablet, retryMs = 50).also { open += AutoCloseable(it::close) }

    private fun write(id: String) = Edit(
        "e-$id", "p",
        add = listOf(PlacedStroke(Int.MAX_VALUE, Stroke(id, Tool.PEN, 0xFF000000, 4f, listOf(InkPoint(1f, 2f, 0))))),
    )

    private fun eventually(what: String, check: () -> Boolean) {
        // Long enough for a busy computer.
        val end = System.nanoTime() + 20_000_000_000
        while (!check()) {
            assertTrue(System.nanoTime() < end, "timed out: $what")
            Thread.sleep(5)
        }
    }

    @Test
    fun `edit arrives and is confirmed`() {
        val laptop = Laptop()
        val server = serve(laptop)
        val c = client(Tablet())
        c.connect("127.0.0.1", server.localPort, null)
        c.submit(write("a"))
        eventually("arrival") { laptop.ids() == listOf("a") }
        eventually("confirmation") { Outbox(file.copy()).all().isEmpty() }
    }

    @Test
    fun `edits made offline arrive in order after reconnect and only once`() {
        val laptop = Laptop()
        val first = serve(laptop)
        val port = first.localPort
        val tablet = Tablet()
        val c = client(tablet)
        c.connect("127.0.0.1", port, null)
        c.submit(write("a"))
        eventually("first edit") { laptop.ids() == listOf("a") }

        first.close()
        eventually("offline") { tablet.online.lastOrNull() == false }
        listOf("b", "c", "d").forEach { c.submit(write(it)) }
        serve(laptop, port)
        eventually("the rest") { laptop.ids() == listOf("a", "b", "c", "d") }
        eventually("page with everything") { tablet.pages.lastOrNull()?.strokes?.size == 4 }
    }

    @Test
    fun `laptop that saved but died before confirming gets no duplicate`() {
        val laptop = Laptop()
        val first = serve(laptop)
        val port = first.localPort
        val died = CountDownLatch(1)
        laptop.afterSave = {
            first.close()
            died.countDown()
        }
        val c = client(Tablet())
        c.connect("127.0.0.1", port, null)
        c.submit(write("a"))
        assertTrue(died.await(20, TimeUnit.SECONDS), "timed out: first save")
        assertEquals(1, laptop.received.size)

        laptop.afterSave = {}
        serve(laptop, port)
        eventually("resend") { laptop.received.size == 2 }
        assertEquals(listOf("a"), laptop.ids())
    }

    @Test
    fun `unsent edits survive closing the app`() {
        Outbox(file).apply { for (id in listOf("a", "b")) write(id).let { hold(it); write(it) }; confirm("e-a") }
        file.appendText("+{\"id\":\"cut")
        assertEquals(listOf("e-b"), Outbox(file).all().map { it.id })

        val laptop = Laptop()
        client(Tablet()).connect("127.0.0.1", serve(laptop).localPort, null)
        eventually("old edit") { laptop.ids() == listOf("b") }
    }

    /** The laptop can be faster than the tablet's disk. */
    @Test
    fun `an edit confirmed before it was written does not come back`() {
        Outbox(file).apply {
            for (id in listOf("a", "b")) hold(write(id))
            assertEquals(listOf("e-a", "e-b"), all().map { it.id })
            confirm("e-a")
            for (id in listOf("a", "b")) write(write(id))
        }
        assertEquals(listOf("e-b"), Outbox(file).all().map { it.id })
    }

    @Test
    fun `everything is on disk once the link is closed, and later messages do no harm`() {
        val c = client(Tablet())
        repeat(300) { c.submit(write("$it")) }
        c.close()
        assertEquals(300, Outbox(file).all().size)
        c.tell(Msg.Ping)
        c.submit(write("late"))
    }

    @Test
    fun `a very full page can be moved in one edit`() {
        val laptop = Laptop()
        val c = client(Tablet()).also { it.connect("127.0.0.1", serve(laptop).localPort, null) }
        val strokes = List(1_500) { n -> Stroke("s$n", Tool.PEN, 0xFF000000, 4f, List(100) { InkPoint(n + it / 7f, it / 3f, it * 11L) }) }
        c.submit(Edit("big", "p", add = strokes.mapIndexed { i, s -> PlacedStroke(i, s) }))
        eventually("all of it") { laptop.ids().size == 1_500 }
        eventually("confirmation") { c.pending().isEmpty() }
    }

    @Test
    fun `wrong pin is refused and repeated tries are blocked`() {
        var now = 0L
        val server = serve(Laptop(), trusted = false, clock = { now })
        fun tryPin(pin: String): Tablet = Tablet().also {
            client(it).connect("127.0.0.1", server.localPort, pin)
            eventually("answer") { it.refusals.isNotEmpty() || it.online.isNotEmpty() }
        }
        repeat(5) { assertEquals(listOf(Refusal.PIN), tryPin("000000").refusals.toList()) }
        assertEquals(listOf(Refusal.BLOCKED), tryPin("123456").refusals.toList())
        now = 31_000
        assertEquals(listOf(true), tryPin("123456").online.toList())
    }

    @Test
    fun `garbage closes that connection and the server goes on`() {
        val laptop = Laptop()
        val server = serve(laptop)
        for (junk in listOf("POST / HTTP/1.1\r\n\r\n", "x".repeat(10_000))) {
            Socket("127.0.0.1", server.localPort).use {
                it.soTimeout = 3_000
                it.getOutputStream().write(junk.toByteArray())
                val end = runCatching { it.getInputStream().read() }
                assertTrue(end.getOrDefault(-1) == -1)
            }
        }
        client(Tablet()).also { it.connect("127.0.0.1", server.localPort, null); it.submit(write("a")) }
        eventually("edit after junk") { laptop.ids() == listOf("a") }
    }

    @Test
    fun `newer tablet replaces the older without a false goodbye`() {
        val laptop = Laptop()
        val server = serve(laptop)
        client(Tablet()).connect("127.0.0.1", server.localPort, null)
        eventually("first") { laptop.devices.size == 1 }
        val second = client(Tablet())
        second.connect("127.0.0.1", server.localPort, null)
        eventually("second") { laptop.devices.count { it != null } >= 2 }
        assertTrue(laptop.devices.none { it == null })
    }

    private fun File.copy() = File.createTempFile("copy", ".txt").also { copyTo(it, overwrite = true); it.deleteOnExit() }
}
