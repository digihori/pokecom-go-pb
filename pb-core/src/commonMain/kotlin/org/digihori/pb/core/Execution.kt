package org.digihori.pb.core

/** Small execution IR for the framework. The compiler emits expressions while the I1 constant instructions remain supported. */
sealed interface Instruction {
    data class Mode(val value: Expression) : Instruction
    data class SetFormat(val format: PbNumberFormat) : Instruction
    data class DefineMemory(val count: Expression?) : Instruction
    data class For(val variable: VariableId, val initial: Expression, val limit: Expression, val increment: Expression?) : Instruction
    data class Next(val variable: VariableId) : Instruction
    data class Jump(val target: Expression, val subroutine: Boolean, val bank: Boolean = false) : Instruction
    data class SelectJump(val selector: Expression, val targets: List<Jump>) : Instruction
    data class Beep(val value: Expression) : Instruction
    data class IfCondition(val condition: Expression) : Instruction
    data object ClearDisplay : Instruction
    data object ClearVariables : Instruction
    data object Return : Instruction
    data class AssignString(val variable: StringVariableId, val expression: StringExpression, val offset: Expression? = null) : Instruction
    sealed interface PrintValue : Instruction {
        val continuous: Boolean
        val position: Expression?
    }
    data class PrintString(val expression: StringExpression, override val continuous: Boolean = false, override val position: Expression? = null) : PrintValue
    data class PrintSequence(val values: List<PrintValue>, val continuous: Boolean, val clearOnResume: Boolean = false) : Instruction
    data class AssignExpression(val variable: VariableId, val expression: Expression, val offset: Expression? = null) : Instruction
    data class PrintExpression(val expression: Expression, override val continuous: Boolean = false, override val position: Expression? = null) : PrintValue
    data class Assign(val variable: VariableId, val value: DecimalValue) : Instruction
    data class Input(val variable: VariableId, val prompt: LcdText? = null, val offset: Expression? = null) : Instruction
    data class InputString(val variable: StringVariableId, val prompt: LcdText? = null, val offset: Expression? = null) : Instruction
    data class PrintVariable(val variable: VariableId) : Instruction
    data class PrintText(val text: LcdText) : Instruction
    data class VariableTransfer(val sending: Boolean, val name: String, val dedicated: Boolean,
        val first: VariableTransferTarget?, val last: VariableTransferTarget?) : Instruction
    data class Data(val values: List<DataItem>) : Instruction
    data class Read(val targets: List<ReadTarget>) : Instruction
    data class Restore(val line: Expression? = null) : Instruction
    data object Remark : Instruction
    data object DirectOnly : Instruction
    data object Stop : Instruction
    data object End : Instruction
}

data class DataItem(val text: LcdText, val number: DecimalValue?)
data class ReadTarget(val target: InputTarget, val offset: Expression?, val span: SourceSpan)

data class LocatedInstruction(val location: InstructionLocation, val instruction: Instruction)

