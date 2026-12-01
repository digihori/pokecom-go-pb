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
    scope: CoroutineScope,
    private val clock: SessionClock = SessionClock.monotonic(),
    private val outputIntervalMillis: Long = 300,
    initialRandomSeed: Int = 1,
) {
    init { require(outputIntervalMillis > 0) }
    private data class Envelope(
        val id: Long,
        val command: SessionCommand,
        val expectedRun: Long?,
        val expectedRevision: Long?,
        val reply: CompletableDeferred<OperationReply>,
    )

    private val mutableState = MutableStateFlow(SessionSnapshot(random = RandomState(initialRandomSeed)))
    val state: StateFlow<SessionSnapshot> = mutableState.asStateFlow()
    private val submission = Mutex()
    private var operationId = 0L
    private var nextInputId = 0L
    private var program: CompiledProgram? = null
    private var machine: ExecutionMachine? = null
    private val keys = KeyMatrix()
    private fun syncKeys() { machine?.setKeys(keys.snapshot()) }
    private var output: LcdText? = null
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
        it.status == SessionStatus.RUNNING && !it.paused && it.foreground && it.input == null && !it.waitingForOutput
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
            instructionDue = null; outputDue = null; output = null
            if (state.value.status != SessionStatus.CLOSED) {
                keys.clear(); syncKeys()
                publish(state.value.copy(keys = keys.snapshot(), status = SessionStatus.CLOSED, paused = false, input = null, waitingForOutput = false))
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
                program = command.program; machine = null; keys.clear(); output = null; instructionDue = null; outputDue = null
                publish(SessionSnapshot(revision = s.revision, runId = s.runId, status = SessionStatus.READY,
                    keys = keys.snapshot(), random = s.random, angleUnit = s.angleUnit, foreground = s.foreground, instructionDelayMillis = s.instructionDelayMillis, source = command.program.source, instructions = command.program.locations(),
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
            is SessionCommand.SetRandomSeed -> {
                if (s.status == SessionStatus.RUNNING) return Rejection.INVALID_STATE
                if (!RandomState.validSeed(command.seed)) return Rejection.INVALID_SEED
                publish(s.copy(random = RandomState(command.seed)))
            }
            SessionCommand.Start -> {
                val loaded = program ?: return Rejection.INVALID_STATE
                machine = ExecutionMachine(loaded, initialAngle = s.angleUnit, initialRandom = s.random, initialKeys = keys.snapshot()); output = null; outputDue = null
                publish(SessionSnapshot(revision = s.revision, runId = s.runId + 1, status = SessionStatus.RUNNING,
                    keys = keys.snapshot(), random = s.random, angleUnit = s.angleUnit, foreground = s.foreground, instructionDelayMillis = s.instructionDelayMillis, source = loaded.source, instructions = loaded.locations(),
                    nextInstruction = loaded[0].location))
                instructionDue = clock.nowMillis() + s.instructionDelayMillis
            }
            SessionCommand.Pause -> {
                if (s.status != SessionStatus.RUNNING) return Rejection.INVALID_STATE
                instructionDue = null; publish(s.copy(paused = true))
            }
            SessionCommand.Resume -> {
                if (s.status != SessionStatus.RUNNING || !s.paused) return Rejection.INVALID_STATE
                publish(s.copy(paused = false)); scheduleInstruction()
            }
            SessionCommand.Step -> {
                if (s.status != SessionStatus.RUNNING || !s.paused || !s.foreground || s.input != null || s.waitingForOutput) return Rejection.INVALID_STATE
                executeOne()
            }
            is SessionCommand.SupplyInput -> {
                if (s.input?.id != command.requestId || s.input.runId != s.runId) return Rejection.STALE_INPUT
                if (!machine!!.acceptInput(command.value)) return Rejection.INVALID_INPUT
                publishMachine(s.copy(input = null)); scheduleInstruction()
            }
            is SessionCommand.SupplyStringInput -> {
                if (s.input?.id != command.requestId || s.input.runId != s.runId) return Rejection.STALE_INPUT
                if (!machine!!.acceptInput(command.value)) return Rejection.INVALID_INPUT
                publishMachine(s.copy(input = null)); scheduleInstruction()
            }
            is SessionCommand.SetInstructionDelay -> {
                if (command.millis !in 1..10000) return Rejection.INVALID_SPEED
                publish(s.copy(instructionDelayMillis = command.millis))
                // Preserve an already-scheduled deadline; the new delay applies to the next instruction.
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
                publish(s.copy(keys = keys.snapshot(), status = SessionStatus.CLOSED, paused = false, input = null, waitingForOutput = false))
            }
        }
        return null
    }

    private fun scheduleInstruction() {
        instructionDue = if (activeInstruction()) clock.nowMillis() + state.value.instructionDelayMillis else null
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
                publishMachine(s.copy(waitingForOutput = false)); scheduleInstruction()
            }
        } else if (activeInstruction()) executeOne()
    }

    private fun executeOne() {
        val s = state.value
        val effect = machine!!.step()
        when (effect) {
            is ExecutionEffect.InputRequired -> {
                instructionDue = null
                publishMachine(s.copy(input = InputRequest(++nextInputId, s.runId, effect.target, machine!!.snapshot().next!!),
                    numberOutput = null, lcd = LcdText.plain(if (effect.target is InputTarget.Text) "INPUT$?" else "INPUT?").window(), outputOffset = 0))
            }
            is ExecutionEffect.Output -> {
                output = effect.text; instructionDue = null; outputDue = clock.nowMillis() + outputIntervalMillis
                publishMachine(s.copy(numberOutput = effect.number, lcd = effect.text.window(), outputOffset = 0, waitingForOutput = true))
            }
            is ExecutionEffect.Failed -> { instructionDue = null; publishMachine(s.copy(diagnostic = effect.diagnostic)) }
            ExecutionEffect.Finished, ExecutionEffect.Advanced -> { publishMachine(s); scheduleInstruction() }
        }
    }

    private fun publishMachine(base: SessionSnapshot) {
        val view = machine!!.snapshot()
        val status = when {
            view.diagnostic != null -> SessionStatus.FAILED
            view.finished && !base.waitingForOutput -> SessionStatus.COMPLETED
            else -> SessionStatus.RUNNING
        }
        publish(base.copy(status = status, paused = base.paused && status == SessionStatus.RUNNING, nextInstruction = view.next, lastExecuted = view.lastExecuted,
            variables = view.variables, strings = view.strings, keys = view.keys, subroutines = view.subroutines, loops = view.loops, angleUnit = view.angleUnit, random = view.random, diagnostic = view.diagnostic ?: base.diagnostic))
    }
}
