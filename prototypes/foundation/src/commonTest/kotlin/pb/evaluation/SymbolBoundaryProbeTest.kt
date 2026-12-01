package pb.evaluation

import kotlin.test.*

class SymbolBoundaryProbeTest {
    private fun bytes(source: String) = SymbolBoundaryProbe.encode(SymbolBoundaryProbe.scan(source))
    @Test fun allEscapesUseWireMetadataAndExistingGlyphs() {
        assertEquals(25, ProbeSymbolRegistry.definitions.size)
        for (def in ProbeSymbolRegistry.definitions) {
            assertEquals(listOf(def.wire), bytes(def.escape))
            assertEquals(listOf(7, def.wire, 7), bytes("\"${def.escape}\""))
            assertEquals(listOf(def.wire), bytes(SymbolBoundaryProbe.decode(listOf(def.wire))))
            assertNotNull(ProbeGlyphs.packed(def.glyph))
            assertEquals(ProbeGlyphs.columns(def.glyph), SymbolBoundaryProbe.glyphColumns(def.id))
        }
    }
    @Test fun comparisonAliasesAreOperatorsOnlyOutsideQuotes() {
        for ((spelling, escape, op) in listOf(Triple("<>", "\\NE", SymbolOperation.NotEqual), Triple("!=", "\\NE", SymbolOperation.NotEqual), Triple(">=", "\\GE", SymbolOperation.GreaterEqual), Triple("<=", "\\LE", SymbolOperation.LessEqual))) {
            assertEquals(bytes("A${escape}B"), bytes("A${spelling}B"))
            assertEquals(SymbolMeaning.Operator(op), SymbolBoundaryProbe.scan("A${spelling}B")[1].meaning)
            assertEquals(4, bytes("\"${spelling}\"").size)
            assertEquals(3, bytes("\"${escape}\"").size)
        }
        assertEquals(listOf(7,14,10,7), bytes("\"<>\""))
        assertEquals(listOf(7,15,7), bytes("\"\\NE\""))
    }
    @Test fun powerHasSeparateExpressionAndStringMeaningWithoutEvaluation() {
        assertEquals(SymbolMeaning.Operator(SymbolOperation.Power), SymbolBoundaryProbe.scan("^").single().meaning)
        assertEquals(SymbolMeaning.Special("upArrow"), SymbolBoundaryProbe.scan("\"^\"")[1].meaning)
        assertEquals(bytes("\"\\UA\""), bytes("\"^\""))
        assertFails { ProbeExpressions.parse("2^3") } // No implied precedence decision.
    }
    @Test fun colonSpaceSpadeAndBackslashStayDistinct() {
        assertEquals(listOf(0x5F,0xFE), listOf(bytes("\":\"")[1],bytes(":")[0]))
        assertEquals(listOf(0,0x67,0x71), bytes(" \\SP\\\\"))
        assertEquals("\\\\", SymbolBoundaryProbe.decode(listOf(0x71)))
    }
    @Test fun spansReferToOriginalAliasesAndEscapeText() {
        val source = "A<>B:A\\NEB:PRINT\"<>\\NE\""
        val units = SymbolBoundaryProbe.scan(source)
        assertEquals(source, units.joinToString("") { source.substring(it.start,it.end) })
        assertEquals(listOf("<>","\\NE"), units.filter { it.meaning is SymbolMeaning.Operator }.map { source.substring(it.start,it.end) })
        assertEquals(listOf(0x20,0x0F,0x21), bytes("A<>B"))
    }
    @Test fun semanticRoundTripsDoNotPromiseSourceSpelling() {
        val source = "A!=B:PRINT\"<>^\\NE\\\\:\""
        val encoded = bytes(source)
        val canonical = SymbolBoundaryProbe.decode(encoded)
        assertNotEquals(source, canonical)
        assertEquals(encoded, bytes(canonical))
        assertEquals(SymbolBoundaryProbe.scan(source).map { it.meaning }, SymbolBoundaryProbe.scan(canonical).map { it.meaning })
    }
    @Test fun unknownPartialAndStructuralBytesFailWithOffsets() {
        for (source in listOf("A\\", "A\\N", "A\\ZZ", "A\\ne", "A↑", "Aあ")) {
            assertEquals(1, assertFailsWith<SymbolInputError> { SymbolBoundaryProbe.scan(source) }.offset)
        }
        assertEquals(2, assertFailsWith<SymbolInputError> { SymbolBoundaryProbe.scan("\"A") }.offset)
        for (byte in listOf(0x80,0xA6,0xE0,0xFF,-1,256)) assertFailsWith<SymbolInputError> { SymbolBoundaryProbe.decode(listOf(byte)) }
    }
}
