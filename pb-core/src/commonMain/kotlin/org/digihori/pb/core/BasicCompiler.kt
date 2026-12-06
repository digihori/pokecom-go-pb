package org.digihori.pb.core

data class CompilationResult(val program: CompiledProgram?, val diagnostics: List<Diagnostic>)
data class ExpressionCompilation(val expression: Expression?, val diagnostics: List<Diagnostic>)

private class SyntaxFailure(val diagnostic: Diagnostic) : IllegalArgumentException(diagnostic.message)

/** Current PB subset: numbered lines, arithmetic/comparisons, conditional branches, subroutines, PRINT/INPUT.
 * Original text is never rewritten. Unsupported syntax fails rather than being skipped.
 */
object BasicCompiler {
    const val MAX_SOURCE_CHARACTERS = 1_048_576
    fun compile(document: SourceDocument, page: Int = 0): CompilationResult {
        if (document.text.length > MAX_SOURCE_CHARACTERS) return CompilationResult(null, listOf(
            Diagnostic("SOURCE_RESOURCE_LIMIT", "Source exceeds the current host limit", DiagnosticKind.SYNTAX)))
        val errors = mutableListOf<Diagnostic>()
        val rows = mutableListOf<Pair<Int, List<SourceSpan>>>()
        val seen = mutableSetOf<Int>()
        document.lineSpans().forEachIndexed { physicalIndex, physicalLine ->
            val base = physicalLine.start
            val line = document.slice(physicalLine)
            val beginning = if (physicalIndex == 0 && line.startsWith('\uFEFF')) 1 else 0
            val effective = line.substring(beginning)
            if (effective.isNotBlank()) {
                try {
                    val match = Regex("^[ \\t]*([0-9]+)[ \\t]*(.*)$").matchEntire(effective)
                        ?: fail(document.span(base + beginning, base + line.length), "LINE_NUMBER_REQUIRED", "A BASIC line number is required")
                    val number = match.groupValues[1].toIntOrNull()
                    if (number == null || number !in 1..9999) fail(document.span(base + beginning, base + line.length), "INVALID_LINE_NUMBER", "Line number must be 1..9999")
                    if (!seen.add(number)) fail(document.span(base + beginning, base + line.length), "DUPLICATE_LINE", "Duplicate BASIC line $number")
                    val body = match.groups[2]!!
                    val spans = splitStatements(document, base + beginning + body.range.first, body.value)
                    rows += number to spans
                } catch (failure: SyntaxFailure) { errors += failure.diagnostic }
            }
        }
        if (rows.sumOf { it.second.size } > 100_000) return CompilationResult(null, listOf(
            Diagnostic("SOURCE_RESOURCE_LIMIT", "Too many statements for the current host limit", DiagnosticKind.SYNTAX)))
        val code = mutableListOf<LocatedInstruction>()
        for ((number, spans) in rows.sortedBy { it.first }) {
            val expanded = mutableListOf<Pair<SourceSpan, Instruction>>()
            for (span in spans) {
                try { expand(document, span, expanded, 0) }
                catch (failure: SyntaxFailure) { errors += failure.diagnostic }
            }
            expanded.forEachIndexed { ordinal, (span, instruction) ->
                code += LocatedInstruction(InstructionLocation(code.size, span, page, number, ordinal), instruction)
            }
        }
        if (code.size > 100_000) return CompilationResult(null, listOf(
            Diagnostic("SOURCE_RESOURCE_LIMIT", "Too many expanded instructions for the current host limit", DiagnosticKind.SYNTAX)))
        if (errors.isNotEmpty()) return CompilationResult(null, errors.toList())
        if (code.isEmpty()) return CompilationResult(null, listOf(Diagnostic("EMPTY_PROGRAM", "No program lines were found", DiagnosticKind.SYNTAX)))
        val defaults = ('A'..'Z').map { VariableValue(VariableId(it.toString()), DecimalValue.parse("0")!!) }
        return CompilationResult(CompiledProgram(document, code, defaults), emptyList())
    }

