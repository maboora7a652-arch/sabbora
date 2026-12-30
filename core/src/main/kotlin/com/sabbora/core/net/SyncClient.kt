package com.sabbora.core.net

import com.sabbora.core.doc.Edit
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val CONNECT_MS = 1_500
private const val PING_MS = 2_000L
private const val CLOSE_MS = 2_000L
private const val SNAPSHOT_LIMIT = 64 * 1024 * 1024

private fun daemon(name: String) = ThreadFactory { Thread(it, name).apply { isDaemon = true } }

/** Called from background threads. */
interface ClientListener {
    fun status(online: Boolean)

    /** [pending] were unconfirmed when the page arrived, so it may lack them; apply them on top. */
    fun snapshot(snapshot: Msg.Snapshot, pending: List<Edit>)
    fun remoteEdit(edit: Edit)

    /** Pictures, small pages, a second page or a finished PDF. */
    fun message(msg: Msg)

    /** The laptop said no. The client stops trying until [SyncClient.connect] is called again. */
    fun refused(reason: Refusal)
}

/** The tablet's side of the link. Reconnects by itself; nothing here blocks the caller. */
class SyncClient(
    private val device: String,
    private val outbox: Outbox,
    private val listener: ClientListener,
    private val retryMs: Long = 1_000,
) : Closeable {
    /** All writes go through this one thread, which keeps edits in order. What comes after closing is dropped. */
    private val sender = ScheduledThreadPoolExecutor(1, daemon("sync-send"), ThreadPoolExecutor.DiscardPolicy())

    /** Puts edits on disk. Not the sender: that one can be held up by a link that has just died. */
    private val keeper = ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, LinkedBlockingQueue(), daemon("sync-keep"), ThreadPoolExecutor.DiscardPolicy())

    /** Set once the unsent edits are through. Used only on the sender thread. */
    private var out: OutputStream? = null

    @Volatile
    private var socket: Socket? = null

    @Volatile
    private var session = 0

    init {
        sender.scheduleWithFixedDelay({ send(Msg.Ping) }, PING_MS, PING_MS, TimeUnit.MILLISECONDS)
    }

    @Synchronized
    fun connect(host: String, port: Int, pin: String?) {
        val mine = ++session
        socket?.closeQuietly()
        thread(isDaemon = true, name = "sync-client") {
            while (session == mine) {
                val again = runCatching { talk(mine, host, port, pin) }.getOrDefault(true)
                if (!again) break
                if (session == mine) Thread.sleep(retryMs)
            }
        }
    }

    /** Edits the laptop has not confirmed yet. */
    fun pending(): List<Edit> = outbox.all()

    /** Keeps [edit] until the laptop confirms it, whether or not the link is up. */
    fun submit(edit: Edit) {
        // Held before returning, so a page that arrives right now can still take it into account.
        outbox.hold(edit)
        keeper.execute {
            try {
                outbox.write(edit)
            } catch (_: IOException) {
                // The disk is full. The laptop can still have it.
            }
        }
        sender.execute { send(Msg.EditMsg(edit)) }
    }

    /** For live ink, laser and navigation: dropped when offline. */
    fun tell(msg: Msg) = sender.execute { send(msg) }

    /** The same for a message that takes a moment to put together. Nothing is sent for null. */
    fun tell(make: () -> Msg?) = sender.execute { make()?.let(::send) }

    @Synchronized
    override fun close() {
        session++
        socket?.closeQuietly()
        sender.shutdown()
        keeper.shutdown()
        // What is still on its way to the disk gets there before the file is opened again.
        keeper.awaitTermination(CLOSE_MS, TimeUnit.MILLISECONDS)
    }

    /** One connection from hello to hang-up. Returns whether to try again. */
    private fun talk(mine: Int, host: String, port: Int, pin: String?): Boolean {
        val s = Socket()
        socket = s
        var online = false
        try {
            s.connect(InetSocketAddress(host, port), CONNECT_MS)
            s.tcpNoDelay = true
            s.soTimeout = SILENCE_MS
            val output = BufferedOutputStream(s.getOutputStream())
            val input = BufferedInputStream(s.getInputStream())
            Wire.write(output, Msg.Hello(PROTOCOL, device, pin))
            when (val reply = Wire.read(input, SNAPSHOT_LIMIT)) {
                is Msg.Welcome -> Unit
                is Msg.Rejected -> {
                    if (session == mine) listener.refused(reply.reason)
                    return false
                }
                else -> return true
            }
            sender.execute { flush(s, output) }
            online = true
            listener.status(true)
            while (session == mine) {
                when (val msg = Wire.read(input, SNAPSHOT_LIMIT) ?: break) {
                    is Msg.Snapshot -> listener.snapshot(msg, outbox.all())
                    is Msg.EditMsg -> listener.remoteEdit(msg.edit)
                    is Msg.Ack -> outbox.confirm(msg.id)
                    is Msg.Want, is Msg.Picture, is Msg.Beside, is Msg.Thumbs, is Msg.Pdf, is Msg.Problem -> listener.message(msg)
                    else -> Unit
                }
            }
        } catch (_: IOException) {
            // Cable pulled, laptop app closed, or not reachable yet.
        } finally {
            s.closeQuietly()
            if (online) listener.status(false)
        }
        return true
    }

    private fun flush(s: Socket, output: OutputStream) {
        try {
            for (edit in outbox.all()) Wire.write(output, Msg.EditMsg(edit))
            Wire.write(output, Msg.Ready)
            out = output
        } catch (_: IOException) {
            s.closeQuietly()
        }
    }

    private fun send(msg: Msg) {
        val target = out ?: return
        try {
            Wire.write(target, msg)
        } catch (_: IOException) {
            // The edit is in the outbox. The reader notices the dead link and reconnects.
            out = null
        }
    }
}
