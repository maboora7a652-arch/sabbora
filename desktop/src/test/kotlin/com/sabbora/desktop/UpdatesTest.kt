package com.sabbora.desktop

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The project's page is played by a small server that forwards to where the files are, as GitHub does. */
class UpdatesTest {
    @TempDir
    lateinit var folder: File

    private val files = HashMap<String, ByteArray>()
    private val asked = CopyOnWriteArrayList<String>()

    /** Ends an answer after this many bytes. */
    private var breaksAfter: Int? = null
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/releases/") { call ->
            call.responseHeaders.add("Location", "/files/" + call.requestURI.path.removePrefix("/releases/"))
            call.sendResponseHeaders(302, -1)
            call.close()
        }
        createContext("/files/") { call ->
            val name = call.requestURI.path.removePrefix("/files/")
            val range = call.requestHeaders.getFirst("Range")
            asked += name + (range?.let { " $it" } ?: "")
            val all = files[name]
            if (all == null) {
                call.sendResponseHeaders(404, -1)
            } else {
                val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
                call.sendResponseHeaders(if (range == null) 200 else 206, (all.size - from).toLong())
                val until = breaksAfter?.let { minOf(from + it, all.size) } ?: all.size
                runCatching { call.responseBody.write(all, from, until - from) }
            }
            call.close()
        }
        start()
    }
    private val home = "http://127.0.0.1:${server.address.port}/releases"

    @AfterTest
    fun stop() = server.stop(0)

    private fun publish(name: String, size: Int): Remote {
        val bytes = Random(size).nextBytes(size)
        files[name] = bytes
        val sum = File(folder, "sum").apply { writeBytes(bytes) }
        return Remote("$home/$name", size.toLong(), sha256(sum))
    }

    private fun release(version: String, size: Int = 300_000): Remote {
        val msi = publish("download/v$version/Sabbora.msi", size)
        files["latest/download/update.json"] =
            """{"version":"$version","notes":"أسرع","size":${msi.size},"sha256":"${msi.sha256}","later":1}""".toByteArray()
        return msi
    }

    private fun wait(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "timed out: $what" }
            Thread.sleep(5)
        }
    }

    @Test
    fun `versions are compared as numbers`() {
        assertEquals(10203, versionCode("1.2.3"))
        assertEquals(10203, versionCode("v1.2.3"))
        for (bad in listOf("", "1.2", "1.2.3.4", "1.2.x", "1.2.3-rc1", "1.100.0", "-1.0.0")) assertNull(versionCode(bad), bad)
        assertTrue(Updates.isNewer("1.10.0", "1.9.9"))
        assertFalse(Updates.isNewer("1.0.0", "1.0.0"))
        assertFalse(Updates.isNewer("0.9.9", "1.0.0"))
        assertFalse(Updates.isNewer("nonsense", "1.0.0"))
    }

    @Test
    fun `newer version is offered, fetched and handed over whole`() {
        release("1.1.0")
        Updates(folder, "1.0.0", home).use { updates ->
            updates.look()
            assertEquals("أسرع", updates.offer!!.notes)
            var installer: File? = null
            updates.fetch { installer = it }
            wait("installer") { installer != null }
            assertContentEquals(files["download/v1.1.0/Sabbora.msi"], installer!!.readBytes())
            wait("over") { updates.progress == null }
            assertFalse(updates.failed)
        }
    }

    @Test
    fun `nothing is offered without news, and what was put off is not offered again`() {
        Updates(folder, "1.0.0", home).use { updates ->
            updates.look()
            assertNull(updates.offer)
            files["latest/download/update.json"] = "<html>".toByteArray()
            updates.look()
            assertNull(updates.offer)
            release("1.0.0")
            updates.look()
            assertNull(updates.offer)
            release("1.0.1")
            updates.look()
            assertNotNull(updates.offer)
            updates.putOff()
            updates.look()
            assertNull(updates.offer)
            release("1.0.2")
            updates.look()
            assertEquals("1.0.2", updates.offer!!.version)
        }
        Updates(folder, "1.0.0", "http://127.0.0.1:1").use {
            it.look()
            assertNull(it.offer)
        }
    }

    @Test
    fun `file that is not the promised one is never installed`() {
        release("1.1.0")
        Updates(folder, "1.0.0", home).use { updates ->
            updates.look()
            files["download/v1.1.0/Sabbora.msi"]!![1000]++
            var handed = false
            updates.fetch { handed = true }
            wait("failure") { updates.failed }
            assertFalse(handed)
            assertFalse(File(folder, "Sabbora.msi").exists())
        }
    }

    @Test
    fun `broken download goes on from where it stopped`() {
        val remote = publish("reader/large", 500_000)
        val to = File(folder, "models/large")
        breaksAfter = 200_000
        assertFailsWith<IOException> { download(remote, to) }
        assertFalse(to.exists())
        val there = File(to.path + ".part").length()
        assertTrue(there in 1..200_000, "$there")
        breaksAfter = null
        val heard = ArrayList<Long>()
        download(remote, to) { heard += it }
        assertEquals("reader/large bytes=$there-", asked.last())
        assertTrue(heard.first() > there && heard.last() == 500_000L)
        assertContentEquals(files["reader/large"], to.readBytes())
    }

    @Test
    fun `reader is fetched once, file by file`() {
        val small = publish("reader/small", 10_000)
        val large = publish("reader/large", 90_000)
        val reader = ReaderFiles(File(folder, "math"), mapOf("small" to small, "large" to large))
        reader.wanted = true
        files.remove("reader/large")
        reader.fetch()!!.join()
        assertTrue(reader.failed && reader.wanted)
        assertNull(reader.progress)
        publish("reader/large", 90_000)
        asked.clear()
        reader.fetch()!!.join()
        assertFalse(reader.failed || reader.wanted)
        assertEquals(listOf("reader/large"), asked)
        assertEquals(90_000, File(folder, "math/large").length())
    }

    @Test
    fun `files of the real reader are the ones the reader looks for`() {
        val math = File(folder, "all").apply { mkdirs() }
        ReaderFiles.FILES.keys.forEach { File(math, it).writeText("x") }
        assertTrue(MathReader.isIn(math))
        val here = File("../models/math")
        for ((name, remote) in ReaderFiles.FILES) {
            assertTrue(remote.url.startsWith("https://github.com/") && remote.url.endsWith("/$name"))
            val file = File(here, name)
            if (file.isFile) assertEquals(remote.size to remote.sha256, file.length() to sha256(file), name)
        }
    }

    @Test
    fun `version of the tablet app is read from what adb says`() {
        assertEquals(10203, parseVersionCode("Packages:\n    versionCode=10203 minSdk=23 targetSdk=36\n    versionName=1.2.3"))
        assertEquals(0, parseVersionCode("Unable to find package: com.sabbora.tablet"))
    }
}
