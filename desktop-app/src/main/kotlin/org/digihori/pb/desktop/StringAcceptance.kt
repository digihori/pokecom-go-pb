package org.digihori.pb.desktop

import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.digihori.pb.core.*
import org.digihori.pb.session.*

/** Desktop actor/source-file route; no claim of manual typing or real PB observation. */
internal suspend fun checkStrings(session: ExecutionSession, workspace: SourceWorkspace, cycleObserver: suspend () -> Unit) {
    val directory = Files.createTempDirectory("PB 文字列確認 ")
    try {
        val path = directory.resolve("文字変数.bas")
        val source = "10 A$=\"PB\":B$=A$+\"\\HT\":$=B$+\":END\"\r\n20 FORI=1TO2:$=$+A$:NEXTI\r\n30 $=$+\"123\":PRINT$\r\n40 A=7:PRINTA$:END\r\n"
        Files.writeString(path, source); check(workspace.open(path).accepted)
        session.submit(SessionCommand.SetInstructionDelay(10000)); session.submit(SessionCommand.Start); session.submit(SessionCommand.Pause)
        var steps = 0
        while (session.state.value.nextInstruction?.let { it.lineNumber == 30 && it.ordinalInLine == 1 } != true) {
            check(++steps < 30); check(session.submit(SessionCommand.Step).accepted)
        }
        val saved = session.state.value
        check(saved.strings[StringVariableId("$")].escaped() == "PB\\HT:ENDPBPB123")
        check(saved.strings[StringVariableId("$")].length == 14)
        check(saved.variables.holdsString(VariableId("A")))
        repeat(5) { cycleObserver() }
        check(session.state.value.strings[StringVariableId("$")].escaped() == saved.strings[StringVariableId("$")].escaped())
        check(session.submit(SessionCommand.Step).accepted)
        check(session.state.value.numberOutput == null)
        session.submit(SessionCommand.SetInstructionDelay(1)); session.submit(SessionCommand.Resume)
        val stepped = withTimeout(10000) { session.state.first { it.status == SessionStatus.COMPLETED } }
        check(stepped.strings[StringVariableId("A$")].length == 0)
        check(stepped.variables[VariableId("A")]!!.text == "7")
        check(saved.strings[StringVariableId("A$")].escaped() == "PB")
        check(session.submit(SessionCommand.SetInstructionDelay(10000)).accepted)
        check(session.submit(SessionCommand.Start).accepted)
        check(session.submit(SessionCommand.Pause).accepted)
        check(session.state.value.strings[StringVariableId("$")].length == 0)
        check(session.submit(SessionCommand.SetInstructionDelay(1)).accepted)
        check(session.submit(SessionCommand.Resume).accepted)
        val continuous = withTimeout(10000) { session.state.first { it.status == SessionStatus.COMPLETED } }
        check(continuous.strings[StringVariableId("$")].escaped() == stepped.strings[StringVariableId("$")].escaped())
        val copy = directory.resolve("原文保存.bas"); check(workspace.saveCopy(copy).accepted)
        check(Files.readString(copy) == source)
        for ((statement, code) in listOf("A$=A$+\"123456\"" to "STRING_CAPACITY", "B=A+1" to "VARIABLE_TYPE")) {
            Files.writeString(path, "10 A$=\"PB\":$statement:END\n"); check(workspace.reload().accepted)
            session.submit(SessionCommand.Start)
            val failed = withTimeout(10000) { session.state.first { it.status == SessionStatus.FAILED } }
            check(failed.diagnostic!!.code == code)
            check(failed.strings[StringVariableId("A$")].escaped() == "PB")
            val expectedSpan = if (code == "VARIABLE_TYPE") "A" else "A$+\"123456\""
            check(failed.source!!.slice(failed.diagnostic!!.span!!) == expectedSpan)
        }
    } finally { directory.toFile().deleteRecursively() }
}
