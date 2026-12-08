package org.digihori.pb.core

import kotlin.math.absoluteValue

sealed interface PbNumberFormat {
    data object Normal : PbNumberFormat
    data class Exponential(val digits: Int) : PbNumberFormat
    data class Fixed(val places: Int) : PbNumberFormat

    companion object {
        fun parse(argument: String): PbNumberFormat? {
            val value = argument.uppercase().filterNot(Char::isWhitespace)
            if (value == "N") return Normal
            if (value.length != 2) return null
            val digit = value[1].digitToIntOrNull() ?: return null
            return when (value[0]) {
                'E' -> if (digit <= 8) Exponential(digit) else null
                'F' -> Fixed(digit)
                else -> null
            }
        }
    }
}

enum class NumberNotation { NORMAL, SCIENTIFIC, RANGE_MARKER, UNRESOLVED_CARRY }
data class FormattedNumber(val value: DecimalValue, val range: NumberRange, val notation: NumberNotation,
    val text: LcdText, val readable: String, val rounded: Boolean, val policyId: String)
interface NumberFormatter {
    val policyId: String
    fun format(value: DecimalValue): FormattedNumber
}

/** Uses manual digit budgets with development-only rounding and notation switching.
 * Never changes stored values; markers are application status, not PB error messages.
 */
class DevelopmentNumberFormatter(private val rounding: DecimalRounding = DecimalRounding.HALF_UP) : NumberFormatter {
    override val policyId: String = "development-display-10-8-${rounding.name.lowercase()}"
    private data class Parts(val negative: Boolean, val digits: String, val exponent: Int)
    private fun round(parts: Parts, precision: Int): Parts {
        if (parts.digits.length <= precision) return parts
        val tail = parts.digits.drop(precision)
        val kept = parts.digits.take(precision)
        val increment = when (rounding) {
            DecimalRounding.TOWARD_ZERO -> false
            DecimalRounding.HALF_UP -> tail.first() >= '5'
            DecimalRounding.HALF_EVEN -> tail.first() > '5' || (tail.first() == '5' &&
                (tail.drop(1).any { it != '0' } || (kept.last() - '0') % 2 == 1))
        }
        val digits = kept.toCharArray()
        var carry = increment
        for (index in digits.indices.reversed()) {
            if (!carry) break
            if (digits[index] == '9') digits[index] = '0' else { digits[index]++; carry = false }
        }
        return if (carry) parts.copy(digits = "1", exponent = parts.exponent + 1)
            else parts.copy(digits = digits.concatToString().trimEnd('0'))
    }
    private fun plain(parts: Parts): String {
        val position = parts.exponent + 1
        val magnitude = when {
            position <= 0 -> "0." + "0".repeat(-position) + parts.digits
            position >= parts.digits.length -> parts.digits + "0".repeat(position - parts.digits.length)
            else -> parts.digits.take(position) + "." + parts.digits.drop(position)
        }
        return (if (parts.negative) "-" else "") + magnitude
    }
    fun format(value: DecimalValue, mode: PbNumberFormat, program: Boolean = false): FormattedNumber {
        if (mode == PbNumberFormat.Normal) return format(value)
        val range = ManualNumberRange.classify(value)
        if (range == NumberRange.BELOW_MINIMUM || range == NumberRange.ABOVE_MAXIMUM) return format(value)
        val number = NumericDecimal.parse(value)
        val negative = number.significand < com.ionspin.kotlin.bignum.integer.BigInteger.ZERO
        return when (mode) {
            PbNumberFormat.Normal -> format(value)
            is PbNumberFormat.Fixed -> {
                val rounded = DecimalPositionRound.apply(value, DecimalValue.parse((-(mode.places + 1)).toString())!!)
                val result = NumericDecimal.parse(rounded)
                val parts = Parts(result.significand < com.ionspin.kotlin.bignum.integer.BigInteger.ZERO,
                    result.significand.abs().toString().trimEnd('0').ifEmpty { "0" }, result.exponent.toInt())
                val plain = plain(parts)
                val readable = if (mode.places == 0) plain.substringBefore('.') else
                    plain.substringBefore('.') + "." + plain.substringAfter('.', "").padEnd(mode.places, '0')
                FormattedNumber(value, range, NumberNotation.NORMAL, LcdText.plain(readable), readable,
                    number.compareTo(result) != 0, policyId)
            }
            is PbNumberFormat.Exponential -> {
                val digits = if (mode.digits == 0) { if (program) 10 else 8 } else mode.digits
                val original = Parts(negative, number.significand.abs().toString().trimEnd('0').ifEmpty { "0" },
                    if (range == NumberRange.ZERO) 0 else number.exponent.toInt())
                val parts = round(original, digits)
                if (parts.exponent.absoluteValue > 99) return format(value)
                val padded = parts.digits.padEnd(digits, '0')
                val mantissa = (if (parts.negative) "-" else "") + padded.take(1) +
                    if (digits > 1) "." + padded.drop(1) else ""
                val exponent = parts.exponent.absoluteValue.toString().padStart(2, '0')
                val symbol = if (parts.exponent < 0) PbSymbol.NEGATIVE_EXPONENT else PbSymbol.POSITIVE_EXPONENT
                val text = LcdText(mantissa.map { PbCharacter.Text(it) } + PbCharacter.Special(symbol) + exponent.map { PbCharacter.Text(it) })
                FormattedNumber(value, range, NumberNotation.SCIENTIFIC, text,
                    mantissa + (if (parts.exponent < 0) "E-" else "E+") + exponent, parts != original, policyId)
            }
        }
    }

