package org.digihori.pb.core

data class CompilationResult(val program: CompiledProgram?, val diagnostics: List<Diagnostic>, val source: SourceDocument? = null)
data class ExpressionCompilation(val expression: Expression?, val diagnostics: List<Diagnostic>)

private class SyntaxFailure(val diagnostic: Diagnostic) : IllegalArgumentException(diagnostic.message)

/** Current PB subset: numbered lines, arithmetic/comparisons, conditional branches, subroutines, PRINT/INPUT.
 * Original text is never rewritten. Unsupported syntax fails rather than being skipped.
 */
object BasicCompiler {
    const val MAX_SOURCE_CHARACTERS = 1_048_576
    fun compile(document: SourceDocument, page: Int = 0, mode: BasicMode = BasicMode.Extended): CompilationResult =
        ProgramCompiler(mode).compileSource(document, page).copy(source = document)
}

private class ProgramCompiler(private val mode: BasicMode) {
    private val v1ThenTarget = Regex("(?:[0-9]{1,4}|#[ \t]*[0-9])")

    private val assignmentTarget = Regex("""([A-Z]\$?|\$)(?:[ \t]*\((.+)\))?""")

    private fun expressionParser(
        document: SourceDocument,
        span: SourceSpan,
        allowOmittedClose: Boolean = true,
        stringRoot: Boolean = false,
        closeAtComparison: Boolean = false,
    ) = ExpressionParser(document, span, allowOmittedClose, stringRoot, closeAtComparison, mode)

