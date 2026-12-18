package org.kontho.pdfreader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadAloudManualSkipTest {
    private val regexes = ReadAloudFilter.phraseRegexes(listOf("The Silent River", "অধ্যায় ৩"))

    @Test fun dropsHeaderWithOrWithoutPageNumber() {
        assertFalse(ReadAloudFilter.keepLine("The Silent River", regexes))
        assertFalse(ReadAloudFilter.keepLine("  the   silent river  ", regexes))
        assertFalse(ReadAloudFilter.keepLine("12 | The Silent River", regexes))
        assertFalse(ReadAloudFilter.keepLine("অধ্যায় ৩   ১৪", regexes))
    }

    @Test fun keepsBodyTextMentioningThePhrase() {
        assertTrue(ReadAloudFilter.keepLine("She followed The Silent River to the sea.", regexes))
        assertTrue(ReadAloudFilter.keepLine("Plain sentence.", regexes))
        assertTrue(ReadAloudFilter.keepLine("", regexes))
    }

    @Test fun dropLinesKeepsParagraphBreaks() {
        val text = "The Silent River\n\nFirst paragraph.\n\nSecond one.\n42"
        assertEquals("\n\nFirst paragraph.\n\nSecond one.\n42", ReadAloudFilter.dropLines(text, listOf("The Silent River")))
        assertEquals(text, ReadAloudFilter.dropLines(text, emptyList()))
    }

    @Test fun recognisesPageNumbers() {
        assertTrue(ReadAloudFilter.isPageNumber("12"))
        assertTrue(ReadAloudFilter.isPageNumber("- 12 -"))
        assertTrue(ReadAloudFilter.isPageNumber("পৃষ্ঠা ১২"))
        assertFalse(ReadAloudFilter.isPageNumber("In 1999 it ended"))
    }
}
