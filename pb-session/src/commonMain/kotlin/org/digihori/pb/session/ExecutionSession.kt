package org.digihori.pb.session

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.digihori.pb.core.*

/** One actor owns the machine and all continuations. Rendering never acknowledges commands.
 * Cancelling a caller's await does not roll back an already-enqueued command.
 */
class ExecutionSession(
    private val scope: CoroutineScope,
    private val clock: SessionClock = SessionClock.monotonic(),
    private val outputIntervalMillis: Long = 300,
    initialRandomSeed: Int = 1,
    initialPbSpeedPercent: Int? = null,
    private val onBeep: (PbBeep) -> Unit = {},
) {
    init {
        require(outputIntervalMillis > 0)
        require(initialPbSpeedPercent == null || initialPbSpeedPercent in PbExecutionTiming.speedOptions)
    }
    private data class Envelope(
        val id: Long,
        val command: SessionCommand,
        val expectedRun: Long?,
        val expectedRevision: Long?,
        val reply: CompletableDeferred<OperationReply>,
    )

    private val mutableState = MutableStateFlow(SessionSnapshot(random = RandomState(initialRandomSeed), pbSpeedPercent = initialPbSpeedPercent))
    val state: StateFlow<SessionSnapshot> = mutableState.asStateFlow()
    private val submission = Mutex()
    private var operationId = 0L
    private var nextInputId = 0L
    private var program: CompiledProgram? = null
    private var banks: Map<Int, CompilationResult> = emptyMap()
    private var machine: ExecutionMachine? = null
    private var transferHandler: (suspend (VariableTransferRequest) -> CassetteVariables?)? = null
    private var transferJob: Job? = null
    private val keys = KeyMatrix()
    private val answerFormatter = DevelopmentNumberFormatter()
    private fun syncKeys() { machine?.setKeys(keys.snapshot()) }
    private var output: LcdText? = null
    private var printBuffer = emptyList<PbCharacter>()
    private var printCursor = 0
    private var stopAfterScroll = false
    private var clearOnResume = false
    private var pauseAtPrint = false
    private var trace = false
    private var traceAfterScroll = false
    private var instructionDue: Long? = null
    private var outputDue: Long? = null
    private val commands = Channel<Envelope>(64, onUndeliveredElement = { envelope ->
        envelope.reply.complete(reply(envelope.id, Rejection.CLOSED))
    })
    private val job = scope.launch(start = CoroutineStart.UNDISPATCHED) { loop() }

    suspend fun submit(
        command: SessionCommand,
        expectedRunId: Long? = null,
        expectedRevision: Long? = null,
    ): OperationReply {
        val pending = submission.withLock {
            val id = ++operationId
            val result = CompletableDeferred<OperationReply>()
            if (state.value.status == SessionStatus.CLOSED || !job.isActive) {
                result.complete(reply(id, Rejection.CLOSED))
            } else {
                try { commands.send(Envelope(id, command, expectedRunId, expectedRevision, result)) }
                catch (_: ClosedSendChannelException) { result.complete(reply(id, Rejection.CLOSED)) }
            }
            result
        }
        return pending.await()
    }

    suspend fun close() {
        submit(SessionCommand.Close)
        job.join()
    }

    private fun reply(id: Long, rejection: Rejection? = null) = OperationReply(
        id, rejection == null, state.value.revision, state.value.runId, rejection,
    )

    private fun publish(next: SessionSnapshot) { mutableState.value = next.copy(revision = state.value.revision + 1) }

    private fun activeInstruction(): Boolean = state.value.let {
        it.status == SessionStatus.RUNNING && !it.paused && it.foreground && it.input == null && !it.waitingForOutput && !it.waitingForTransfer
    }

    /** Commands do not reset deadlines, so a stream of state changes cannot starve execution. */
    private fun due(): Long? {
        if (!state.value.foreground) return null
        return if (state.value.waitingForOutput) outputDue else if (activeInstruction()) instructionDue else null
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun loop() {
        var current: Envelope? = null
        try {
            while (true) {
                val remaining = due()?.let { it - clock.nowMillis() }
                if (remaining != null && remaining <= 0) { tick(); continue }
                current = if (remaining == null) commands.receive() else select {
                    commands.onReceive { it }
                    onTimeout(remaining) { null }
                }
                val envelope = current
                if (envelope == null) { tick(); continue }
                val rejection = when {
                    envelope.expectedRun != null && envelope.expectedRun != state.value.runId -> Rejection.STALE_RUN
                    envelope.expectedRevision != null && envelope.expectedRevision != state.value.revision -> Rejection.STALE_REVISION
                    else -> apply(envelope.command)
                }
                envelope.reply.complete(reply(envelope.id, rejection))
                current = null
                if (envelope.command == SessionCommand.Close && rejection == null) break
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            publish(state.value.copy(status = SessionStatus.FAILED,
                diagnostic = Diagnostic("SESSION_INTERNAL", failure.message ?: "Session failed", DiagnosticKind.INTERNAL)))
        } finally {
            transferJob?.cancel()
            instructionDue = null; outputDue = null; output = null
            if (state.value.status != SessionStatus.CLOSED) {
                keys.clear(); syncKeys()
                publish(state.value.copy(keys = keys.snapshot(), status = SessionStatus.CLOSED, paused = false, input = null, waitingForTransfer = false, waitingForOutput = false, waitingForPrintConfirmation = false))
            }
            current?.let { it.reply.complete(reply(it.id, Rejection.CLOSED)) }
            commands.close()
            while (true) {
                val pending = commands.tryReceive().getOrNull() ?: break
                pending.reply.complete(reply(pending.id, Rejection.CLOSED))
            }
        }
    }

    private fun apply(command: SessionCommand): Rejection? {
        val s = state.value
        when (command) {
            is SessionCommand.Load -> {
                if (s.status == SessionStatus.RUNNING) return Rejection.INVALID_STATE
                if (command.guard != null && command.guard.source != s.source) return Rejection.STALE_SOURCE
                banks = emptyMap()
                program = command.program; machine = null; keys.clear(); output = null; instructionDue = null; outputDue = null
                publish(SessionSnapshot(revision = s.revision, runId = s.runId, status = SessionStatus.READY,
                    keys = keys.snapshot(), random = s.random, angleUnit = s.angleUnit, foreground = s.foreground, instructionDelayMillis = s.instructionDelayMillis, pbSpeedPercent = s.pbSpeedPercent, source = command.program.source, instructions = command.program.locations(),
                    nextInstruction = command.program[0].location))
            }
            is SessionCommand.KeyDown -> {
                if (!s.foreground) return Rejection.INVALID_STATE
                when (keys.press(command.owner, command.key)) {
                    KeyChange.INVALID -> return Rejection.INVALID_KEY
                    KeyChange.LIMIT -> return Rejection.KEY_RESOURCE_LIMIT
                    KeyChange.UNCHANGED -> return null
                    KeyChange.CHANGED -> { syncKeys(); publish(s.copy(keys = keys.snapshot())) }
                }
            }
            is SessionCommand.KeyUp -> {
                when (keys.release(command.owner)) {
                    KeyChange.INVALID -> return Rejection.INVALID_KEY
                    KeyChange.CHANGED -> { syncKeys(); publish(s.copy(keys = keys.snapshot())) }
                    else -> return null
                }
            }
            SessionCommand.ClearKeys -> { keys.clear(); syncKeys(); publish(s.copy(keys = keys.snapshot())) }
            SessionCommand.RecallAnswer -> {
                if (s.input != null || s.waitingForOutput || (s.status == SessionStatus.RUNNING && !s.paused))
                    return Rejection.INVALID_STATE
                val answer = answerFormatter.format(s.lastAssignedNumber ?: DecimalValue.parse("0")!!)
                publish(s.copy(numberOutput = answer, lcd = answer.text.window(), outputOffset = 0))
            }
            is SessionCommand.SetRandomSeed -> {
                if (s.status == SessionStatus.RUNNING) return Rejection.INVALID_STATE
                if (!RandomState.validSeed(command.seed)) return Rejection.INVALID_SEED
                publish(s.copy(random = RandomState(command.seed)))
            }
            is SessionCommand.SetAngle -> {
                if (s.status == SessionStatus.RUNNING) return Rejection.INVALID_STATE
                publish(s.copy(angleUnit = command.angle))
            }
            is SessionCommand.StartProgram -> {
                if (s.status == SessionStatus.RUNNING) return Rejection.INVALID_STATE
                val startIndex = if (command.startLine == null) 0 else command.program.locations().entries()
                    .firstOrNull { (it.lineNumber ?: 0) >= command.startLine }?.index ?: return Rejection.INVALID_STATE
                apply(SessionCommand.Load(command.program))?.let { return it }
                banks = command.banks.toMap()
                startProgram(command.program, startIndex, command)
            }
            SessionCommand.Start -> startProgram(program ?: return Rejection.INVALID_STATE, 0)
            is SessionCommand.FinishTransfer -> {
                if (!s.waitingForTransfer) return Rejection.INVALID_STATE
                transferJob = null
                val effect = checkNotNull(machine).completeTransfer(command.received, command.failure)
                handleEffect(s.copy(waitingForTransfer = false, lcd = LcdFrame.blank()), effect)
            }
            SessionCommand.EndRun -> {
                if (s.status != SessionStatus.RUNNING) return Rejection.INVALID_STATE
                transferJob?.cancel()
                transferJob = null
                machine = null
                output = null
                instructionDue = null
                outputDue = null
                keys.clear()
                publish(s.copy(status = SessionStatus.READY, paused = false, programStopped = false, input = null, waitingForTransfer = false, waitingForOutput = false, waitingForPrintConfirmation = false,
                    keys = keys.snapshot(), nextInstruction = program?.get(0)?.location, numberOutput = null,
                    source = program?.source, instructions = program?.locations() ?: InstructionListing(emptyList()),
                    lcd = LcdFrame.blank(), outputOffset = 0))
            }
            SessionCommand.Pause -> {
                if (s.status != SessionStatus.RUNNING) return Rejection.INVALID_STATE
                instructionDue = null; publish(s.copy(paused = true))
            }
            SessionCommand.Resume -> {
                if (s.status != SessionStatus.RUNNING || !s.paused) return Rejection.INVALID_STATE
                if (s.waitingForPrintConfirmation) {
                    output = null
                    outputDue = null
                    val finished = machine!!.snapshot().finished
                    publishMachine(s.copy(paused = false, programStopped = false, waitingForOutput = false,
                        waitingForPrintConfirmation = false,
                        lcd = if (finished || clearOnResume) LcdFrame.blank() else s.lcd,
                        numberOutput = if (finished || clearOnResume) null else s.numberOutput,
                        outputOffset = if (finished || clearOnResume) 0 else s.outputOffset))
                    clearOnResume = false
                    stopAfterScroll = false
                } else publishMachine(s.copy(paused = false, programStopped = false))
                scheduleInstruction()
            }
            SessionCommand.Step -> {
                if (s.status != SessionStatus.RUNNING || !s.paused || !s.foreground || s.input != null || s.waitingForOutput || s.waitingForTransfer ||
                    s.waitingForPrintConfirmation) return Rejection.INVALID_STATE
                executeOne()
            }
            is SessionCommand.SupplyInput -> {
                if (s.input?.id != command.requestId || s.input.runId != s.runId) return Rejection.STALE_INPUT
                if (!machine!!.acceptInput(command.value)) return Rejection.INVALID_INPUT
                publishTraceBoundary(s.copy(input = null, lcd = LcdFrame.blank()), s.input.location); scheduleInstruction()
            }
            is SessionCommand.SupplyStringInput -> {
                if (s.input?.id != command.requestId || s.input.runId != s.runId) return Rejection.STALE_INPUT
                if (!machine!!.acceptInput(command.value)) return Rejection.INVALID_INPUT
                publishTraceBoundary(s.copy(input = null, lcd = LcdFrame.blank()), s.input.location); scheduleInstruction()
            }
            is SessionCommand.SetInstructionDelay -> {
                if (command.millis !in InstructionTiming.allowedMillis) return Rejection.INVALID_SPEED
                publish(s.copy(instructionDelayMillis = command.millis, pbSpeedPercent = null))
                // Preserve an already-scheduled deadline; the new delay applies to the next instruction.
            }
            is SessionCommand.SetPbSpeed -> {
                if (command.percent !in PbExecutionTiming.speedOptions) return Rejection.INVALID_SPEED
                publish(s.copy(pbSpeedPercent = command.percent))
            }
            is SessionCommand.SetForeground -> {
                if (s.foreground == command.active) return null
                if (!command.active) { keys.clear(); syncKeys() }
                publish(s.copy(foreground = command.active, keys = keys.snapshot()))
                if (command.active) {
                    if (s.waitingForOutput) outputDue = clock.nowMillis() + outputIntervalMillis
                    scheduleInstruction()
                } else instructionDue = null
            }
            SessionCommand.Close -> {
                // Normal close releases input; finally also handles cancellation and pending operations.
                keys.clear(); syncKeys()
                publish(s.copy(keys = keys.snapshot(), status = SessionStatus.CLOSED, paused = false, input = null, waitingForTransfer = false, waitingForOutput = false, waitingForPrintConfirmation = false))
            }
        }
        return null
    }

    internal fun playBeep(tone: PbBeep) {
        // Audio output is a host effect. A host without an audio device can still run BASIC.
        runCatching { onBeep(tone) }
    }

    private fun scheduleInstruction(minimumDelayMillis: Long = 0) {
        val snapshot = state.value
        instructionDue = if (activeInstruction()) {
            val delay = snapshot.pbSpeedPercent?.let { percent ->
                machine?.nextInstruction()?.let { PbExecutionTiming.delayMillis(it, percent) }
            } ?: snapshot.instructionDelayMillis
            clock.nowMillis() + maxOf(delay, minimumDelayMillis)
        } else null
    }

    private fun tick() {
        val s = state.value
        if (s.waitingForOutput) {
            val text = output!!
            val maximum = (text.length - LcdFrame.WIDTH).coerceAtLeast(0)
            if (s.outputOffset < maximum) {
                val offset = s.outputOffset + 1
                publish(s.copy(lcd = text.window(offset), outputOffset = offset))
                outputDue = clock.nowMillis() + outputIntervalMillis
            } else {
                output = null; outputDue = null
                val stop = stopAfterScroll
                val traceStop = traceAfterScroll
                stopAfterScroll = false
                traceAfterScroll = false
                publishMachine(s.copy(waitingForOutput = false, paused = s.paused || stop || traceStop,
                    programStopped = s.programStopped || stop || traceStop, waitingForPrintConfirmation = s.waitingForPrintConfirmation || stop))
                scheduleInstruction()
            }
        } else if (activeInstruction()) executeOne()
    }

    private fun startProgram(loaded: CompiledProgram, startIndex: Int, options: SessionCommand.StartProgram? = null) {
        transferHandler = options?.variableTransfer
        pauseAtPrint = options?.pauseAtPrint == true
        trace = options?.trace == true
        traceAfterScroll = false
        resetPrintBuffer()
        stopAfterScroll = false
        clearOnResume = false
        val s = state.value
        machine = ExecutionMachine(loaded, initialAngle = s.angleUnit, initialRandom = s.random,
            initialKeys = keys.snapshot(), startIndex = startIndex, banks = banks,
            initialStrings = options?.initialStrings ?: StringVariableSnapshot(),
            initialFormat = options?.numberFormat ?: PbNumberFormat.Normal, programSteps = options?.programSteps ?: 0,
            memorySize = options?.memorySize ?: PbMemorySize.Standard)
        output = null
        outputDue = null
        publish(SessionSnapshot(revision = s.revision, runId = s.runId + 1, status = SessionStatus.RUNNING,
            keys = keys.snapshot(), random = s.random, angleUnit = s.angleUnit, foreground = s.foreground,
            instructionDelayMillis = s.instructionDelayMillis, pbSpeedPercent = s.pbSpeedPercent, source = loaded.source, instructions = loaded.locations(),
            nextInstruction = loaded[startIndex].location, numberFormat = options?.numberFormat ?: PbNumberFormat.Normal))
        scheduleInstruction()
    }

    private fun executeOne() {
        handleEffect(state.value, checkNotNull(machine).step())
    }

    private fun handleEffect(s: SessionSnapshot, effect: ExecutionEffect) {
        when (effect) {
            is ExecutionEffect.TransferRequired -> {
                instructionDue = null
                publishMachine(s.copy(waitingForTransfer = true, numberOutput = null,
                    lcd = LcdText.plain(if (effect.request.outgoing == null) "GET" else "PUT").window()))
                val handler = transferHandler
                transferJob = scope.launch {
                    val result = try {
                        checkNotNull(handler) { "Cassette transfer is unavailable" }
                        SessionCommand.FinishTransfer(handler(effect.request), null)
                    } catch (_: CassetteFileCancelled) {
                        SessionCommand.EndRun
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        SessionCommand.FinishTransfer(null, failure.message ?: "Cassette transfer failed")
                    }
                    submit(result, expectedRunId = s.runId)
                }
            }
            is ExecutionEffect.InputRequired -> {
                resetPrintBuffer()
                instructionDue = null
                val prompt = effect.prompt
                val text = LcdText(List(prompt?.length ?: 0) { checkNotNull(prompt)[it] } + PbCharacter.Text('?'))
                publishMachine(s.copy(input = InputRequest(++nextInputId, s.runId, effect.target, machine!!.snapshot().next!!),
                    numberOutput = null, lcd = text.window((text.length - LcdFrame.WIDTH).coerceAtLeast(0)), outputOffset = 0))
            }
            is ExecutionEffect.Output -> {
                val waitForExe = pauseAtPrint && !effect.continuous
                val positioned = effect.column != null || effect.items.isNotEmpty()
                val text = composePrint(effect, positioned)
                stopAfterScroll = waitForExe && positioned && text.length > LcdFrame.WIDTH
                clearOnResume = effect.clearOnResume
                val stopNow = waitForExe && !stopAfterScroll
                val waitForOutput = !positioned || waitForExe || text.length > LcdFrame.WIDTH
                output = text.takeIf { waitForOutput }
                instructionDue = null
                outputDue = if (waitForOutput) clock.nowMillis() + outputIntervalMillis else null
                val traceStop = !waitForExe && atTraceBoundary(s.nextInstruction)
                traceAfterScroll = traceStop && waitForOutput
                publishMachine(s.copy(numberOutput = effect.number, lcd = text.window(), outputOffset = 0,
                    paused = s.paused || stopNow || (traceStop && !waitForOutput), programStopped = stopNow || (traceStop && !waitForOutput),
                    waitingForOutput = waitForOutput, waitingForPrintConfirmation = stopNow))
                if (!waitForOutput) scheduleInstruction()
            }
            ExecutionEffect.DisplayCleared, is ExecutionEffect.Beep -> {
                val minimumDelay = if (effect is ExecutionEffect.Beep) {
                    playBeep(effect.tone)
                    PbBeep.DURATION_MILLIS
                } else 0L
                resetPrintBuffer()
                publishTraceBoundary(s.copy(lcd = LcdFrame.blank(), numberOutput = null, outputOffset = 0), s.nextInstruction)
                scheduleInstruction(minimumDelay)
            }
            ExecutionEffect.Stopped -> {
                instructionDue = null
                publishMachine(s.copy(paused = true, programStopped = true))
            }
            is ExecutionEffect.Failed -> {
                instructionDue = null
                val location = s.nextInstruction
                val bankSource = effect.diagnostic.span?.let { span ->
                    banks.entries.firstOrNull { (_, result) ->
                        result.source?.let { it.id == span.source && it.revision == span.revision } == true
                    }
                }
                val diagnosticSource = bankSource?.value?.source ?: s.source
                val line = effect.diagnostic.span?.let { diagnosticSource?.pbLineAt(it) } ?: location?.lineNumber
                publishMachine(s.copy(diagnostic = effect.diagnostic, diagnosticSource = diagnosticSource,
                    lcd = LcdText.plain(effect.diagnostic.pbErrorText(bankSource?.key ?: location?.page, line)).window(),
                    numberOutput = null, outputOffset = 0))
            }
            is ExecutionEffect.TransferCompleted -> {
                publishTraceBoundary(s.copy(lcd = LcdText.plain("VF:${effect.name}").window()), s.nextInstruction)
                scheduleInstruction()
            }
            ExecutionEffect.Finished, ExecutionEffect.Advanced -> { publishTraceBoundary(s, s.nextInstruction); scheduleInstruction() }
        }
    }

    private fun atTraceBoundary(from: InstructionLocation?): Boolean {
        if (!trace || from == null) return false
        val next = machine?.snapshot()?.next ?: return false
        return from.span.source != next.span.source || from.lineNumber != next.lineNumber || next.index <= from.index
    }

    private fun publishTraceBoundary(base: SessionSnapshot, from: InstructionLocation?) {
        val stop = atTraceBoundary(from)
        publishMachine(base.copy(paused = base.paused || stop, programStopped = base.programStopped || stop))
    }

    private fun resetPrintBuffer() {
        printBuffer = emptyList()
        printCursor = 0
    }

    private fun composePrint(effect: ExecutionEffect.Output, positioned: Boolean): LcdText {
        val cells = printBuffer.toMutableList()
        val blank = PbCharacter.Text(' ')
        val items = effect.items.ifEmpty { listOf(ExecutionEffect.PrintItem(effect.text, effect.column)) }
        var cursor = printCursor
        for ((text, column) in items) {
            if (column != null) cursor = column
            for (index in 0 until text.length) {
                val target = cursor + index
                while (target >= cells.size) cells += blank
                cells[target] = text[index]
            }
            cursor += text.length
        }
        // A positioned overflow scrolls the last character one column in from the right.
        if (positioned && cells.size > LcdFrame.WIDTH) cells += blank
        if (effect.continuous) {
            val hidden = (cells.size - LcdFrame.WIDTH).coerceAtLeast(0)
            printBuffer = cells.drop(hidden)
            printCursor = (cursor - hidden).coerceAtLeast(0)
        } else resetPrintBuffer()
        return LcdText(cells)
    }

    private fun publishMachine(base: SessionSnapshot) {
        val active = machine!!
        val view = active.snapshot()
        val status = when {
            view.diagnostic != null -> SessionStatus.FAILED
            view.finished && !base.waitingForOutput && !base.waitingForPrintConfirmation && !base.programStopped -> SessionStatus.COMPLETED
            else -> SessionStatus.RUNNING
        }
        publish(base.copy(source = active.program.source,
            instructions = if (base.source == active.program.source) base.instructions else active.program.locations(),
            lastSource = active.lastSource, status = status, paused = base.paused && status == SessionStatus.RUNNING, programStopped = base.programStopped && status == SessionStatus.RUNNING, nextInstruction = view.next, lastExecuted = view.lastExecuted,
            variables = view.variables, strings = view.strings, keys = view.keys, subroutines = view.subroutines, loops = view.loops, angleUnit = view.angleUnit, random = view.random, diagnostic = view.diagnostic ?: base.diagnostic, lastAssignedNumber = view.lastAssignedNumber, numberFormat = view.numberFormat))
    }
}
