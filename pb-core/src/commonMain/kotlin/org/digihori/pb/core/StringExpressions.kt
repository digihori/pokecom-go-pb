package org.digihori.pb.core

import kotlin.jvm.JvmInline

/** Logical PB cells, independent of UTF-16 source length and cassette byte codes. */
@JvmInline
value class StringVariableId(val value: String) {
    init { require(value == "$" || Regex("[A-Z]\\$").matches(value)) }
    val capacity: Int get() = if (value == "$") 30 else 7
    val numeric: VariableId? get() = if (value == "$") null else VariableId(value.take(1))
}
data class StringVariableValue(val variable: StringVariableId, val value: LcdText)
class StringVariableSnapshot(values: List<StringVariableValue> = emptyList()) {
    private val data = values.associate { it.variable to it.value }
    operator fun get(variable: StringVariableId): LcdText = data[variable] ?: LcdText.plain("")
    fun entries(): List<StringVariableValue> = data.entries.sortedBy { it.key.value }.map { StringVariableValue(it.key, it.value) }
    fun occupies(variable: VariableId): Boolean = variable.value.length == 1 && variable.value[0] in 'A'..'Z' &&
        (data[StringVariableId(variable.value + "$")]?.length ?: 0) > 0
}
sealed interface StringExpression {
    val span: SourceSpan
    data class Literal(val value: LcdText, override val span: SourceSpan) : StringExpression
    data class Key(override val span: SourceSpan) : StringExpression
    data class Str(val argument: Expression, val functionSpan: SourceSpan, override val span: SourceSpan, val closingOmitted: Boolean = false) : StringExpression
    data class Mid(val start: Expression, val length: Expression?, val functionSpan: SourceSpan, override val span: SourceSpan, val closingOmitted: Boolean = false) : StringExpression
    data class Variable(val variable: StringVariableId, override val span: SourceSpan) : StringExpression
    data class IndexedVariable(val base: StringVariableId, val offset: Expression, override val span: SourceSpan) : StringExpression
    /** Flat source order avoids recursive chains and preserves the original operand spans. */
    class Concatenation(parts: List<StringExpression>, override val span: SourceSpan) : StringExpression {
        val parts: List<StringExpression> = parts.toList()
    }
}
class StringExpressionEvaluator(private val arithmetic: DecimalArithmetic = EvaluationArithmetic(),
    private val numeric: ((Expression) -> DecimalValue)? = null, private val keyReading: (() -> KeyReading?)? = null) {
    companion object { const val MAX_CELLS = 8192 }
    fun evaluate(expression: StringExpression, variables: StringVariableSnapshot): LcdText = when (expression) {
        is StringExpression.Literal -> expression.value
        is StringExpression.Variable -> variables[expression.variable]
        is StringExpression.IndexedVariable -> {
            val evaluate = numeric ?: throw EvaluationFailure(Diagnostic("EVALUATION_CONTEXT_REQUIRED",
                "Indexed variables require an explicit numeric context", DiagnosticKind.EXECUTION, expression.span))
            val offset = arithmetic.truncateToInt(evaluate(expression.offset))
            val base = expression.base.value.first()
            if (offset == null || offset !in ('A' - base)..('Z' - base)) {
                throw EvaluationFailure(Diagnostic("VARIABLE_INDEX_OUT_OF_RANGE",
                    "Indexed string variable must resolve to A$ through Z$", DiagnosticKind.EXECUTION, expression.offset.span))
            }
            variables[StringVariableId((base + offset).toString() + "$")]
        }
        is StringExpression.Key -> {
            val read = keyReading ?: throw EvaluationFailure(Diagnostic("KEY_CONTEXT_REQUIRED", "KEY$ requires an explicit key input context", DiagnosticKind.EXECUTION, expression.span))
            val reading = read()
            if (reading == null) LcdText.plain("") else {
                val cell = reading.textCell ?: throw EvaluationFailure(Diagnostic("KEY_TEXT_UNSUPPORTED", "This control key has no supported PB text cell", DiagnosticKind.EXECUTION, expression.span))
                LcdText(listOf(cell))
            }
        }
        is StringExpression.Str -> {
            val evaluate = numeric ?: throw EvaluationFailure(Diagnostic("EVALUATION_CONTEXT_REQUIRED", "STR$ requires an explicit numeric context", DiagnosticKind.EXECUTION, expression.functionSpan))
            val value = evaluate(expression.argument)
            try { BasicTextConversions.string(value) }
            catch (failure: NumericFailure) { throw EvaluationFailure(Diagnostic(failure.code, failure.message ?: "STR$ conversion failed", DiagnosticKind.EXECUTION, expression.functionSpan)) }
        }
        is StringExpression.Mid -> {
            val evaluate = numeric ?: throw EvaluationFailure(Diagnostic("EVALUATION_CONTEXT_REQUIRED", "MID requires an explicit numeric context", DiagnosticKind.EXECUTION, expression.functionSpan))
            val startValue = evaluate(expression.start)
            val lengthValue = expression.length?.let(evaluate)
            fun integer(value: DecimalValue, span: SourceSpan): Int? = try { arithmetic.truncateToInt(value) }
            catch (failure: NumericFailure) { throw EvaluationFailure(Diagnostic(failure.code, failure.message ?: "Invalid MID index", DiagnosticKind.EXECUTION, span)) }
            val start = integer(startValue, expression.start.span)
            val source = variables[StringVariableId("$")]
            val length = lengthValue?.let { integer(it, expression.length!!.span) }
            if (start == null || start < 1 || start > source.length ||
                (expression.length != null && (length == null || length <= 0 || length > source.length - start + 1))) LcdText.plain("")
            else {
                val count = length ?: (source.length - start + 1)
                LcdText(List(count) { source[start - 1 + it] })
            }
        }
        is StringExpression.Concatenation -> {
            val cells = mutableListOf<PbCharacter>()
            for (part in expression.parts) {
                val value = evaluate(part, variables)
                if (cells.size + value.length > MAX_CELLS) throw EvaluationFailure(Diagnostic(
                    "STRING_RESOURCE_LIMIT", "String expression exceeds the host cell limit", DiagnosticKind.EXECUTION, part.span))
                repeat(value.length) { cells += value[it] }
            }
            LcdText(cells)
        }
    }
}

/** Escaped PB text notation for debugger text; does not expose legacy font or cassette code ids. */
fun LcdText.escaped(): String = buildString {
    repeat(this@escaped.length) { index -> when (val cell = this@escaped[index]) {
        is PbCharacter.Text -> if (cell.value == '\\') append("\\\\") else append(cell.value)
        is PbCharacter.Special -> append(cell.symbol.escape)
    } }
}
