package org.digihori.pb.core

import kotlin.jvm.JvmInline

/** Exact source decimal text. No PB precision, rounding, range or display policy is implied.
 * Arithmetic and presentation use separate policies; callers never see a bignum/JVM library type.
 */
@JvmInline
value class DecimalValue private constructor(val text: String) {
    companion object {
        // A host input/resource bound, not the PB mantissa or memory limit.
        const val MAX_INPUT_CHARACTERS = 1024
        private val syntax = Regex("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[Ee][+-]?[0-9]+)?")
        fun parse(text: String): DecimalValue? =
            if (text.length in 1..MAX_INPUT_CHARACTERS && syntax.matches(text)) DecimalValue(text) else null

        internal fun parsePrefix(text: String): DecimalValue? {
            val match = syntax.find(text)?.takeIf { it.range.first == 0 } ?: return null
            return parse(match.value)
        }
    }
}

/** Variable identity in compiled instructions; the parser/profile defines legal BASIC names. */
@JvmInline
value class VariableId(val value: String) {
    init { require(value.isNotBlank()) }
}

data class VariableValue(val variable: VariableId, val value: DecimalValue)

class VariableSnapshot(values: List<VariableValue>, private val strings: StringVariableSnapshot = StringVariableSnapshot()) {
    val extraVariables: Int get() = strings.extraVariables
    fun holdsString(variable: VariableId): Boolean = strings.occupies(variable)
    private val data = values.associate { it.variable to it.value }
    operator fun get(variable: VariableId): DecimalValue? = data[variable]
    fun entries(): List<VariableValue> = data.entries.sortedBy { it.key.value }.map { VariableValue(it.key, it.value) }
    val size: Int get() = data.size
}

/** A and A(0) address slot zero; extended slots use stable internal identifiers. */
fun pbVariableSlot(index: Int): VariableId =
    VariableId(if (index < 26) ('A' + index).toString() else "@${index + 1}")

fun resolvePbVariable(base: VariableId, offset: DecimalValue, extras: Int,
                      arithmetic: DecimalArithmetic, span: SourceSpan): VariableId {
    val origin = base.value.first() - 'A'
    val index = arithmetic.truncateToInt(offset)?.let { origin.toLong() + it }
    if (index == null || index !in 0L until (26L + extras)) {
        throw EvaluationFailure(Diagnostic("VARIABLE_INDEX_OUT_OF_RANGE",
            "Variable index is outside allocated memory", DiagnosticKind.EXECUTION, span))
    }
    return pbVariableSlot(index.toInt())
}
