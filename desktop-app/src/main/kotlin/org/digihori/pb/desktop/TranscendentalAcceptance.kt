package org.digihori.pb.desktop

import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.digihori.pb.core.*
import org.digihori.pb.session.*

internal suspend fun checkTranscendentals(session: ExecutionSession, workspace: SourceWorkspace) {
    val directory = Files.createTempDirectory("PB 平方根対数 ")
    try {
        val path = directory.resolve("数学関数.bas")
        val source = "10 INPUTB\n20 FORI=1TOB\n30 A=A+SQR(I^2)\n40 NEXTI\n50 C=LOG100:D=EXP1\n60 E=LN2:PRINT(A+C+D+E\n70 END\n"
        Files.writeString(path, source); check(workspace.open(path).accepted)
        session.submit(SessionCommand.SetInstructionDelay(10000)); session.submit(SessionCommand.Start); session.submit(SessionCommand.Pause)
        check(session.submit(SessionCommand.Step).accepted)
        session.submit(SessionCommand.SupplyInput(session.state.value.input!!.id, DecimalValue.parse("2")!!))
        var steps = 0
        while (session.state.value.nextInstruction?.let { it.lineNumber == 60 && it.ordinalInLine == 1 } != true) {
            check(++steps < 40); check(session.submit(SessionCommand.Step).accepted)
        }
        val calculated = session.state.value
        check(calculated.variables[VariableId("D")]!!.text.toBigDecimal().compareTo(java.math.BigDecimal("2.71828182846")) == 0)
        check(calculated.variables[VariableId("E")]!!.text.toBigDecimal().compareTo(java.math.BigDecimal("0.693147180560")) == 0)
        session.submit(SessionCommand.Step); check(session.state.value.numberOutput!!.readable == "8.411429009")
        session.submit(SessionCommand.SetInstructionDelay(1)); session.submit(SessionCommand.Resume)
        val stepped = withTimeout(10000) { session.state.first { it.status == SessionStatus.COMPLETED } }
        session.submit(SessionCommand.Start)
        val waiting = withTimeout(10000) { session.state.first { it.input != null } }
        session.submit(SessionCommand.SupplyInput(waiting.input!!.id, DecimalValue.parse("2")!!))
        val continuous = withTimeout(10000) { session.state.first { it.status == SessionStatus.COMPLETED } }
        check(continuous.variables.entries() == stepped.variables.entries())
        val copy = directory.resolve("保存.bas"); check(workspace.saveCopy(copy).accepted); check(Files.readString(copy) == source)
        Files.writeString(path, "10 FORI=1TO2:GOSUB100:NEXTI:END\n100 A=7:A=LN0:RETURN\n")
        check(workspace.reload().accepted); session.submit(SessionCommand.Start)
        val failed = withTimeout(10000) { session.state.first { it.status == SessionStatus.FAILED } }
        check(failed.diagnostic!!.code == "LOG_DOMAIN")
        check(failed.source!!.slice(failed.diagnostic!!.span!!) == "LN")
        check(failed.variables[VariableId("A")]!!.text == "7")
        check(failed.loops.depth == 1 && failed.subroutines.depth == 1)
    } finally { directory.toFile().deleteRecursively() }
}
