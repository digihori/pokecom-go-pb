package org.digihori.pb.desktop

import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.digihori.pb.core.*
import org.digihori.pb.session.*

internal suspend fun checkRoundRandom(session:ExecutionSession,workspace:SourceWorkspace,observerCycle:suspend()->Unit){
    val directory=Files.createTempDirectory("PB 丸め乱数 ")
    try{
        val path=directory.resolve("定数とサイコロ.bas")
        val source="10 MODE4:INPUTN\n20 A=RND(PI,-3):P=\\PI\n30 FORI=1TON\n40 B=INT(RAN#*6)+1:C=C+B\n50 NEXTI\n60 PRINTC\n70 END\n"
        Files.writeString(path,source);check(workspace.open(path).accepted);check(session.submit(SessionCommand.SetRandomSeed(42)).accepted)
        session.submit(SessionCommand.SetInstructionDelay(10000));session.submit(SessionCommand.Start);session.submit(SessionCommand.Pause)
        repeat(2){check(session.submit(SessionCommand.Step).accepted)}
        check(session.submit(SessionCommand.SetRandomSeed(43)).rejection==Rejection.INVALID_STATE)
        session.submit(SessionCommand.SupplyInput(session.state.value.input!!.id,DecimalValue.parse("3")!!))
        var steps=0
        while(session.state.value.random.draws==0L){check(++steps<15);check(session.submit(SessionCommand.Step).accepted)}
        val held=session.state.value;check(held.random.draws==1L)
        repeat(5){observerCycle();check(session.state.value.random==held.random&&session.state.value.paused)}
        while(session.state.value.nextInstruction?.lineNumber!=60){check(++steps<50);check(session.submit(SessionCommand.Step).accepted)}
        check(session.state.value.random.draws==3L)
        check(session.state.value.variables[VariableId("A")]!!.text.toBigDecimal().compareTo(java.math.BigDecimal("3.14"))==0)
        check(session.state.value.variables[VariableId("P")]!!.text.toBigDecimal().compareTo(java.math.BigDecimal("3.14159265359"))==0)
        session.submit(SessionCommand.Step);check(session.state.value.numberOutput!!.readable=="7")
        session.submit(SessionCommand.SetInstructionDelay(1));session.submit(SessionCommand.Resume)
        val stepped=withTimeout(10000){session.state.first{it.status==SessionStatus.COMPLETED}}
        val copy=directory.resolve("保存.bas");check(workspace.saveCopy(copy).accepted);check(Files.readString(copy)==source)
        check(session.submit(SessionCommand.SetRandomSeed(42)).accepted);session.submit(SessionCommand.Start)
        val input=withTimeout(10000){session.state.first{it.input!=null}}
        session.submit(SessionCommand.SupplyInput(input.input!!.id,DecimalValue.parse("3")!!))
        val auto=withTimeout(10000){session.state.first{it.status==SessionStatus.COMPLETED}}
        check(auto.variables.entries()==stepped.variables.entries()&&auto.random==stepped.random)
        session.submit(SessionCommand.Start)
        val next=withTimeout(10000){session.state.first{it.input!=null}}
        check(next.random==auto.random)
        session.submit(SessionCommand.SupplyInput(next.input!!.id,DecimalValue.parse("3")!!))
        val continued=withTimeout(10000){session.state.first{it.status==SessionStatus.COMPLETED}};check(continued.random.draws==6L)
        Files.writeString(path,"10 A=7:A=RND(RAN#,100):END\n");check(workspace.reload().accepted);session.submit(SessionCommand.Start)
        val failed=withTimeout(10000){session.state.first{it.status==SessionStatus.FAILED}}
        check(failed.diagnostic!!.code=="RND_POSITION_RANGE"&&failed.source!!.slice(failed.diagnostic!!.span!!)=="100")
        check(failed.random.draws==7L&&failed.variables[VariableId("A")]!!.text=="7")
    }finally{directory.toFile().deleteRecursively()}
}
