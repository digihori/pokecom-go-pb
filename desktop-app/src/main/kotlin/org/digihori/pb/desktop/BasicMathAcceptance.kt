package org.digihori.pb.desktop

import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.digihori.pb.core.*
import org.digihori.pb.session.*

/** Opt-in acceptance of integer power aliases, function boundaries and original omitted parentheses. */
internal suspend fun checkBasicMath(session: ExecutionSession, workspace: SourceWorkspace) {
    val directory = Files.createTempDirectory("PB 数式確認 ")
    try {
        val path = directory.resolve("べき乗と関数.bas")
        val source = "10 A=0\n20 INPUTB\n30 FORI=1TOB\n40 A=A+I\\UA2\n50 NEXTI\n60 C=ABS(INT(-1.2\n70 D=FRAC(-1.2:PRINT(A+C+D\n80 END\n"
        Files.writeString(path, source); check(workspace.open(path).accepted)
        check(session.state.value.source!!.text == source)
        session.submit(SessionCommand.SetInstructionDelay(10000)); session.submit(SessionCommand.Start); session.submit(SessionCommand.Pause)
        repeat(2) { check(session.submit(SessionCommand.Step).accepted) }
        session.submit(SessionCommand.SupplyInput(session.state.value.input!!.id, DecimalValue.parse("2")!!))
        var steps = 0
        while (session.state.value.nextInstruction?.let { it.lineNumber == 70 && it.ordinalInLine == 1 } != true) {
            check(++steps < 40); check(session.submit(SessionCommand.Step).accepted)
        }
        check(session.state.value.source!!.slice(session.state.value.nextInstruction!!.span) == "PRINT(A+C+D")
        check(session.submit(SessionCommand.Step).accepted)
        check(session.state.value.numberOutput!!.readable == "6.8")
        session.submit(SessionCommand.SetInstructionDelay(1)); session.submit(SessionCommand.Resume)
        val stepped = withTimeout(10000) { session.state.first { it.status == SessionStatus.COMPLETED } }
        check(stepped.loops.depth == 0)
        session.submit(SessionCommand.Start)
        val waiting = withTimeout(10000) { session.state.first { it.input != null } }
        session.submit(SessionCommand.SupplyInput(waiting.input!!.id, DecimalValue.parse("2")!!))
        val continuous = withTimeout(10000) { session.state.first { it.status == SessionStatus.COMPLETED } }
        check(continuous.variables.entries() == stepped.variables.entries())
        val copy = directory.resolve("保存.bas"); check(workspace.saveCopy(copy).accepted)
        check(Files.readString(copy) == source)
        Files.writeString(path, "10 A=2^0.5:B=9↑0.5:C=2\\UA(-0.5):PRINTA:END\n")
        check(workspace.reload().accepted); session.submit(SessionCommand.Start)
        val realPower = withTimeout(10000) { session.state.first { it.status == SessionStatus.COMPLETED } }
        val arithmetic = EvaluationArithmetic()
        for ((name, expected) in listOf("A" to "1.41421356237", "B" to "3", "C" to "0.707106781187")) {
            check(arithmetic.compare(realPower.variables[VariableId(name)]!!, DecimalValue.parse(expected)!!) == 0)
        }
        Files.writeString(path, "10 A=7:A=(-2)\\UA0.5:END\n")
        check(workspace.reload().accepted); session.submit(SessionCommand.Start)
        val failed = withTimeout(10000) { session.state.first { it.status == SessionStatus.FAILED } }
        check(failed.diagnostic!!.code == "POWER_DOMAIN")
        check(failed.source!!.slice(failed.diagnostic!!.span!!) == "\\UA")
        check(failed.variables[VariableId("A")]!!.text == "7")
    } finally { directory.toFile().deleteRecursively() }
}
