package pb.evaluation

/** Classifies the supplied manual bounds. Does not choose error/underflow or rounding timing. */
object NumberPolicyProbe {
    enum class Range { ZERO, WITHIN, BELOW_MINIMUM, ABOVE_MAXIMUM }
    fun classify(text: String): Range {
        require(text.length<=300)
        val value=DecimalProbe.parse(text).abs()
        require(value.exponent in -1000L..1000L)
        return when {
            value==DecimalProbe.parse("0") -> Range.ZERO
            value<DecimalProbe.parse("1E-99") -> Range.BELOW_MINIMUM
            value>DecimalProbe.parse("9.999999999E99") -> Range.ABOVE_MAXIMUM
            else -> Range.WITHIN
        }
    }
}
