package pb.evaluation

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select

// A scripted probe, not a BASIC parser or a PB execution/STOP policy.
sealed interface ProbeInstruction {
    data class Set(val value: String) : ProbeInstruction
    data class Add(val value: String) : ProbeInstruction
    data class Divide(val value: String) : ProbeInstruction
    data object Input : ProbeInstruction
    data class Print(val text: String) : ProbeInstruction
    data object End : ProbeInstruction
}
data class ProbeRequest(val id: Long, val prompt: String)
data class ProbeState(
    val keyboard: ProbeKeySnapshot = ProbeKeySnapshot(),
    val revision: Long = 0, val runId: Long = 0, val instruction: Int = 0,
    val running: Boolean = false, val paused: Boolean = false, val foreground: Boolean = true,
    val closed: Boolean = false, val value: String = "0", val output: String = "READY",
    val outputCells: List<ProbeCell>? = null,
    val scroll: Int = 0, val displaying: Boolean = false, val request: ProbeRequest? = null,
    val delayMillis: Long = 300, val error: String? = null,
    val variables: Map<Char, String> = emptyMap(), val location: ProbeSpan? = null,
    val subroutines: List<Int> = emptyList(), val loops: List<ProbeLoop> = emptyList(),
) {
    val displayCells: List<ProbeCell> get() = outputCells ?: DisplayTextProbe.plain(output)
    val lcdCells: List<ProbeCell> get() = displayCells.drop(scroll).take(12).let { it + List((12-it.size).coerceAtLeast(0)) { ProbeCell.Ordinary(' ') } }
    /** Escaped diagnostic text. Rendering uses lcdCells, whose length is exactly twelve. */
    val lcd: String get() = lcdCells.joinToString("") { cell -> when(cell) {
        is ProbeCell.Ordinary -> cell.char.toString()
        is ProbeCell.Special -> ProbeSymbolRegistry.definitions.single {it.id==cell.id}.escape
    } }
}
sealed interface ProbeCommand {
    data class KeyInput(val event: ProbeInputEvent): ProbeCommand
    data object Start : ProbeCommand
    data object Pause : ProbeCommand
    data object Resume : ProbeCommand
    data object Step : ProbeCommand
    data class Input(val requestId: Long, val value: String) : ProbeCommand
    data class Speed(val millis: Long) : ProbeCommand
    data class Foreground(val active: Boolean) : ProbeCommand
    data class SetVariable(val name: Char, val value: String) : ProbeCommand
    data object Close : ProbeCommand
}
data class ProbeResult(val accepted: Boolean, val revision: Long, val message: String = "")

/** One actor owns all mutations. Read-only snapshots and explicit operation replies are distinct. */
class SessionProbe(scope: CoroutineScope, script: List<ProbeInstruction> = demo, private val program: BasicProbeProgram? = null) {
    private val keyboard = KeyInputProbe()
    private var machine: BasicProbeMachine? = null
    private val script = script.toList()
    private data class Envelope(val command: ProbeCommand, val reply: CompletableDeferred<ProbeResult>)
    private val commands = Channel<Envelope>(64, onUndeliveredElement = {
        it.reply.completeExceptionally(CancellationException("Operation was not delivered"))
    })
    private val mutableState = MutableStateFlow(ProbeState())
    val state: StateFlow<ProbeState> = mutableState.asStateFlow()
    private var nextRequest = 0L
    private val job = scope.launch(start = CoroutineStart.UNDISPATCHED) { loop() }

