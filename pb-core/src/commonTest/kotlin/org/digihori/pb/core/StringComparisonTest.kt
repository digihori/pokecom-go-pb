package org.digihori.pb.core

import kotlin.test.*

class StringComparisonTest {
    private fun cells(text: String) = assertIs<PbTextDecoding.Value>(PbTextCodec.decodeEscaped(text)).text
    private fun compile(source: String): CompiledProgram {
        val result = BasicCompiler.compile(SourceDocument(SourceId("string-comparison"), SourceRevision(7), source))
        assertTrue(result.diagnostics.isEmpty(), "$source: ${result.diagnostics}"); return result.program!!
    }
    private fun evaluate(text: String): DecimalValue {
        val d = SourceDocument(SourceId("compare-expression"), SourceRevision(1), text)
        val result = BasicExpressions.compile(d); assertTrue(result.diagnostics.isEmpty(), "$text: ${result.diagnostics}")
        return ExpressionEvaluator().evaluate(result.expression!!, VariableSnapshot(emptyList()))
    }
    @Test fun everyPublishedPairHasTheExpectedOrderAndAllCellsDecode() {
        assertEquals(114, publishedCharacterOrder.size)
        val values = publishedCharacterOrder.map(::cells)
        for (i in values.indices) for (j in values.indices) {
            assertEquals(i.compareTo(j), Pb100CharacterOrder.compare(values[i], values[j]), "${publishedCharacterOrder[i]} vs ${publishedCharacterOrder[j]}")
        }
    }
    @Test fun pbOrderDiffersFromUnicodeAndFontIds() {
        for ((a,b) in listOf("+" to "!", "-" to "*", ")" to "(", "\\PI" to "A", "z" to "?", "\\HT" to "%"))
            assertTrue(Pb100CharacterOrder.compare(cells(a),cells(b)) < 0, "$a < $b")
        assertEquals(0, Pb100CharacterOrder.compare(LcdText.plain("^"), cells("\\UA")))
    }
    @Test fun lexicographicPrefixEmptyCaseAndSpacesAreSignificant() {
        for ((a,b) in listOf("" to " ", "A" to "AA", " A" to "A", "A " to "AA", "A" to "a", "a" to "z"))
            assertTrue(Pb100CharacterOrder.compare(cells(a),cells(b)) < 0, "$a < $b")
        assertEquals(0, Pb100CharacterOrder.compare(cells("PB\\HT"),cells("PB\\HT")))
        assertEquals(0, Pb100CharacterOrder.compare(cells(""),cells("")))
    }
    @Test fun allSixOperatorsAndTheirAliasesReturnNumericBooleans() {
        for ((op, expected) in listOf("<" to "1", "<=" to "1", "\\LE" to "1", "≤" to "1", "=" to "0", "<>" to "1", "\\NE" to "1", "≠" to "1", ">=" to "0", "\\GE" to "0", "≥" to "0", ">" to "0")) {
            assertEquals(expected, evaluate("\"+\"$op\"!\"").text, op)
        }
        for (op in listOf("=", "<=", ">=")) assertEquals("1",evaluate("\"\\HT\"$op\"\\HT\"").text)
        assertEquals("1",evaluate("\"^\"=\"\\UA\"").text)
        assertEquals("1",evaluate("\"<>\"<>\"\\NE\"").text)
    }
    @Test fun concatenationMidAndLenUseTheSameSnapshotsAndNumericContext() {
        val p=compile("10 A$=\"PB\":$=\"PB\\HT\":B=A$+\"\\HT\"=$:C=MID(1,2)=A$:D=(A$=\"PB\")+LEN(A$):END")
        val m=ExecutionMachine(p)
        while(!m.snapshot().finished) assertFalse(m.step() is ExecutionEffect.Failed)
        assertEquals("1",m.snapshot().variables[VariableId("B")]!!.text)
        assertEquals("1",m.snapshot().variables[VariableId("C")]!!.text)
        assertEquals(0,EvaluationArithmetic().compare(DecimalValue.parse("3")!!,m.snapshot().variables[VariableId("D")]!!))
    }
    @Test fun stringIfSkipsRemainderOfLineAndKeepsHeaderLocation() {
        val p=compile("10 A=0:A$=\"PB\":IFA$=\"NO\"THENA=99:A=100\n20 IF(A$=\"PB\");A=1:END")
        val m=ExecutionMachine(p); while(!m.snapshot().finished) assertFalse(m.step() is ExecutionEffect.Failed)
        assertEquals("1",m.snapshot().variables[VariableId("A")]!!.text)
        assertEquals("IFA$=\"NO\"THEN",p.source.slice(p[2].location.span))
    }
    @Test fun printComparisonIsNumericButPlainTextOutputStaysText() {
        for ((source,expected) in listOf("PRINT\"+\"<\"!\"" to "1", "PRINTMID(1)=\"PB\"" to "1", "PRINT\"PB\"=\"NO\"" to "0")) {
            val m=ExecutionMachine(compile("10 $=\"PB\":$source:END"));m.step()
            val output=assertIs<ExecutionEffect.Output>(m.step());assertEquals(expected,output.number!!.readable)
        }
        val m=ExecutionMachine(compile("10 PRINT\"<>=THEN\":END"))
        val output=assertIs<ExecutionEffect.Output>(m.step());assertNull(output.number);assertEquals("<>=THEN",output.text.escaped())
    }
    @Test fun mixedTypesTruthinessAndComparisonChainsAreRejectedWithoutPartialPrograms() {
        for (text in listOf("A=\"1\"=1","A=1=\"1\"","IFA\$THENA=1","IF\"PB\";A=1","A=\"A\"<\"B\"<\"C\"","A$=\"A\"=\"A\"","A=LEN(A$=B$)","PRINTA$=LEN(B$)")) {
            assertNull(BasicCompiler.compile(SourceDocument(SourceId("bad"),SourceRevision(1),"10 $text:END")).program,text)
        }
        for(text in listOf("A=\"1\"=1","A=1=\"1\"")) assertEquals("MIXED_COMPARISON_TYPES",BasicCompiler.compile(SourceDocument(SourceId("mixed"),SourceRevision(1),"10 $text")).diagnostics.single().code)
    }
    @Test fun failureInsideComparisonKeepsDestinationAndOriginalOperatorSpan() {
        val p=compile("10 $=\"PB\":A=7:A=MID(1,1/0)=\"P\":END");val m=ExecutionMachine(p);m.step();m.step()
        val failed=assertIs<ExecutionEffect.Failed>(m.step());assertEquals("DIVISION_BY_ZERO",failed.diagnostic.code)
        assertEquals("/",p.source.slice(failed.diagnostic.span!!));assertEquals("7",m.snapshot().variables[VariableId("A")]!!.text)
    }
    @Test fun comparisonsEvaluateLeftThenRightOnceAndObservationDoesNotDrawRandom() {
        val p=compile("10 $=\"PB\":A=MID(RAN#*0+1,1)=MID(RAN#*0+1,1):END")
        val m=ExecutionMachine(p);m.step();m.step();val saved=m.snapshot()
        assertEquals("1",saved.variables[VariableId("A")]!!.text);assertEquals(2L,saved.random.draws)
        repeat(5){assertEquals(saved.random,m.snapshot().random)}
        val ast=assertIs<Instruction.AssignExpression>(p[1].instruction).expression
        val comparison=assertIs<Expression.StringComparison>(ast);assertEquals("=",p.source.slice(comparison.operatorSpan))
    }
}
