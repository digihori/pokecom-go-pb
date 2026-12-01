package org.digihori.pb.desktop

import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.digihori.pb.core.*
import org.digihori.pb.session.*

/** Native acceptance of the numeric-value / logical-LCD presentation boundary. */
internal suspend fun checkNumberDisplay(session: ExecutionSession, workspace: SourceWorkspace) {
    val directory = Files.createTempDirectory("PB 数値表示 ")
    try {
        val path = directory.resolve("数値サンプル.bas")
        Files.writeString(path, "10 A=1/3:PRINTA\n20 INPUTB\n30 PRINTB\n40 END\n")
        check(workspace.open(path).accepted)
        session.submit(SessionCommand.SetInstructionDelay(10000)); session.submit(SessionCommand.Start); session.submit(SessionCommand.Pause)
        repeat(2) { check(session.submit(SessionCommand.Step).accepted) }
        val displayed = session.state.value
        check(displayed.numberOutput!!.readable == "0.3333333333" && displayed.numberOutput!!.rounded)
        check(displayed.variables[VariableId("A")]!!.text.toBigDecimal().compareTo(java.math.BigDecimal("0.333333333333")) == 0)
        check(displayed.outputOffset == 0)
        withTimeout(10000) { session.state.first { !it.waitingForOutput } }
        session.submit(SessionCommand.Step)
        check(session.state.value.numberOutput == null)
        val request = session.state.value.input!!
        check(session.submit(SessionCommand.SupplyInput(request.id, DecimalValue.parse("1E1001")!!)).rejection == Rejection.INVALID_INPUT)
        check(session.state.value.input == request)
        check(session.submit(SessionCommand.SupplyInput(request.id, DecimalValue.parse("1E99")!!)).accepted)
        session.submit(SessionCommand.Step)
        val exponent = session.state.value
        check(exponent.numberOutput!!.readable == "1E+99")
        check(exponent.lcd[1] == PbCharacter.Special(PbSymbol.POSITIVE_EXPONENT))
        check(exponent.numberOutput!!.text.length <= 12)
        session.submit(SessionCommand.SetInstructionDelay(1)); session.submit(SessionCommand.Resume)
        withTimeout(10000) { session.state.first { it.status == SessionStatus.COMPLETED } }
        Files.writeString(path, "10 A=1E100:PRINTA:END\n")
        check(workspace.reload().accepted); session.submit(SessionCommand.Start)
        val out = withTimeout(10000) { session.state.first { it.status == SessionStatus.COMPLETED } }
        check(out.numberOutput!!.range == NumberRange.ABOVE_MAXIMUM && out.numberOutput!!.readable == "RANGE?")
        check(out.variables[VariableId("A")]!!.text == "1E100" && out.diagnostic == null)
    } finally { directory.toFile().deleteRecursively() }
}
