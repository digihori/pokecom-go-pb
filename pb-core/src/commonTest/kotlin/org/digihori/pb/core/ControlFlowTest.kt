package org.digihori.pb.core

import kotlin.test.*
import com.ionspin.kotlin.bignum.decimal.BigDecimal

class ControlFlowTest {
    private fun compile(text: String): CompiledProgram {
        val result = BasicCompiler.compile(SourceDocument(SourceId("flow-test"), SourceRevision(7), text))
        assertTrue(result.diagnostics.isEmpty(), result.diagnostics.toString())
        return result.program!!
    }
    private fun execute(text: String): ExecutionMachine {
        val m = ExecutionMachine(compile(text))
        var steps = 0
        while (!m.snapshot().finished) { assertTrue(++steps < 200); m.step() }
        return m
    }
    private fun number(expected: String, actual: String, message: String? = null) =
        assertEquals(0, BigDecimal.parseString(expected).compareTo(BigDecimal.parseString(actual)), message)
    private fun value(m: ExecutionMachine, variable: String) = m.snapshot().variables[VariableId(variable)]!!.text

    @Test fun comparisonsKeepExactDecimalValuesAndSupportReviewedAliases() {
        val cases = mapOf("1<2" to "1", "1>2" to "0", "1=1.00" to "1", "1<>1" to "0",
            "2>=2" to "1", "2<=1" to "0", "2\\GE1" to "1", "1\\LE1" to "1", "2\\NE1" to "1",
            "2≥1" to "1", "1≤1" to "1", "2≠1" to "1", "1+2*3=7" to "1", "(2<3)+1" to "2",
            "10000000000000000<10000000000000001" to "1")
        for ((expression, expected) in cases) {
            val m = execute("10 A=$expression\n20 END")
            assertNull(m.snapshot().diagnostic, expression)
            number(expected, value(m, "A"), expression)
        }
    }
    @Test fun falseConditionSkipsTheWholeBasicLineAndCanEndTheProgram() {
        val m = execute("10 A=0\n20 IF0THENA=1:A=2\n30 B=3\n40 END")
        number("0", value(m, "A")); number("3", value(m, "B"))
        val eof = execute("10 IF0THENA=1:A=2")
        assertNull(eof.snapshot().diagnostic); number("0", value(eof, "A"))
    }
    @Test fun conditionalAndConsequentAreSeparateOriginalSpansAndStepLocations() {
        val p = compile("\uFEFF20 IF A<2 THEN A=A+1:PRINTA\r\n10 A=1\r\n30 END\r\n")
        val locations = p.locations().entries()
        assertEquals(listOf("A=1", "IF A<2 THEN", "A=A+1", "PRINTA", "END"), locations.map { p.source.slice(it.span) })
        assertEquals(listOf(0, 0, 1, 2, 0), locations.map { it.ordinalInLine })
        val m = ExecutionMachine(p); m.step(); m.step()
        number("1", value(m, "A")); assertEquals("A=A+1", p.source.slice(m.snapshot().next!!.span))
        m.step(); number("2", value(m, "A"))
    }
    @Test fun thenTargetsSemicolonNestedIfAndFractionalTruthAreExplicit() {
        for (consequent in listOf("THEN30", "THEN20+10", "THENB", ";GOTO30")) {
            val m = execute("10 B=30:IF0.5${consequent}\n20 A=99\n30 A=A+1:END")
            assertNull(m.snapshot().diagnostic, consequent); number("1", value(m, "A"))
        }
        val m = execute("10 IF1THENIF0;A=1:A=2\n20 B=3:END")
        number("0", value(m, "A")); number("3", value(m, "B"))
    }
    @Test fun semicolonIfOmitsCloseBeforeComparisonWithoutChangingExplicitGroups() {
        for (condition in listOf("FRAC(B/2\\NE0", "FRAC(B/2)\\NE0")) {
            for ((input, expected) in listOf(3 to "1", 4 to "0")) {
                val m = execute("10 B=$input:A=0\n20 IF $condition;A=1\n30 END")
                assertNull(m.snapshot().diagnostic)
                number(expected, value(m, "A"))
            }
        }
        val explicit = execute("10 B=3:A=0\n20 IF FRAC(B/2\\NE0);A=1\n30 END")
        number("0", value(explicit, "A"))
    }

