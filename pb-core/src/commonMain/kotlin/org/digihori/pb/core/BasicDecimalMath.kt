package org.digihori.pb.core

import com.ionspin.kotlin.bignum.decimal.BigDecimal
import com.ionspin.kotlin.bignum.decimal.DecimalMode
import com.ionspin.kotlin.bignum.integer.BigInteger

/** Exact elementary functions and bounded decimal integer powers; no Double or library decimal divide. */
internal object BasicDecimalMath {
    private val zero = BigDecimal.parseString("0")
    private val one = BigDecimal.parseString("1")
    fun function(function: NumericFunction, value: DecimalValue): DecimalValue {
        val x = NumericDecimal.parse(value)
        // With at most 256 coefficient digits, exponent >= 256 is necessarily integral.
        if (x.exponent >= 256 && (function == NumericFunction.INT || function == NumericFunction.FRAC)) {
            return NumericDecimal.wrap(if (function == NumericFunction.INT) x else zero)
        }
        val integer = BigDecimal.parseString(x.toBigInteger().toString())
        val result = when (function) {
            NumericFunction.ABS -> x.abs()
            NumericFunction.SGN -> BigDecimal.parseString(x.compareTo(zero).coerceIn(-1, 1).toString())
            NumericFunction.INT -> if (x < zero && x.compareTo(integer) != 0) integer.subtract(one) else integer
            NumericFunction.FRAC -> x.subtract(integer)
            else -> throw NumericFailure("UNSUPPORTED_FUNCTION", "Function requires the transcendental kernel")
        }
        return NumericDecimal.wrap(result)
    }
    fun integerPower(base: BigDecimal, exponent: BigDecimal, policy: ArithmeticPolicy): BigDecimal {
        val integer = exponent.toBigInteger()
        if (BigDecimal.parseString(integer.toString()).compareTo(exponent) != 0) {
            return DecimalTranscendentals.power(base, exponent, policy)
        }
        val signed = integer.toString().toIntOrNull()
        if (signed == null || signed !in -1000..1000) throw NumericFailure("POWER_RESOURCE_LIMIT", "Integer power exponent exceeds the current host bound")
        if (signed == 0) return one // Retain the old Math.pow convention, including 0^0.
        if (base.significand == BigInteger.ZERO) {
            if (signed < 0) throw NumericFailure("POWER_DOMAIN", "Zero to a negative exponent is not supported")
            return zero
        }
        val precision = maxOf(36, policy.significantDigits + 12)
        val work = DecimalMode(precision.toLong(), DecimalRounding.HALF_UP.backendMode())
        fun checked(value: BigDecimal): BigDecimal { NumericDecimal.wrap(value); return value }
        var factor = if (signed < 0) checked(IntegerDecimalDivision.divide("1", base.toString(), precision)) else base
        var remaining = if (signed < 0) -signed else signed
        var result = one
        while (remaining > 0) {
            if (remaining % 2 == 1) result = checked(result.multiply(factor, work))
            remaining /= 2
            if (remaining > 0) factor = checked(factor.multiply(factor, work))
        }
        return result.roundSignificand(DecimalMode(policy.significantDigits.toLong(), policy.rounding.backendMode()))
    }
}