class CompiledProgram(
    val source: SourceDocument,
    instructions: List<LocatedInstruction>,
    initialValues: List<VariableValue> = emptyList(),
    val basicMode: BasicMode = BasicMode.Extended,
) {
    val initialVariables = VariableSnapshot(initialValues)
    fun withInitialVariables(values: List<VariableValue>): CompiledProgram =
        CompiledProgram(source, code, (initialVariables.entries() + values).associateBy { it.variable }.values.toList(), basicMode)

    private val code = instructions.toList()
    init {
        require(code.isNotEmpty())
        code.forEachIndexed { index, item ->
            require(item.location.index == index)
            source.slice(item.location.span)
        }
    }
    private val lineStarts = code.mapIndexedNotNull { index, item -> item.location.lineNumber?.let { it to index } }
        .groupBy({ it.first }, { it.second }).mapValues { it.value.first() }
    private val dataStarts = mutableListOf<Pair<Int, Int>>()
    internal val dataItems = buildList {
        for (located in code) {
            val data = located.instruction as? Instruction.Data ?: continue
            located.location.lineNumber?.let { dataStarts.add(it to size) }
            addAll(data.values)
        }
    }

    internal fun dataStart(line: Int): Int? =
        if (line in lineStarts) dataStarts.firstOrNull { (number, _) -> number >= line }?.second else null

    private val nextLines = IntArray(code.size).also { destinations ->
        var next = code.size
        for (index in code.indices.reversed()) {
            if (index == code.lastIndex || code[index].location.lineNumber != code[index + 1].location.lineNumber) next = index + 1
            destinations[index] = next
        }
    }
    // Lexical exits are used only when a FOR body is skipped at entry. Normal NEXT is dynamic.
    // Each pending FOR is pushed/popped at most once, even with unmatched NEXT statements.
    private val loopExits = IntArray(code.size) { -1 }.also { exits ->
        val pending = mutableListOf<Int>()
        val last = mutableMapOf<VariableId, Int>()
        val previous = IntArray(code.size) { -1 }
        code.forEachIndexed { index, located ->
            when (val instruction = located.instruction) {
                is Instruction.For -> {
                    previous[index] = last[instruction.variable] ?: -1
                    last[instruction.variable] = index
                    pending += index
                }
                is Instruction.Next -> {
                    val target = last[instruction.variable]
                    if (target != null) while (pending.isNotEmpty()) {
                        val start = pending.removeAt(pending.lastIndex)
                        val variable = (code[start].instruction as Instruction.For).variable
                        if (previous[start] < 0) last.remove(variable) else last[variable] = previous[start]
                        if (start == target) { exits[start] = index + 1; break }
                    }
                }
                else -> Unit
            }
        }
    }
    fun afterLoop(index: Int): Int? = loopExits[index].takeIf { it >= 0 }
    fun lineStart(number: Int): Int? = lineStarts[number]
    fun afterLine(index: Int): Int = nextLines[index]
    fun locations(): InstructionListing = InstructionListing(code.map { it.location })
    val size: Int get() = code.size
    operator fun get(index: Int): LocatedInstruction = code[index]
}

enum class PbBeep(val frequencyHz: Int) {
    Low(1_200), High(2_400);

    companion object {
        const val DURATION_MILLIS = 100L
    }
}

sealed interface ExecutionEffect {
    data object Advanced : ExecutionEffect
    data class Beep(val tone: PbBeep) : ExecutionEffect
    data class TransferCompleted(val name: String) : ExecutionEffect
    data class TransferRequired(val request: VariableTransferRequest) : ExecutionEffect
    data class InputRequired(val target: InputTarget, val prompt: LcdText? = null) : ExecutionEffect
    data class PrintItem(val text: LcdText, val column: Int?)
    data class Output(val text: LcdText, val number: FormattedNumber? = null, val continuous: Boolean = false, val column: Int? = null,
        val items: List<PrintItem> = emptyList(), val clearOnResume: Boolean = false) : ExecutionEffect
    data object DisplayCleared : ExecutionEffect
    data object Stopped : ExecutionEffect
    data object Finished : ExecutionEffect
    data class Failed(val diagnostic: Diagnostic) : ExecutionEffect
}

data class SubroutineFrame(val callSite: InstructionLocation, val returnTo: InstructionLocation?)

class SubroutineStack(frames: List<SubroutineFrame> = emptyList()) {
    private val data = frames.toList()
    val depth: Int get() = data.size
    /** Call order, oldest first. Returned collections do not alias the running machine. */
    fun entries(): List<SubroutineFrame> = data.toList()
}

data class ForFrame(
    val variable: VariableId,
    val current: DecimalValue,
    val limit: DecimalValue,
    val increment: DecimalValue,
    val iteration: Long,
    val origin: InstructionLocation,
    val body: InstructionLocation?,
)
class ForStack(frames: List<ForFrame> = emptyList()) {
    private val data = frames.toList()
    val depth: Int get() = data.size
    fun entries(): List<ForFrame> = data.toList()
}
private data class ActiveFor(val variable: VariableId, val limit: DecimalValue, val increment: DecimalValue,
    val iteration: Long, val origin: InstructionLocation, val bodyIndex: Int, val program: CompiledProgram)

