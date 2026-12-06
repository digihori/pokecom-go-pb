package org.digihori.pb.desktop

import java.nio.file.Files
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.digihori.pb.core.VariableId
import org.digihori.pb.session.ExecutionSession
import org.digihori.pb.session.SessionCommand
import org.digihori.pb.session.SessionStatus

/** Tests a representative over-budget source through the same workspace and actor as Atelier. */
internal suspend fun checkDesktopCapacity(session: ExecutionSession, workspace: SourceWorkspace): Int {
    val repetitions = 200
    // Memory-evaluation model: 3 units per line, 3 for A=0, 5 for A=A+1, and 1 for END.
    val estimatedSteps = 6 + repetitions * 8 + 4
    check(estimatedSteps > 1568)

    val directory = Files.createTempDirectory("PB 容量確認 ")
    try {
        val path = directory.resolve("容量 サンプル.bas")
        val source = buildString {
            append("10 A=0\r\n")
            repeat(repetitions) { index -> append("${20 + index * 10} A=A+1\r\n") }
            append("${20 + repetitions * 10} END\r\n")
        }
        Files.writeString(path, source)
        check(workspace.open(path).accepted)
        val loaded = session.state.value
        check(workspace.state.value.estimatedProgramSteps == estimatedSteps)
        check(loaded.instructions.size == repetitions + 2)
        check(session.submit(SessionCommand.SetInstructionDelay(10000)).accepted)
        check(session.submit(SessionCommand.Start).accepted)
        check(session.submit(SessionCommand.Pause).accepted)

        val modified = source.replace("2010 A=A+1", "2010 A=A+2")
        check(modified != source)
        Files.writeString(path, modified)
        check(!workspace.reload().accepted)
        check(session.state.value.source == loaded.source)
        repeat(loaded.instructions.size) { check(session.submit(SessionCommand.Step).accepted) }
        val stepped = session.state.value
        check(stepped.status == SessionStatus.COMPLETED)
        val variable = VariableId("A")
        val steppedValue = stepped.variables[variable]?.text
        check(steppedValue?.toBigDecimal()?.compareTo(repetitions.toBigDecimal()) == 0) {
            "Expected A=$repetitions after stepping, got $steppedValue"
        }

        check(session.submit(SessionCommand.SetInstructionDelay(1)).accepted)
        check(session.submit(SessionCommand.Start).accepted)
        val continuous = withTimeout(15000) { session.state.first { it.status == SessionStatus.COMPLETED } }
        check(continuous.variables.entries() == stepped.variables.entries())
        check(continuous.lastExecuted == stepped.lastExecuted)
        check(!workspace.saveCopy(path).accepted)
        val copy = directory.resolve("容量 コピー.bas")
        check(workspace.saveCopy(copy).accepted && Files.readString(copy) == source)
        check(Files.readString(path) == modified)

        check(workspace.reload().accepted)
        check(session.state.value.source?.revision != loaded.source?.revision)
        check(session.submit(SessionCommand.Start).accepted)
        val reloaded = withTimeout(15000) { session.state.first { it.status == SessionStatus.COMPLETED } }
        val reloadedValue = reloaded.variables[variable]?.text
        check(reloadedValue?.toBigDecimal()?.compareTo((repetitions + 1).toBigDecimal()) == 0) {
            "Expected A=${repetitions + 1} after reloading, got $reloadedValue"
        }
        return estimatedSteps
    } finally { directory.toFile().deleteRecursively() }
}
