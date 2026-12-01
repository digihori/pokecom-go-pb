package org.digihori.pb.core

import com.ionspin.kotlin.bignum.decimal.BigDecimal
import com.ionspin.kotlin.bignum.decimal.DecimalMode

/** Bounded product adaptation of the evaluated decimal prototype; not a PB rounding guarantee. */
internal object DecimalTranscendentals {
    fun evaluate(function: NumericFunction, value: DecimalValue, policy: ArithmeticPolicy, angle: AngleUnit): DecimalValue {
        val x = NumericDecimal.parse(value)
        if (x.precision > 48 || x.exponent !in -99L..99L) {
            throw NumericFailure("MATH_RESOURCE_LIMIT", "Function input exceeds the current coefficient/exponent bounds")
        }
        val trigonometric = function in setOf(NumericFunction.SIN, NumericFunction.COS, NumericFunction.TAN, NumericFunction.ASN, NumericFunction.ACS, NumericFunction.ATN)
        if (trigonometric && (x.precision > 26 || (x.compareTo(BigDecimal.parseString("0")) != 0 && x.exponent < -24))) {
            throw NumericFailure("MATH_RESOURCE_LIMIT", "Trigonometric input exceeds the current 26-digit/small-argument bounds")
        }
        val precision = if (trigonometric) maxOf(60, policy.significantDigits + 36,
            x.precision.toInt() + policy.significantDigits + 24,
            -2 * (x.exponent.toInt() - 2) + policy.significantDigits + 12)
            else maxOf(36, policy.significantDigits + 12, x.precision.toInt() + 12)
        if (precision > 100) throw NumericFailure("MATH_RESOURCE_LIMIT", "Trigonometric working precision exceeds the host bound")
        val result = Kernel(precision).evaluate(function, x, angle)
        return NumericDecimal.wrap(result.roundSignificand(DecimalMode(policy.significantDigits.toLong(), policy.rounding.backendMode())))
    }
    /** Fractional powers use one working context, without rounding LN before multiplication. */
    fun power(base: BigDecimal, exponent: BigDecimal, policy: ArithmeticPolicy): BigDecimal {
        val zero = BigDecimal.parseString("0")
        if (base < zero || (base.compareTo(zero) == 0 && exponent < zero)) {
            throw NumericFailure("POWER_DOMAIN", "Fractional powers require a nonnegative base; zero requires a positive exponent")
        }
        if (base.precision > 48 || base.exponent !in -99L..99L ||
            exponent.precision > 48 || exponent.exponent !in -99L..3L ||
            exponent.abs() > BigDecimal.parseString("1000")) {
            throw NumericFailure("POWER_RESOURCE_LIMIT", "Fractional power input exceeds the current host bounds")
        }
        if (base.compareTo(zero) == 0) return zero
        val precision = maxOf(60, policy.significantDigits + 24,
            base.precision.toInt() + 12, exponent.precision.toInt() + 12)
        return Kernel(precision).power(base, exponent).roundSignificand(
            DecimalMode(policy.significantDigits.toLong(), policy.rounding.backendMode()))
    }
    private class Kernel(precision: Int) {
        private val mode = DecimalMode(precision.toLong(), DecimalRounding.HALF_UP.backendMode())
        private fun n(text: String) = BigDecimal.parseString(text)
        private val zero = n("0"); private val one = n("1"); private val two = n("2")
        private val pi = n(NumericConstants.PI)
        private val ln10 = n("2.302585092994045684017991454684364207601101488628772976033327900967572609677")
        private val eps = n("1E-${precision - 6}")
        private fun add(a: BigDecimal, b: BigDecimal) = a.add(b, mode)
        private fun sub(a: BigDecimal, b: BigDecimal) = a.subtract(b, mode)
        private fun mul(a: BigDecimal, b: BigDecimal) = a.multiply(b, mode)
        private fun div(a: BigDecimal, b: BigDecimal) = IntegerDecimalDivision.divide(a.toString(), b.toString(), mode.decimalPrecision.toInt())
        private fun close(a: BigDecimal, b: BigDecimal) = sub(a, b).abs() <= mul(eps, if (b.compareTo(zero) == 0) one else b.abs())
        private fun sqrt(x: BigDecimal): BigDecimal {
            if (x < zero) throw NumericFailure("SQR_DOMAIN", "SQR requires a nonnegative argument")
            if (x.compareTo(zero) == 0 || x.compareTo(one) == 0) return x
            val e = x.exponent
            val half = if (e < 0 && e % 2L != 0L) (e - 1) / 2 else e / 2
            var a = n("3E$half")
            repeat(100) {
                val b = div(add(a, div(x, a)), two)
                if (close(a, b)) return b
                a = b
            }
            throw NumericFailure("MATH_ITERATION_LIMIT", "SQR did not converge within the host bound")
        }
        private fun logSeries(a: BigDecimal): BigDecimal {
            val z = div(sub(a, one), add(a, one)); val zz = mul(z, z)
            var term = z; var sum = z
            for (k in 1..200) {
                term = mul(term, zz)
                val next = add(sum, div(term, n((2 * k + 1).toString())))
                if (close(sum, next)) return mul(two, next)
                sum = next
            }
            throw NumericFailure("MATH_ITERATION_LIMIT", "Logarithm did not converge within the host bound")
        }
        private fun ln(x: BigDecimal): BigDecimal {
            if (x <= zero) throw NumericFailure("LOG_DOMAIN", "Logarithms require a positive argument")
            if (x.compareTo(one) == 0) return zero
            // Preserve tiny x-1 differences; exponent reduction would subtract nearly equal logarithms.
            if (sub(x, one).abs() <= n("0.1")) return logSeries(x)
            val exponent = x.exponent
            var a = div(x, n("1E$exponent"))
            repeat(8) { a = sqrt(a) }
            return add(mul(logSeries(a), n("256")), mul(n(exponent.toString()), ln10))
        }
        private fun exp(x: BigDecimal): BigDecimal {
            if (x.abs() > n("230")) throw NumericFailure("MATH_RESOURCE_LIMIT", "EXP argument exceeds the current host bound of 230")
            if (x < zero) return div(one, exp(x.negate()))
            val r = div(x, n("256")); var term = one; var sum = one
            for (k in 1..250) {
                term = div(mul(term, r), n(k.toString()))
                val next = add(sum, term)
                if (close(sum, next)) {
                    var result = next
                    repeat(8) { result = mul(result, result) }
                    return result
                }
                sum = next
            }
            throw NumericFailure("MATH_ITERATION_LIMIT", "EXP did not converge within the host bound")
        }
        private fun radians(x: BigDecimal, angle: AngleUnit): BigDecimal = when (angle) {
            AngleUnit.RAD -> x
            AngleUnit.DEG -> mul(div(x, n("180")), pi)
            AngleUnit.GRAD -> mul(div(x, n("200")), pi)
        }
        private fun fromRadians(x: BigDecimal, angle: AngleUnit): BigDecimal = when (angle) {
            AngleUnit.RAD -> x
            AngleUnit.DEG -> mul(div(x, pi), n("180"))
            AngleUnit.GRAD -> mul(div(x, pi), n("200"))
        }
        private fun reduced(x: BigDecimal): BigDecimal {
            val period = mul(two, pi)
            val q = div(x, period).toBigInteger()
            var r = sub(x, mul(n(q.toString()), period))
            if (r > pi) r = sub(r, period)
            if (r < pi.negate()) r = add(r, period)
            return r
        }
        private fun sincos(x: BigDecimal, cosine: Boolean): BigDecimal {
            var r = reduced(x); var sign = one
            val halfPi = div(pi, two)
            if (r > halfPi) { r = sub(pi, r); if (cosine) sign = one.negate() }
            if (r < halfPi.negate()) { r = sub(pi.negate(), r); if (cosine) sign = one.negate() }
            var term = if (cosine) one else r; var sum = term
            val rr = mul(r, r).negate()
            for (k in 1..120) {
                val a = if (cosine) 2 * k - 1 else 2 * k
                term = div(mul(term, rr), n((a * (a + 1)).toString()))
                val next = add(sum, term)
                if (close(sum, next)) return mul(next, sign)
                sum = next
            }
            throw NumericFailure("MATH_ITERATION_LIMIT", "Trigonometric series exceeded the host bound")
        }
        private fun trig(function: NumericFunction, x: BigDecimal, angle: AngleUnit): BigDecimal {
            val r = radians(x, angle)
            if (r.abs() > n("1E12")) throw NumericFailure("MATH_RESOURCE_LIMIT", "Trigonometric radians exceed the host bound")
            if (angle != AngleUnit.RAD) {
                val unit = if (angle == AngleUnit.DEG) n("90") else n("100")
                val q = div(x, unit).toBigInteger()
                if (n(q.toString()).multiply(unit).compareTo(x) == 0) {
                    val quadrant = ((q % com.ionspin.kotlin.bignum.integer.BigInteger.fromInt(4)).toString().toInt() + 4) % 4
                    if (function == NumericFunction.SIN) return n(listOf("0", "1", "0", "-1")[quadrant])
                    if (function == NumericFunction.COS) return n(listOf("1", "0", "-1", "0")[quadrant])
                    if (quadrant % 2 != 0) throw NumericFailure("TAN_DOMAIN", "TAN is undefined at this exact quadrant")
                    return zero
                }
            }
            // Exact rational values at 30-degree increments avoid tiny series errors at rounding boundaries.
            if (angle == AngleUnit.DEG && function != NumericFunction.TAN) {
                val q = div(x, n("30")).toBigInteger()
                if (n(q.toString()).multiply(n("30")).compareTo(x) == 0) {
                    val position = ((q % com.ionspin.kotlin.bignum.integer.BigInteger.fromInt(12)).toString().toInt() + 12) % 12
                    val values = if (function == NumericFunction.SIN)
                        listOf("0", "0.5", null, "1", null, "0.5", "0", "-0.5", null, "-1", null, "-0.5")
                        else listOf("1", null, "0.5", "0", "-0.5", null, "-1", null, "-0.5", "0", "0.5", null)
                    values[position]?.let { return n(it) }
                }
            }
            if (function == NumericFunction.TAN && angle != AngleUnit.RAD) {
                val unit = if (angle == AngleUnit.DEG) n("45") else n("50")
                val q = div(x, unit).toBigInteger()
                if (n(q.toString()).multiply(unit).compareTo(x) == 0) {
                    val position = ((q % com.ionspin.kotlin.bignum.integer.BigInteger.fromInt(4)).toString().toInt() + 4) % 4
                    if (position % 2 == 1) return if (position == 1) one else one.negate()
                }
            }
            val c = if (function == NumericFunction.SIN) zero else sincos(r, true)
            if (function == NumericFunction.COS) return c
            if (function == NumericFunction.SIN) return sincos(r, false)
            if (c.abs() <= n("1E-24")) throw NumericFailure("TAN_POLE_GUARD", "TAN is too close to a pole for the current evaluation policy")
            return div(sincos(r, false), c)
        }
        private fun atan(x: BigDecimal): BigDecimal {
            if (x < zero) return atan(x.negate()).negate()
            if (x > one) return sub(div(pi, two), atan(div(one, x)))
            if (x > n("0.5")) return add(div(pi, n("4")), atan(div(sub(x, one), add(x, one))))
            val xx = mul(x, x).negate(); var term = x; var sum = x
            for (k in 1..250) {
                term = mul(term, xx)
                val next = add(sum, div(term, n((2 * k + 1).toString())))
                if (close(sum, next)) return next
                sum = next
            }
            throw NumericFailure("MATH_ITERATION_LIMIT", "ATN series exceeded the host bound")
        }
        private fun asin(x: BigDecimal): BigDecimal {
            if (x.compareTo(one) == 0) return div(pi, two)
            if (x.compareTo(one.negate()) == 0) return div(pi, two).negate()
            return atan(div(x, sqrt(mul(sub(one, x), add(one, x)))))
        }
        private fun acos(x: BigDecimal): BigDecimal {
            if (x.compareTo(one) == 0) return zero
            if (x.compareTo(one.negate()) == 0) return pi
            if (x > zero) return atan(div(sqrt(mul(sub(one, x), add(one, x))), x))
            return sub(div(pi, two), asin(x))
        }
        private fun inverse(function: NumericFunction, x: BigDecimal, angle: AngleUnit): BigDecimal {
            if (function == NumericFunction.ATN && x.abs() > n("1E12")) throw NumericFailure("MATH_RESOURCE_LIMIT", "ATN argument exceeds the host bound")
            if (function != NumericFunction.ATN && x.abs() > one) throw NumericFailure("INVERSE_TRIG_DOMAIN", "ASN/ACS require an argument between -1 and 1")
            if (angle != AngleUnit.RAD) {
                val quarter = if (angle == AngleUnit.DEG) n("90") else n("100")
                if (angle == AngleUnit.DEG && x.abs().compareTo(n("0.5")) == 0) {
                    if (function == NumericFunction.ASN) return if (x < zero) n("-30") else n("30")
                    if (function == NumericFunction.ACS) return if (x < zero) n("120") else n("60")
                }
                if (function == NumericFunction.ASN && x.abs().compareTo(one) == 0) return if (x < zero) quarter.negate() else quarter
                if (function == NumericFunction.ACS && x.compareTo(zero) == 0) return quarter
                if (function == NumericFunction.ACS && x.compareTo(one.negate()) == 0) return mul(quarter, two)
                if (function == NumericFunction.ATN && x.abs().compareTo(one) == 0) return if (x < zero) div(quarter, two).negate() else div(quarter, two)
            }
            return fromRadians(when (function) {
                NumericFunction.ASN -> asin(x)
                NumericFunction.ACS -> acos(x)
                else -> atan(x)
            }, angle)
        }
        fun power(base: BigDecimal, exponent: BigDecimal): BigDecimal = exp(mul(exponent, ln(base)))
        fun evaluate(function: NumericFunction, x: BigDecimal, angle: AngleUnit): BigDecimal = when (function) {
            NumericFunction.SIN, NumericFunction.COS, NumericFunction.TAN -> trig(function, x, angle)
            NumericFunction.ASN, NumericFunction.ACS, NumericFunction.ATN -> inverse(function, x, angle)
            NumericFunction.SQR -> sqrt(x)
            NumericFunction.LN -> ln(x)
            NumericFunction.LOG -> div(ln(x), ln10)
            NumericFunction.EXP -> exp(x)
            else -> throw NumericFailure("UNSUPPORTED_FUNCTION", "Function is not supported by this decimal kernel")
        }
    }
}