    private fun splitStatements(document: SourceDocument, offset: Int, body: String): List<SourceSpan> {
        val result = mutableListOf<SourceSpan>(); var quoted = false; var start = 0
        fun part(end: Int) {
            val content = body.substring(start, end)
            val left = content.indexOfFirst { !it.isWhitespace() }
            if (left < 0) fail(document.span(offset + start, offset + end), "EMPTY_STATEMENT", "Empty statement")
            val right = content.indexOfLast { !it.isWhitespace() } + 1
            result += document.span(offset + start + left, offset + start + right)
        }
        body.forEachIndexed { index, char ->
            if (char == '"') quoted = !quoted
            if (char == ':' && !quoted) { part(index); start = index + 1 }
        }
        if (quoted) fail(document.span(offset + start, offset + body.length), "UNCLOSED_STRING", "Closing quote is required")
        part(body.length)
        return result
    }

    // A conditional and its consequent are distinct step locations, both mapped to original text.
    private fun expand(document: SourceDocument, span: SourceSpan, output: MutableList<Pair<SourceSpan, Instruction>>, depth: Int) {
        if (depth > 32) fail(span, "STATEMENT_RESOURCE_LIMIT", "Conditional nesting exceeds the current host limit")
        val text = document.slice(span)
        if (text.startsWith("INPUT")) {
            val destinations = Regex("^INPUT[ \t]*((?:[A-Z]\\$?|\\$)(?:[ \t]*,[ \t]*(?:[A-Z]\\$?|\\$))*)$")
                .matchEntire(text)?.groups?.get(1)
                ?: fail(span, "INVALID_INPUT_TARGET", "INPUT requires a comma-separated list of variables")
            Regex("[A-Z]\\$?|\\$").findAll(destinations.value).forEachIndexed { index, match ->
                val target = match.value
                val start = if (index == 0) span.start else span.start + destinations.range.first + match.range.first
                val end = span.start + destinations.range.first + match.range.last + 1
                val instruction = if (target.endsWith('$')) Instruction.InputString(StringVariableId(target))
                    else Instruction.Input(VariableId(target))
                output += document.span(start, end) to instruction
            }
            return
        }
        if (!text.startsWith("IF")) { output += span to statement(document, span); return }
        val separator = controlSeparator(text, 2, listOf("THEN", ";"))
            ?: fail(span, "MISSING_IF_SEPARATOR", "IF requires THEN or semicolon")
        val condition = ExpressionParser(document, trimmed(document, span.start + 2, span.start + separator.first), allowOmittedClose = separator.second == ";").parse()
        val header = document.span(span.start, span.start + separator.first + separator.second.length)
        output += header to Instruction.IfCondition(condition)
        val body = trimmed(document, header.endExclusive, span.endExclusive)
        val tail = document.slice(body)
        if (tail.isEmpty()) fail(body, "MISSING_IF_BODY", "IF requires a consequent")
        // Old THEN accepts a numeric-leading expression or a standalone variable as an implicit GOTO.
        // More complex variable-leading forms remain unsupported.
        if (separator.second == "THEN" && (tail.first().isDigit() || tail.first() == '.' || Regex("[A-Z]").matches(tail))) {
            output += body to Instruction.Jump(ExpressionParser(document, body).parse(), subroutine = false)
        } else expand(document, body, output, depth + 1)
    }

    private fun controlSeparator(text: String, from: Int, keywords: List<String>): Pair<Int, String>? {
        var quoted = false
        for (index in from until text.length) {
            if (text[index] == '"') quoted = !quoted
            if (!quoted) for (keyword in keywords) if (text.startsWith(keyword, index)) return index to keyword
        }
        return null
    }

    private fun trimmed(document: SourceDocument, start: Int, end: Int): SourceSpan {
        var left = start; var right = end
        while (left < right && document.text[left].isWhitespace()) left++
        while (right > left && document.text[right - 1].isWhitespace()) right--
        return document.span(left, right)
    }

