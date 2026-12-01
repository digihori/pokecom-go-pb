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

enum class SessionStatus { EMPTY, READY, RUNNING, COMPLETED, FAILED, CLOSED }

data class InputRequest(val id: Long, val runId: Long, val target: InputTarget, val location: InstructionLocation)

/** Status RUNNING can be paused, waiting for input, or waiting for LCD output independently. */
data class SessionSnapshot(
    val revision: Long = 0,
    val runId: Long = 0,
    val status: SessionStatus = SessionStatus.EMPTY,
    val paused: Boolean = false,
    val foreground: Boolean = true,
    val instructionDelayMillis: Long = 200,
    val source: SourceDocument? = null,
    val instructions: InstructionListing = InstructionListing(emptyList()),
    val nextInstruction: InstructionLocation? = null,
    val lastExecuted: InstructionLocation? = null,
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
    val diagnostic: Diagnostic? = null,
)

sealed interface SessionCommand {
    data class Load(val program: CompiledProgram) : SessionCommand
    data class KeyDown(val owner: String, val key: PbKeyId) : SessionCommand
    data class KeyUp(val owner: String) : SessionCommand
    data object ClearKeys : SessionCommand
    data class SetRandomSeed(val seed: Int) : SessionCommand
    data object Start : SessionCommand
    data object Pause : SessionCommand
    data object Resume : SessionCommand
    data object Step : SessionCommand
    data class SupplyInput(val requestId: Long, val value: DecimalValue) : SessionCommand
    data class SupplyStringInput(val requestId: Long, val value: LcdText) : SessionCommand
    data class SetInstructionDelay(val millis: Long) : SessionCommand
    data class SetForeground(val active: Boolean) : SessionCommand
    data object Close : SessionCommand
}

enum class Rejection { CLOSED, STALE_RUN, STALE_REVISION, INVALID_STATE, STALE_INPUT, INVALID_INPUT, INVALID_SPEED, INVALID_SEED, INVALID_KEY, KEY_RESOURCE_LIMIT }

data class OperationReply(
    val operationId: Long,
    val accepted: Boolean,
    val stateRevision: Long,
    val runId: Long,
    val rejection: Rejection? = null,
)
