package org.digihori.pb.core

import kotlin.test.*

class BasicMathTest {
    private fun n(text: String) = DecimalValue.parse(text)!!
    private fun number(expected: String, actual: DecimalValue) = assertEquals(0, EvaluationArithmetic().compare(n(expected), actual), "Expected $expected; actual ${actual.text}")
    private fun expression(text: String): Expression {
        val result = BasicExpressions.compile(SourceDocument(SourceId("math"), SourceRevision(5), text))
        assertTrue(result.diagnostics.isEmpty(), "$text: ${result.diagnostics}")
        return result.expression!!
    }
    private fun evaluate(text: String) = ExpressionEvaluator().evaluate(expression(text), VariableSnapshot(emptyList()))
    @Test fun integerPowersMatchIndependentDecimalReferences() {
        assertEquals(48, powerReferences.size)
        for (row in powerReferences) {
            val arithmetic = EvaluationArithmetic(ArithmeticPolicy(12, row.rounding))
            number(row.expected, arithmetic.calculate(ArithmeticOperator.POWER, n(row.base), n(row.exponent)))
        }
    }
    @Test fun elementaryFunctionsMatchIndependentExactReferences() {
        assertEquals(56, functionReferences.size)
        for (row in functionReferences) number(row.expected, EvaluationArithmetic().function(row.function, n(row.input)))
    }
    @Test fun powerAliasesAssociativityAndSignPriorityAreExplicit() {
        for (operator in listOf("^", "↑", "\\UA")) number("8", evaluate("2${operator}3"))
        for ((text, expected) in listOf("-2^2" to "4", "2^-2" to "0.25", "2^3.0" to "8", "2^-2^2" to "0.0625", "(-1)^-1000" to "1", "2^3^2" to "64", "2^(3^2)" to "512",
            "(-2)^3" to "-8", "2*3^2+1" to "19", "0^0" to "1", "0^2" to "0", "(-1)^1000" to "1")) number(expected, evaluate(text))
    }
    @Test fun functionsReadASignedAtomRatherThanTheRemainingExpression() {
        for ((text, expected) in listOf("ABS-2+3" to "5", "ABS(-2+3)" to "1", "INT-1.2^2" to "4", "INT(-1.2^2)" to "1",
            "FRAC-1.2*10" to "-2", "SGN-0" to "0", "ABSINT-1.2" to "2", "INT-1.2" to "-2", "FRAC-1.2" to "-0.2")) number(expected, evaluate(text))
    }
    @Test fun omittedClosingsAtStatementEndsRetainOriginalSpans() {
        number("7", evaluate("1+ABS(-2*3")); number("9", evaluate("((1+2" + ")*3"))
        val d = SourceDocument(SourceId("omitted"), SourceRevision(6), "10 A=ABS(-2:PRINT(A+1\r\n20 END\r\n")
        val p = BasicCompiler.compile(d).program!!
        assertEquals(listOf("A=ABS(-2", "PRINT(A+1", "END"), p.locations().entries().map { d.slice(it.span) })
        val m = ExecutionMachine(p); m.step(); number("2", m.snapshot().variables[VariableId("A")]!!)
        assertEquals("3", assertIs<ExecutionEffect.Output>(m.step()).number!!.readable)
        val group = assertIs<Expression.Parenthesized>(expression("(1+2"))
        assertTrue(group.closingOmitted)
    }
    @Test fun omittedClosingIsNotSilentlyAcceptedBeforeThenToOrStep() {
        for (text in listOf("10 IF(1THENA=1", "10 FORI=(1TO2:NEXTI", "10 FORI=1TO(2STEP1:NEXTI")) {
            val result = BasicCompiler.compile(SourceDocument(SourceId("boundary"), SourceRevision(0), text))
            assertNull(result.program, text); assertEquals("MISSING_CLOSE_PAREN", result.diagnostics.first().code)
        }
        val semicolon = BasicCompiler.compile(SourceDocument(SourceId("semicolon"), SourceRevision(0), "10 IF(1;A=2:END"))
        assertNotNull(semicolon.program)
    }
    @Test fun powerErrorsKeepOperatorAliasesAndDoNotCommitAssignment() {
        for ((power, code) in listOf("(-2)^0.5" to "POWER_DOMAIN", "0^-1" to "POWER_DOMAIN", "2^1001" to "POWER_RESOURCE_LIMIT", "1E999^2" to "NUMERIC_RESOURCE_LIMIT")) {
            val d = SourceDocument(SourceId("failure"), SourceRevision(4), "10 A=7:A=$power:END")
            val m = ExecutionMachine(BasicCompiler.compile(d).program!!); m.step()
            val failed = assertIs<ExecutionEffect.Failed>(m.step())
            assertEquals(code, failed.diagnostic.code, power); assertEquals("^", d.slice(failed.diagnostic.span!!))
            number("7", m.snapshot().variables[VariableId("A")]!!)
        }
        val d = SourceDocument(SourceId("alias-failure"), SourceRevision(2), "10 A=(-2)\\UA0.5")
        val failed = assertIs<ExecutionEffect.Failed>(ExecutionMachine(BasicCompiler.compile(d).program!!).step())
        assertEquals("\\UA", d.slice(failed.diagnostic.span!!))
    }
    @Test fun textSymbolsAndUnimplementedFunctionSyntaxAreNotReinterpreted() {
        val d = SourceDocument(SourceId("string"), SourceRevision(1), "10 PRINT\"^\\UA\":END")
        val output = assertIs<ExecutionEffect.Output>(ExecutionMachine(BasicCompiler.compile(d).program!!).step())
        assertEquals(2, output.text.length); assertEquals(PbCharacter.Special(PbSymbol.UP_ARROW), output.text[0])
        for (text in listOf("ABS", "INT()", "FRAC(1,2)", "RND1", "RND1", "1+)", "(1+)", "2%3")) {
            assertNull(BasicExpressions.compile(SourceDocument(SourceId("bad"), SourceRevision(0), text)).expression, text)
        }
    }
    @Test fun nestedFunctionAndParenthesisResourceLimitsStillApply() {
        val text = "ABS".repeat(40) + "1"
        assertEquals("EXPRESSION_RESOURCE_LIMIT", BasicExpressions.compile(SourceDocument(SourceId("deep"), SourceRevision(0), text)).diagnostics.first().code)
    }
}
