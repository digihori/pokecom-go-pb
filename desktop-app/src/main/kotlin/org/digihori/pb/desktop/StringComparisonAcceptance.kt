package org.digihori.pb.desktop

import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.digihori.pb.core.*
import org.digihori.pb.session.*

internal suspend fun checkStringComparison(session: ExecutionSession, workspace: SourceWorkspace, cycleObserver: suspend () -> Unit) {
    val directory=Files.createTempDirectory("PB 文字比較確認 ")
    try {
        val path=directory.resolve("文字比較.bas")
        val source="10 INPUTA$:B=0\r\n20 IFA$=\"PB\"THENB=1\r\n30 IF\"+\"\\LE\"!\";B=B+1\r\n40 $=A$+\"\\HT\":C=MID(1,2)=A$\r\n50 PRINT$=A$+\"\\HT\"\r\n60 PRINTB:END\r\n"
        Files.writeString(path,source);check(workspace.open(path).accepted)
        session.submit(SessionCommand.SetInstructionDelay(10000));session.submit(SessionCommand.Start);session.submit(SessionCommand.Pause)
        check(session.submit(SessionCommand.Step).accepted)
        val request=session.state.value.input!!
        check(session.submit((prepareInput(request,"PB") as InputPreparation.Ready).command,expectedRunId=request.runId).accepted)
        var steps=0
        while(session.state.value.nextInstruction?.lineNumber!=50){check(++steps<30);check(session.submit(SessionCommand.Step).accepted)}
        val saved=session.state.value
        check(EvaluationArithmetic().compare(saved.variables[VariableId("B")]!!,DecimalValue.parse("2")!!)==0)
        check(saved.variables[VariableId("C")]!!.text=="1")
        check(saved.strings[StringVariableId("$")].escaped()=="PB\\HT")
        repeat(5){cycleObserver()}
        check(session.state.value.nextInstruction==saved.nextInstruction&&session.state.value.random==saved.random)
        check(session.submit(SessionCommand.Step).accepted);check(session.state.value.numberOutput!!.readable=="1")
        session.submit(SessionCommand.SetInstructionDelay(1));session.submit(SessionCommand.Resume)
        val stepped=withTimeout(10000){session.state.first{it.status==SessionStatus.COMPLETED}}
        check(stepped.numberOutput!!.readable=="2")
        session.submit(SessionCommand.Start)
        val again=withTimeout(10000){session.state.first{it.input!=null}}.input!!
        check(session.submit((prepareInput(again,"PB") as InputPreparation.Ready).command,expectedRunId=again.runId).accepted)
        val continuous=withTimeout(10000){session.state.first{it.status==SessionStatus.COMPLETED}}
        check(continuous.variables.entries()==stepped.variables.entries())
        val copy=directory.resolve("原文保存.bas");check(workspace.saveCopy(copy).accepted);check(Files.readString(copy)==source)
        Files.writeString(path,"10 $=\"PB\":A=7:A=MID(1,1/0)=\"P\":END\n");check(workspace.reload().accepted)
        session.submit(SessionCommand.Start)
        val failed=withTimeout(10000){session.state.first{it.status==SessionStatus.FAILED}}
        check(failed.diagnostic!!.code=="DIVISION_BY_ZERO");check(failed.source!!.slice(failed.diagnostic!!.span!!)=="/")
        check(failed.variables[VariableId("A")]!!.text=="7");check(saved.strings[StringVariableId("$")].escaped()=="PB\\HT")
    } finally {directory.toFile().deleteRecursively()}
}
