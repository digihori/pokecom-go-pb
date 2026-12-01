package pb.evaluation
import kotlin.test.*

class ProbeGlyphsTest {
    @Test fun legacyTableAndColumnsArePreserved() {
        assertEquals(115, ProbeGlyphs.codes.size)
        assertEquals(0x7e0909097eL, ProbeGlyphs.packed('A'.code))
        assertEquals(listOf(0x7e, 9, 9, 9, 0x7e), ProbeGlyphs.columns('A'))
        assertEquals(0x15167c1615L, ProbeGlyphs.packed(0x5c))
        assertEquals(0x0c1e3c1e0cL, ProbeGlyphs.packed(0xe6))
        assertEquals(0xffffffffffL, ProbeGlyphs.packed(0xe9))
        assertEquals(List(5) { 255 }, ProbeGlyphs.columns(0xe9))
        assertNull(ProbeGlyphs.packed(0xef))
        assertEquals(ProbeGlyphs.columns('?'), ProbeGlyphs.columns(0xef))
    }
}
