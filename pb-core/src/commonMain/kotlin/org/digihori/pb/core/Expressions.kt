package org.digihori.pb.core

enum class ArithmeticOperator { ADD, SUBTRACT, MULTIPLY, DIVIDE, POWER }
enum class NumericFunction { ABS, SGN, INT, FRAC, SQR, LOG, LN, EXP, SIN, COS, TAN, ASN, ACS, ATN }
enum class AngleUnit { DEG, RAD, GRAD }
enum class ComparisonOperator { LESS, LESS_EQUAL, EQUAL, NOT_EQUAL, GREATER_EQUAL, GREATER }

sealed interface Expression {
    val span: SourceSpan
    data class Parenthesized(val operand: Expression, override val span: SourceSpan, val closingOmitted: Boolean = false) : Expression
    data class Function(val function: NumericFunction, val argument: Expression, val functionSpan: SourceSpan, override val span: SourceSpan) : Expression
    data class StringValue(val argument: StringExpression, val functionSpan: SourceSpan, override val span: SourceSpan) : Expression
    data class StringLength(val argument: StringExpression, val functionSpan: SourceSpan, override val span: SourceSpan) : Expression
    data class Constant(val constant: NumericConstant, override val span: SourceSpan) : Expression
    data class Key(override val span: SourceSpan) : Expression
    data class Random(override val span: SourceSpan) : Expression
    data class Round(val value: Expression, val position: Expression, val functionSpan: SourceSpan,
        override val span: SourceSpan, val closingOmitted: Boolean = false) : Expression
    data class Number(val value: DecimalValue, override val span: SourceSpan) : Expression
    data class Variable(val variable: VariableId, override val span: SourceSpan, val offset: Expression? = null) : Expression
    data class Unary(val negative: Boolean, val operand: Expression, override val span: SourceSpan) : Expression
    data class StringComparison(val operator: ComparisonOperator, val left: StringExpression, val right: StringExpression,
        val operatorSpan: SourceSpan, override val span: SourceSpan) : Expression
    data class Comparison(val operator: ComparisonOperator, val left: Expression, val right: Expression,
        val operatorSpan: SourceSpan, override val span: SourceSpan) : Expression
    data class Binary(val operator: ArithmeticOperator, val left: Expression, val right: Expression,
        val operatorSpan: SourceSpan, override val span: SourceSpan) : Expression
}

/** Host-evaluation policy, not a confirmed PB rounding or range policy. */
interface DecimalArithmetic {
    val policyId: String
    fun validate(value: DecimalValue): DecimalValue
    fun calculate(operator: ArithmeticOperator, left: DecimalValue, right: DecimalValue): DecimalValue
    fun function(function: NumericFunction, value: DecimalValue, angle: AngleUnit = AngleUnit.DEG): DecimalValue
    fun constant(constant: NumericConstant): DecimalValue
    fun round(value: DecimalValue, position: DecimalValue): DecimalValue
    fun negate(value: DecimalValue): DecimalValue
    fun compare(left: DecimalValue, right: DecimalValue): Int
    /** Truncate toward zero; null if the resulting integer cannot fit in Int. */
    fun truncateToInt(value: DecimalValue): Int?
}

class NumericFailure(val code: String, message: String) : IllegalArgumentException(message)
class EvaluationFailure(val diagnostic: Diagnostic) : IllegalArgumentException(diagnostic.message)

class ExpressionEvaluator(private val arithmetic: DecimalArithmetic = EvaluationArithmetic(), private val random: (() -> DecimalValue)? = null, private val keyReading: (() -> KeyReading?)? = null) {
    private fun comparisonValue(operator: ComparisonOperator, comparison: Int): DecimalValue {
        val matches = when (operator) {
            ComparisonOperator.LESS -> comparison < 0
            ComparisonOperator.LESS_EQUAL -> comparison <= 0
            ComparisonOperator.EQUAL -> comparison == 0
            ComparisonOperator.NOT_EQUAL -> comparison != 0
            ComparisonOperator.GREATER_EQUAL -> comparison >= 0
            ComparisonOperator.GREATER -> comparison > 0
        }
        return DecimalValue.parse(if (matches) "1" else "0")!!
    }

