package org.digihori.pb.core

import org.digihori.pb.core.NumericDecimal.parse
import org.digihori.pb.core.NumericDecimal.wrap

import com.ionspin.kotlin.bignum.decimal.DecimalMode
import com.ionspin.kotlin.bignum.integer.BigInteger

/** Development arithmetic; default twelve significant HALF_UP digits per operation.
 * Shared backend bounds are host limits. Neither these nor the rounding are PB compatibility claims.
 */
class EvaluationArithmetic(val policy: ArithmeticPolicy = ArithmeticPolicy()) : DecimalArithmetic {
    override val policyId: String = policy.id
    private val mode = DecimalMode(policy.significantDigits.toLong(), policy.rounding.backendMode())
    override fun compare(left: DecimalValue, right: DecimalValue): Int = parse(left).compareTo(parse(right))
    override fun truncateToInt(value: DecimalValue): Int? = parse(value).toBigInteger().toString().toIntOrNull()
    override fun function(function: NumericFunction, value: DecimalValue, angle: AngleUnit): DecimalValue = when (function) {
        NumericFunction.SQR, NumericFunction.LOG, NumericFunction.LN, NumericFunction.EXP,
        NumericFunction.SIN, NumericFunction.COS, NumericFunction.TAN, NumericFunction.ASN, NumericFunction.ACS, NumericFunction.ATN -> DecimalTranscendentals.evaluate(function, value, policy, angle)
        else -> BasicDecimalMath.function(function, value)
    }
    override fun constant(constant: NumericConstant): DecimalValue = when (constant) {
        NumericConstant.PI -> wrap(com.ionspin.kotlin.bignum.decimal.BigDecimal.parseString(NumericConstants.PI).roundSignificand(mode))
    }
    override fun round(value: DecimalValue, position: DecimalValue): DecimalValue = DecimalPositionRound.apply(value, position)
    override fun validate(value: DecimalValue): DecimalValue { parse(value); return value }
    override fun negate(value: DecimalValue): DecimalValue = wrap(parse(value).negate())
    override fun calculate(operator: ArithmeticOperator, left: DecimalValue, right: DecimalValue): DecimalValue {
        val a = parse(left); val b = parse(right)
        if (operator == ArithmeticOperator.DIVIDE && b.significand == BigInteger.ZERO) {
            throw NumericFailure("DIVISION_BY_ZERO", "Division by zero")
        }
        return try {
            wrap(when (operator) {
                ArithmeticOperator.POWER -> BasicDecimalMath.integerPower(a, b, policy)
                ArithmeticOperator.ADD -> a.add(b, mode)
                ArithmeticOperator.SUBTRACT -> a.subtract(b, mode)
                ArithmeticOperator.MULTIPLY -> a.multiply(b, mode)
                ArithmeticOperator.DIVIDE -> IntegerDecimalDivision.divide(left.text, right.text, policy.significantDigits, when (policy.rounding) {
                    DecimalRounding.HALF_UP -> IntegerDecimalDivision.Rounding.HALF_UP
                    DecimalRounding.HALF_EVEN -> IntegerDecimalDivision.Rounding.HALF_EVEN
                    DecimalRounding.TOWARD_ZERO -> IntegerDecimalDivision.Rounding.DOWN
                })
            })
        } catch (failure: NumericFailure) { throw failure }
        catch (_: ArithmeticException) { throw NumericFailure("NUMERIC_ERROR", "Numeric operation failed") }
        catch (_: IllegalArgumentException) { throw NumericFailure("NUMERIC_RESOURCE_LIMIT", "Numeric operation exceeds the current host limit") }
    }
}