    override fun format(value: DecimalValue): FormattedNumber {
        val range = ManualNumberRange.classify(value)
        fun marker(text: String, notation: NumberNotation) = FormattedNumber(value, range, notation, LcdText.plain(text), text, false, policyId)
        if (range == NumberRange.BELOW_MINIMUM || range == NumberRange.ABOVE_MAXIMUM) return marker("RANGE?", NumberNotation.RANGE_MARKER)
        if (range == NumberRange.ZERO) return marker("0", NumberNotation.NORMAL)
        val number = NumericDecimal.parse(value)
        val negative = number.significand < com.ionspin.kotlin.bignum.integer.BigInteger.ZERO
        val original = Parts(negative, number.significand.abs().toString().trimEnd('0'), number.exponent.toInt())
        val normalDigits = if (negative) 9 else 10
        val normal = round(original, normalDigits)
        val normalText = plain(normal)
        if (normal.exponent >= -4 && normal.exponent < normalDigits && normalText.length <= LcdFrame.WIDTH) {
            return FormattedNumber(value, range, NumberNotation.NORMAL, LcdText.plain(normalText), normalText, normal != original, policyId)
        }
        // Round the original value, avoiding double rounding through the normal candidate.
        val scientific = round(original, if (negative) 7 else 8)
        if (scientific.exponent.absoluteValue > 99) return marker("DISPLAY?", NumberNotation.UNRESOLVED_CARRY)
        val mantissa = (if (negative) "-" else "") + scientific.digits.first() +
            if (scientific.digits.length > 1) "." + scientific.digits.drop(1) else ""
        val exponent = scientific.exponent.absoluteValue.toString().padStart(2, '0')
        val symbol = if (scientific.exponent < 0) PbSymbol.NEGATIVE_EXPONENT else PbSymbol.POSITIVE_EXPONENT
        val cells = mantissa.map { PbCharacter.Text(it) } + PbCharacter.Special(symbol) + exponent.map { PbCharacter.Text(it) }
        check(cells.size <= LcdFrame.WIDTH)
        return FormattedNumber(value, range, NumberNotation.SCIENTIFIC, LcdText(cells), mantissa +
            (if (scientific.exponent < 0) "E-" else "E+") + exponent, scientific != original, policyId)
    }
}
