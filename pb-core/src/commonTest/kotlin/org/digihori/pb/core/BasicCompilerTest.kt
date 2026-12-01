package org.digihori.pb.core

import com.ionspin.kotlin.bignum.decimal.BigDecimal
import kotlin.test.*

class BasicCompilerTest {
    private fun document(text: String) = SourceDocument(SourceId("compiler-test"), SourceRevision(4), text)
    private fun execute(text: String, input: String? = null): ExecutionMachine {
        val compiled = BasicCompiler.compile(document(text))
        assertTrue(compiled.diagnostics.isEmpty(), compiled.diagnostics.toString())
        val m = ExecutionMachine(compiled.program!!)
        var steps = 0
        while (!m.snapshot().finished) {
            assertTrue(++steps < 100)
            if (m.snapshot().input != null) assertTrue(m.acceptInput(DecimalValue.parse(input!!)!!))
            else m.step()
        }
        return m
    }
    private fun number(expected: String, actual: DecimalValue?) {
        assertNotNull(actual)
        assertEquals(0, BigDecimal.parseString(expected).compareTo(BigDecimal.parseString(actual.text)))
    }
    @Test fun realSourceExecutesAssignmentArithmeticInputAndPrint() {
        val m = execute("10 A=0.1+0.2\r\n20 INPUTB\r\n30 C=(A+B)*2:PRINT C\r\n40 END\r\n", "2")
        number("0.3", m.snapshot().variables[VariableId("A")])
        number("4.6", m.snapshot().variables[VariableId("C")])
        assertEquals(26, m.snapshot().variables.size)
    }
    @Test fun sourceOrderAndUtf16SpansRemainOriginal() {
        val d = document("\uFEFF20 PRINT\"<>:\\NE\":PRINT(1+2)*3\r\n10 A=1\r\n")
        val p = BasicCompiler.compile(d).program!!
        assertEquals(listOf(10, 20, 20), p.locations().entries().map { it.lineNumber })
        assertEquals(listOf("A=1", "PRINT\"<>:\\NE\"", "PRINT(1+2)*3"), p.locations().entries().map { d.slice(it.span) })
        assertEquals(listOf(0, 0, 1), p.locations().entries().map { it.ordinalInLine })
        assertEquals(d.text, p.source.text)
    }
    @Test fun quotedAliasesAndEscapesProduceLogicalCells() {
        for (symbol in PbSymbol.entries) {
            val p = BasicCompiler.compile(document("10 PRINT\"${symbol.escape}\"")).program!!
            val output = assertIs<ExecutionEffect.Output>(ExecutionMachine(p).step()).text
            assertEquals(1, output.length)
            assertEquals(PbCharacter.Special(symbol), output[0])
        }
        val p = BasicCompiler.compile(document("10 PRINT\"<>:^\\\\\"")).program!!
        val output = assertIs<ExecutionEffect.Output>(ExecutionMachine(p).step()).text
        assertEquals(5, output.length)
        assertEquals(PbCharacter.Text('<'), output[0])
        assertEquals(PbCharacter.Text(':'), output[2])
        assertEquals(PbCharacter.Special(PbSymbol.UP_ARROW), output[3])
        assertEquals(PbCharacter.Text('\\'), output[4])
    }
    @Test fun precedenceSignsAndIndependentDecimalReferences() {
        for ((expression, expected) in listOf("2+3*4" to "14", "(2+3)*4" to "20", "-2*-3+1" to "7", "0.1+0.2" to "0.3", "2/3" to "0.666666666667", "1/3" to "0.333333333333", "100-4/2-3" to "95", "1\\EX2+1\\EM2" to "100.01")) {
            val d = document(expression)
            val compiled = BasicExpressions.compile(d)
            assertTrue(compiled.diagnostics.isEmpty(), expression)
            number(expected, ExpressionEvaluator().evaluate(compiled.expression!!, VariableSnapshot(emptyList())))
        }
    }
    @Test fun syntaxFailureNeverReturnsPartialProgram() {
        for (text in listOf("PRINT1", "10 A=1\n10 END", "0 END", "10000 END", "10 A=1:\n20 END", "10 INPUTAB", "10 PRINT\"bad", "10 PRINT\"\\ZZ\"", "10 PRINT\"あ\"", "10 A=2%3", "10 A=RND1", "10 A=(1+)", "10 A=1B", "10 END:DATA1")) {
            val result = BasicCompiler.compile(document(text))
            assertNull(result.program, text); assertTrue(result.diagnostics.isNotEmpty(), text)
            result.diagnostics.forEach { it.span?.let { span -> assertEquals(SourceRevision(4), span.revision) } }
        }
    }
    @Test fun zeroDivisionHasOperatorSpanAndDoesNotCommitAssignment() {
        val d = document("10 A=7\n20 A=1/(2-2)\n30 END")
        val m = ExecutionMachine(BasicCompiler.compile(d).program!!)
        m.step()
        val fault = assertIs<ExecutionEffect.Failed>(m.step()).diagnostic
        assertEquals("DIVISION_BY_ZERO", fault.code)
        assertEquals("/", d.slice(fault.span!!))
        number("7", m.snapshot().variables[VariableId("A")])
    }
    @Test fun resourceLimitsAreSeparateFromPbStackOrNumericLimits() {
        val chain = "10 A=" + List(300) { "1" }.joinToString("+")
        assertEquals("EXPRESSION_RESOURCE_LIMIT", BasicCompiler.compile(document(chain)).diagnostics.first().code)
        val deep = "10 A=" + "(".repeat(40) + "1" + ")".repeat(40)
        assertEquals("EXPRESSION_RESOURCE_LIMIT", BasicCompiler.compile(document(deep)).diagnostics.first().code)
        val p = BasicCompiler.compile(document("10 A=1E1001")).program!!
        val diagnostic = assertIs<ExecutionEffect.Failed>(ExecutionMachine(p).step()).diagnostic
        assertEquals("NUMERIC_RESOURCE_LIMIT", diagnostic.code)
        assertEquals("evaluation-12-half-up-per-operation", EvaluationArithmetic().policyId)
        number("0", execute("10 A=Z+0\n20 END").snapshot().variables[VariableId("A")])
    }
}
