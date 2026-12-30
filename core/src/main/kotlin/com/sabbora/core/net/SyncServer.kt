package com.sabbora.core.net

import com.sabbora.core.doc.Edit
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

private const val HELLO_LIMIT = 4 * 1024

/** Everything on a full page can be moved in one edit. If that were refused, the tablet would send it again for ever. */
private const val MESSAGE_LIMIT = 64 * 1024 * 1024
internal const val SILENCE_MS = 8_000
private const val WRONG_TRIES = 5
private const val BLOCK_MS = 30_000L

/** What the laptop app does with the tablet's messages. Called from the connection's thread. */
interface ServerHost {
    fun snapshot(): Msg.Snapshot

    /** Must have the edit on disk when it returns. If it throws, the tablet keeps the edit and resends it. */
    fun applyEdit(edit: Edit)
    fun live(live: Msg.Live)
    fun liveEnd(strokeId: String)
    fun laser(laser: Msg.Laser)
    fun view(view: Msg.View)
    fun nav(kind: NavKind)

    /** Everything about pictures, a second page and PDFs. Answers go out through [SyncServer.push]. */
    fun message(msg: Msg)

    /** [device] is null when the tablet is gone. */
    fun connection(device: String?)
}

/**
 * Accepts one tablet at a time; a newer one replaces it. USB arrives through adb as a
 * loopback connection and needs no PIN. Other machines are only reachable with [openToNetwork].
 */
class SyncServer(
    private val port: Int,
    private val pin: String,
    private val openToNetwork: Boolean,
    private val host: ServerHost,
    private val name: String = "laptop",
    private val trusted: (InetAddress) -> Boolean = { it.isLoopbackAddress },
    private val clock: () -> Long = System::currentTimeMillis,
) : Closeable {
    private class Peer(val socket: Socket) {
        val out = BufferedOutputStream(socket.getOutputStream())

        @Synchronized
        fun send(msg: Msg) = Wire.write(out, msg)
    }

    private val listener = ServerSocket()
    private val sockets = HashSet<Socket>()
    private val wrong = HashMap<InetAddress, Pair<Int, Long>>()

    @Volatile
    private var peer: Peer? = null

    @Volatile
    private var closed = false

    val localPort: Int get() = listener.localPort

    fun start() {
        listener.reuseAddress = true
        val address = if (openToNetwork) InetSocketAddress(port) else InetSocketAddress(InetAddress.getLoopbackAddress(), port)
        listener.bind(address)
        thread(isDaemon = true, name = "sync-accept") {
            while (!closed) {
                val socket = try {
                    listener.accept()
                } catch (_: IOException) {
                    break
                }
                synchronized(sockets) { sockets += socket }
                thread(isDaemon = true, name = "sync-peer") { serve(socket) }
            }
        }
    }

    /** Sends to the connected tablet, if there is one. */
    fun push(msg: Msg) {
        val target = peer ?: return
        try {
            target.send(msg)
        } catch (_: IOException) {
            target.socket.closeQuietly()
        }
    }

    override fun close() {
        closed = true
        listener.close()
        synchronized(sockets) { sockets.toList() }.forEach { it.closeQuietly() }
    }

    private fun serve(socket: Socket) {
        val me = try {
            Peer(socket)
        } catch (_: IOException) {
            return
        }
        try {
            socket.tcpNoDelay = true
            socket.soTimeout = SILENCE_MS
            val input = BufferedInputStream(socket.getInputStream())
            val hello = Wire.read(input, HELLO_LIMIT) as? Msg.Hello ?: return
            val refusal = check(hello, socket.inetAddress)
            if (refusal != null) {
                me.send(Msg.Rejected(refusal))
                return
            }
            synchronized(this) {
                peer?.socket?.closeQuietly()
                peer = me
            }
            host.connection(hello.device)
            me.send(Msg.Welcome(name))
            while (true) handle(me, Wire.read(input, MESSAGE_LIMIT) ?: break)
        } catch (_: IOException) {
            // The tablet went away or sent something that is not a message.
        } finally {
            socket.closeQuietly()
            synchronized(sockets) { sockets -= socket }
            val wasCurrent = synchronized(this) { (peer === me).also { if (it) peer = null } }
            if (wasCurrent) host.connection(null)
        }
    }

    private fun handle(from: Peer, msg: Msg) {
        when (msg) {
            is Msg.EditMsg -> {
                host.applyEdit(msg.edit)
                from.send(Msg.Ack(msg.edit.id))
            }
            is Msg.Live -> host.live(msg)
            is Msg.LiveEnd -> host.liveEnd(msg.strokeId)
            is Msg.Laser -> host.laser(msg)
            is Msg.View -> host.view(msg)
            is Msg.Nav -> {
                host.nav(msg.kind)
                from.send(host.snapshot())
            }
            Msg.Ready -> {
                from.send(host.snapshot())
                host.message(msg)
            }
            is Msg.Want, is Msg.Picture, is Msg.Split, Msg.AskThumbs, is Msg.Export, is Msg.Insert, is Msg.Calculate -> host.message(msg)
            Msg.Ping -> from.send(Msg.Ping)
            else -> throw IOException("unexpected message")
        }
    }

    private fun check(hello: Msg.Hello, from: InetAddress): Refusal? {
        if (hello.version != PROTOCOL) return Refusal.VERSION
        if (trusted(from)) return null
        synchronized(wrong) {
            val (tries, since) = wrong[from] ?: (0 to 0L)
            if (tries >= WRONG_TRIES) {
                if (clock() - since < BLOCK_MS) return Refusal.BLOCKED
                wrong -= from
            }
            if (hello.pin == pin) {
                wrong -= from
                return null
            }
            wrong[from] = (wrong[from]?.first ?: 0) + 1 to clock()
            return Refusal.PIN
        }
    }
}

internal fun Socket.closeQuietly() {
    try {
        close()
    } catch (_: IOException) {
    }
}
