package org.digihori.pb.core

import kotlin.test.*

class NumericPolicyTest {
    private fun n(text: String) = DecimalValue.parse(text)!!
    @Test fun allArithmeticPoliciesMatchIndependentPythonDecimalVectors() {
        for (row in arithmeticReferences) {
            val arithmetic = EvaluationArithmetic(ArithmeticPolicy(12, row.rounding))
            val actual = arithmetic.calculate(row.operator, n(row.left), n(row.right))
            assertEquals(0, arithmetic.compare(n(row.expected), actual), row.toString() + " actual=" + actual.text)
        }
        assertEquals(120, arithmeticReferences.size)
    }
    @Test fun manualRangeBoundariesAreSymmetricAndDoNotNormalizeValues() {
        for ((value, expected) in listOf("0" to NumberRange.ZERO, "-0.000" to NumberRange.ZERO,
            "1E-99" to NumberRange.WITHIN, "9.999999999E99" to NumberRange.WITHIN,
            "9.9999999999E-100" to NumberRange.BELOW_MINIMUM, "9.9999999991E99" to NumberRange.ABOVE_MAXIMUM)) {
            val original = n(value)
            assertEquals(expected, ManualNumberRange.classify(original))
            if (!value.startsWith('-')) assertEquals(expected, ManualNumberRange.classify(n("-$value")))
            assertEquals(value, original.text)
        }
    }
    @Test fun precisionAndTiePoliciesAreExplicitAndRemainDevelopmentChoices() {
        val up = EvaluationArithmetic(ArithmeticPolicy(3, DecimalRounding.HALF_UP))
        val even = EvaluationArithmetic(ArithmeticPolicy(3, DecimalRounding.HALF_EVEN))
        val down = EvaluationArithmetic(ArithmeticPolicy(3, DecimalRounding.TOWARD_ZERO))
        fun result(a: EvaluationArithmetic) = a.calculate(ArithmeticOperator.DIVIDE, n("1.245"), n("1"))
        assertEquals(0, up.compare(n("1.25"), result(up)))
        assertEquals(0, even.compare(n("1.24"), result(even)))
        assertEquals(0, down.compare(n("1.24"), result(down)))
        assertEquals("evaluation-12-half-up-per-operation", EvaluationArithmetic().policyId)
        assertFailsWith<IllegalArgumentException> { ArithmeticPolicy(0) }
        assertFailsWith<IllegalArgumentException> { ArithmeticPolicy(37) }
    }
}