    suspend fun submit(command: ProbeCommand): ProbeResult {
        val reply = CompletableDeferred<ProbeResult>()
        commands.send(Envelope(command, reply))
        return reply.await()
    }
    suspend fun close() {
        if (!state.value.closed && job.isActive) submit(ProbeCommand.Close)
        job.join()
    }
    private fun publish(next: ProbeState) { mutableState.value = next.copy(revision = state.value.revision + 1) }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun loop() {
        try {
            while (true) {
                val s = state.value
                val active = s.running && !s.paused && s.foreground && s.request == null
                val wait = if (!active) null else if (s.displaying) 300L else s.delayMillis
                val envelope = if (wait == null) commands.receive() else select<Envelope?> {
                    commands.onReceive { it }
                    onTimeout(wait) { null }
                }
                if (envelope == null) { advanceSafely(); continue }
                val accepted = apply(envelope.command)
                envelope.reply.complete(ProbeResult(accepted, state.value.revision, if (accepted) "" else "Invalid or stale operation"))
                if (envelope.command == ProbeCommand.Close) break
            }
        } finally {
            if (!state.value.closed) {keyboard.accept(ProbeInputEvent.Focus(false));publish(state.value.copy(closed = true, running = false, request = null, displaying = false,keyboard=keyboard.snapshot))}
            commands.close()
            while (true) {
                val pending = commands.tryReceive().getOrNull() ?: break
                pending.reply.completeExceptionally(CancellationException("Session ended"))
            }
        }
    }
    private fun apply(command: ProbeCommand): Boolean {
        val s = state.value
        when (command) {
            is ProbeCommand.KeyInput -> {
                if(!keyboard.accept(command.event)) return false
                val keys=keyboard.snapshot
                val effect=keys.lastEffect
                if(effect is ProbeKeyEffect.Control && effect.id=="EXE" && s.request!=null && machine!=null) {
                    val text=keys.diagnosticText
                    try {machine!!.acceptInput(text)}
                    catch (_: IllegalArgumentException) {publish(s.copy(keyboard=keys));return false}
                    catch (_: ArithmeticException) {publish(s.copy(keyboard=keys));return false}
                    keyboard.accept(ProbeInputEvent.ClearDiagnostic)
                    publishBasic(s.copy(keyboard=keyboard.snapshot,request=null,output=text,outputCells=null,scroll=0))
                } else publish(s.copy(keyboard=keys,paused=s.paused || (effect is ProbeKeyEffect.Control && effect.id=="STOP" && s.running)))
            }
            ProbeCommand.Start -> {
                machine = program?.let { BasicProbeMachine(it) {keyboard.snapshot.reading?.legacyNumericCode ?: 0} }
                publish(ProbeState(revision = s.revision, runId = s.runId + 1,
                    foreground = s.foreground, running = true, delayMillis = s.delayMillis, keyboard=keyboard.snapshot,
                    location = machine?.location))
            }
            ProbeCommand.Pause -> { if (!s.running) return false; publish(s.copy(paused = true)) }
            ProbeCommand.Resume -> { if (!s.running) return false; publish(s.copy(paused = false)) }
            ProbeCommand.Step -> {
                if (!s.running || !s.paused || !s.foreground || s.request != null || s.displaying) return false
                advanceSafely()
                return state.value.error == null
            }
            is ProbeCommand.Input -> {
                if (s.request?.id != command.requestId) return false
                val value = try {
                    require(command.value.length <= 100)
                    DecimalProbe.parse(command.value).toString()
                } catch (_: IllegalArgumentException) { return false } catch (_: ArithmeticException) { return false }
                if (machine != null) {
                    machine!!.acceptInput(command.value)
                    publishBasic(s.copy(output = value, outputCells = null, scroll = 0, request = null))
                } else publish(s.copy(value = value, output = value, scroll = 0, request = null, instruction = s.instruction + 1))
            }
            is ProbeCommand.SetVariable -> {
                if (!s.running || !s.paused || machine == null) return false
                try { machine!!.setVariable(command.name, command.value) }
                catch (_: IllegalArgumentException) { return false }
                catch (_: ArithmeticException) { return false }
                publishBasic(s)
            }
            is ProbeCommand.Speed -> { if (command.millis !in 1..10000) return false; publish(s.copy(delayMillis = command.millis)) }
            is ProbeCommand.Foreground -> { keyboard.accept(ProbeInputEvent.Focus(command.active));publish(s.copy(foreground = command.active,keyboard=keyboard.snapshot)) }
            ProbeCommand.Close -> { keyboard.accept(ProbeInputEvent.Focus(false));publish(s.copy(closed = true, running = false, request = null, displaying = false,keyboard=keyboard.snapshot)) }
        }
        return true
    }
    private fun advanceSafely() {
        try { advance() }
        catch (failure: ArithmeticException) { failInstruction(failure.message ?: "Arithmetic error") }
        catch (failure: IllegalArgumentException) { failInstruction(failure.message ?: "Invalid value") }
    }
    private fun failInstruction(message: String) {
        publish(state.value.copy(running = false, error = message, output = "ERROR", outputCells = null, scroll = 0, displaying = false, request = null))
    }
    private fun advance() {
        val s = state.value
        if (s.displaying) {
            val maxScroll = (s.displayCells.size - 12).coerceAtLeast(0)
            if (s.scroll < maxScroll) publish(s.copy(scroll = s.scroll + 1))
            else publish(s.copy(displaying = false, instruction = machine?.pc ?: (s.instruction + 1)))
            return
        }
        if (machine != null) {
            val basic = machine!!
            basic.step()
            val request = basic.input?.let { ProbeRequest(++nextRequest, "$it?") }
            publishBasic(s.copy(paused = s.paused || basic.stopped, request = request,
                output = basic.output ?: request?.prompt ?: s.output,
                outputCells = basic.outputCells ?: if(request != null) null else s.outputCells, scroll = if (basic.output != null || request != null) 0 else s.scroll,
                displaying = basic.output != null))
            return
        }
        when (val instruction = script.getOrNull(s.instruction) ?: ProbeInstruction.End) {
            is ProbeInstruction.Set -> publish(s.copy(value = instruction.value, output = instruction.value, scroll = 0, instruction = s.instruction + 1))
            is ProbeInstruction.Add -> arithmetic("+", instruction.value)
            is ProbeInstruction.Divide -> arithmetic("/", instruction.value)
            ProbeInstruction.Input -> publish(s.copy(request = ProbeRequest(++nextRequest, "A?"), output = "A?", scroll = 0))
            is ProbeInstruction.Print -> publish(s.copy(output = instruction.text, scroll = 0, displaying = true))
            ProbeInstruction.End -> publish(s.copy(running = false))
        }
    }
    private fun publishBasic(base: ProbeState) {
        val basic = machine!!
        publish(base.copy(instruction = basic.pc, value = basic.variables['A'] ?: "0", variables = basic.variables,
            location = basic.location, subroutines = basic.subroutines, loops = basic.forLoops, running = !basic.finished))
    }
    private fun arithmetic(op: String, operand: String) {
        val s = state.value
        val value = CandidateArithmeticProbe.calculate(op, s.value, operand).toString()
        publish(s.copy(value = value, output = value, scroll = 0, instruction = s.instruction + 1))
    }
    companion object {
        val demo = listOf(ProbeInstruction.Set("0"), ProbeInstruction.Add("0.1"), ProbeInstruction.Input,
            ProbeInstruction.Divide("3"), ProbeInstruction.Print("123456789012345"), ProbeInstruction.End)
    }
}