    private fun statement(document: SourceDocument, span: SourceSpan): Instruction {
        val text = document.slice(span)
        Regex("^([A-Z]\\$|\\$)[ \\t]*=(.*)$").matchEntire(text)?.let { match ->
            val expr = match.groups[2]!!
            return Instruction.AssignString(StringVariableId(match.groupValues[1]), stringExpression(document,
                document.span(span.start + expr.range.first, span.endExclusive)))
        }
        Regex("^([A-Z])[ \\t]*=(.*)$").matchEntire(text)?.let { match ->
            val expr = match.groups[2]!!
            return Instruction.AssignExpression(VariableId(match.groupValues[1]), ExpressionParser(document,
                document.span(span.start + expr.range.first, span.endExclusive)).parse())
        }
        if (text.startsWith("PRINT")) {
            val tail = text.substring(5)
            val left = tail.indexOfFirst { !it.isWhitespace() }
            if (left < 0) return Instruction.ClearDisplay
            val continuous = tail.endsWith(';')
            val stop = if (continuous) span.endExclusive - 1 else span.endExclusive
            val valueSpan = trimmed(document, span.start + 5 + left, stop)
            val values = mutableListOf<Instruction.PrintValue>()
            val valueText = document.slice(valueSpan)
            var start = 0
            var position: Expression? = null
            while (true) {
                val separator = controlSeparator(valueText, start, listOf(";"))?.first
                val item = trimmed(document, valueSpan.start + start, valueSpan.start + (separator ?: valueText.length))
                val itemText = document.slice(item)
                if (itemText.isEmpty()) fail(item, "MISSING_PRINT_VALUE", "PRINT requires a value")
                if (itemText.startsWith("CSR")) {
                    if (separator == null || position != null) fail(item, "CSR_SEPARATOR_REQUIRED", "PRINT CSR requires a semicolon and a value")
                    position = ExpressionParser(document, trimmed(document, item.start + 3, item.endExclusive)).parse()
                } else {
                    values += printValue(document, item, continuous, position)
                    position = null
                }
                if (separator == null) break
                start = separator + 1
            }
            return if (values.size == 1) values.single() else Instruction.PrintSequence(values, continuous)
        }
        if (text == "VAC") return Instruction.ClearVariables
        for ((keyword, subroutine) in listOf("GOTO" to false, "GOSUB" to true)) {
            if (text.startsWith(keyword)) {
                val target = trimmed(document, span.start + keyword.length, span.endExclusive)
                val bank = document.slice(target).startsWith('#')
                val expression = if (bank) trimmed(document, target.start + 1, target.endExclusive) else target
                return Instruction.Jump(ExpressionParser(document, expression).parse(), subroutine, bank)
            }
        }
        if (text.startsWith("FOR")) {
            val header = Regex("^FOR[ \\t]*([A-Z])[ \\t]*=").find(text)
                ?: fail(span, "INVALID_FOR", "FOR requires variable=initial TO limit [STEP increment]")
            val body = header.range.last + 1
            val to = controlSeparator(text, body, listOf("TO"))
                ?: fail(span, "INVALID_FOR", "FOR requires TO")
            val step = controlSeparator(text, to.first + 2, listOf("STEP"))
            fun expression(start: Int, end: Int, omitted: Boolean): Expression = ExpressionParser(document,
                trimmed(document, span.start + start, span.start + end), allowOmittedClose = omitted).parse()
            return Instruction.For(VariableId(header.groupValues[1]), expression(body, to.first, false),
                expression(to.first + 2, step?.first ?: text.length, step == null),
                step?.let { expression(it.first + 4, text.length, true) })
        }
        Regex("^NEXT[ \\t]*([A-Z])$").matchEntire(text)?.let { return Instruction.Next(VariableId(it.groupValues[1])) }
        if (text.startsWith("MODE")) return Instruction.Mode(ExpressionParser(document,
            trimmed(document, span.start + 4, span.endExclusive)).parseSignedAtom())
        if (text == "RETURN") return Instruction.Return
        if (text == "END") return Instruction.End
        if (text == "STOP") return Instruction.Stop
        fail(span, "UNSUPPORTED_STATEMENT", "Statement is not supported in the current BASIC subset")
    }

    private fun printValue(document: SourceDocument, span: SourceSpan, continuous: Boolean, position: Expression?): Instruction.PrintValue {
        val text = document.slice(span)
        if (text.startsWith('"') || text.startsWith('$') || Regex("^[A-Z]\\$.*").matches(text) ||
            text.startsWith("MID") || text.startsWith("STR$") || text.startsWith("KEY$")) {
            return ExpressionParser(document, span, stringRoot = true).parseStringOutput(continuous, position)
        }
        return Instruction.PrintExpression(ExpressionParser(document, span).parse(), continuous, position)
    }

    private fun stringExpression(document: SourceDocument, span: SourceSpan): StringExpression =
        ExpressionParser(document, span, stringRoot = true).parseString()

}

/** Same parser can be called by a future direct-command interface. */
object BasicExpressions {
    fun compile(document: SourceDocument, span: SourceSpan = document.span(0, document.text.length)): ExpressionCompilation = try {
        ExpressionCompilation(ExpressionParser(document, span).parse(), emptyList())
    } catch (failure: SyntaxFailure) { ExpressionCompilation(null, listOf(failure.diagnostic)) }
}

