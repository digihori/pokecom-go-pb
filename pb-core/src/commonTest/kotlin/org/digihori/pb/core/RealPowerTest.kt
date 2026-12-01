package org.digihori.pb.core

import kotlin.test.*

class RealPowerTest {
    private fun n(s: String) = DecimalValue.parse(s)!!
    @Test fun fractionalPowersMatchIndependentDecimalReferences() {
        val arithmetic = EvaluationArithmetic()
        val rows = listOf(
            Triple("2",".5","1.41421356237"),
            Triple("9",".5","3.00000000000"),
            Triple("27",".333333333333","3.00000000000"),
            Triple("2","-.5","0.707106781187"),
            Triple("10",".1","1.25892541179"),
            Triple(".1",".5","0.316227766017"),
            Triple("1E-99",".5","3.16227766017E-50"),
            Triple("9.999999999E99",".5","9.99999999950E+49"),
            Triple("1.00000000000000000000000000000000000000000000001",".5","1.00000000000"),
            Triple("0",".5","0"),
            Triple("1","999.5","1.00000000000"),
            Triple("1.0001","999.5","1.10511013848"),
            Triple(".9999","-999.5","1.10512118411"),
            Triple("2","1E-99","1.00000000000"),
            Triple("123456789",".123456789","9.97590850296"),
        )
        for ((base, exponent, expected) in rows) {
            val actual = arithmetic.calculate(ArithmeticOperator.POWER, n(base), n(exponent))
            assertEquals(0, arithmetic.compare(n(expected), actual), "$base ^ $exponent: ${actual.text}")
        }
    }
    @Test fun aliasesAndExpressionEvaluationUseFractionalPower() {
        for (op in listOf("^", "↑", "\\UA")) {
            val source = SourceDocument(SourceId("power"), SourceRevision(1), "2${op}0.5")
            val expr = BasicExpressions.compile(source).expression!!
            val result = ExpressionEvaluator().evaluate(expr, VariableSnapshot(emptyList()))
            assertEquals(0, EvaluationArithmetic().compare(n("1.41421356237"), result))
        }
    }
    @Test fun domainAndResourceBoundsAreExplicit() {
        for ((base, exponent, code) in listOf(
            Triple("-2", ".5", "POWER_DOMAIN"), Triple("0", "-.5", "POWER_DOMAIN"),
            Triple("2", "1000.5", "POWER_RESOURCE_LIMIT"),
            Triple("1E100", ".5", "POWER_RESOURCE_LIMIT"),
            Triple("10", "999.5", "MATH_RESOURCE_LIMIT")
        )) {
            val failure = assertFailsWith<NumericFailure> {
                EvaluationArithmetic().calculate(ArithmeticOperator.POWER, n(base), n(exponent))
            }
            assertEquals(code, failure.code)
        }
    }
}
