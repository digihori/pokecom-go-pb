package org.digihori.pb.session

import org.digihori.pb.core.*

/** Estimated BASIC timings. The 8 ms base and arithmetic costs approximate the
 * measured PB-100 loop A=A+1/A*A:GOTO (about 49 ms per iteration).
 * Transcendental costs are provisional and apply to each function in a nested expression.
 */
object PbExecutionTiming {
    const val NORMAL_PERCENT = 100
    val speedOptions = listOf(80, 90, NORMAL_PERCENT, 110, 120)

    internal fun delayMillis(instruction: Instruction, percent: Int): Long =
        ((8L + extra(instruction)) * 100 + percent / 2) / percent

    private fun extra(instruction: Instruction): Int = when (instruction) {
        is Instruction.AssignExpression -> extra(instruction.expression) + extra(instruction.offset)
        is Instruction.AssignString -> extra(instruction.expression) + extra(instruction.offset)
        is Instruction.PrintExpression -> extra(instruction.position) + extra(instruction.expression)
        is Instruction.PrintString -> extra(instruction.position) + extra(instruction.expression)
        is Instruction.PrintSequence -> instruction.values.sumOf { extra(it) }
        is Instruction.IfCondition -> extra(instruction.condition)
        is Instruction.Jump -> extra(instruction.target)
        is Instruction.SelectJump -> extra(instruction.selector)
        is Instruction.Beep -> extra(instruction.value)
        is Instruction.For -> extra(instruction.initial) + extra(instruction.limit) + extra(instruction.increment)
        is Instruction.Input -> extra(instruction.offset)
        is Instruction.InputString -> extra(instruction.offset)
        is Instruction.Mode -> extra(instruction.value)
        is Instruction.DefineMemory -> extra(instruction.count)
        else -> 0
    }

    private fun extra(expression: Expression?): Int = when (expression) {
        is Expression.Binary -> (if (expression.operator == ArithmeticOperator.POWER) 100 else 11) +
            extra(expression.left) + extra(expression.right)
        is Expression.Function -> when (expression.function) {
            NumericFunction.ABS, NumericFunction.SGN, NumericFunction.INT, NumericFunction.FRAC -> 11
            NumericFunction.SIN, NumericFunction.TAN, NumericFunction.COS -> 50
            else -> 100
        } + extra(expression.argument)
        is Expression.Comparison -> 11 + extra(expression.left) + extra(expression.right)
        is Expression.StringComparison -> extra(expression.left) + extra(expression.right)
        is Expression.Round -> 11 + extra(expression.value) + extra(expression.position)
        is Expression.StringValue -> extra(expression.argument)
        is Expression.StringLength -> extra(expression.argument)
        is Expression.Parenthesized -> extra(expression.operand)
        is Expression.Unary -> extra(expression.operand)
        is Expression.Variable -> extra(expression.offset)
        else -> 0
    }

    private fun extra(expression: StringExpression): Int = when (expression) {
        is StringExpression.Str -> extra(expression.argument)
        is StringExpression.Mid -> extra(expression.start) + extra(expression.length)
        is StringExpression.IndexedVariable -> extra(expression.offset)
        is StringExpression.Concatenation -> expression.parts.sumOf { extra(it) }
        else -> 0
    }
}
