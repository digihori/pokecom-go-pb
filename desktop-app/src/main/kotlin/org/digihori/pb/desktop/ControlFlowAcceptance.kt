package org.digihori.pb.desktop

import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.digihori.pb.core.*
import org.digihori.pb.session.*

/** Extends the opt-in native source check with conditional branches and a live return stack. */
internal suspend fun checkControlFlow(session: ExecutionSession, workspace: SourceWorkspace, observerCycle: suspend () -> Unit) {
    val directory = Files.createTempDirectory("PB 分岐確認 ")
    try {
        val path = directory.resolve("分岐と呼出し.bas")
        Files.writeString(path, "10 A=0\n20 INPUTB\n30 GOSUB100:PRINTA\n40 END\n100 A=A+1\n110 IFA<BTHEN100\n120 RETURN\n")
        check(workspace.open(path).accepted)
        session.submit(SessionCommand.SetInstructionDelay(10000))
        session.submit(SessionCommand.Start); session.submit(SessionCommand.Pause)
        check(session.submit(SessionCommand.Step).accepted)
        check(session.submit(SessionCommand.Step).accepted)
        val input = session.state.value.input!!
        check(session.submit(SessionCommand.SupplyInput(input.id, DecimalValue.parse("3")!!)).accepted)
        check(session.submit(SessionCommand.Step).accepted)
        val called = session.state.value
        val frame = called.subroutines.entries().single()
        check(called.nextInstruction?.lineNumber == 100)
        check(called.source!!.slice(frame.returnTo!!.span) == "PRINTA")
        repeat(5) {
            observerCycle()
            check(session.state.value.subroutines.entries() == called.subroutines.entries())
            check(session.state.value.runId == called.runId && session.state.value.paused)
        }
        var steps = 0
        var sawSeparatedConsequent = false
        while (session.state.value.nextInstruction?.lineNumber != 30) {
            check(++steps < 30)
            val state = session.state.value
            if (state.nextInstruction?.lineNumber == 110 && state.nextInstruction?.ordinalInLine == 1) sawSeparatedConsequent = true
            check(session.submit(SessionCommand.Step).accepted)
        }
        check(sawSeparatedConsequent && session.state.value.subroutines.depth == 0)
        val result = session.state.value.variables[VariableId("A")]!!
        check(result.text.toBigDecimal().compareTo(java.math.BigDecimal("3")) == 0)
        session.submit(SessionCommand.SetInstructionDelay(1)); session.submit(SessionCommand.Resume)
        val stepped = withTimeout(10000) { session.state.first { it.status == SessionStatus.COMPLETED } }
        check(called.subroutines.depth == 1)
        session.submit(SessionCommand.Start)
        val waiting = withTimeout(10000) { session.state.first { it.input != null } }
        session.submit(SessionCommand.SupplyInput(waiting.input!!.id, DecimalValue.parse("3")!!))
        val continuous = withTimeout(10000) { session.state.first { it.status == SessionStatus.COMPLETED } }
        check(continuous.variables.entries() == stepped.variables.entries())
        check(continuous.subroutines.depth == 0 && continuous.diagnostic == null)
    } finally { directory.toFile().deleteRecursively() }
}
