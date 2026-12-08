package org.digihori.pb.core

import kotlin.test.*

class StringFunctionsTest {
    private fun compile(text: String): CompiledProgram {
        val result = BasicCompiler.compile(SourceDocument(SourceId("string-functions"), SourceRevision(6), text))
        assertTrue(result.diagnostics.isEmpty(), "$text: ${result.diagnostics}"); return result.program!!
    }
    private fun run(text: String): ExecutionMachine {
        val m = ExecutionMachine(compile(text)); var steps = 0
        while (!m.snapshot().finished) { assertTrue(++steps < 100); assertFalse(m.step() is ExecutionEffect.Failed, m.snapshot().diagnostic.toString()) }
        return m
    }
    private fun value(m: ExecutionMachine, name: String) = m.snapshot().strings[StringVariableId(name)].escaped()
    @Test fun midAcceptsOmittedInnerParenthesisBeforeLengthArgument() {
        val m = run("10 $=\"ABCDE\":B=8:A$=MID(1+ABS(B-6,1):END")
        assertEquals("C", value(m, "A$"))
    }

    @Test fun lenCountsLogicalCellsAndEmptyStrings() {
        for ((literal, count) in listOf("" to 0, "PB" to 2, "\\HT\\PI" to 2, "<>" to 2, "\\NE" to 1, "^" to 1, "\\\\" to 1)) {
            val m = run("10 A=LEN(\"$literal\"):END")
            assertEquals(count.toString(), m.snapshot().variables[VariableId("A")]!!.text)
        }
    }
    @Test fun lenReadsVariableLeadingConcatenationAndSharedRegion() {
        val m = run("10 A$=\"PB\":$=\"\\HT\":B=LEN(A$+\"X\"+$):A=LEN(A$):C=LEN(A$):END")
        assertEquals("4", m.snapshot().variables[VariableId("B")]!!.text)
        assertEquals("2", m.snapshot().variables[VariableId("A")]!!.text)
        assertEquals("0", m.snapshot().variables[VariableId("C")]!!.text)
    }
    @Test fun midUsesDedicatedDollarAndLogicalCellIndices() {
        val m = run("10 $=\"A\\HTBC\":A$=\"OTHER\":B$=MID(2,2):C$=MID$(3):END")
        assertEquals("\\HTB", value(m, "B$")); assertEquals("BC", value(m, "C$"))
        assertEquals("OTHER", value(m, "A$")); assertEquals("A\\HTBC", value(m, "$"))
    }
    @Test fun midTruncatesArgumentsTowardZeroAndAcceptsArithmetic() {
        for ((expr, expected) in listOf("MID(1.9,2.9)" to "AB", "MID(2+1,1+1)" to "CD", "MID(4)" to "D", "MID(1,4)" to "ABCD")) {
            assertEquals(expected, value(run("10 $=\"ABCD\":A$=$expr:END"), "A$"), expr)
        }
    }
    @Test fun invalidOrExcessiveMidRangeRaisesArgumentError() {
        for (expr in listOf("MID(0)", "MID(-1)", "MID(5)", "MID(0.9)", "MID(1,-1)", "MID(3,3)", "MID(1,1E99)", "MID(1E99)", "MID(-4294967295)")) {
            val m = ExecutionMachine(compile("10 $=\"ABCD\":A$=$expr:END"))
            m.step()
            val error = assertIs<ExecutionEffect.Failed>(m.step())
            assertEquals("MID_ARGUMENT", error.diagnostic.code, expr)
            assertEquals(5, error.diagnostic.pbErrorNumber(), expr)
        }
        assertEquals("", value(run("10 $=\"ABCD\":A$=MID(1,0):END"), "A$"))
    }
    @Test fun omittedMidClosingAtEndsKeepsOriginalTextAndExplicitState() {
        val source = "10 $=\"ABCD\":A$=MID(2,2:B$=MID$(3\r\n20 END\r\n"
        val p = compile(source); val first = assertIs<Instruction.AssignString>(p[1].instruction)
        assertTrue(assertIs<StringExpression.Mid>(first.expression).closingOmitted)
        assertEquals("A$=MID(2,2", p.source.slice(p[1].location.span))
        val m = run(source); assertEquals("BC", value(m, "A$")); assertEquals("CD", value(m, "B$"))
        assertEquals(source, m.program.source.text)
    }
    @Test fun nestedLenIndicesAndVariableLeadingMidConcatenationShareContext() {
        val m = run("10 $=\"ABCDE\":A$=\"PB\":B$=MID(LEN(A$),LEN(\"XY\")):C=LEN(A$+MID(3,2)):END")
        assertEquals("BC", value(m, "B$")); assertEquals("4", m.snapshot().variables[VariableId("C")]!!.text)
    }
    @Test fun midRetainsAngleAndRandomEvaluationOrderWithoutHiddenState() {
        val m = run("10 $=\"ABCD\":MODE5:A$=MID(INT(ATN1)+1,1):B$=MID(RAN#*0+1,RAN#*0+2):C$=MID(1,RAN#):END")
        assertEquals("A", value(m, "A$")); assertEquals("AB", value(m, "B$"))
        assertEquals("", value(m, "C$")); assertEquals(3L, m.snapshot().random.draws)
    }
    @Test fun failedMidArgumentsAndCapacityDoNotCommitEitherRegion() {
        for ((expr, code, span) in listOf(Triple("MID(1/0,2)", "DIVISION_BY_ZERO", "/"), Triple("MID(1,1/0)", "DIVISION_BY_ZERO", "/"), Triple("MID(A,1)", "VARIABLE_TYPE", "A"))) {
            val p = compile("10 $=\"ABCD\":A$=\"KEEP\":A$=$expr:END"); val m = ExecutionMachine(p)
            m.step(); m.step(); val old = m.snapshot(); val failed = assertIs<ExecutionEffect.Failed>(m.step())
            assertEquals(code, failed.diagnostic.code); assertEquals(span, p.source.slice(failed.diagnostic.span!!))
            assertEquals("KEEP", value(m, "A$")); assertEquals("KEEP", old.strings[StringVariableId("A$")].escaped())
        }
        val m = ExecutionMachine(compile("10 $=\"12345678\":A=7:A$=MID(1):END")); m.step(); m.step()
        assertEquals("STRING_CAPACITY", assertIs<ExecutionEffect.Failed>(m.step()).diagnostic.code)
        assertEquals("7", m.snapshot().variables[VariableId("A")]!!.text)
    }
    @Test fun assigningMidBackToDollarUsesThePreviousImmutableValue() {
        val m = ExecutionMachine(compile("10 $=\"ABCDE\":$=MID(2,2)+MID(5):END")); m.step(); val old = m.snapshot(); m.step()
        assertEquals("BCE", value(m, "$")); assertEquals("ABCDE", old.strings[StringVariableId("$")].escaped())
    }
    @Test fun controlKeywordsInsideLenQuotesAreDataNotSeparators() {
        val m = run("10 A=0:IFLEN(\"THEN;\")=5THENA=1\n20 FORI=LEN(\"TO\")TO LEN(\"STEP\")STEP LEN(\"TO\")-1:A=A+1:NEXTI\n30 END")
        assertEquals(0, EvaluationArithmetic().compare(DecimalValue.parse("4")!!, m.snapshot().variables[VariableId("A")]!!))
        val p = compile("10 IFLEN(\";\")=1;A$=MID(1:END")
        assertNotNull(p)
    }
    @Test fun unsupportedFormsAndMissingLenClosingRemainErrors() {
        for (text in listOf("A=LEN(A$", "A=LEN\"X\"", "A=LEN(1)", "A=LEN(\"X\"+A$)", "A=LEN(MID(1))", "A=LEN(A$,B$)",
            "A$=MID1", "A$=MID(\"X\",1)", "A$=MID(1,2,3)", "A$=MID(1,)", "A$=MID()", "A$=MID(1+\"X\")", "A$=STR$(+1)", "A=VAL(\"1\"")) {
            assertNull(BasicCompiler.compile(SourceDocument(SourceId("bad"), SourceRevision(1), "10 $text:END")).program, text)
        }
    }
    @Test fun mixedTypeNestingHasOneParserResourceBudget() {
        var text = "1"
        repeat(20) { text = "LEN($+MID($text))" }
        val result = BasicCompiler.compile(SourceDocument(SourceId("deep"), SourceRevision(1), "10 A=$text"))
        assertNull(result.program); assertEquals("EXPRESSION_RESOURCE_LIMIT", result.diagnostics.first().code)
        val d = SourceDocument(SourceId("basic-expr"), SourceRevision(1), "LEN(\"\\HT\")+1")
        assertEquals(0, EvaluationArithmetic().compare(DecimalValue.parse("2")!!, ExpressionEvaluator().evaluate(BasicExpressions.compile(d).expression!!, VariableSnapshot(emptyList()))))
    }
}
