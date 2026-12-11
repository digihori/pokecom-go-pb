package org.digihori.pb.core

import kotlin.test.*

class OmittedFunctionClosingTest {
    private val arguments = mapOf(
        NumericFunction.ABS to "-2.5", NumericFunction.SGN to "-2",
        NumericFunction.INT to "-1.5", NumericFunction.FRAC to "1.5",
        NumericFunction.SQR to "4", NumericFunction.LOG to "100", NumericFunction.LN to "2",
        NumericFunction.EXP to "1", NumericFunction.SIN to "30", NumericFunction.COS to "60",
        NumericFunction.TAN to "45", NumericFunction.ASN to "0.5", NumericFunction.ACS to "0.5",
        NumericFunction.ATN to "1",
    )

    private fun run(source: String): MachineSnapshot {
        val result = BasicCompiler.compile(SourceDocument(SourceId("omitted-function-close"), SourceRevision(1), source))
        val machine = ExecutionMachine(assertNotNull(result.program, "$source: ${result.diagnostics}"))
        repeat(20) {
            if (machine.snapshot().finished) return machine.snapshot()
            val effect = machine.step()
            assertFalse(effect is ExecutionEffect.Failed, "$source: $effect")
        }
        error("Program did not finish: $source")
    }

    private fun numeric(snapshot: MachineSnapshot, variable: String): DecimalValue =
        assertNotNull(snapshot.variables[VariableId(variable)])

    @Test fun allArithmeticFunctionsMatchExplicitClosingAtLineAndStatementEnds() {
        assertEquals(NumericFunction.entries.toSet(), arguments.keys)
        for ((function, argument) in arguments) {
            val source = "10 A=$function($argument)\n20 B=$function($argument\n30 C=$function($argument:END"
            val snapshot = run(source)
            assertEquals(numeric(snapshot, "A"), numeric(snapshot, "B"), source)
            assertEquals(numeric(snapshot, "A"), numeric(snapshot, "C"), source)
        }
    }

    @Test fun allArithmeticFunctionsLeaveComparisonOutsideOmittedArgument() {
        for ((function, argument) in arguments) {
            val source = """
                10 A=$function($argument)
                20 IF $function($argument=A;B=1
                30 IF $function($argument\NE A;C=1
                40 IF $function($argument<=A;D=1
                50 IF $function($argument>A;E=1
                60 END
            """.trimIndent()
            val snapshot = run(source)
            for ((name, expected) in mapOf("B" to "1", "C" to "0", "D" to "1", "E" to "0")) {
                assertEquals(expected, numeric(snapshot, name).text, source)
            }
        }
    }

    @Test fun nestedCallsAndExplicitComparisonsKeepTheirGrouping() {
        val snapshot = run("""
            10 IF ABS(INT(-1.2)>1;A=1
            20 IF ABS(INT(-1.2>1;B=1
            30 IF ABS(2>3);C=1
            40 END
        """.trimIndent())
        assertEquals("1", numeric(snapshot, "A").text)
        assertEquals("1", numeric(snapshot, "B").text)
        assertEquals("0", numeric(snapshot, "C").text)
    }

    @Test fun roundMidAndStrMatchExplicitClosingAtStatementEnds() {
        val snapshot = run("""
            10 $="ABCDE":A=RND(12.25,-2):B=RND(12.25,-2
            20 A$=MID(2,2):B$=MID(2,2:C$=MID$(2,2
            30 D$=STR$(12.25):E$=STR$(12.25:END
        """.trimIndent())
        assertEquals(numeric(snapshot, "A"), numeric(snapshot, "B"))
        for ((name, expected) in mapOf("A$" to "BC", "B$" to "BC", "C$" to "BC", "D$" to "12.25", "E$" to "12.25")) {
            assertEquals(expected, snapshot.strings[StringVariableId(name)].escaped())
        }
    }

    @Test fun lenAndValStillRequireTheirClosingParentheses() {
        val snapshot = run("10 A$=\"12.5\":B=LEN(A$):C=VAL(A$):END")
        assertEquals("4", numeric(snapshot, "B").text)
        assertEquals("12.5", numeric(snapshot, "C").text)
        for (name in listOf("LEN", "VAL")) {
            val source = "10 A$=\"12.5\":B=$name(A$:END"
            val result = BasicCompiler.compile(SourceDocument(SourceId("required-close"), SourceRevision(1), source))
            assertNull(result.program, source)
            assertEquals("${name}_CLOSE_REQUIRED", result.diagnostics.first().code)
        }
    }
}
