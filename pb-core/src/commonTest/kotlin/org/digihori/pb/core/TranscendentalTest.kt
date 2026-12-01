package org.digihori.pb.core

import kotlin.test.*

class TranscendentalTest {
    private fun n(text: String) = DecimalValue.parse(text)!!
    private fun evaluate(text: String): DecimalValue {
        val parsed = BasicExpressions.compile(SourceDocument(SourceId("transcendental"), SourceRevision(11), text))
        assertTrue(parsed.diagnostics.isEmpty(), "$text: ${parsed.diagnostics}")
        return ExpressionEvaluator().evaluate(parsed.expression!!, VariableSnapshot(emptyList()))
    }
    private fun number(expected: String, actual: DecimalValue) = assertEquals(0, EvaluationArithmetic().compare(n(expected), actual), "Expected $expected actual ${actual.text}")
    @Test fun allPoliciesMatchIndependentHighPrecisionFunctionReferences() {
        assertEquals(117, transcendentalReferences.size)
        for (row in transcendentalReferences) {
            val arithmetic = EvaluationArithmetic(ArithmeticPolicy(12, row.rounding))
            number(row.expected, arithmetic.function(row.function, n(row.input)))
        }
    }
    @Test fun argumentLayersAndNestedFunctionsFollowTheOldCallStructure() {
        for ((text, expected) in listOf("SQR4+5" to "7", "SQR(4+5)" to "3", "-SQR4" to "-2", "LOG100+1" to "3", "LN1+2" to "2",
            "SQRABS-4" to "2", "INTSQR8" to "2", "EXP-1" to "0.367879441171", "SQR(ABS(-4" to "2")) number(expected, evaluate(text))
        for (text in listOf("SQR-4", "LN-1", "LOG+10")) {
            val result = BasicExpressions.compile(SourceDocument(SourceId("primary"), SourceRevision(0), text))
            assertNull(result.expression); assertEquals("FUNCTION_ARGUMENT_REQUIRES_PRIMARY", result.diagnostics.single().code)
        }
    }
    @Test fun domainAndHostErrorsHaveFunctionSpansAndPreserveOldAssignment() {
        for ((expression, code) in listOf("SQR(-1)" to "SQR_DOMAIN", "LN0" to "LOG_DOMAIN", "LOG(-1)" to "LOG_DOMAIN",
            "EXP231" to "MATH_RESOURCE_LIMIT", "SQR1E100" to "MATH_RESOURCE_LIMIT", "LN1.000000000000000000000000000000000000000000000001" to "MATH_RESOURCE_LIMIT")) {
            val d = SourceDocument(SourceId("error"), SourceRevision(2), "10 A=7:A=$expression:END")
            val parsed = BasicCompiler.compile(d); assertNotNull(parsed.program, parsed.diagnostics.toString())
            val m = ExecutionMachine(parsed.program!!); m.step()
            val failed = assertIs<ExecutionEffect.Failed>(m.step())
            assertEquals(code, failed.diagnostic.code, expression)
            assertTrue(d.slice(failed.diagnostic.span!!) in listOf("SQR", "LN", "LOG", "EXP"))
            number("7", m.snapshot().variables[VariableId("A")]!!)
        }
    }
    @Test fun nearOneLogsDoNotCollapseToZeroOrContaminateDisplayPolicy() {
        val tiny = evaluate("LN(1.00000000000000000000000000000000000000001")
        number("1E-41", tiny)
        assertEquals(NumberRange.WITHIN, ManualNumberRange.classify(tiny))
        val small = evaluate("EXP(-230)")
        assertEquals(NumberRange.BELOW_MINIMUM, ManualNumberRange.classify(small))
        assertTrue(EvaluationArithmetic().compare(small, n("0")) > 0)
    }
    @Test fun priorPrototypeReferencesRemainIndependentRegressionEvidence() {
        // Values retained from prototypes/foundation/results/math-reference-vectors.json (mpmath 1.3.0).
        number("1.41421356237", evaluate("SQR2"))
        number("0.693147180560", evaluate("LN2"))
        number("0.301029995664", evaluate("LOG2"))
        number("2.71828182846", evaluate("EXP1"))
    }
}
