package com.sabbora.desktop

import com.sabbora.core.ink.Stroke
import org.junit.jupiter.api.io.TempDir
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The laptop app and a tablet, joined by a cable that can be pulled. */
class TwoSidedTest {
    @TempDir
    lateinit var root: File

    private class Cable(private val laptopPort: Int) : Closeable {
        private val listener = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        private val ends = CopyOnWriteArrayList<Socket>()

        @Volatile
        var plugged = true
        val port get() = listener.localPort

        init {
            thread(isDaemon = true) {
                while (!listener.isClosed) {
                    val tablet = runCatching { listener.accept() }.getOrNull() ?: break
                    val laptop = if (plugged) runCatching { Socket("127.0.0.1", laptopPort) }.getOrNull() else null
                    if (laptop == null) {
                        tablet.close()
                        continue
                    }
                    ends += listOf(tablet, laptop)
                    pipe(tablet, laptop)
                    pipe(laptop, tablet)
                }
            }
        }

        fun pull() {
            plugged = false
            ends.forEach { it.close() }
            ends.clear()
        }

        private fun pipe(from: Socket, to: Socket) = thread(isDaemon = true) {
            runCatching { from.getInputStream().copyTo(to.getOutputStream(), 512) }
            from.close()
            to.close()
        }

        override fun close() {
            listener.close()
            pull()
        }
    }

    private fun eventually(what: String, check: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!check()) {
            assertTrue(System.nanoTime() < end, "timed out: $what")
            Thread.sleep(10)
        }
    }

    @Test
    fun `pulling the cable in the middle of a stroke loses and doubles nothing`() {
        val laptop = AppState(File(root, "notes"), port = 0).apply { startServer() }
        val cable = Cable(laptop.serverPort)
        val tablet = SimTablet(File(root, "outbox.txt"))
        val expected: List<Stroke>
        try {
            tablet.connect(cable.port)
            tablet.awaitPage()
            tablet.writeRow(200f)
            tablet.writeRow(330f)
            tablet.writeRow(460f, halfway = cable::pull)
            tablet.writeRow(590f)
            assertEquals(4, tablet.ids().size, "each broken row must be one stroke")
            eventually("tablet notices") { !tablet.online }
            assertTrue(laptop.page.strokes.size < 4)

            cable.plugged = true
            eventually("laptop has everything") { laptop.page.strokes.size == 4 }
            eventually("tablet is back online") { tablet.online }
            expected = tablet.state!!.page.strokes
            assertEquals(expected, laptop.page.strokes)
        } finally {
            tablet.close()
            cable.close()
        }
        // Reopened without a clean close, as after a crash.
        AppState(File(root, "notes")).use { assertEquals(expected, it.page.strokes) }
        laptop.close()
    }
}
