package org.digihori.pb.core

import com.ionspin.kotlin.bignum.decimal.BigDecimal

/** Shared bounded decimal boundary. These are host limits, not PB numeric limits. */
internal object NumericDecimal {
    fun parse(value: DecimalValue): BigDecimal {
        if (value.text.length > 300) throw NumericFailure("NUMERIC_RESOURCE_LIMIT", "Numeric input exceeds the current host limit")
        val number = try { BigDecimal.parseString(value.text) }
        catch (_: IllegalArgumentException) { throw NumericFailure("NUMERIC_RESOURCE_LIMIT", "Numeric exponent or coefficient exceeds the current host limit") }
        if (number.precision > 256 || number.exponent !in -1000L..1000L) {
            throw NumericFailure("NUMERIC_RESOURCE_LIMIT", "Numeric exponent or coefficient exceeds the current host limit")
        }
        return number
    }
    fun wrap(number: BigDecimal): DecimalValue {
        if (number.exponent !in -1000L..1000L || number.precision > 256) {
            throw NumericFailure("NUMERIC_RESOURCE_LIMIT", "Numeric result exceeds the current host limit")
        }
        return DecimalValue.parse(number.toString()) ?: throw NumericFailure("NUMERIC_ERROR", "Numeric result cannot be represented")
    }
}