    fun compileSource(document: SourceDocument, page: Int): CompilationResult {
        if (document.text.length > BasicCompiler.MAX_SOURCE_CHARACTERS) return CompilationResult(null, listOf(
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
                    val spans = splitStatements(document, base + beginning + effective.length - body.value.length, body.value)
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
        return CompilationResult(CompiledProgram(document, code, defaults, mode), emptyList())
    }

    private fun splitStatements(document: SourceDocument, offset: Int, body: String): List<SourceSpan> {
        val remark = ProgramRemark.statementOffset(body)
        if (remark >= 0) {
            val keyword = document.span(offset + remark, offset + remark + ProgramRemark.KEYWORD.length)
            if (remark != 0) fail(keyword, "REM_LINE_START_REQUIRED", "REM must immediately follow the line number")
            if (mode == BasicMode.V1) fail(keyword, "V2_REM_IN_V1", "REM is unavailable on PB-100")
            return listOf(document.span(offset, offset + body.length))
        }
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
        if (ProgramRemark.startsLine(text)) {
            output += span to Instruction.Remark
            return
        }
        if (text.startsWith("INPUT")) {
            expandInput(document, span, text, output)
            return
        }
        if (text.startsWith("PRINT")) {
            expandPrint(document, span, text, output)
            return
        }
        if (!text.startsWith("IF")) { output += span to statement(document, span); return }
        val separator = controlSeparator(text, 2, listOf("THEN", ";"))
            ?: fail(span, "MISSING_IF_SEPARATOR", "IF requires THEN or semicolon")
        val semicolon = separator.second == ";"
        val condition = expressionParser(document, trimmed(document, span.start + 2, span.start + separator.first),
            allowOmittedClose = semicolon, closeAtComparison = semicolon).parse()
        val header = document.span(span.start, span.start + separator.first + separator.second.length)
        output += header to Instruction.IfCondition(condition)
        val body = trimmed(document, header.endExclusive, span.endExclusive)
        val tail = document.slice(body)
        if (tail.isEmpty()) fail(body, "MISSING_IF_BODY", "IF requires a consequent")
        if (mode == BasicMode.V1 && !semicolon && !v1ThenTarget.matches(tail)) {
            fail(body, "V1_THEN_TARGET_REQUIRED", "PB-100 requires a line number or bank after THEN")
        }
        val bank = tail.startsWith('#')
        val assignment = topLevelSeparator(tail, 0, '=')?.let { assignmentTarget.matches(tail.substring(0, it).trimEnd()) } == true
        val variableTarget = tail.first() in 'A'..'Z' && !assignment &&
            listOf("GOTO", "GOSUB", "PRINT", "IF", "INPUT", "RETURN", "STOP", "END", "SET", "VAC", "MODE", "FOR", "NEXT",
                "DEFM", "SAVE", "LOAD", "PUT", "GET", "LET", "ON", "BEEP", "READ", "DATA", "RESTORE").none(tail::startsWith)
        if (separator.second == "THEN" && (bank || tail.first() in "0123456789.+-(" || variableTarget)) {
            val target = if (bank) trimmed(document, body.start + 1, body.endExclusive) else body
            output += body to Instruction.Jump(expressionParser(document, target).parse(), subroutine = false, bank = bank)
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
        val explicitLet = text.startsWith("LET")
        val targetStart = if (explicitLet) "LET".length else 0
        if (explicitLet) requireV2Statement(span, document, "LET")
        topLevelSeparator(text, targetStart, '=')?.let { equals ->
            val target = trimmed(document, span.start + targetStart, span.start + equals)
            val value = trimmed(document, span.start + equals + 1, span.endExclusive)
            variableTarget(document, target)?.let { (name, offset) ->
                return if (name.endsWith('$')) Instruction.AssignString(StringVariableId(name), stringExpression(document, value), offset)
                else Instruction.AssignExpression(VariableId(name), expressionParser(document, value).parse(), offset)
            }
        }
        if (explicitLet) fail(span, "LET_ASSIGNMENT_REQUIRED", "LET requires an assignment")
        if (text.startsWith("DATA")) {
            requireV2Statement(span, document, "DATA")
            return Instruction.Data(dataItems(document, span, text))
        }
        if (text.startsWith("READ")) {
            requireV2Statement(span, document, "READ")
            return Instruction.Read(readTargets(document, span, text))
        }
        if (text.startsWith("RESTORE")) {
            requireV2Statement(span, document, "RESTORE")
            val target = trimmed(document, span.start + "RESTORE".length, span.endExclusive)
            if (document.slice(target).startsWith('#')) fail(target, "UNSUPPORTED_STATEMENT", "RESTORE# is a data bank command")
            return Instruction.Restore(target.takeIf { it.start != it.endExclusive }?.let { expressionParser(document, it).parse() })
        }
        if (text.startsWith("ON")) {
            requireV2Statement(span, document, "ON")
            return selectedJump(document, span, text)
        }
        if (text.startsWith("BEEP")) {
            requireV2Statement(span, document, "BEEP")
            val argument = trimmed(document, span.start + 4, span.endExclusive)
            return Instruction.Beep(expressionParser(document, argument).parse())
        }
        if (text.startsWith("PUT") || text.startsWith("GET")) return variableTransfer(document, span, text)
        if (text.startsWith("SAVE") || text.startsWith("LOAD")) return Instruction.DirectOnly
        if (text.startsWith("SET")) return Instruction.SetFormat(PbNumberFormat.parse(text.drop(3).trim())
            ?: fail(span, "SET_ARGUMENT", "SET requires E0–E8, F0–F9, or N"))
        if (text.startsWith("DEFM")) {
            val argument = trimmed(document, span.start + 4, span.endExclusive)
            return Instruction.DefineMemory(argument.takeIf { it.start != it.endExclusive }?.let {
                expressionParser(document, it).parse()
            })
        }
        if (text == "VAC") return Instruction.ClearVariables
        for ((keyword, subroutine) in listOf("GOTO" to false, "GOSUB" to true)) {
            if (text.startsWith(keyword)) {
                return jumpTarget(document, span.start + keyword.length, span.endExclusive, subroutine)
            }
        }
        if (text.startsWith("FOR")) {
            val header = Regex("^FOR[ \\t]*([A-Z])[ \\t]*=").find(text)
                ?: fail(span, "INVALID_FOR", "FOR requires variable=initial TO limit [STEP increment]")
            val body = header.range.last + 1
            val to = controlSeparator(text, body, listOf("TO"))
                ?: fail(span, "INVALID_FOR", "FOR requires TO")
            val step = controlSeparator(text, to.first + 2, listOf("STEP"))
            fun expression(start: Int, end: Int, omitted: Boolean): Expression = expressionParser(document,
                trimmed(document, span.start + start, span.start + end), allowOmittedClose = omitted).parse()
            return Instruction.For(VariableId(header.groupValues[1]), expression(body, to.first, false),
                expression(to.first + 2, step?.first ?: text.length, step == null),
                step?.let { expression(it.first + 4, text.length, true) })
        }
        Regex("^NEXT[ \\t]*([A-Z])$").matchEntire(text)?.let { return Instruction.Next(VariableId(it.groupValues[1])) }
        if (text.startsWith("MODE")) return Instruction.Mode(expressionParser(document,
            trimmed(document, span.start + 4, span.endExclusive)).parseSignedAtom())
        if (text == "RETURN") return Instruction.Return
        if (text == "END") return Instruction.End
        if (text == "STOP") return Instruction.Stop
        fail(span, "UNSUPPORTED_STATEMENT", "Statement is not supported in the current BASIC subset")
    }

    private fun requireV2Statement(span: SourceSpan, document: SourceDocument, keyword: String) {
        if (mode == BasicMode.V1) {
            fail(document.span(span.start, span.start + keyword.length), "V2_${keyword}_IN_V1", "$keyword is unavailable on PB-100")
        }
    }

    private fun dataItems(document: SourceDocument, span: SourceSpan, text: String): List<DataItem> = buildList {
        var start = "DATA".length
        while (true) {
            val comma = controlSeparator(text, start, listOf(","))?.first
            val item = trimmed(document, span.start + start, span.start + (comma ?: text.length))
            val source = document.slice(item)
            val quoted = source.startsWith('"')
            val literal = if (quoted) {
                val expression = stringExpression(document, item) as? StringExpression.Literal
                    ?: fail(item, "INVALID_DATA_ITEM", "DATA requires literal values")
                expression.value
            } else {
                if ('"' in source) fail(item, "INVALID_DATA_ITEM", "Put quotes around the entire DATA string")
                when (val result = PbTextCodec.decodeEscaped(source)) {
                    is PbTextDecoding.Value -> result.text
                    is PbTextDecoding.Invalid -> fail(document.span(item.start + result.start, item.start + result.endExclusive),
                        result.code, result.message)
                }
            }
            val number = if (quoted) null else DecimalValue.parse(source
                .replace(PbSymbol.POSITIVE_EXPONENT.escape, "E+").replace(PbSymbol.NEGATIVE_EXPONENT.escape, "E-"))
            add(DataItem(literal, number))
            if (comma == null) break
            start = comma + 1
        }
    }

    private fun readTargets(document: SourceDocument, span: SourceSpan, text: String): List<ReadTarget> = buildList {
        var start = "READ".length
        while (true) {
            val comma = topLevelSeparator(text, start, ',')
            val item = trimmed(document, span.start + start, span.start + (comma ?: text.length))
            val (name, offset) = variableTarget(document, item)
                ?: fail(item, "INVALID_READ_TARGET", "READ requires a variable")
            val target = if (name.endsWith('$')) InputTarget.Text(StringVariableId(name))
            else InputTarget.Numeric(VariableId(name))
            add(ReadTarget(target, offset, item))
            if (comma == null) break
            start = comma + 1
        }
    }

    private fun selectedJump(document: SourceDocument, span: SourceSpan, text: String): Instruction.SelectJump {
        val (branch, keyword) = controlSeparator(text, 2, listOf("GOSUB", "GOTO"))
            ?: fail(span, "ON_BRANCH_REQUIRED", "ON requires GOTO or GOSUB")
        val selector = expressionParser(document, trimmed(document, span.start + 2, span.start + branch),
            allowOmittedClose = false).parse()
        val targets = mutableListOf<Instruction.Jump>()
        var start = branch + keyword.length
        while (true) {
            val comma = topLevelSeparator(text, start, ',')
            targets += jumpTarget(document, span.start + start, span.start + (comma ?: text.length), keyword == "GOSUB")
            if (comma == null) break
            start = comma + 1
        }
        return Instruction.SelectJump(selector, targets.toList())
    }

    private fun jumpTarget(document: SourceDocument, start: Int, end: Int, subroutine: Boolean): Instruction.Jump {
        val target = trimmed(document, start, end)
        val bank = document.slice(target).startsWith('#')
        val expression = if (bank) trimmed(document, target.start + 1, target.endExclusive) else target
        return Instruction.Jump(expressionParser(document, expression).parse(), subroutine, bank)
    }

    private fun topLevelSeparator(text: String, start: Int, separator: Char): Int? {
        var quoted = false
        var depth = 0
        for (index in start until text.length) {
            val char = text[index]
            if (char == '"') quoted = !quoted
            if (quoted) continue
            if (char == '(') depth++
            if (char == ')') depth--
            if (char == separator && depth == 0) return index
        }
        return null
    }

    private fun variableTransfer(document: SourceDocument, span: SourceSpan, text: String): Instruction {
        var start = 3
        fun skipSpaces() { while (start < text.length && text[start].isWhitespace()) start++ }
        fun invalid(): Nothing = fail(span, "CASSETTE_ARGUMENT", "Invalid PUT or GET arguments")
        skipSpaces()
        var name = ""
        if (text.getOrNull(start) == '"') {
            val end = text.indexOf('"', start + 1)
            if (end < 0 || end - start > 9) invalid()
            name = text.substring(start + 1, end)
            start = end + 1
            skipSpaces()
        }
        val dedicated = text.getOrNull(start) == '$'
        if (dedicated) {
            start++
            skipSpaces()
            if (start == text.length) return Instruction.VariableTransfer(text.startsWith("PUT"), name, true, null, null)
            if (text[start++] != ',') invalid()
        }
        val separator = topLevelSeparator(text, start, ',')
        fun target(from: Int, to: Int): VariableTransferTarget {
            val (variable, offset) = variableTarget(document, trimmed(document, span.start + from, span.start + to))
                ?: invalid()
            if (variable.endsWith('$')) invalid()
            return VariableTransferTarget(VariableId(variable), offset)
        }
        val first = target(start, separator ?: text.length)
        val last = separator?.let { target(it + 1, text.length) }
        return Instruction.VariableTransfer(text.startsWith("PUT"), name, dedicated, first, last)
    }

    private fun variableTarget(document: SourceDocument, span: SourceSpan): Pair<String, Expression?>? {
        val match = assignmentTarget.matchEntire(document.slice(span)) ?: return null
        val name = match.groupValues[1]
        val index = match.groups[2]
        if (name == "$" && index != null) return null
        val offset = index?.let {
            val end = span.endExclusive - 1 // Exclude the closing parenthesis.
            expressionParser(document, trimmed(document, end - it.value.length, end),
                allowOmittedClose = false).parse()
        }
        return name to offset
    }

    private fun expandInput(document: SourceDocument, span: SourceSpan, text: String,
                            output: MutableList<Pair<SourceSpan, Instruction>>) {
        var start = 5
        var prompt: LcdText? = null
        var groupStart = 0
        while (true) {
            val comma = topLevelSeparator(text, start, ',')
            val item = trimmed(document, span.start + start, span.start + (comma ?: text.length))
            val source = document.slice(item)
            if (source.startsWith('"')) {
                if (prompt != null || comma == null) fail(item, "INVALID_INPUT_TARGET", "INPUT prompt requires a variable")
                val literal = stringExpression(document, item) as? StringExpression.Literal
                    ?: fail(item, "INVALID_INPUT_PROMPT", "INPUT prompt must be a quoted string")
                prompt = literal.value
            } else {
                val (name, offset) = variableTarget(document, item)
                    ?: fail(item, "INVALID_INPUT_TARGET", "INPUT requires a variable")
                val instruction = if (name.endsWith('$')) Instruction.InputString(StringVariableId(name), prompt, offset)
                    else Instruction.Input(VariableId(name), prompt, offset)
                output += document.span(span.start + groupStart, item.endExclusive) to instruction
                groupStart = (comma ?: text.length) + 1
                prompt = null
            }
            if (comma == null) break
            start = comma + 1
        }
    }

    private fun expandPrint(document: SourceDocument, span: SourceSpan, text: String,
                            output: MutableList<Pair<SourceSpan, Instruction>>) {
        if (text.drop(5).isBlank()) {
            output += span to Instruction.ClearDisplay
            return
        }
        var start = 5
        var groupStart = 0
        var position: Expression? = null
        val values = mutableListOf<Instruction.PrintValue>()

        fun emit(end: Int, separator: Char?) {
            val continuous = separator == ';'
            val instruction = if (values.size == 1 && separator != ',') {
                when (val value = values.single()) {
                    is Instruction.PrintString -> value.copy(continuous = continuous)
                    is Instruction.PrintExpression -> value.copy(continuous = continuous)
                }
            } else Instruction.PrintSequence(values.toList(), continuous, clearOnResume = separator == ',')
            output += document.span(span.start + groupStart, span.start + end) to instruction
            values.clear()
            groupStart = end
        }

        var quoted = false
        var depth = 0
        for (index in 5..text.length) {
            val char = text.getOrNull(index)
            if (char == '"') quoted = !quoted
            if (quoted) continue
            if (char == '(') depth++
            if (char == ')' && depth > 0) depth--
            if (char != null && char != ';' && (char != ',' || depth != 0)) continue

            val item = trimmed(document, span.start + start, span.start + index)
            val itemText = document.slice(item)
            if (itemText.isEmpty()) fail(item, "MISSING_PRINT_VALUE", "PRINT requires a value")
            if (itemText.startsWith("CSR")) {
                if (position != null) fail(item, "CSR_SEPARATOR_REQUIRED", "PRINT CSR requires a value")
                val column = expressionParser(document, trimmed(document, item.start + 3, item.endExclusive)).parse()
                if (char == ';' && index < text.lastIndex) {
                    // Publish positioned output before evaluating the next position expression.
                    if (values.any { it.position != null }) emit(item.start - span.start, ';')
                    position = column
                }
                else {
                    val blank = StringExpression.Literal(LcdText.plain(""), item)
                    values += Instruction.PrintString(blank, position = column)
                    if (char == ',') {
                        output += item to Instruction.ClearDisplay
                    }
                }
            } else {
                values += printValue(document, item, false, position)
                position = null
            }
            if (char == null || char == ',' || index == text.lastIndex) {
                emit(index + if (char == null) 0 else 1, char)
            }
            start = index + 1
            depth = 0
            if (start == text.length) break
        }
    }

    private fun printValue(document: SourceDocument, span: SourceSpan, continuous: Boolean, position: Expression?): Instruction.PrintValue {
        val text = document.slice(span)
        if (text.startsWith('"') || text.startsWith('$') || Regex("^[A-Z]\\$.*").matches(text) ||
            text.startsWith("MID") || text.startsWith("STR$") || text.startsWith("KEY$")) {
            return expressionParser(document, span, stringRoot = true).parseStringOutput(continuous, position)
        }
        return Instruction.PrintExpression(expressionParser(document, span).parse(), continuous, position)
    }

    private fun stringExpression(document: SourceDocument, span: SourceSpan): StringExpression =
        expressionParser(document, span, stringRoot = true).parseString()

}

/** Same parser can be called by a future direct-command interface. */
object BasicExpressions {
    fun compile(
        document: SourceDocument,
        span: SourceSpan = document.span(0, document.text.length),
        mode: BasicMode = BasicMode.Extended,
    ): ExpressionCompilation = try {
        ExpressionCompilation(ExpressionParser(document, span, mode = mode).parse(), emptyList())
    } catch (failure: SyntaxFailure) { ExpressionCompilation(null, listOf(failure.diagnostic)) }
}

private fun fail(span: SourceSpan, code: String, message: String): Nothing =
    throw SyntaxFailure(Diagnostic(code, message, DiagnosticKind.SYNTAX, span))

private class ExpressionParser(
    val document: SourceDocument,
    val range: SourceSpan,
    private val allowOmittedClose: Boolean = true,
    private val stringRoot: Boolean = false,
    private val closeAtComparison: Boolean = false,
    private val mode: BasicMode,
) {
    private val text = document.slice(range)
    private val resourceCode = if (stringRoot) "STRING_RESOURCE_LIMIT" else "EXPRESSION_RESOURCE_LIMIT"
    private data class Token(val text: String, val start: Int, val end: Int)
    private val comparisons = mapOf("<=" to ComparisonOperator.LESS_EQUAL, ">=" to ComparisonOperator.GREATER_EQUAL,
        "<>" to ComparisonOperator.NOT_EQUAL, "!=" to ComparisonOperator.NOT_EQUAL, PbSymbol.LESS_EQUAL.escape to ComparisonOperator.LESS_EQUAL, PbSymbol.GREATER_EQUAL.escape to ComparisonOperator.GREATER_EQUAL,
        PbSymbol.NOT_EQUAL.escape to ComparisonOperator.NOT_EQUAL, "≤" to ComparisonOperator.LESS_EQUAL, "≥" to ComparisonOperator.GREATER_EQUAL,
        "≠" to ComparisonOperator.NOT_EQUAL, "<" to ComparisonOperator.LESS, ">" to ComparisonOperator.GREATER, "=" to ComparisonOperator.EQUAL)
    private val v2Functions = setOf("STR\$", "MID\$", "KEY\$")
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
                if (mode == BasicMode.V1 && special in v2Functions) {
                    fail(span(Token(special, index, index + special.length)), "V2_FUNCTION_IN_V1", "$special is unavailable on PB-100")
                }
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
    private fun startsString(offset: Int = 0): Boolean = tokens.getOrNull(at + offset)?.text?.let { it.startsWith('"') || it == "$" ||
        Regex("[A-Z]\\$").matches(it) || it == "MID" || it == "MID$" || it == "STR$" || it == "KEY$" } == true
    private fun stringComparison(left: StringExpression): Expression {
        val operator = tokens.getOrNull(at)
            ?: fail(left.span, "STRING_COMPARISON_REQUIRED", "A numeric condition requires an explicit string comparison")
        val kind = comparisons[operator.text]
            ?: fail(span(operator), "STRING_COMPARISON_REQUIRED", "A numeric condition requires an explicit string comparison")
        at++
        if (!startsString() && peek() != "KEY") fail(span(operator), "MIXED_COMPARISON_TYPES", "Both operands of a string comparison must be strings")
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
            name == "LEN" && first.startsWith('"') -> stringAtom()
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
        if (startsString() || (peek() == "KEY" && comparisons.containsKey(tokens.getOrNull(at + 1)?.text) && startsString(2))) {
            return stringComparison(stringSum())
        }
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
    private fun hasExplicitClose(): Boolean {
        var nesting = 0
        for (index in at until tokens.size) {
            when (tokens[index].text) {
                "(" -> nesting++
                ")" -> if (nesting-- == 0) return true
            }
        }
        return false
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
                    // A legacy semicolon IF can omit a close before the relational operator.
                    val implicitBoundary = closeAtComparison && !hasExplicitClose()
                    val value = if (implicitBoundary) sum() else comparison()
                    if (peek() == ")") {
                        val closing = tokens[at++]
                        Expression.Parenthesized(value, document.span(range.start + token.start, range.start + closing.end))
                    } else if (allowOmittedClose && (at == tokens.size || (closeAtMidSeparator && peek() == ",") ||
                            (implicitBoundary && comparisons.containsKey(peek())))) {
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
                token.text.length == 1 && token.text[0] in 'A'..'Z' -> {
                    val variable = VariableId(token.text)
                    if (peek() != "(") Expression.Variable(variable, span(token))
                    else {
                        at++
                        val offset = sum()
                        val close = tokens.getOrNull(at)
                        if (close?.text != ")") fail(offset.span, "MISSING_CLOSE_PAREN", "Close the variable index with a parenthesis")
                        at++
                        Expression.Variable(variable, document.span(range.start + token.start, range.start + close.end), offset)
                    }
                }
                token.text.first().isDigit() || token.text.startsWith('.') -> {
                    val normalized = token.text.replace("\\EX", "E+").replace("\\EM", "E-")
                    Expression.Number(DecimalValue.parse(normalized) ?: fail(span(token), "INVALID_NUMBER", "Invalid numeric literal"), span(token))
                }
                else -> fail(span(token), "UNEXPECTED_TOKEN", "Unexpected expression token")
            }
        } finally { depth-- }
    }
}
