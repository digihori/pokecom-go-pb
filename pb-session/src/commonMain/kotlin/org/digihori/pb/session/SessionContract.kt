package org.digihori.pb.session

import org.digihori.pb.core.*
import kotlin.time.TimeSource

fun interface SessionClock {
    fun nowMillis(): Long
    companion object {
        fun monotonic(): SessionClock {
            val start = TimeSource.Monotonic.markNow()
            return SessionClock { start.elapsedNow().inWholeMilliseconds }
        }
    }
}

object InstructionTiming {
    const val DEFAULT_MILLIS = 200L
    val allowedMillis = 1L..10_000L
}

enum class SessionStatus { EMPTY, READY, RUNNING, COMPLETED, FAILED, CLOSED }

data class InputRequest(val id: Long, val runId: Long, val target: InputTarget, val location: InstructionLocation)

/** Status RUNNING can be paused, waiting for input, or waiting for LCD output independently. */
data class SessionSnapshot(
    val revision: Long = 0,
    val runId: Long = 0,
    val status: SessionStatus = SessionStatus.EMPTY,
    val paused: Boolean = false,
    val programStopped: Boolean = false,
    val foreground: Boolean = true,
    val instructionDelayMillis: Long = InstructionTiming.DEFAULT_MILLIS,
    val pbSpeedPercent: Int? = null,
    val source: SourceDocument? = null,
    val instructions: InstructionListing = InstructionListing(emptyList()),
    val nextInstruction: InstructionLocation? = null,
    val lastExecuted: InstructionLocation? = null,
    val lastSource: SourceDocument? = null,
    val variables: VariableSnapshot = VariableSnapshot(emptyList()),
    val strings: StringVariableSnapshot = StringVariableSnapshot(),
    val keys: KeySnapshot = KeySnapshot(),
    val subroutines: SubroutineStack = SubroutineStack(),
    val loops: ForStack = ForStack(),
    val angleUnit: AngleUnit = AngleUnit.DEG,
    val random: RandomState = RandomState(1),
    val input: InputRequest? = null,
    val numberOutput: FormattedNumber? = null,
    val lcd: LcdFrame = LcdFrame.blank(),
    val outputOffset: Int = 0,
    val waitingForOutput: Boolean = false,
    val waitingForTransfer: Boolean = false,
    val waitingForPrintConfirmation: Boolean = false,
    val diagnostic: Diagnostic? = null,
    val diagnosticSource: SourceDocument? = null,
    val lastAssignedNumber: DecimalValue? = null,
    val numberFormat: PbNumberFormat = PbNumberFormat.Normal,
)

/** An explicit null source means the session must still be empty. */
data class SourceLoadGuard(val source: SourceDocument?)

sealed interface SessionCommand {
    data class Load(val program: CompiledProgram, val guard: SourceLoadGuard? = null) : SessionCommand
    data class KeyDown(val owner: String, val key: PbKeyId) : SessionCommand
    data class KeyUp(val owner: String) : SessionCommand
    data object ClearKeys : SessionCommand
    data object RecallAnswer : SessionCommand
    data class SetRandomSeed(val seed: Int) : SessionCommand
    data class SetAngle(val angle: AngleUnit) : SessionCommand
    data class StartProgram(
        val program: CompiledProgram,
        val startLine: Int? = null,
        val pauseAtPrint: Boolean = false,
        val banks: Map<Int, CompilationResult> = emptyMap(),
        val trace: Boolean = false,
        val initialStrings: StringVariableSnapshot = StringVariableSnapshot(),
        val numberFormat: PbNumberFormat = PbNumberFormat.Normal,
        val programSteps: Int = 0,
        val memorySize: PbMemorySize = PbMemorySize.Standard,
        val variableTransfer: (suspend (VariableTransferRequest) -> CassetteVariables?)? = null,
    ) : SessionCommand
    class FinishTransfer internal constructor(
        val received: CassetteVariables?,
        val failure: String?,
    ) : SessionCommand
    data object Start : SessionCommand
    data object EndRun : SessionCommand
    data object Pause : SessionCommand
    data object Resume : SessionCommand
    data object Step : SessionCommand
    data class SupplyInput(val requestId: Long, val value: DecimalValue) : SessionCommand
    data class SupplyStringInput(val requestId: Long, val value: LcdText) : SessionCommand
    data class SetInstructionDelay(val millis: Long) : SessionCommand
    data class SetPbSpeed(val percent: Int) : SessionCommand
    data class SetForeground(val active: Boolean) : SessionCommand
    data object Close : SessionCommand
}

enum class Rejection { CLOSED, STALE_RUN, STALE_REVISION, STALE_SOURCE, INVALID_STATE, STALE_INPUT, INVALID_INPUT, INVALID_SPEED, INVALID_SEED, INVALID_KEY, KEY_RESOURCE_LIMIT }

data class OperationReply(
    val operationId: Long,
    val accepted: Boolean,
    val stateRevision: Long,
    val runId: Long,
    val rejection: Rejection? = null,
)