    fun evaluateString(expression: StringExpression, variables: VariableSnapshot,
        strings: StringVariableSnapshot, angle: AngleUnit = AngleUnit.DEG): LcdText =
        StringExpressionEvaluator(arithmetic, { evaluate(it, variables, angle, strings) }, keyReading).evaluate(expression, strings)

    fun evaluate(expression: Expression, variables: VariableSnapshot, angle: AngleUnit = AngleUnit.DEG, strings: StringVariableSnapshot = StringVariableSnapshot()): DecimalValue {
        fun numeric(span: SourceSpan, action: () -> DecimalValue): DecimalValue = try { action() }
        catch (failure: NumericFailure) {
            throw EvaluationFailure(Diagnostic(failure.code, failure.message ?: "Numeric error", DiagnosticKind.EXECUTION, span))
        }
        return when (expression) {
            is Expression.Parenthesized -> evaluate(expression.operand, variables, angle, strings)
            is Expression.Function -> {
                val argument = evaluate(expression.argument, variables, angle, strings)
                numeric(expression.functionSpan) { arithmetic.function(expression.function, argument, angle) }
            }
            is Expression.StringValue -> {
                val text = evaluateString(expression.argument, variables, strings, angle)
                numeric(expression.functionSpan) { arithmetic.validate(BasicTextConversions.value(text)) }
            }
            is Expression.StringLength -> DecimalValue.parse(evaluateString(expression.argument, variables, strings, angle).length.toString())!!
            is Expression.Constant -> numeric(expression.span) { arithmetic.constant(expression.constant) }
            is Expression.Key -> numeric(expression.span) {
                val read = keyReading ?: throw NumericFailure("KEY_CONTEXT_REQUIRED", "KEY requires an explicit key input context")
                DecimalValue.parse((read()?.numericCode ?: 0).toString())!!
            }
            is Expression.Random -> numeric(expression.span) {
                random?.invoke() ?: throw NumericFailure("RANDOM_CONTEXT_REQUIRED", "RAN# requires an explicit execution random source")
            }
            is Expression.Round -> {
                val value = evaluate(expression.value, variables, angle, strings)
                val position = evaluate(expression.position, variables, angle, strings)
                numeric(expression.position.span) { arithmetic.round(value, position) }
            }
            is Expression.Number -> numeric(expression.span) { arithmetic.validate(expression.value) }
            is Expression.Variable -> {
                val slot = expression.offset?.let {
                    resolvePbVariable(expression.variable, evaluate(it, variables, angle, strings), variables.extraVariables, arithmetic, it.span)
                } ?: expression.variable
                if (variables.holdsString(slot)) throw EvaluationFailure(Diagnostic("VARIABLE_TYPE", "Numeric variable contains a string", DiagnosticKind.EXECUTION, expression.span))
                variables[slot] ?: throw EvaluationFailure(
                    Diagnostic("UNDEFINED_VARIABLE", "No value is available for ${slot.value}", DiagnosticKind.EXECUTION, expression.span))
            }
            is Expression.Unary -> {
                val value = evaluate(expression.operand, variables, angle, strings)
                numeric(expression.span) { if (expression.negative) arithmetic.negate(value) else arithmetic.validate(value) }
            }
            is Expression.StringComparison -> {
                val left = evaluateString(expression.left, variables, strings, angle)
                val right = evaluateString(expression.right, variables, strings, angle)
                val comparison = try { Pb100CharacterOrder.compare(left, right) }
                catch (failure: CharacterOrderFailure) { throw EvaluationFailure(Diagnostic("STRING_COLLATION_UNMAPPED",
                    failure.message ?: "Unmapped PB character", DiagnosticKind.EXECUTION, expression.operatorSpan)) }
                comparisonValue(expression.operator, comparison)
            }
            is Expression.Comparison -> {
                val left = evaluate(expression.left, variables, angle, strings)
                val right = evaluate(expression.right, variables, angle, strings)
                numeric(expression.operatorSpan) {
                    comparisonValue(expression.operator, arithmetic.compare(left, right))
                }
            }
            is Expression.Binary -> {
                val left = evaluate(expression.left, variables, angle, strings)
                val right = evaluate(expression.right, variables, angle, strings)
                numeric(expression.operatorSpan) { arithmetic.calculate(expression.operator, left, right) }
            }
        }
    }
}
