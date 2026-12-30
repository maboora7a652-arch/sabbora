package com.sabbora.tablet

import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OldCopiesTest {
    @get:Rule
    val running = TemporaryFolder()
    private val ended = mutableListOf<Int>()

    private fun process(id: String, name: String) = File(running.newFolder(id), "cmdline").writeText("$name\u0000\u0000")

    @Before
    fun processes() {
        process("100", "com.sabbora.tablet")
        process("200", "com.sabbora.tablet")
        process("300", "com.sabbora.tablet.other")
        process("400", "com.android.chrome")
        running.newFolder("500") // Ended while being looked at.
        running.newFolder("net")
    }

    private fun open(me: Int) = endOldCopies("com.sabbora.tablet", me, running.root) {
        ended += it
        File(running.root, "$it").deleteRecursively()
    }

    @Test
    fun `the copy left from before is ended, and nothing else`() {
        open(me = 200)
        assertEquals(listOf(100), ended)
        open(me = 200)
        assertEquals(listOf(100), ended)
    }

    @Test
    fun `does not go on before the old copy is gone`() {
        var gone = false
        endOldCopies("com.sabbora.tablet", 200, running.root) {
            Thread {
                Thread.sleep(150)
                gone = true
                File(running.root, "$it").deleteRecursively()
            }.start()
        }
        assertEquals(true, gone)
    }
}
