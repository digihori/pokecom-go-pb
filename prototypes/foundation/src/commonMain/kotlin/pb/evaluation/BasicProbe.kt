package pb.evaluation

/** Deliberately small language probe. Unsupported syntax fails; not the complete PB specification. */
data class ProbeSpan(val start: Int, val end: Int, val line: Int, val physicalLine: Int)
sealed interface ProbeExpr {
    data object KeyNumber : ProbeExpr
    data class Number(val text: String) : ProbeExpr
    data class Variable(val name: Char) : ProbeExpr
    data class Unary(val op: Char, val expr: ProbeExpr) : ProbeExpr
    data class Binary(val op: String, val left: ProbeExpr, val right: ProbeExpr) : ProbeExpr
}
object ProbeExpressions {
    fun parse(text: String, allowMissingClose: Boolean = false): ProbeExpr = Parser(text, allowMissingClose).parse()
    fun evaluate(expr: ProbeExpr, variables: Map<Char, String>, keyReading: () -> Int = {0}): String = when (expr) {
        ProbeExpr.KeyNumber -> keyReading().toString()
        is ProbeExpr.Number -> DecimalProbe.parse(expr.text).toString()
        is ProbeExpr.Variable -> variables[expr.name] ?: "0"
        is ProbeExpr.Unary -> if (expr.op == '-') CandidateArithmeticProbe.calculate("-", "0", evaluate(expr.expr, variables, keyReading)).toString() else evaluate(expr.expr, variables, keyReading)
        is ProbeExpr.Binary -> {
            val a = evaluate(expr.left, variables, keyReading); val b = evaluate(expr.right, variables, keyReading)
            if (expr.op in listOf("+", "-", "*", "/")) CandidateArithmeticProbe.calculate(expr.op, a, b).toString()
            else {
                val c = DecimalProbe.parse(a).compareTo(DecimalProbe.parse(b))
                val truth = when (expr.op) { "=" -> c == 0; "<>" -> c != 0; "<" -> c < 0; ">" -> c > 0; "<=" -> c <= 0; ">=" -> c >= 0; else -> error("Unknown operator") }
                if (truth) "1" else "0"
            }
        }
    }
    private class Parser(val text: String, val allowMissingClose: Boolean) {
        private val tokens = mutableListOf<String>()
        private var cursor = 0
        private var depth = 0
        init {
            require(text.length <= 512) { "Probe expression length limit" }
            val token = Regex("KEY|(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[Ee][+-]?[0-9]+)?|[A-Z]|<=|>=|<>|[+*/()=<>-]")
            var at = 0
            while (at < text.length) {
                if (text[at].isWhitespace()) { at++; continue }
                val symbolic = ProbeSymbolRegistry.definitions.firstOrNull { def ->
                    def.operation in listOf(SymbolOperation.NotEqual, SymbolOperation.LessEqual, SymbolOperation.GreaterEqual) &&
                        (text.startsWith(def.escape, at) || def.expressionSpellings.any { text.startsWith(it, at) })
                }
                if (symbolic != null) {
                    val spelling = if (text.startsWith(symbolic.escape, at)) symbolic.escape else symbolic.expressionSpellings.first { text.startsWith(it, at) }
                    tokens += when (symbolic.operation) { SymbolOperation.NotEqual -> "<>"; SymbolOperation.LessEqual -> "<="; else -> ">=" }
                    at += spelling.length; continue
                }
                val match = token.find(text, at)
                require(match != null && match.range.first == at) { "Unsupported expression at $at: $text" }
                tokens += match.value; at = match.range.last + 1
            }
        }
        fun parse(): ProbeExpr { val e = comparison(); require(cursor == tokens.size) { "Unexpected token in $text" }; return e }
        private fun peek() = tokens.getOrNull(cursor)
        private fun comparison(): ProbeExpr {
            var e = sum()
            if (peek() in listOf("=", "<>", "<", ">", "<=", ">=")) { val op = tokens[cursor++]; e = ProbeExpr.Binary(op, e, sum()) }
            return e
        }
        private fun sum(): ProbeExpr {
            var e = product()
            while (peek() == "+" || peek() == "-") { val op = tokens[cursor++]; e = ProbeExpr.Binary(op, e, product()) }
            return e
        }
        private fun product(): ProbeExpr {
            var e = atom()
            while (peek() == "*" || peek() == "/") { val op = tokens[cursor++]; e = ProbeExpr.Binary(op, e, atom()) }
            return e
        }
        private fun atom(): ProbeExpr {
            require(++depth <= 32) { "Probe expression depth limit" }
            try {
                val token = tokens.getOrNull(cursor++) ?: throw IllegalArgumentException("Missing expression")
                return when {
                    token == "KEY" -> ProbeExpr.KeyNumber
                    token == "+" || token == "-" -> ProbeExpr.Unary(token[0], atom())
                    token == "(" -> {
                        val e = comparison()
                        if (peek() == ")") cursor++ else require(allowMissingClose && peek() == null) { "Missing closing parenthesis" }
                        e
                    }
                    token.length == 1 && token[0] in 'A'..'Z' -> ProbeExpr.Variable(token[0])
                    token.first().isDigit() || token.startsWith('.') -> ProbeExpr.Number(token)
                    else -> throw IllegalArgumentException("Unexpected $token")
                }
            } finally { depth-- }
        }
    }
}
sealed interface ProbeStatement {
    data class Assign(val name: Char, val expr: ProbeExpr) : ProbeStatement
    data class Print(val expr: ProbeExpr?, val literal: String?) : ProbeStatement
    data class Input(val name: Char) : ProbeStatement
    data class Jump(val target: Int, val subroutine: Boolean = false) : ProbeStatement
    data class If(val condition: ProbeExpr, val target: Int) : ProbeStatement
    data class For(val name: Char, val start: ProbeExpr, val end: ProbeExpr, val step: ProbeExpr) : ProbeStatement
    data class Next(val name: Char) : ProbeStatement
    data object Return : ProbeStatement
    data object Stop : ProbeStatement
    data object End : ProbeStatement
}
data class LocatedProbeStatement(val statement: ProbeStatement, val span: ProbeSpan)
class BasicProbeProgram private constructor(val source: String, val instructions: List<LocatedProbeStatement>, val lines: Map<Int, Int>, val loopEnds: Map<Int, Int>) {
    companion object {
        fun parse(source: String): BasicProbeProgram {
            require(source.length <= 65536) { "Probe source limit" }
            val statements = mutableListOf<LocatedProbeStatement>()
            val lines = mutableMapOf<Int, Int>(); val loopEnds = mutableMapOf<Int, Int>()
            val rows = mutableListOf<Pair<Int, List<Pair<String, ProbeSpan>>>>()
            var base = 0
            source.split('\n').forEachIndexed { physical, raw ->
                val line = raw.removeSuffix("\r")
                if (line.isNotBlank()) {
                    val match = Regex("^\\s*([0-9]+)\\s*(.*)$").matchEntire(line) ?: throw IllegalArgumentException("Line number required")
                    val number = match.groupValues[1].toInt(); require(number in 1..9999)
                    val body = match.groups[2]!!; val parts = mutableListOf<Pair<String, ProbeSpan>>()
                    var quoted = false; var start = 0
                    fun part(end: Int) {
                        val segment = body.value.substring(start, end)
                        val left = segment.indexOfFirst { !it.isWhitespace() }
                        require(left >= 0) { "Empty statement" }
                        val right = segment.indexOfLast { !it.isWhitespace() } + 1
                        parts += segment.substring(left, right) to ProbeSpan(base + body.range.first + start + left, base + body.range.first + start + right, number, physical + 1)
                    }
                    body.value.forEachIndexed { index, c ->
                        if (c == '"') quoted = !quoted
                        if (c == ':' && !quoted) { part(index); start = index + 1 }
                    }
                    require(!quoted) { "Unclosed string" }; part(body.value.length)
                    rows += number to parts
                }
                base += raw.length + 1
            }
            for ((number, parts) in rows.sortedBy { it.first }) {
                require(number !in lines) { "Duplicate probe line" }; lines[number] = statements.size
                parts.forEachIndexed { index, (text, span) -> statements += LocatedProbeStatement(parseStatement(text, index == parts.lastIndex), span) }
            }
            val loops = mutableListOf<Pair<Int, Char>>()
            statements.forEachIndexed { index, located -> when (val statement = located.statement) {
                is ProbeStatement.For -> loops += index to statement.name
                is ProbeStatement.Next -> {
                    val opening = loops.removeLastOrNull() ?: throw IllegalArgumentException("Unmatched NEXT")
                    require(opening.second == statement.name) { "Probe requires structured FOR/NEXT" }; loopEnds[opening.first] = index
                }
                else -> Unit
            } }
            require(loops.isEmpty()) { "Unmatched FOR" }
            return BasicProbeProgram(source, statements.toList(), lines.toMap(), loopEnds.toMap())
        }
        private fun parseStatement(text: String, last: Boolean): ProbeStatement {
            fun expression(s: String) = ProbeExpressions.parse(s.trim(), last)
            Regex("^([A-Z])\\s*=(.*)$").matchEntire(text)?.let { return ProbeStatement.Assign(it.groupValues[1][0], expression(it.groupValues[2])) }
            if (text.startsWith("PRINT")) {
                val rest = text.removePrefix("PRINT").trim()
                if (rest.startsWith('"')) { require(rest.endsWith('"') && rest.count { it == '"' } == 2); DisplayTextProbe.literal(rest.substring(1, rest.lastIndex)); return ProbeStatement.Print(null, rest.substring(1, rest.lastIndex)) }
                return ProbeStatement.Print(expression(rest), null)
            }
            Regex("^INPUT\\s*([A-Z])$").matchEntire(text)?.let { return ProbeStatement.Input(it.groupValues[1][0]) }
            Regex("^(GOTO|GOSUB)\\s*([0-9]+)$").matchEntire(text)?.let { return ProbeStatement.Jump(it.groupValues[2].toInt(), it.groupValues[1] == "GOSUB") }
            Regex("^IF\\s*(.+?)(?:THEN|;)\\s*(?:GOTO\\s*)?([0-9]+)$").matchEntire(text)?.let { return ProbeStatement.If(expression(it.groupValues[1]), it.groupValues[2].toInt()) }
            Regex("^FOR\\s*([A-Z])\\s*=(.+?)\\s*TO\\s*(.+?)(?:\\s*STEP\\s*(.+))?$").matchEntire(text)?.let {
                return ProbeStatement.For(it.groupValues[1][0], expression(it.groupValues[2]), expression(it.groupValues[3]), expression(it.groupValues[4].ifBlank { "1" }))
            }
            Regex("^NEXT\\s*([A-Z])$").matchEntire(text)?.let { return ProbeStatement.Next(it.groupValues[1][0]) }
            return when (text) { "RETURN" -> ProbeStatement.Return; "STOP" -> ProbeStatement.Stop; "END" -> ProbeStatement.End; else -> throw IllegalArgumentException("Unsupported probe statement: $text") }
        }
    }
}
data class ProbeLoop(val variable: Char, val end: String, val step: String, val returnTo: Int)
class BasicProbeMachine(val program: BasicProbeProgram, private val keyReading: () -> Int = {0}) {
    var pc = 0; private set
    var finished = false; private set
    var stopped = false; private set
    var input: Char? = null; private set
    var output: String? = null; private set
    var outputCells: List<ProbeCell>? = null; private set
    private val values = mutableMapOf<Char, String>()
    private val calls = mutableListOf<Int>()
    private val loops = mutableListOf<ProbeLoop>()
    val variables get() = values.toMap()
    val subroutines get() = calls.toList()
    val forLoops get() = loops.toList()
    val location get() = program.instructions.getOrNull(pc)?.span
    fun setVariable(name: Char, text: String) { require(name in 'A'..'Z' && text.length <= 100); values[name] = DecimalProbe.parse(text).toString() }
    fun acceptInput(text: String) { val name = input ?: throw IllegalArgumentException("Not awaiting INPUT"); setVariable(name, text); input = null; pc++ }
    fun step() {
        require(!finished && input == null) { "Machine not executable" }
        stopped = false; output = null; outputCells = null
        val instruction = program.instructions.getOrNull(pc)?.statement ?: ProbeStatement.End
        fun eval(expr: ProbeExpr) = ProbeExpressions.evaluate(expr, values, keyReading)
        fun jump(line: Int) = program.lines[line] ?: throw IllegalArgumentException("Missing line $line")
        when (instruction) {
            is ProbeStatement.Assign -> { values[instruction.name] = eval(instruction.expr); pc++ }
            is ProbeStatement.Print -> { output = instruction.literal ?: eval(instruction.expr!!); outputCells = instruction.literal?.let { DisplayTextProbe.literal(it) } ?: DisplayTextProbe.plain(output!!); pc++ }
            is ProbeStatement.Input -> input = instruction.name
            is ProbeStatement.Jump -> { val target = jump(instruction.target); if (instruction.subroutine) { require(calls.size < 8) { "Subroutine depth exceeds 8" }; calls += pc + 1 }; pc = target }
            is ProbeStatement.If -> if (DecimalProbe.parse(eval(instruction.condition)).compareTo(DecimalProbe.parse("0")) != 0) pc = jump(instruction.target) else {
                val line = program.instructions[pc].span.line; do { pc++ } while (program.instructions.getOrNull(pc)?.span?.line == line)
            }
            is ProbeStatement.For -> {
                val start = eval(instruction.start); val end = eval(instruction.end); val increment = eval(instruction.step)
                val direction = DecimalProbe.parse(increment).compareTo(DecimalProbe.parse("0")); require(direction != 0) { "Zero STEP unsupported" }
                values[instruction.name] = start
                val comparison = DecimalProbe.parse(start).compareTo(DecimalProbe.parse(end))
                if ((direction > 0 && comparison > 0) || (direction < 0 && comparison < 0)) pc = program.loopEnds.getValue(pc) + 1
                else { require(loops.size < 4) { "FOR depth exceeds 4" }; loops += ProbeLoop(instruction.name, end, increment, pc + 1); pc++ }
            }
            is ProbeStatement.Next -> {
                val loop = loops.lastOrNull() ?: throw IllegalArgumentException("NEXT without active FOR")
                require(loop.variable == instruction.name)
                val next = CandidateArithmeticProbe.calculate("+", values.getValue(loop.variable), loop.step).toString(); values[loop.variable] = next
                val comparison = DecimalProbe.parse(next).compareTo(DecimalProbe.parse(loop.end))
                val positive = DecimalProbe.parse(loop.step).compareTo(DecimalProbe.parse("0")) > 0
                if ((positive && comparison <= 0) || (!positive && comparison >= 0)) pc = loop.returnTo else { loops.removeAt(loops.lastIndex); pc++ }
            }
            ProbeStatement.Return -> { pc = calls.removeLastOrNull() ?: throw IllegalArgumentException("RETURN without GOSUB") }
            ProbeStatement.Stop -> { stopped = true; pc++ }
            ProbeStatement.End -> finished = true
        }
    }
}
object BasicProbeSamples {
    val source = """10 A=0
20 FOR I=1 TO 3
30 GOSUB 100
40 NEXT I
50 INPUTB
60 A=A+B/3:PRINTA
70 END
100 A=A+I
110 RETURN"""
}