data class MachineSnapshot(
    val next: InstructionLocation?,
    val lastExecuted: InstructionLocation?,
    val variables: VariableSnapshot,
    val input: InputTarget?,
    val finished: Boolean,
    val diagnostic: Diagnostic?,
    val subroutines: SubroutineStack = SubroutineStack(),
    val loops: ForStack = ForStack(),
    val angleUnit: AngleUnit = AngleUnit.DEG,
    val random: RandomState = RandomState(1),
    val strings: StringVariableSnapshot = StringVariableSnapshot(),
    val keys: KeySnapshot = KeySnapshot(),
    val lastAssignedNumber: DecimalValue? = null,
    val numberFormat: PbNumberFormat = PbNumberFormat.Normal,
)

/** Owned by one session. Contains no coroutine, UI, file, clock or OS dependency. */
class ExecutionMachine(program: CompiledProgram, private val arithmetic: DecimalArithmetic = EvaluationArithmetic(), private val formatter: NumberFormatter = DevelopmentNumberFormatter(), initialAngle: AngleUnit = AngleUnit.DEG, initialRandom: RandomState = RandomState(1), initialKeys: KeySnapshot = KeySnapshot(), startIndex: Int = 0, banks: Map<Int, CompilationResult> = emptyMap(), initialStrings: StringVariableSnapshot = StringVariableSnapshot(), initialFormat: PbNumberFormat = PbNumberFormat.Normal, private val programSteps: Int = 0, private val memorySize: PbMemorySize = PbMemorySize.Standard) {
    companion object { const val SUBROUTINE_LIMIT = 8; const val FOR_LIMIT = 4 }
    private data class ActiveCall(val frame: SubroutineFrame, val program: CompiledProgram)
    private val calls = mutableListOf<ActiveCall>()
    private val banks = banks.toMap()
    private val entryProgram = program
    var program = program
        private set
    var lastSource: SourceDocument? = null
        private set
    private val loops = mutableListOf<ActiveFor>()
    private val random = RandomSequence(initialRandom)
    private var keys = initialKeys
    fun setKeys(value: KeySnapshot) { keys = value }
    private val evaluator = ExpressionEvaluator(arithmetic, random::next) { keys.reading }
    private var angle = initialAngle
    private var numberFormat = initialFormat
    private var extraVariables = initialStrings.extraVariables
    private var lastAssignedNumber: DecimalValue? = null
    private var position = startIndex.also { require(it in 0 until program.size) }
    private var last: InstructionLocation? = null
    private val variables = program.initialVariables.entries().associate { it.variable to it.value }.toMutableMap()
    private val strings = initialStrings.entries().associate { it.variable to it.value }.toMutableMap()
    init {
        for (index in 26 until 26 + extraVariables) {
            val id = pbVariableSlot(index)
            if (id !in variables) variables[id] = DecimalValue.parse("0")!!
        }
    }
    private fun stringSnapshot() = StringVariableSnapshot(strings.map { StringVariableValue(it.key, it.value) }, extraVariables)
    private fun assignNumber(variable: VariableId, value: DecimalValue) {
        variables[variable] = value
        if (variable.value.matches(Regex("[A-Z]|@[0-9]+"))) strings.remove(StringVariableId(variable.value + "$"))
    }
    private fun resolve(variable: VariableId, offset: Expression?): VariableId {
        if (offset == null) return variable
        return resolvePbVariable(variable, evaluator.evaluate(offset, snapshot().variables, angle, stringSnapshot()),
            extraVariables, arithmetic, offset.span)
    }
    private fun resolve(variable: StringVariableId, offset: Expression?): StringVariableId =
        if (offset == null) variable else StringVariableId(resolve(checkNotNull(variable.numeric), offset).value + "$")

    private fun assignAnswer(variable: VariableId, value: DecimalValue) {
        assignNumber(variable, value)
        lastAssignedNumber = value
    }

