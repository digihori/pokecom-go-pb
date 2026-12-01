package pb.evaluation

import kotlin.test.*

class BasicProbeTest {
    private fun number(expected: String, actual: String) = assertEquals(0, DecimalProbe.parse(expected).compareTo(DecimalProbe.parse(actual)))
    @Test fun expressionPrecedenceAndBoundedOmissions() {
        fun evaluate(text: String, missing: Boolean = false) = ProbeExpressions.evaluate(ProbeExpressions.parse(text, missing), mapOf('A' to "2"))
        number("14", evaluate("2+3*4")); number("20", evaluate("(2+3)*4"))
        number("-2", evaluate("-A")); number("0.3", evaluate("0.1+0.2"))
        number("3", evaluate("(1+2", true)); assertFails { evaluate("(1+2") }
        assertFails { evaluate("2^3") }; assertFails { evaluate("SIN30") }
    }
    @Test fun sourceSpansPreserveOriginalIncludingQuotedColonAndCrlf() {
        val source = " 20 PRINT\"A:B\":A=1\r\n10 A=0\r\n"
        val program = BasicProbeProgram.parse(source)
        assertEquals(listOf("A=0", "PRINT\"A:B\"", "A=1"), program.instructions.map { source.substring(it.span.start, it.span.end) })
        assertEquals(listOf(2,1,1), program.instructions.map { it.span.physicalLine })
        assertEquals(listOf(10,20,20), program.instructions.map { it.span.line })
    }
    @Test fun loopsSubroutinesAndInputPreserveContinuation() {
        val machine = BasicProbeMachine(BasicProbeProgram.parse(BasicProbeSamples.source))
        var guard = 0; var sawLoop = false; var sawCall = false
        while (machine.input == null) {
            assertTrue(++guard < 100); machine.step()
            sawLoop = sawLoop || machine.forLoops.isNotEmpty(); sawCall = sawCall || machine.subroutines.isNotEmpty()
        }
        assertTrue(sawLoop && sawCall); number("6", machine.variables.getValue('A'))
        assertTrue(machine.forLoops.isEmpty()); assertTrue(machine.subroutines.isEmpty())
        machine.acceptInput("2")
        while (!machine.finished) machine.step()
        number("6.66666666667", machine.variables.getValue('A'))
    }
    @Test fun falseIfSkipsRestOfPhysicalBasicLineAndGotoWorks() {
        val m = BasicProbeMachine(BasicProbeProgram.parse("10 A=0\n20 IF A>0 THEN 50:A=99\n30 GOTO 60\n50 A=88\n60 END"))
        repeat(4) { m.step() }; assertTrue(m.finished); number("0", m.variables.getValue('A'))
    }
    @Test fun negativeAndSkippedForLoops() {
        val m = BasicProbeMachine(BasicProbeProgram.parse("10 A=0\n20 FOR I=3 TO 1 STEP -1:A=A+I:NEXTI\n30 FOR J=2 TO 1:A=99:NEXTJ\n40 END"))
        var count=0; while (!m.finished) { assertTrue(++count < 100); m.step() }
        number("6", m.variables.getValue('A'))
    }
    @Test fun stopCanContinueAndManualVariableEditChangesNextInstruction() {
        val m = BasicProbeMachine(BasicProbeProgram.parse("10 A=1:STOP:A=A+1:END"))
        m.step(); m.step(); assertTrue(m.stopped); m.setVariable('A', "7"); m.step()
        number("8", m.variables.getValue('A')); assertFalse(m.stopped)
    }
    @Test fun stackLimitsAndInvalidFlowFailExplicitly() {
        val m = BasicProbeMachine(BasicProbeProgram.parse("10 GOSUB10"))
        repeat(8) { m.step() }; assertEquals(8,m.subroutines.size); assertFails { m.step() }
        val empty = BasicProbeMachine(BasicProbeProgram.parse("10 RETURN")); assertFails { empty.step() }
        assertFails { BasicProbeProgram.parse("10 NEXTI") }
        assertFails { BasicProbeProgram.parse("10 A=1\n10 A=2") }
        assertFails { BasicProbeProgram.parse("10 PRINT\"BAD") }
        assertFails { BasicProbeProgram.parse("10 BEEP") }
    }
    @Test fun releaseHostSmokeReportPassesInCommonCode() {
        assertTrue(runProbeSmoke().contains("\"passed\":4"))
    }
}
