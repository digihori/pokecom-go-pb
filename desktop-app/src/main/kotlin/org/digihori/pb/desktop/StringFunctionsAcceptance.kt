package org.digihori.pb.desktop

import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.digihori.pb.core.*
import org.digihori.pb.session.*

internal suspend fun checkStringFunctions(session: ExecutionSession, workspace: SourceWorkspace, cycleObserver: suspend () -> Unit) {
    val directory = Files.createTempDirectory("PB 文字関数確認 ")
    try {
        val path = directory.resolve("文字関数.bas")
        val source = "10 INPUT$\r\n20 A=LEN($):B$=MID$(2,2)\r\n30 FORI=1TO LEN(B$):$=MID(2):NEXTI\r\n40 IFLEN(\"THEN;\")=5THENC=LEN(B$+\"X\")\r\n50 PRINTMID(1\r\n60 PRINTC:END\r\n"
        Files.writeString(path, source); check(workspace.open(path).accepted)
        session.submit(SessionCommand.SetInstructionDelay(10000)); session.submit(SessionCommand.Start); session.submit(SessionCommand.Pause)
        check(session.submit(SessionCommand.Step).accepted)
        val request = session.state.value.input!!
        check(session.submit((prepareInput(request, "A\\HTBCD") as InputPreparation.Ready).command, expectedRunId = request.runId).accepted)
        var steps = 0
        while (session.state.value.nextInstruction?.lineNumber != 50) {
            check(++steps < 30); check(session.submit(SessionCommand.Step).accepted)
        }
        val saved = session.state.value
        check(saved.strings[StringVariableId("B$")].escaped() == "\\HTB")
        check(saved.strings[StringVariableId("$")].escaped() == "BCD")
        check(saved.variables[VariableId("A")]!!.text == "5")
        check(saved.variables[VariableId("C")]!!.text == "3")
        check(saved.source!!.slice(saved.nextInstruction!!.span) == "PRINTMID(1")
        repeat(5) { cycleObserver() }
        check(session.state.value.nextInstruction == saved.nextInstruction)
        check(session.state.value.random == saved.random)
        session.submit(SessionCommand.SetInstructionDelay(1)); session.submit(SessionCommand.Resume)
        val stepped = withTimeout(10000) { session.state.first { it.status == SessionStatus.COMPLETED } }
        check(stepped.numberOutput!!.readable == "3")
        session.submit(SessionCommand.Start)
        val again = withTimeout(10000) { session.state.first { it.input != null } }.input!!
        check(session.submit((prepareInput(again, "A\\HTBCD") as InputPreparation.Ready).command, expectedRunId = again.runId).accepted)
        val continuous = withTimeout(10000) { session.state.first { it.status == SessionStatus.COMPLETED } }
        check(continuous.variables.entries() == stepped.variables.entries())
        check(continuous.strings[StringVariableId("$")].escaped() == "BCD")
        val copy = directory.resolve("原文保存.bas"); check(workspace.saveCopy(copy).accepted)
        check(Files.readString(copy) == source)
        Files.writeString(path, "10 $=\"ABCD\":A$=\"KEEP\":A$=MID(1,1/0):END\n"); check(workspace.reload().accepted)
        session.submit(SessionCommand.Start)
        val failed = withTimeout(10000) { session.state.first { it.status == SessionStatus.FAILED } }
        check(failed.diagnostic!!.code == "DIVISION_BY_ZERO")
        check(failed.source!!.slice(failed.diagnostic!!.span!!) == "/")
        check(failed.strings[StringVariableId("A$")].escaped() == "KEEP")
        check(saved.strings[StringVariableId("$")].escaped() == "BCD")
    } finally { directory.toFile().deleteRecursively() }
}
