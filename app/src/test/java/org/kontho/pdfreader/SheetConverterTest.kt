package org.kontho.pdfreader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetConverterTest {
    @Test fun parsesQuotedCells() {
        val rows = SheetConverter.parseCsv("name,note\n\"A, B\",\"say \"\"hi\"\"\nsecond line\"\r\nx,y", ',')
        assertEquals(3, rows.size)
        assertEquals(listOf("A, B", "say \"hi\"\nsecond line"), rows[1])
        assertEquals(listOf("x", "y"), rows[2])
    }

    @Test fun parsesBanglaAndBlankLines() {
        val rows = SheetConverter.parseCsv("নাম;বয়স\n\nরহিম;২৫\n", ';')
        assertEquals(listOf(listOf("নাম", "বয়স"), listOf("রহিম", "২৫")), rows)
    }

    @Test fun detectsDelimiter() {
        assertEquals(';', SheetConverter.detectDelimiter("a;b;c\n1;2;3", "csv"))
        assertEquals('\t', SheetConverter.detectDelimiter("a,b\tc", "tsv"))
        assertEquals(',', SheetConverter.detectDelimiter("single", "csv"))
        assertEquals('\t', SheetConverter.detectDelimiter("a\tb\tc,d", "csv"))
    }

    @Test fun rowLimitStops() {
        val text = (1..50).joinToString("\n") { "$it,x" }
        assertEquals(10, SheetConverter.parseCsv(text, ',', 10).size)
    }

    @Test fun columnLetters() {
        assertEquals(0, SheetConverter.columnIndex("A1"))
        assertEquals(25, SheetConverter.columnIndex("Z9"))
        assertEquals(26, SheetConverter.columnIndex("AA10"))
        assertEquals(-1, SheetConverter.columnIndex("12"))
    }

    @Test fun formatsNumbers() {
        assertEquals("1234.5", SheetConverter.formatNumber("1234.5"))
        assertEquals("10000000", SheetConverter.formatNumber("1.0E7"))
        assertEquals("0.3", SheetConverter.formatNumber("0.30000000000000004"))
        assertEquals("3", SheetConverter.formatNumber("3.0"))
        assertEquals("abc", SheetConverter.formatNumber("abc"))
    }

    @Test fun recognisesDateFormats() {
        assertTrue(SheetConverter.isDateFormat(14, null))
        assertFalse(SheetConverter.isDateFormat(2, null))
        assertTrue(SheetConverter.isDateFormat(164, "dd/mm/yyyy;@"))
        assertTrue(SheetConverter.isDateFormat(165, "yyyy\\-mm\\-dd hh:mm"))
        assertFalse(SheetConverter.isDateFormat(166, "0.00\"days\""))
        assertFalse(SheetConverter.isDateFormat(167, "[Red]#,##0.00"))
    }

    @Test fun formatsDates() {
        assertEquals("2024-01-01", SheetConverter.formatDate(45292.0))
        assertEquals("2024-01-01 12:00", SheetConverter.formatDate(45292.5))
        assertEquals("06:00:00", SheetConverter.formatDate(0.25))
    }

    @Test fun recognisesSheetNames() {
        assertTrue(SheetConverter.isSheet("a.XLSX"))
        assertTrue(SheetConverter.isSheet("a.csv"))
        assertFalse(SheetConverter.isSheet("a.docx"))
        assertEquals(BookKind.EPUB, BookFormats.kindOf("data.xlsx"))
        assertEquals("csv", BookFormats.extensionForMime("text/csv"))
    }
}