    // READ latches a single source bank until RESTORE explicitly changes or clears it.
    private var dataProgram: CompiledProgram? = null
    private var dataIndex = 0

    private fun readData(targets: List<ReadTarget>) {
        val source = dataProgram ?: program.also { dataProgram = it }
        for ((target, offset, span) in targets) {
            val item = source.dataItems.getOrNull(dataIndex)
                ?: executionError("OUT_OF_DATA", "No more DATA in the selected bank", span)
            when (target) {
                is InputTarget.Numeric -> {
                    val variable = resolve(target.variable, offset)
                    val value = item.number ?: executionError("READ_DATA_TYPE", "READ requires numeric DATA for this variable", span)
                    assignNumber(variable, arithmetic.validate(value))
                }
                is InputTarget.Text -> {
                    val variable = resolve(target.variable, offset)
                    if (item.text.length > variable.capacity) {
                        executionError("STRING_CAPACITY", "String exceeds the variable cell capacity", span)
                    }
                    assignString(variable, item.text)
                }
            }
            dataIndex++
        }
    }

    private fun restoreData(line: Expression?) {
        if (line == null) {
            dataProgram = null
            dataIndex = 0
            return
        }
        val value = evaluator.evaluate(line, snapshot().variables, angle, stringSnapshot())
        dataIndex = arithmetic.truncateToInt(value)?.let(program::dataStart)
            ?: executionError("UNDEFINED_DATA_LINE", "RESTORE target has no DATA at or after the specified line", line.span)
        dataProgram = program
    }

    private var input: InputTarget? = null
    private var transfer: VariableTransferRequest? = null
    private var finished = false
    private var diagnostic: Diagnostic? = null

    fun snapshot(): MachineSnapshot = MachineSnapshot(
        if (finished) null else program[position].location,
        last,
        VariableSnapshot(variables.map { VariableValue(it.key, it.value) }, stringSnapshot()),
        input, finished, diagnostic, SubroutineStack(calls.map { it.frame }),
        ForStack(loops.map { ForFrame(it.variable, variables.getValue(it.variable), it.limit, it.increment,
            it.iteration, it.origin, it.program.takeIf { p -> it.bodyIndex < p.size }?.get(it.bodyIndex)?.location) }), angle, random.snapshot(), stringSnapshot(), keys, lastAssignedNumber, numberFormat,
    )

    private fun formattedOutput(value: DecimalValue): ExecutionEffect.Output {
        val result = if (numberFormat == PbNumberFormat.Normal) formatter.format(value)
            else DevelopmentNumberFormatter().format(value, numberFormat, program = true)
        lastAssignedNumber = value
        val numeric = result.notation == NumberNotation.NORMAL || result.notation == NumberNotation.SCIENTIFIC
        val text = if (numeric && !result.readable.startsWith('-')) {
            LcdText(listOf(PbCharacter.Text(' ')) + List(result.text.length) { result.text[it] })
        } else result.text
        return ExecutionEffect.Output(text, result)
    }

    private fun printValue(value: Instruction.PrintValue): ExecutionEffect.Output = when (value) {
        is Instruction.PrintString -> ExecutionEffect.Output(
            evaluator.evaluateString(value.expression, snapshot().variables, stringSnapshot(), angle))
        is Instruction.PrintExpression -> formattedOutput(
            evaluator.evaluate(value.expression, snapshot().variables, angle, stringSnapshot()))
    }

    private fun printColumn(position: Expression?): Int? {
        position ?: return null
        val value = evaluator.evaluate(position, snapshot().variables, angle, stringSnapshot())
        val column = arithmetic.truncateToInt(value)
        if (column == null || column !in 0 until LcdFrame.WIDTH) {
            executionError("CSR_COLUMN_OUT_OF_RANGE", "PRINT CSR column must be 0 through 11", position.span)
        }
        return column
    }

    private fun executionError(code: String, message: String, span: SourceSpan): Nothing =
        throw EvaluationFailure(Diagnostic(code, message, DiagnosticKind.EXECUTION, span))

