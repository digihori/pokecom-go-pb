package org.digihori.pb.desktop

import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.digihori.pb.core.*
import org.digihori.pb.session.*

/** Opt-in native acceptance of nested FOR/NEXT together with GOSUB and the inspector. */
internal suspend fun checkForLoops(session: ExecutionSession, workspace: SourceWorkspace, observerCycle: suspend () -> Unit) {
    val directory = Files.createTempDirectory("PB ループ確認 ")
    try {
        val path = directory.resolve("入れ子ループ.bas")
        Files.writeString(path, "10 INPUTB\n20 FORI=1TOB\n30 GOSUB100\n40 NEXTI\n50 PRINTA:END\n100 FORJ=2TO1STEP-1:A=A+I*J:NEXTJ:RETURN\n")
        check(workspace.open(path).accepted)
        session.submit(SessionCommand.SetInstructionDelay(10000))
        session.submit(SessionCommand.Start); session.submit(SessionCommand.Pause)
        check(session.submit(SessionCommand.Step).accepted)
        check(session.submit(SessionCommand.SupplyInput(session.state.value.input!!.id, DecimalValue.parse("2")!!)).accepted)
        repeat(3) { check(session.submit(SessionCommand.Step).accepted) }
        val nested = session.state.value
        check(nested.loops.depth == 2 && nested.subroutines.depth == 1)
        check(nested.loops.entries().last().increment.text.toBigDecimal().compareTo(java.math.BigDecimal("-1")) == 0)
        repeat(5) {
            observerCycle()
            check(session.state.value.loops.entries() == nested.loops.entries())
            check(session.state.value.runId == nested.runId && session.state.value.paused)
        }
        var steps = 0
        var sawSecondIteration = false
        while (session.state.value.nextInstruction?.lineNumber != 50) {
            check(++steps < 80)
            if (session.state.value.loops.entries().lastOrNull()?.iteration == 2L) sawSecondIteration = true
            check(session.submit(SessionCommand.Step).accepted)
        }
        check(sawSecondIteration)
        check(session.state.value.variables[VariableId("A")]!!.text.toBigDecimal().compareTo(java.math.BigDecimal("9")) == 0)
        check(session.state.value.loops.depth == 0 && session.state.value.subroutines.depth == 0)
        check(nested.loops.entries().all { it.iteration == 1L })
        session.submit(SessionCommand.SetInstructionDelay(1)); session.submit(SessionCommand.Resume)
        val stepped = withTimeout(10000) { session.state.first { it.status == SessionStatus.COMPLETED } }
        session.submit(SessionCommand.Start)
        val waiting = withTimeout(10000) { session.state.first { it.input != null } }
        check(waiting.loops.depth == 0)
        session.submit(SessionCommand.SupplyInput(waiting.input!!.id, DecimalValue.parse("2")!!))
        val continuous = withTimeout(10000) { session.state.first { it.status == SessionStatus.COMPLETED } }
        check(continuous.variables.entries() == stepped.variables.entries())
        check(continuous.loops.depth == 0 && continuous.diagnostic == null)
    } finally { directory.toFile().deleteRecursively() }
}
