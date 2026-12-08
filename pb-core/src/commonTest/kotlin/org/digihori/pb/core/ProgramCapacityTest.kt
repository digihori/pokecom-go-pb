package org.digihori.pb.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ProgramCapacityTest {
    private fun estimate(text: String): Int? {
        val source = SourceDocument(SourceId("capacity"), SourceRevision(1), text)
        val compiled = BasicCompiler.compile(source)
        return ProgramCapacity.estimate(assertNotNull(compiled.program, compiled.diagnostics.toString()))
    }

    @Test fun encodesLineAsLittleEndianBcdFollowedByCodes() {
        val bytes = assertNotNull(ProgramCapacity.encodeLine(1234, "PRINT A:END"))
        assertEquals(listOf(0x34, 0x12, 0xA6, 0x20, 0xFE, 0xAA, 0xFF), bytes.map { it.toInt() and 0xFF })
    }

    @Test fun countsLineOverheadPackedKeywordsAndComparisonAliases() {
        assertEquals(9, estimate("\uFEFF10 PRINT A\r20 END\n"))
        assertEquals(14, estimate("10 IF A<>B THEN 20\r\n20 END"))
    }

    @Test fun countsEscapesAsSingleCellsAndKeepsQuotedCharacters() {
        assertEquals(10, estimate("10 PRINT \" \\CI<>\""))
        assertEquals(8, estimate("10 PRINT \"\\\\A\""))
    }

    @Test fun omitsTheEstimateForUnmappedSpellings() {
        assertNull(estimate("10 A$=KEY$"))
        assertNull(estimate("10 A=PI"))
    }
}