    fun acceptInput(value: DecimalValue): Boolean {
        val variable = (input as? InputTarget.Numeric)?.variable ?: return false
        if (finished) return false
        val accepted = try { arithmetic.validate(value) } catch (_: NumericFailure) { return false }
        assignNumber(variable, accepted)
        completeInput()
        return true
    }

    fun acceptInput(value: LcdText): Boolean {
        val variable = (input as? InputTarget.Text)?.variable ?: return false
        if (finished || value.length > variable.capacity) return false
        assignString(variable, value)
        completeInput()
        return true
    }

    private fun assignString(variable: StringVariableId, value: LcdText) {
        strings[variable] = value
        variable.numeric?.let { variables[it] = DecimalValue.parse("0")!! }
    }

    private fun completeInput() {
        input = null
        lastSource = program.source
        last = program[position].location
        position++
        if (position == program.size) finished = true
    }

    private fun prepareTransfer(instruction: Instruction.VariableTransfer, span: SourceSpan): VariableTransferRequest {
        fun slot(target: VariableTransferTarget): Int {
            val id = resolve(target.variable, target.offset).value
            return if (id.startsWith('@')) id.drop(1).toInt() - 1 else id.single() - 'A'
        }
        val first = instruction.first?.let(::slot)
        val last = instruction.last?.let(::slot) ?: first
        if (first != null && checkNotNull(last) < first) {
            executionError("CASSETTE_ARGUMENT", "PUT or GET variable range is reversed", span)
        }
        val count = if (first == null) 0 else checkNotNull(last) - first + 1
        val outgoing = if (!instruction.sending) null else CassetteVariables(
            if (instruction.dedicated) strings[StringVariableId("$")] ?: LcdText.plain("") else null,
            List(count) { index ->
                val id = pbVariableSlot(checkNotNull(first) + index)
                val text = strings[StringVariableId(id.value + "$")]
                if (text != null && text.length > 0) CassetteVariable.Text(text)
                else CassetteVariable.Number(variables[id] ?: DecimalValue.parse("0")!!)
            },
        )
        return VariableTransferRequest(instruction.name, first, count, instruction.dedicated, outgoing)
    }

    fun completeTransfer(received: CassetteVariables?, failure: String? = null): ExecutionEffect {
        val request = checkNotNull(transfer)
        transfer = null
        val span = program[position].location.span
        if (failure != null) {
            val error = Diagnostic("CASSETTE_TRANSFER", failure, DiagnosticKind.EXECUTION, span)
            diagnostic = error
            finished = true
            return ExecutionEffect.Failed(error)
        }
        if (received != null && request.outgoing == null) {
            if (request.includeDedicated) received.dedicated?.let { assignString(StringVariableId("$"), it) }
            received.slots.take(request.slotCount).forEachIndexed { index, value ->
                val id = pbVariableSlot(checkNotNull(request.firstSlot) + index)
                when (value) {
                    is CassetteVariable.Number -> assignNumber(id, value.value)
                    is CassetteVariable.Text -> assignString(StringVariableId(id.value + "$"), value.value)
                }
            }
        }
        completeInput()
        return if (received != null && request.outgoing == null) ExecutionEffect.TransferCompleted(received.fileName)
        else if (finished) ExecutionEffect.Finished else ExecutionEffect.Advanced
    }

    fun nextInstruction(): Instruction? = if (finished || input != null || transfer != null) null else program[position].instruction

