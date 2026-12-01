package pb.evaluation

import kotlinx.coroutines.test.*
import kotlin.test.*

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SymbolIntegrationProbeTest {
    @Test fun comparisonAliasesRunWithoutRewritingSourceSpans() {
        for(alias in listOf("<>","!=","\\NE","<=","\\LE",">=","\\GE")) {
            val source="10 A=2:B=A${alias}2:PRINTB:END"
            val program=BasicProbeProgram.parse(source)
            val m=BasicProbeMachine(program);repeat(3) {m.step()}
            val expected=if(alias in listOf("<>","!=","\\NE")) "0" else "1"
            assertEquals(0,DecimalProbe.parse(expected).compareTo(DecimalProbe.parse(m.variables.getValue('B'))))
            assertEquals("B=A${alias}2",source.substring(program.instructions[1].span.start,program.instructions[1].span.end))
        }
    }
    @Test fun literalsReachFixedGlyphsWithLogicalCharacterLengths() {
        for(def in ProbeSymbolRegistry.definitions) {
            val m=BasicProbeMachine(BasicProbeProgram.parse("10 PRINT\"${def.escape}\":END"));m.step()
            assertEquals(listOf(ProbeCell.Special(def.id)),m.outputCells)
            assertEquals(ProbeGlyphs.columns(def.glyph),DisplayTextProbe.columns(m.outputCells!!.single()))
        }
        assertEquals(2,DisplayTextProbe.literal("<>").size)
        assertEquals(1,DisplayTextProbe.literal("\\NE").size)
        assertEquals(1,DisplayTextProbe.literal("^").size)
        assertFails {BasicProbeProgram.parse("10 PRINT\"\\ZZ\"")}
        assertFails {ProbeExpressions.parse("2\\UA3")}
    }
    @Test fun scrollUsesCellsAndFollowingNumericOutputClearsSpecialCells() = runTest {
        val literal="12345678901\\NE\\HT"
        val s=SessionProbe(backgroundScope,program=BasicProbeProgram.parse("10 PRINT\"$literal\":PRINT1:END"))
        s.submit(ProbeCommand.Start);advanceTimeBy(301);runCurrent()
        assertEquals(13,s.state.value.displayCells.size)
        assertEquals(ProbeCell.Special("notEqual"),s.state.value.lcdCells.last())
        advanceTimeBy(300);runCurrent()
        assertEquals(1,s.state.value.scroll)
        assertEquals(ProbeCell.Special("heart"),s.state.value.lcdCells.last())
        advanceTimeBy(600);runCurrent()
        assertTrue(s.state.value.displayCells.all {it is ProbeCell.Ordinary})
        assertEquals(0,DecimalProbe.parse(s.state.value.output).compareTo(DecimalProbe.parse("1")))
        s.close()
    }
}