private fun fail(span: SourceSpan, code: String, message: String): Nothing =
    throw SyntaxFailure(Diagnostic(code, message, DiagnosticKind.SYNTAX, span))

private class ExpressionParser(val document: SourceDocument, val range: SourceSpan, private val allowOmittedClose: Boolean = true, private val stringRoot: Boolean = false) {
    private val text = document.slice(range)
    private val resourceCode = if (stringRoot) "STRING_RESOURCE_LIMIT" else "EXPRESSION_RESOURCE_LIMIT"
    private data class Token(val text: String, val start: Int, val end: Int)
    private val comparisons = mapOf("<=" to ComparisonOperator.LESS_EQUAL, ">=" to ComparisonOperator.GREATER_EQUAL,
        "<>" to ComparisonOperator.NOT_EQUAL, "!=" to ComparisonOperator.NOT_EQUAL, PbSymbol.LESS_EQUAL.escape to ComparisonOperator.LESS_EQUAL, PbSymbol.GREATER_EQUAL.escape to ComparisonOperator.GREATER_EQUAL,
        PbSymbol.NOT_EQUAL.escape to ComparisonOperator.NOT_EQUAL, "≤" to ComparisonOperator.LESS_EQUAL, "≥" to ComparisonOperator.GREATER_EQUAL,
        "≠" to ComparisonOperator.NOT_EQUAL, "<" to ComparisonOperator.LESS, ">" to ComparisonOperator.GREATER, "=" to ComparisonOperator.EQUAL)
    private val tokens = mutableListOf<Token>()
    private var at = 0
    private var depth = 0
    private var atomVisits = 0
    private var closeAtMidSeparator = false
    private fun span(token: Token) = document.span(range.start + token.start, range.start + token.end)
    init {
        if (text.length > 8192) fail(range, resourceCode, "Expression exceeds the current host limit")
        val number = Regex("(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:(?:[Ee][+-]?|\\\\EX|\\\\EM)[0-9]+)?")
        var index = 0
        while (index < text.length) {
            if (text[index].isWhitespace()) { index++; continue }
            if (tokens.size >= 256) fail(range, resourceCode, "Too many expression tokens for the current host limit")
            val match = number.matchAt(text, index)
            val comparison = comparisons.keys.firstOrNull { text.startsWith(it, index) }
            val power = listOf(PbSymbol.UP_ARROW.escape, "↑", "^").firstOrNull { text.startsWith(it, index) }
            val function = NumericFunction.entries.firstOrNull { text.startsWith(it.name, index) }
            val special = listOf("KEY$", "KEY", "STR$", "MID$", "MID", "LEN", "VAL", PbSymbol.PI.escape, "RAN#", "RND", "PI", "π").firstOrNull { text.startsWith(it, index) }
            if (text[index] == '"') {
                val closing = text.indexOf('"', index + 1)
                if (closing < 0) fail(document.span(range.start + index, range.endExclusive), "UNCLOSED_STRING", "Closing quote is required")
                tokens += Token(text.substring(index, closing + 1), index, closing + 1); index = closing + 1
            } else if (text[index] == '$' || (text[index] in 'A'..'Z' && text.getOrNull(index + 1) == '$')) {
                val end = index + if (text[index] == '$') 1 else 2
                tokens += Token(text.substring(index, end), index, end); index = end
            } else if (comparison != null) {
                tokens += Token(comparison, index, index + comparison.length); index += comparison.length
            } else if (power != null) {
                tokens += Token("^", index, index + power.length); index += power.length
            } else if (special != null) {
                tokens += Token(if (special == PbSymbol.PI.escape || special == "π") "PI" else special, index, index + special.length)
                index += special.length
            } else if (function != null) {
                tokens += Token(function.name, index, index + function.name.length); index += function.name.length
            } else if (match != null) {
                tokens += Token(match.value, index, match.range.last + 1); index = match.range.last + 1
            } else if (text[index] in 'A'..'Z' || text[index] in "+-*/(),") {
                tokens += Token(text[index].toString(), index, index + 1); index++
            } else if (text[index] == '\\') {
                val escape = PbTextCodec.escapeAt(text, index)
                val end = minOf(index + (escape?.length ?: 3), text.length)
                val location = document.span(range.start + index, range.start + end)
                if (escape == null) fail(location, "INVALID_ESCAPE", "Unknown or incomplete PB escape")
                fail(location, "ESCAPE_IN_EXPRESSION", "PB escape cannot be used at this position in an expression")
            } else fail(document.span(range.start + index, range.start + index + 1), "UNSUPPORTED_EXPRESSION", "Unsupported expression character")
        }
    }
    fun parseSignedAtom(): Expression {
        val expression = atom()
        if (at != tokens.size) fail(span(tokens[at]), "UNEXPECTED_TOKEN", "MODE requires a signed value or parenthesized expression")
        return expression
    }
    fun parse(): Expression {
        val expression = comparison()
        if (at != tokens.size) fail(span(tokens[at]), "UNEXPECTED_TOKEN", "Unexpected expression token")
        return expression
    }
    fun parseString(): StringExpression {
        val expression = stringSum()
        if (at != tokens.size) fail(span(tokens[at]), "INVALID_STRING_OPERATOR", "Unexpected string expression token")
        return expression
    }
    fun parseStringOutput(continuous: Boolean, position: Expression?): Instruction.PrintValue {
        val left = stringSum()
        val instruction = if (comparisons.containsKey(peek())) Instruction.PrintExpression(stringComparison(left), continuous, position)
            else Instruction.PrintString(left, continuous, position)
        if (at != tokens.size) fail(span(tokens[at]), "UNEXPECTED_TOKEN", "Unexpected output token")
        return instruction
    }
    private fun startsString(): Boolean = peek()?.let { it.startsWith('"') || it == "$" ||
        Regex("[A-Z]\\$").matches(it) || it == "MID" || it == "MID$" || it == "STR$" || it == "KEY$" } == true
    private fun stringComparison(left: StringExpression): Expression {
        val operator = tokens.getOrNull(at)
            ?: fail(left.span, "STRING_COMPARISON_REQUIRED", "A numeric condition requires an explicit string comparison")
        val kind = comparisons[operator.text]
            ?: fail(span(operator), "STRING_COMPARISON_REQUIRED", "A numeric condition requires an explicit string comparison")
        at++
        if (!startsString()) fail(span(operator), "MIXED_COMPARISON_TYPES", "Both operands of a string comparison must be strings")
        val right = stringSum()
        return Expression.StringComparison(kind, left, right, span(operator), document.span(left.span.start, right.span.endExclusive))
    }
    private fun stringSum(): StringExpression {
        val parts = mutableListOf(stringAtom())
        while (peek() == "+") { at++; parts += stringAtom() }
        return if (parts.size == 1) parts.single() else StringExpression.Concatenation(parts,
            document.span(parts.first().span.start, parts.last().span.endExclusive))
    }
    private fun stringAtom(): StringExpression {
        if (++atomVisits > 4096 || ++depth > 32) fail(range, resourceCode, "String/numeric expression nesting or work exceeds the host bound")
        try {
            val token = tokens.getOrNull(at++) ?: fail(document.span(range.endExclusive, range.endExclusive), "MISSING_STRING_VALUE", "A string value is required")
            return when {
                token.text.startsWith('"') -> {
                    val decoded = PbTextCodec.decodeEscaped(token.text.substring(1, token.text.lastIndex))
                    val value = when (decoded) {
                        is PbTextDecoding.Value -> decoded.text
                        is PbTextDecoding.Invalid -> fail(document.span(range.start + token.start + 1 + decoded.start,
                            range.start + token.start + 1 + decoded.endExclusive), decoded.code, decoded.message)
                    }
                    StringExpression.Literal(value, span(token))
                }
                token.text == "$" || Regex("[A-Z]\\$").matches(token.text) -> {
                    val variable = StringVariableId(token.text)
                    if (token.text == "$" || peek() != "(") StringExpression.Variable(variable, span(token))
                    else {
                        at++
                        val offset = sum()
                        val close = tokens.getOrNull(at)
                        if (close?.text != ")") fail(offset.span, "MISSING_CLOSE_PAREN", "Close the variable index with a parenthesis")
                        at++
                        StringExpression.IndexedVariable(variable, offset, document.span(range.start + token.start, range.start + close.end))
                    }
                }
                token.text == "KEY" || token.text == "KEY$" -> StringExpression.Key(span(token))
                token.text == "STR$" -> {
                    if (peek() != "(") fail(span(token), "STR_OPEN_REQUIRED", "STR$ requires an opening parenthesis")
                    at++
                    val first = peek()
                    if (first == null || first in listOf("+", "-", "(", ")", ",") || startsString())
                        fail(tokens.getOrNull(at)?.let(::span) ?: span(token), "STR_ARGUMENT_START", "STR$ requires a number, numeric variable or function first")
                    val argument = sum()
                    val end: Int; val omitted: Boolean
                    if (peek() == ")") { end = range.start + tokens[at++].end; omitted = false }
                    else if (at == tokens.size && allowOmittedClose) { end = range.endExclusive; omitted = true }
                    else fail(tokens.getOrNull(at)?.let(::span) ?: span(token), "MISSING_CLOSE_PAREN", "Close STR$ at this boundary")
                    StringExpression.Str(argument, span(token), document.span(range.start + token.start, end), omitted)
                }
                token.text == "MID" || token.text == "MID$" -> {
                    if (peek() != "(") fail(span(token), "MID_OPEN_REQUIRED", "MID requires an opening parenthesis")
                    at++
                    val previousBoundary = closeAtMidSeparator
                    closeAtMidSeparator = true
                    val start = try { sum() } finally { closeAtMidSeparator = previousBoundary }
                    val length = if (peek() == ",") { at++; sum() } else null
                    val end: Int; val omitted: Boolean
                    if (peek() == ")") { end = range.start + tokens[at++].end; omitted = false }
                    else if (at == tokens.size && allowOmittedClose) { end = range.endExclusive; omitted = true }
                    else fail(tokens.getOrNull(at)?.let(::span) ?: span(token), "MISSING_CLOSE_PAREN", "Close MID at this boundary")
                    StringExpression.Mid(start, length, span(token), document.span(range.start + token.start, end), omitted)
                }
                else -> fail(span(token), "STRING_VALUE_REQUIRED", "Expected a quoted string, string variable or MID")
            }
        } finally { depth-- }
    }
    private fun stringNumericFunction(token: Token): Expression {
        val name = token.text
        if (peek() != "(") fail(span(token), "${name}_OPEN_REQUIRED", "$name requires an opening parenthesis")
        at++
        // Legacy LEN/VAL accept a single literal, or a variable-leading string expression.
        val first = peek() ?: fail(span(token), "MISSING_STRING_VALUE", "$name requires a string argument")
        val argument = when {
            first.startsWith('"') -> stringAtom()
            first == "$" || Regex("[A-Z]\\$").matches(first) -> stringSum()
            else -> fail(tokens.getOrNull(at)?.let(::span) ?: span(token), "${name}_STRING_ARGUMENT", "$name requires a literal or variable-leading string expression")
        }
        if (peek() != ")") fail(tokens.getOrNull(at)?.let(::span) ?: document.span(range.endExclusive, range.endExclusive),
            "${name}_CLOSE_REQUIRED", "$name requires an explicit closing parenthesis")
        val end = range.start + tokens[at++].end
        return if (name == "LEN") Expression.StringLength(argument, span(token), document.span(range.start + token.start, end))
        else Expression.StringValue(argument, span(token), document.span(range.start + token.start, end))
    }
    private fun peek() = tokens.getOrNull(at)?.text
    private fun comparison(): Expression {
        if (startsString()) return stringComparison(stringSum())
        val left = sum()
        val operator = tokens.getOrNull(at) ?: return left
        val kind = comparisons[operator.text] ?: return left
        at++
        if (startsString()) fail(span(operator), "MIXED_COMPARISON_TYPES", "Both operands of a comparison must have the same type")
        val right = sum()
        return Expression.Comparison(kind, left, right, span(operator), document.span(left.span.start, right.span.endExclusive))
    }
    private fun sum(): Expression {
        var left = product()
        while (peek() == "+" || peek() == "-") {
            val operator = tokens[at++]; val right = product()
            left = Expression.Binary(if (operator.text == "+") ArithmeticOperator.ADD else ArithmeticOperator.SUBTRACT,
                left, right, span(operator), document.span(left.span.start, right.span.endExclusive))
        }
        return left
    }
    private fun product(): Expression {
        var left = power()
        while (peek() == "*" || peek() == "/") {
            val operator = tokens[at++]; val right = power()
            left = Expression.Binary(if (operator.text == "*") ArithmeticOperator.MULTIPLY else ArithmeticOperator.DIVIDE,
                left, right, span(operator), document.span(left.span.start, right.span.endExclusive))
        }
        return left
    }
    private fun power(): Expression {
        var left = atom()
        while (peek() == "^") {
            val operator = tokens[at++]; val right = atom()
            left = Expression.Binary(ArithmeticOperator.POWER, left, right, span(operator), document.span(left.span.start, right.span.endExclusive))
        }
        return left
    }
    private fun rounding(token: Token): Expression {
        if (peek() != "(") return roundingForm(token, false)
        val beginning = at
        try { return roundingForm(token, true) }
        catch (callFailure: SyntaxFailure) {
            if (callFailure.diagnostic.code == resourceCode) throw callFailure
            at = beginning
            try { return roundingForm(token, false) }
            catch (bareFailure: SyntaxFailure) {
                if (bareFailure.diagnostic.code == resourceCode) throw bareFailure
                throw callFailure
            }
        }
    }
    private fun roundingForm(token: Token, call: Boolean): Expression {
        if (call) at++
        val value = if (call) sum() else atom()
        if (peek() != ",") fail(tokens.getOrNull(at)?.let(::span) ?: document.span(range.endExclusive, range.endExclusive),
            "RND_COMMA_REQUIRED", "RND requires two arguments separated by a comma")
        at++
        val position = atom()
        var end = position.span.endExclusive
        var omitted = false
        if (call) {
            if (peek() == ")") end = range.start + tokens[at++].end
            else if (at == tokens.size && allowOmittedClose) { end = range.endExclusive; omitted = true }
            else fail(tokens.getOrNull(at)?.let(::span) ?: span(token), "MISSING_CLOSE_PAREN", "Close RND or group the position expression")
        }
        return Expression.Round(value, position, span(token), document.span(range.start + token.start, end), omitted)
    }
    private fun atom(allowSign: Boolean = true): Expression {
        if (++atomVisits > 4096) fail(range, resourceCode, "Expression parsing exceeds the current host work limit")
        if (++depth > 32) fail(range, resourceCode, "Expression nesting exceeds the current host limit")
        try {
            val token = tokens.getOrNull(at++) ?: fail(document.span(range.endExclusive, range.endExclusive), "MISSING_EXPRESSION", "Expression is incomplete")
            return when {
                token.text == "+" || token.text == "-" -> {
                    if (!allowSign) fail(span(token), "FUNCTION_ARGUMENT_REQUIRES_PRIMARY", "Use parentheses for a signed argument to this function")
                    val operand = atom()
                    Expression.Unary(token.text == "-", operand, document.span(range.start + token.start, operand.span.endExclusive))
                }
                token.text == "(" -> {
                    val value = comparison()
                    if (peek() == ")") {
                        val closing = tokens[at++]
                        Expression.Parenthesized(value, document.span(range.start + token.start, range.start + closing.end))
                    } else if (allowOmittedClose && (at == tokens.size || (closeAtMidSeparator && peek() == ","))) {
                        val end = tokens.getOrNull(at)?.let { range.start + it.start } ?: range.endExclusive
                        Expression.Parenthesized(value, document.span(range.start + token.start, end), closingOmitted = true)
                    } else fail(span(token), "MISSING_CLOSE_PAREN", "Closing parenthesis is required at this boundary")
                }
                token.text == "PI" -> Expression.Constant(NumericConstant.PI, span(token))
                token.text == "RAN#" -> Expression.Random(span(token))
                token.text == "KEY" -> Expression.Key(span(token))
                token.text == "RND" -> rounding(token)
                token.text == "LEN" || token.text == "VAL" -> stringNumericFunction(token)
                NumericFunction.entries.any { it.name == token.text } -> {
                    val function = NumericFunction.valueOf(token.text)
                    val argument = atom(allowSign = function !in setOf(NumericFunction.SQR, NumericFunction.LOG, NumericFunction.LN))
                    Expression.Function(function, argument, span(token), document.span(range.start + token.start, argument.span.endExclusive))
                }
                token.text.length == 1 && token.text[0] in 'A'..'Z' -> Expression.Variable(VariableId(token.text), span(token))
                token.text.first().isDigit() || token.text.startsWith('.') -> {
                    val normalized = token.text.replace("\\EX", "E+").replace("\\EM", "E-")
                    Expression.Number(DecimalValue.parse(normalized) ?: fail(span(token), "INVALID_NUMBER", "Invalid numeric literal"), span(token))
                }
                else -> fail(span(token), "UNEXPECTED_TOKEN", "Unexpected expression token")
            }
        } finally { depth-- }
    }
}
