package org.digihori.pb.core

/** Explicit text conversion policies, independent of the LCD formatter and binary floating point. */
object BasicTextConversions {
    const val VAL_POLICY = "decimal-prefix-v1"
    const val STR_POLICY = "retained-decimal-java-text-style-v1"

    fun value(text: LcdText): DecimalValue {
        if (text.length > 300) throw NumericFailure("NUMERIC_RESOURCE_LIMIT", "VAL text exceeds the numeric host limit")
        val source = buildString {
            for (index in 0 until text.length) {
                when (val cell = text[index]) {
                    is PbCharacter.Text -> append(cell.value)
                    PbCharacter.Special(PbSymbol.POSITIVE_EXPONENT) -> append("E+")
                    PbCharacter.Special(PbSymbol.NEGATIVE_EXPONENT) -> append("E-")
                    else -> break
                }
            }
        }
        val value = DecimalValue.parsePrefix(source)
            ?: throw NumericFailure("VAL_FORMAT", "VAL text does not start with a decimal")
        NumericDecimal.parse(value)
        return value
    }

    /** BigDecimal.toString-style layout applied to the currently retained decimal text.
     * Preserves its scale; does not promise the old arithmetic backend's scale propagation.
     */
    fun string(value: DecimalValue): LcdText {
        NumericDecimal.parse(value)
        val match = Regex("([+-]?)([0-9]*)(?:\\.([0-9]*))?(?:[Ee]([+-]?[0-9]+))?").matchEntire(value.text)
            ?: throw NumericFailure("NUMERIC_ERROR", "Invalid retained decimal")
        val integer = match.groupValues[2]
        val fraction = match.groupValues[3]
        val exponent = if (match.groupValues[4].isEmpty()) 0 else match.groupValues[4].toIntOrNull()
            ?: throw NumericFailure("NUMERIC_RESOURCE_LIMIT", "Decimal exponent exceeds the text host limit")
        val coefficient = (integer + fraction).trimStart('0').ifEmpty { "0" }
        val scaleLong = fraction.length.toLong() - exponent.toLong()
        if (scaleLong !in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong())
            throw NumericFailure("NUMERIC_RESOURCE_LIMIT", "Decimal scale exceeds the text host limit")
        val scale = scaleLong.toInt()
        val adjusted = coefficient.length.toLong() - scaleLong - 1
        val sign = if (match.groupValues[1] == "-" && coefficient != "0") "-" else ""
        val content = if (scale >= 0 && adjusted >= -6) {
            when {
                scale == 0 -> coefficient
                coefficient.length > scale -> coefficient.dropLast(scale) + "." + coefficient.takeLast(scale)
                else -> "0." + "0".repeat(scale - coefficient.length) + coefficient
            }
        } else {
            coefficient.take(1) + (if (coefficient.length > 1) "." + coefficient.drop(1) else "") +
                "E" + (if (adjusted >= 0) "+" else "") + adjusted.toString()
        }
        return LcdText.plain(sign + content)
    }
}
