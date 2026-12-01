package org.digihori.pb.desktop

import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.digihori.pb.core.*
import org.digihori.pb.session.*

internal suspend fun checkTrigonometry(session: ExecutionSession, workspace: SourceWorkspace, observerCycle: suspend () -> Unit) {
    val directory=Files.createTempDirectory("PB 角度確認 ")
    try {
        val path=directory.resolve("角度と三角関数.bas")
        val source="10 MODE4:INPUTB\n20 FORI=1TOB\n30 A=A+SIN30\n40 NEXTI\n50 MODE5:C=ATN1\n60 MODE6:D=ASN1\n70 MODE4:E=ATN1:PRINT(A+D+E\n80 END\n"
        Files.writeString(path,source);check(workspace.open(path).accepted)
        session.submit(SessionCommand.SetInstructionDelay(10000));session.submit(SessionCommand.Start);session.submit(SessionCommand.Pause)
        repeat(2){check(session.submit(SessionCommand.Step).accepted)}
        session.submit(SessionCommand.SupplyInput(session.state.value.input!!.id,DecimalValue.parse("2")!!))
        var steps=0
        while(session.state.value.nextInstruction?.let{it.lineNumber==60&&it.ordinalInLine==0}!=true){check(++steps<50);check(session.submit(SessionCommand.Step).accepted)}
        val rad=session.state.value;check(rad.angleUnit==AngleUnit.RAD)
        check(rad.variables[VariableId("C")]!!.text.toBigDecimal().compareTo(java.math.BigDecimal("0.785398163397"))==0)
        repeat(5){observerCycle();check(session.state.value.angleUnit==AngleUnit.RAD&&session.state.value.runId==rad.runId&&session.state.value.paused)}
        while(session.state.value.nextInstruction?.let{it.lineNumber==70&&it.ordinalInLine==2}!=true){check(++steps<60);check(session.submit(SessionCommand.Step).accepted)}
        check(session.state.value.angleUnit==AngleUnit.DEG);session.submit(SessionCommand.Step)
        check(session.state.value.numberOutput!!.readable=="146");check(rad.angleUnit==AngleUnit.RAD)
        session.submit(SessionCommand.SetInstructionDelay(1));session.submit(SessionCommand.Resume)
        val stepped=withTimeout(10000){session.state.first{it.status==SessionStatus.COMPLETED}}
        session.submit(SessionCommand.Start)
        val waiting=withTimeout(10000){session.state.first{it.input!=null}}
        session.submit(SessionCommand.SupplyInput(waiting.input!!.id,DecimalValue.parse("2")!!))
        val automatic=withTimeout(10000){session.state.first{it.status==SessionStatus.COMPLETED}}
        check(automatic.variables.entries()==stepped.variables.entries())
        val copy=directory.resolve("保存.bas");check(workspace.saveCopy(copy).accepted);check(Files.readString(copy)==source)
        Files.writeString(path,"10 MODE5:A=7:A=TAN1.5707963267948966192313217:END\n")
        check(workspace.reload().accepted);session.submit(SessionCommand.Start)
        val failed=withTimeout(10000){session.state.first{it.status==SessionStatus.FAILED}}
        check(failed.diagnostic!!.code=="TAN_POLE_GUARD"&&failed.angleUnit==AngleUnit.RAD)
        check(failed.source!!.slice(failed.diagnostic!!.span!!)=="TAN");check(failed.variables[VariableId("A")]!!.text=="7")
        Files.writeString(path,"10 A=SIN1:END\n");check(workspace.reload().accepted)
        check(session.state.value.angleUnit==AngleUnit.RAD)
        session.submit(SessionCommand.SetInstructionDelay(10000));session.submit(SessionCommand.Start);session.submit(SessionCommand.Pause)
        check(session.state.value.angleUnit==AngleUnit.RAD);session.submit(SessionCommand.Step)
        check(session.state.value.variables[VariableId("A")]!!.text.toBigDecimal().compareTo(java.math.BigDecimal("0.841470984808"))==0)
        session.submit(SessionCommand.Step)
    } finally {directory.toFile().deleteRecursively()}
}
