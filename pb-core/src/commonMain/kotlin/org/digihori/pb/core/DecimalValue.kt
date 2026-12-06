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
    }
}

/** Variable identity in compiled instructions; the parser/profile defines legal BASIC names. */
@JvmInline
value class VariableId(val value: String) {
    init { require(value.isNotBlank()) }
}

data class VariableValue(val variable: VariableId, val value: DecimalValue)

class VariableSnapshot(values: List<VariableValue>, private val strings: StringVariableSnapshot = StringVariableSnapshot()) {
    fun holdsString(variable: VariableId): Boolean = strings.occupies(variable)
    private val data = values.associate { it.variable to it.value }
    operator fun get(variable: VariableId): DecimalValue? = data[variable]
    fun entries(): List<VariableValue> = data.entries.sortedBy { it.key.value }.map { VariableValue(it.key, it.value) }
    val size: Int get() = data.size
}
