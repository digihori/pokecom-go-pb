package org.digihori.pb.core

import com.ionspin.kotlin.bignum.decimal.RoundingMode

/** Development policy settings; not exposed as end-user compatibility switches. */
enum class DecimalRounding { HALF_UP, HALF_EVEN, TOWARD_ZERO }
data class ArithmeticPolicy(val significantDigits: Int = 12, val rounding: DecimalRounding = DecimalRounding.HALF_UP) {
    init { require(significantDigits in 1..36) }
    val id: String get() = "evaluation-$significantDigits-${rounding.name.lowercase().replace('_', '-')}-per-operation"
}
internal fun DecimalRounding.backendMode(): RoundingMode = when (this) {
    DecimalRounding.HALF_UP -> RoundingMode.ROUND_HALF_AWAY_FROM_ZERO
    DecimalRounding.HALF_EVEN -> RoundingMode.ROUND_HALF_TO_EVEN
    DecimalRounding.TOWARD_ZERO -> RoundingMode.TOWARDS_ZERO
}

enum class NumberRange { ZERO, WITHIN, BELOW_MINIMUM, ABOVE_MAXIMUM }
/** Supplied manual transcription. Classification does not decide underflow, errors or enforcement timing. */
object ManualNumberRange {
    const val MINIMUM = "1E-99"
    const val MAXIMUM = "9.999999999E99"
    fun classify(value: DecimalValue): NumberRange {
        val number = NumericDecimal.parse(value).abs()
        return when {
            number.significand == com.ionspin.kotlin.bignum.integer.BigInteger.ZERO -> NumberRange.ZERO
            number < NumericDecimal.parse(DecimalValue.parse(MINIMUM)!!) -> NumberRange.BELOW_MINIMUM
            number > NumericDecimal.parse(DecimalValue.parse(MAXIMUM)!!) -> NumberRange.ABOVE_MAXIMUM
            else -> NumberRange.WITHIN
        }
    }
}
