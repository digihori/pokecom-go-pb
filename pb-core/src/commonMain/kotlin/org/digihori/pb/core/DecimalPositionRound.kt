package org.digihori.pb.core

import com.ionspin.kotlin.bignum.decimal.BigDecimal
import com.ionspin.kotlin.bignum.integer.BigInteger

/** RND(x,n): HALF_UP to 10^(n+1), independent of the research arithmetic rounding setting. */
internal object DecimalPositionRound {
    fun apply(value: DecimalValue, position: DecimalValue): DecimalValue {
        val x = NumericDecimal.parse(value)
        val index = NumericDecimal.parse(position).toBigInteger().toString().toIntOrNull()
        if (index == null || index !in -99..99) throw NumericFailure("RND_POSITION_RANGE", "RND position must truncate into -99..99")
        if (x.significand == BigInteger.ZERO) return DecimalValue.parse("0")!!
        val quantum = index + 1
        val offset = x.exponent - x.precision + 1
        val shift = offset - quantum
        if (shift >= 0) return NumericDecimal.wrap(x)
        val divisor = BigInteger.TEN.pow(-shift)
        val (quotient, remainder) = x.significand.abs().divrem(divisor)
        val magnitude = if (remainder * BigInteger.fromInt(2) >= divisor) quotient + BigInteger.ONE else quotient
        if (magnitude == BigInteger.ZERO) return DecimalValue.parse("0")!!
        val sign = if (x.significand < BigInteger.ZERO) "-" else ""
        return NumericDecimal.wrap(BigDecimal.parseString("$sign${magnitude}E$quantum"))
    }
}
