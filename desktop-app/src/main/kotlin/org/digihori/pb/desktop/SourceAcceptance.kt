package org.digihori.pb.desktop

import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.digihori.pb.core.*
import org.digihori.pb.session.*

/** Opt-in acceptance check of this application's real file/session path. No user files are used. */
internal suspend fun checkSourceFlow(session: ExecutionSession, workspace: SourceWorkspace, observerCycle: suspend () -> Unit) {
    val directory = Files.createTempDirectory("PB ソース確認 ")
    try {
        val path = directory.resolve("計算 サンプル.bas")
        val original = "\uFEFF10 A=0.1+0.2\r\n20 INPUTB\r\n30 C=(A+B)*2:PRINTC\r\n40 END\r\n"
        Files.writeString(path, original)
        check(workspace.open(path).accepted)
        val loaded = session.state.value.source!!
        // Long delay makes Pause precede the first instruction without a wall-clock race.
        session.submit(SessionCommand.SetInstructionDelay(10000))
        check(session.submit(SessionCommand.Start).accepted)
        check(session.submit(SessionCommand.Pause).accepted)
        check(session.submit(SessionCommand.Step).accepted)
        check(session.state.value.nextInstruction?.lineNumber == 20)
        check(session.state.value.variables[VariableId("A")]!!.text.toBigDecimal().compareTo(java.math.BigDecimal("0.3")) == 0)
        check(session.submit(SessionCommand.Step).accepted)
        val waiting = session.state.value
        check(waiting.input != null && waiting.paused)
        val changed = original.replace("0.1", "0.4")
        Files.writeString(path, changed)
        check(!workspace.reload().accepted && session.state.value.source == loaded)
        repeat(5) {
            observerCycle()
            check(session.state.value.runId == waiting.runId && session.state.value.input == waiting.input)
        }
        check(session.submit(SessionCommand.SupplyInput(waiting.input!!.id, DecimalValue.parse("2")!!)).accepted)
        check(session.submit(SessionCommand.Step).accepted)
        val stepped = session.state.value
        check(stepped.variables[VariableId("C")]?.text == "4.6")
        check(stepped.nextInstruction?.lineNumber == 30 && stepped.nextInstruction?.ordinalInLine == 1)
        check(stepped.source!!.slice(stepped.nextInstruction!!.span) == "PRINTC")
        session.submit(SessionCommand.SetInstructionDelay(1))
        session.submit(SessionCommand.Resume)
        withTimeout(10000) { session.state.first { it.status == SessionStatus.COMPLETED } }
        check(!workspace.saveCopy(path, overwriteConfirmed = true).accepted)
        check(Files.readString(path) == changed)
        val copy = directory.resolve("保存 コピー.bas")
        check(workspace.saveCopy(copy).accepted && Files.readString(copy) == original)
        check(workspace.reload().accepted)
        check(session.state.value.source!!.revision != loaded.revision)
        session.submit(SessionCommand.Start)
        val second = withTimeout(10000) { session.state.first { it.input != null } }
        session.submit(SessionCommand.SupplyInput(second.input!!.id, DecimalValue.parse("2")!!))
        val end = withTimeout(10000) { session.state.first { it.status == SessionStatus.COMPLETED } }
        check(end.variables[VariableId("C")]?.text == "5.2")
        Files.writeString(path, "10 DATA1\n")
        check(!workspace.reload().accepted && workspace.state.value.failedSource != null)
        check(session.state.value.source == end.source)
    } finally { directory.toFile().deleteRecursively() }
}