    fun step(): ExecutionEffect {
        check(!finished && input == null && transfer == null) { "Machine is not executable" }
        val current = program[position]
        var nextPosition = position + 1
        var nextProgram = program
        fun jump(instruction: Instruction.Jump): ExecutionEffect {
            val value = evaluator.evaluate(instruction.target, snapshot().variables, angle, stringSnapshot())
            val target = arithmetic.truncateToInt(value)
            val destination = if (instruction.bank) {
                if (target == null || target !in 0..9) {
                    executionError("INVALID_BANK", "Target bank must be P0 through P9", instruction.target.span)
                }
                val bank = banks[target]
                nextProgram = if (entryProgram[0].location.page == target) entryProgram else
                    bank?.program ?: run {
                        bank?.diagnostics?.firstOrNull()?.let { throw EvaluationFailure(it) }
                        executionError("UNDEFINED_BANK", "P$target is empty", instruction.target.span)
                    }
                0
            } else {
                target?.let(program::lineStart)
                    ?: executionError("UNDEFINED_LINE", "Target line does not exist", instruction.target.span)
            }
            if (instruction.subroutine) {
                if (calls.size == SUBROUTINE_LIMIT) executionError("SUBROUTINE_STACK_OVERFLOW", "Subroutine stack exceeds eight levels", current.location.span)
                val returnTo = program.takeIf { nextPosition < it.size }?.get(nextPosition)?.location
                calls += ActiveCall(SubroutineFrame(current.location, returnTo), program)
            }
            nextPosition = destination
            return ExecutionEffect.Advanced
        }
        val effect = try { when (val instruction = current.instruction) {
            is Instruction.SetFormat -> {
                numberFormat = instruction.format
                ExecutionEffect.Advanced
            }
            is Instruction.DefineMemory -> {
                val requested = instruction.count?.let {
                    val value = evaluator.evaluate(it, snapshot().variables, angle, stringSnapshot())
                    arithmetic.truncateToInt(value)?.takeIf { count -> count >= 0 }
                        ?: executionError("DEFM_ARGUMENT", "DEFM count is outside the supported range", it.span)
                } ?: extraVariables
                if (requested.toLong() * 8 + programSteps > memorySize.steps && requested > extraVariables) {
                    executionError("MEMORY_OVERFLOW", "Not enough program memory to allocate variables", current.location.span)
                }
                if (requested != extraVariables) {
                    for (index in 26 + requested until 26 + extraVariables) {
                        val id = pbVariableSlot(index)
                        variables.remove(id)
                        strings.remove(StringVariableId(id.value + "$"))
                    }
                    for (index in 26 + extraVariables until 26 + requested) variables[pbVariableSlot(index)] = DecimalValue.parse("0")!!
                    extraVariables = requested
                }
                ExecutionEffect.Output(LcdText.plain("*** VAR:${26 + extraVariables}"))
            }
            is Instruction.Mode -> {
                val value = evaluator.evaluate(instruction.value, snapshot().variables, angle, stringSnapshot())
                when (arithmetic.truncateToInt(value)) {
                    4 -> angle = AngleUnit.DEG
                    5 -> angle = AngleUnit.RAD
                    6 -> angle = AngleUnit.GRAD
                    7 -> executionError("OPTION_UNAVAILABLE", "No printer is connected", instruction.value.span)
                    8 -> Unit
                    else -> executionError("INVALID_MODE", "Supported MODE values are 4, 5, 6, 7 and 8", instruction.value.span)
                }
                ExecutionEffect.Advanced
            }
            is Instruction.For -> {
                val initial = evaluator.evaluate(instruction.initial, snapshot().variables, angle, stringSnapshot())
                // Bounds/STEP can reference the initialized counter, without partially committing a failed FOR.
                val initialized = variables.toMutableMap().also { it[instruction.variable] = initial }
                val valueStrings = StringVariableSnapshot(stringSnapshot().entries().filter { it.variable.numeric != instruction.variable })
                val values = VariableSnapshot(initialized.map { VariableValue(it.key, it.value) }, valueStrings)
                val limit = evaluator.evaluate(instruction.limit, values, angle, valueStrings)
                val increment = instruction.increment?.let { evaluator.evaluate(it, values, angle, valueStrings) } ?: DecimalValue.parse("1")!!
                val direction = arithmetic.compare(increment, DecimalValue.parse("0")!!)
                if (direction == 0) executionError("ZERO_FOR_STEP", "FOR STEP must not be zero", instruction.increment?.span ?: current.location.span)
                val comparison = arithmetic.compare(initial, limit)
                if ((direction > 0 && comparison > 0) || (direction < 0 && comparison < 0)) {
                    nextPosition = program.afterLoop(position) ?: executionError("FOR_WITHOUT_NEXT", "Cannot skip FOR without a matching NEXT", current.location.span)
                } else {
                    if (loops.size == FOR_LIMIT) executionError("FOR_STACK_OVERFLOW", "FOR stack exceeds four levels", current.location.span)
                    loops += ActiveFor(instruction.variable, limit, increment, 1, current.location, nextPosition, program)
                }
                assignNumber(instruction.variable, initial)
                ExecutionEffect.Advanced
            }
            is Instruction.Next -> {
                val index = loops.indexOfLast { it.variable == instruction.variable }
                if (index < 0) executionError("NEXT_WITHOUT_FOR", "NEXT has no active FOR for this variable", current.location.span)
                val frame = loops[index]
                if (stringSnapshot().occupies(frame.variable)) executionError("VARIABLE_TYPE", "FOR counter contains a string", current.location.span)
                val value = arithmetic.calculate(ArithmeticOperator.ADD, variables.getValue(frame.variable), frame.increment)
                val comparison = arithmetic.compare(value, frame.limit)
                val direction = arithmetic.compare(frame.increment, DecimalValue.parse("0")!!)
                val continueLoop = if (direction > 0) comparison <= 0 else comparison >= 0
                // Commit counter and stack only after all numeric checks have succeeded.
                assignNumber(frame.variable, value)
                while (loops.size > index) loops.removeAt(loops.lastIndex)
                if (continueLoop) {
                    loops += frame.copy(iteration = if (frame.iteration == Long.MAX_VALUE) Long.MAX_VALUE else frame.iteration + 1)
                    nextProgram = frame.program
                    nextPosition = frame.bodyIndex
                }
                ExecutionEffect.Advanced
            }
            is Instruction.Jump -> jump(instruction)
            is Instruction.SelectJump -> {
                val value = evaluator.evaluate(instruction.selector, snapshot().variables, angle, stringSnapshot())
                val selected = arithmetic.truncateToInt(value)
                if (selected != null && selected in 1..instruction.targets.size) jump(instruction.targets[selected - 1])
                else ExecutionEffect.Advanced
            }
            is Instruction.Beep -> {
                val value = evaluator.evaluate(instruction.value, snapshot().variables, angle, stringSnapshot())
                val tone = when {
                    arithmetic.compare(value, checkNotNull(DecimalValue.parse("0"))) == 0 -> PbBeep.Low
                    arithmetic.compare(value, checkNotNull(DecimalValue.parse("1"))) == 0 -> PbBeep.High
                    else -> executionError("BEEP_ARGUMENT", "BEEP requires 0 or 1", instruction.value.span)
                }
                ExecutionEffect.Beep(tone)
            }
            is Instruction.IfCondition -> {
                val value = evaluator.evaluate(instruction.condition, snapshot().variables, angle, stringSnapshot())
                if (arithmetic.compare(value, DecimalValue.parse("0")!!) == 0) nextPosition = program.afterLine(position)
                ExecutionEffect.Advanced
            }
            Instruction.Return -> {
                if (calls.isEmpty()) executionError("RETURN_WITHOUT_GOSUB", "RETURN has no matching GOSUB", current.location.span)
                val call = calls.removeAt(calls.lastIndex)
                nextProgram = call.program
                nextPosition = call.frame.returnTo?.index ?: nextProgram.size
                ExecutionEffect.Advanced
            }
            is Instruction.AssignString -> {
                val variable = resolve(instruction.variable, instruction.offset)
                val value = evaluator.evaluateString(instruction.expression, snapshot().variables, stringSnapshot(), angle)
                if (value.length > variable.capacity) executionError("STRING_CAPACITY", "String exceeds the variable cell capacity", instruction.expression.span)
                assignString(variable, value)
                ExecutionEffect.Advanced
            }
            is Instruction.PrintValue -> {
                val column = printColumn(instruction.position)
                printValue(instruction).copy(continuous = instruction.continuous, column = column)
            }
            is Instruction.PrintSequence -> {
                val evaluated = instruction.values.map { value ->
                    val column = printColumn(value.position)
                    printValue(value) to column
                }
                if (evaluated.size == 1) {
                    val (value, column) = evaluated.single()
                    value.copy(continuous = instruction.continuous, column = column, clearOnResume = instruction.clearOnResume)
                } else if (evaluated.any { it.second != null }) {
                    ExecutionEffect.Output(LcdText.plain(""), continuous = instruction.continuous,
                        items = evaluated.map { (value, column) -> ExecutionEffect.PrintItem(value.text, column) },
                        clearOnResume = instruction.clearOnResume)
                } else {
                    val cells = buildList {
                        for ((value, _) in evaluated) {
                            for (index in 0 until value.text.length) add(value.text[index])
                        }
                    }
                    ExecutionEffect.Output(LcdText(cells), continuous = instruction.continuous, clearOnResume = instruction.clearOnResume)
                }
            }
            Instruction.ClearDisplay -> ExecutionEffect.DisplayCleared
            Instruction.ClearVariables -> {
                val zero = DecimalValue.parse("0")!!
                for (variable in variables.keys) variables[variable] = zero
                val empty = LcdText.plain("")
                for (variable in strings.keys) strings[variable] = empty
                lastAssignedNumber = zero
                ExecutionEffect.Advanced
            }
            is Instruction.AssignExpression -> { assignAnswer(resolve(instruction.variable, instruction.offset), evaluator.evaluate(instruction.expression, snapshot().variables, angle, stringSnapshot())); ExecutionEffect.Advanced }
            is Instruction.Assign -> { assignAnswer(instruction.variable, arithmetic.validate(instruction.value)); ExecutionEffect.Advanced }
            is Instruction.Input -> {
                input = InputTarget.Numeric(resolve(instruction.variable, instruction.offset))
                return ExecutionEffect.InputRequired(input!!, instruction.prompt)
            }
            is Instruction.InputString -> {
                input = InputTarget.Text(resolve(instruction.variable, instruction.offset))
                return ExecutionEffect.InputRequired(input!!, instruction.prompt)
            }
            is Instruction.PrintVariable -> {
                if (stringSnapshot().occupies(instruction.variable)) executionError("VARIABLE_TYPE", "Numeric variable contains a string", current.location.span)
                val value = variables[instruction.variable]
                if (value == null) {
                    diagnostic = Diagnostic("UNDEFINED_VARIABLE", "No value is available for ${instruction.variable.value}", DiagnosticKind.EXECUTION, current.location.span)
                    finished = true
                    return ExecutionEffect.Failed(diagnostic!!)
                }
                formattedOutput(value)
            }
            is Instruction.PrintText -> ExecutionEffect.Output(instruction.text)
            is Instruction.VariableTransfer -> {
                val request = prepareTransfer(instruction, current.location.span)
                transfer = request
                return ExecutionEffect.TransferRequired(request)
            }
            is Instruction.Read -> {
                readData(instruction.targets)
                ExecutionEffect.Advanced
            }
            is Instruction.Restore -> {
                restoreData(instruction.line)
                ExecutionEffect.Advanced
            }
            is Instruction.Data, Instruction.Remark -> ExecutionEffect.Advanced
            Instruction.DirectOnly -> executionError("DIRECT_ONLY", "SAVE and LOAD require direct mode", current.location.span)
            Instruction.Stop -> ExecutionEffect.Stopped
            Instruction.End -> { finished = true; ExecutionEffect.Finished }
        } } catch (failure: EvaluationFailure) {
            diagnostic = failure.diagnostic; finished = true
            return ExecutionEffect.Failed(failure.diagnostic)
        } catch (failure: NumericFailure) {
            val error = Diagnostic(failure.code, failure.message ?: "Numeric error", DiagnosticKind.EXECUTION, current.location.span)
            diagnostic = error; finished = true
            return ExecutionEffect.Failed(error)
        }
        lastSource = program.source
        last = current.location
        program = nextProgram
        position = nextPosition
        if (position == program.size) finished = true
        return effect
    }
}
