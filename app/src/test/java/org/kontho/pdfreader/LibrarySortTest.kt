package org.kontho.pdfreader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrarySortTest {
    private data class Item(val name: String, val date: Long)

    private val items = listOf(
        Item("b.pdf", 200), Item("a.pdf", 300), Item("c.pdf", 100), Item("unknown.pdf", 0), Item("d.pdf", 200)
    )

    private fun order(field: String, desc: Boolean) =
        LibrarySort.sort(items, field, desc, { it.name }, { it.date }).map { it.name }

    @Test fun oldestFirst() {
        assertEquals(listOf("c.pdf", "b.pdf", "d.pdf", "a.pdf", "unknown.pdf"), order("date", false))
    }

    @Test fun newestFirst() {
        assertEquals(listOf("a.pdf", "b.pdf", "d.pdf", "c.pdf", "unknown.pdf"), order("date", true))
    }

    @Test fun nameBothWays() {
        assertEquals(listOf("a.pdf", "b.pdf", "c.pdf", "d.pdf", "unknown.pdf"), order("name", false))
        assertEquals(listOf("unknown.pdf", "d.pdf", "c.pdf", "b.pdf", "a.pdf"), order("name", true))
    }

    @Test fun oldestIsReverseOfNewestForDistinctDates() {
        val distinct = listOf(Item("x", 5), Item("y", 1), Item("z", 9))
        val asc = LibrarySort.sort(distinct, "date", false, { it.name }, { it.date }).map { it.name }
        val desc = LibrarySort.sort(distinct, "date", true, { it.name }, { it.date }).map { it.name }
        assertEquals(asc.reversed(), desc)
    }

    @Test fun naturalNameOrder() {
        assertTrue(LibrarySort.naturalCompare("Book 2", "Book 10") < 0)
        assertTrue(LibrarySort.naturalCompare("book", "Book") == 0)
        assertTrue(LibrarySort.naturalCompare("Vol 02", "Vol 2") == 0)
        assertTrue(LibrarySort.naturalCompare("a", "ab") < 0)
        val names = listOf("Ch 10", "ch 9", "Ch 1")
        assertEquals(listOf("Ch 1", "ch 9", "Ch 10"), LibrarySort.sort(names, "name", false, { it }, { 0L }))
    }
}
