package com.sabbora.core.doc

import com.sabbora.core.ink.InkPoint
import com.sabbora.core.ink.Stroke
import com.sabbora.core.ink.Tool
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChangeTest {
    private fun dot(id: String, x: Float = 0f) = Stroke(id, Tool.PEN, 0, 4f, listOf(InkPoint(x, 0f, 0)))
    private fun List<Stroke>.ids() = joinToString("") { it.id }

    @Test
    fun `new strokes at the end come on top of the rest`() {
        val before = listOf(dot("a"), dot("b"))
        val change = Change.between(before, before + dot("c"))
        assertTrue(change.onTop && change.gone.isEmpty())
        assertEquals("c", change.new.ids())
        assertTrue(Change.between(before, before.toList()).isEmpty)
    }

    @Test
    fun `erased, brought back and replaced strokes are found`() {
        val all = "abcdef".map { dot("$it") }
        val without = all.filter { it.id !in "be" }
        Change.between(all, without).let { assertEquals("be" to "", it.gone.ids() to it.new.ids()) }
        Change.between(without, all).let {
            assertEquals("" to "be", it.gone.ids() to it.new.ids())
            assertTrue(!it.onTop, "they belong between the others")
        }
        val red = all.map { if (it.id == "c") dot("C") else it }
        Change.between(all, red).let { assertEquals("c" to "C", it.gone.ids() to it.new.ids()) }
    }

    @Test
    fun `any edit is covered by the places it names`() {
        val r = Random(1)
        var now = List(60) { dot("$it", it * 20f) }
        repeat(200) { n ->
            val next = ArrayList(now.filter { r.nextInt(12) > 0 })
            repeat(r.nextInt(3)) { next.add(r.nextInt(next.size + 1), dot("n$n-$it", r.nextFloat() * 1200)) }
            val change = Change.between(now, next)
            val moved = now.filter { s -> next.none { it === s } } + next.filter { s -> now.none { it === s } }
            assertEquals(moved.map { it.id }.toSet(), (change.gone + change.new).map { it.id }.toSet())
            if (moved.isNotEmpty()) assertTrue(moved.all { s -> change.places.any { it.overlaps(s.box) } })
            now = next
        }
    }
}