    @Test fun computedTargetsTruncateTowardZeroWithoutIntOverflow() {
        val arithmetic = EvaluationArithmetic()
        assertEquals(30, arithmetic.truncateToInt(DecimalValue.parse("30.9")!!))
        assertEquals(-30, arithmetic.truncateToInt(DecimalValue.parse("-30.9")!!))
        val m = execute("10 B=30.9:GOTOB\n20 A=99\n30 A=7:END")
        number("7", value(m, "A"))
        for (target in listOf("0.9", "-30.9", "1E99", "4294967326", "9999")) {
            val failed = execute("10 GOTO$target\n30 A=7:END")
            assertEquals("UNDEFINED_LINE", failed.snapshot().diagnostic?.code, target)
            assertEquals(target, failed.program.source.slice(failed.snapshot().diagnostic!!.span!!))
        }
    }
    @Test fun gotoAndGosubUseCalculatedLineNumbersWithinTheCurrentBank() {
        val m = execute("1 GOTO 10\n10 N=100:A=9:GOSUB N:GOTO A*100\n100 B=1:RETURN\n900 C=1:GOSUB A*100+99:GOTO 9999\n999 B=B+1:RETURN\n9999 D=1:END")
        assertNull(m.snapshot().diagnostic)
        number("2", value(m, "B"))
        number("1", value(m, "C"))
        number("1", value(m, "D"))
        assertEquals(0, m.snapshot().subroutines.depth)
        for (target in listOf(0, 10_000)) {
            val failed = execute("10 GOSUB $target")
            assertEquals("UNDEFINED_LINE", failed.snapshot().diagnostic?.code)
            assertEquals(0, failed.snapshot().subroutines.depth)
        }
    }

    @Test fun subroutinesReturnToTheNextInstructionOnTheSameLine() {
        val p = compile("10 A=1:GOSUB100:A=A+10:END\n100 A=A+2:GOSUB200:A=A+4:RETURN\n200 A=A+3:RETURN")
        val m = ExecutionMachine(p); m.step(); m.step()
        val first = m.snapshot()
        assertEquals(1, first.subroutines.depth)
        assertEquals("A=A+10", p.source.slice(first.subroutines.entries().single().returnTo!!.span))
        m.step(); m.step()
        assertEquals(2, m.snapshot().subroutines.depth)
        while (!m.snapshot().finished) m.step()
        number("20", value(m, "A")); assertEquals(0, m.snapshot().subroutines.depth)
        assertEquals(1, first.subroutines.depth)
    }
    @Test fun eighthCallWorksAndNinthCallFailsWithoutPushingAnotherFrame() {
        val normal = execute("10 A=1:GOSUB100:END\n100 A=A+1:IFA<9THENGOSUB100\n110 RETURN")
        assertNull(normal.snapshot().diagnostic); number("9", value(normal, "A")); assertEquals(0, normal.snapshot().subroutines.depth)
        val failed = execute("10 GOSUB10")
        assertEquals("SUBROUTINE_STACK_OVERFLOW", failed.snapshot().diagnostic?.code)
        assertEquals(8, failed.snapshot().subroutines.depth)
        assertEquals("GOSUB10", failed.program.source.slice(failed.snapshot().diagnostic!!.span!!))
    }
    @Test fun undefinedCallAndUnmatchedReturnDoNotCorruptStackOrVariables() {
        val failedCall = execute("10 A=7:GOSUB99:A=8")
        assertEquals("UNDEFINED_LINE", failedCall.snapshot().diagnostic?.code)
        assertEquals(0, failedCall.snapshot().subroutines.depth); number("7", value(failedCall, "A"))
        val returned = execute("10 RETURN")
        assertEquals("RETURN_WITHOUT_GOSUB", returned.snapshot().diagnostic?.code)
        assertEquals("RETURN", returned.program.source.slice(returned.snapshot().diagnostic!!.span!!))
    }
    @Test fun returnAfterFinalCallCompletesAtEndOfSource() {
        val m = execute("10 GOTO30\n20 A=A+1:RETURN\n30 GOSUB20")
        assertNull(m.snapshot().diagnostic); number("1", value(m, "A")); assertEquals(0, m.snapshot().subroutines.depth)
    }
    @Test fun unsupportedFormsNeverProducePartialProgramsEvenInFalseBranches() {
        for (text in listOf("10 IF0THENDATA1", "10 IF1THEN", "10 IF1A=2", "10 IFTHENA=2",
            "10 IF1;30", "10 GOTO#", "10 GOSUB#", "10 A=1<2<3", "10 IF1THENA=1ELSEA=2")) {
            val result = BasicCompiler.compile(SourceDocument(SourceId("invalid"), SourceRevision(3), text))
            assertNull(result.program, text); assertTrue(result.diagnostics.isNotEmpty(), text)
        }
        assertEquals("STATEMENT_RESOURCE_LIMIT", BasicCompiler.compile(SourceDocument(SourceId("deep"), SourceRevision(0),
            "10 " + "IF1THEN".repeat(34) + "END")).diagnostics.first().code)
    }
    @Test fun conditionErrorsPointToTheOperatorAndDoNotExecuteConsequents() {
        val m = execute("10 A=7\n20 IF1/0THENA=9\n30 END")
        assertEquals("DIVISION_BY_ZERO", m.snapshot().diagnostic?.code)
        assertEquals("/", m.program.source.slice(m.snapshot().diagnostic!!.span!!)); number("7", value(m, "A"))
    }
}
