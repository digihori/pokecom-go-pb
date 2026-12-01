package org.digihori.pb.desktop

import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.digihori.pb.core.*
import org.digihori.pb.session.*

/** Uses the field's pure preparation and the actor, without synthesizing manual keyboard events. */
internal suspend fun checkStringInput(session: ExecutionSession, workspace: SourceWorkspace, cycleObserver: suspend () -> Unit) {
    val directory = Files.createTempDirectory("PB 文字入力確認 ")
    try {
        val path = directory.resolve("文字入力.bas")
        val source = "10 A=7:INPUTA$\r\n20 INPUT$\r\n30 PRINTA$+$\r\n40 INPUTB\r\n50 PRINTB:END\r\n"
        Files.writeString(path, source); check(workspace.open(path).accepted)
        session.submit(SessionCommand.SetInstructionDelay(10000)); session.submit(SessionCommand.Start); session.submit(SessionCommand.Pause)
        repeat(2) { check(session.submit(SessionCommand.Step).accepted) }
        val saved = session.state.value; val request = saved.input!!
        check(request.target == InputTarget.Text(StringVariableId("A$")))
        check(saved.source!!.slice(request.location.span) == "INPUTA$")
        for (invalid in listOf("12345678", "\\ZZ", "あ")) check(prepareInput(request, invalid) is InputPreparation.Invalid)
        check(session.submit(SessionCommand.SupplyInput(request.id, DecimalValue.parse("2")!!)).rejection == Rejection.INVALID_INPUT)
        check(session.state.value == saved)
        session.submit(SessionCommand.SetForeground(false)); session.submit(SessionCommand.SetForeground(true))
        repeat(5) { cycleObserver() }
        check(session.state.value.input == request)
        val prepared = prepareInput(request, "\\HTPB") as InputPreparation.Ready
        check(session.submit(prepared.command, expectedRunId = request.runId).accepted)
        check(session.state.value.strings[StringVariableId("A$")].escaped() == "\\HTPB")
        check(session.state.value.variables[VariableId("A")]!!.text == "0")
        check(saved.variables[VariableId("A")]!!.text == "7")
        check(session.submit(SessionCommand.Step).accepted)
        val dedicated = session.state.value.input!!
        check(dedicated.target == InputTarget.Text(StringVariableId("$")))
        check(session.submit(prepared.command).rejection == Rejection.STALE_INPUT)
        check(session.submit(SessionCommand.SupplyStringInput(dedicated.id, LcdText.plain("X".repeat(31)))).rejection == Rejection.INVALID_INPUT)
        val full = prepareInput(dedicated, "1234567890".repeat(3)) as InputPreparation.Ready
        check(session.submit(full.command, expectedRunId = dedicated.runId).accepted)
        check(session.state.value.strings[StringVariableId("$")].length == 30)
        check(session.submit(SessionCommand.Step).accepted)
        check(session.state.value.numberOutput == null)
        session.submit(SessionCommand.SetInstructionDelay(1)); session.submit(SessionCommand.Resume)
        val numeric = withTimeout(10000) { session.state.first { it.input?.target is InputTarget.Numeric } }.input!!
        check(session.submit(SessionCommand.SupplyStringInput(numeric.id, LcdText.plain("2.5"))).rejection == Rejection.INVALID_INPUT)
        val number = prepareInput(numeric, "2.5") as InputPreparation.Ready
        check(session.submit(number.command, expectedRunId = numeric.runId).accepted)
        val complete = withTimeout(10000) { session.state.first { it.status == SessionStatus.COMPLETED } }
        check(complete.variables[VariableId("B")]!!.text == "2.5")
        val copy = directory.resolve("原文保存.bas"); check(workspace.saveCopy(copy).accepted)
        check(Files.readString(copy) == source)
        Files.writeString(path, "10 A=7:INPUTA$:PRINTA$:END\n"); check(workspace.reload().accepted)
        session.submit(SessionCommand.Start)
        val empty = withTimeout(10000) { session.state.first { it.input != null } }.input!!
        check(session.submit((prepareInput(empty, "") as InputPreparation.Ready).command, expectedRunId = empty.runId).accepted)
        val finished = withTimeout(10000) { session.state.first { it.status == SessionStatus.COMPLETED } }
        check(finished.strings[StringVariableId("A$")].length == 0)
        check(finished.variables[VariableId("A")]!!.text == "0")
    } finally { directory.toFile().deleteRecursively() }
}
