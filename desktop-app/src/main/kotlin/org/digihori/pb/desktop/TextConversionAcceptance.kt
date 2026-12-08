package org.digihori.pb.desktop

import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.digihori.pb.core.*
import org.digihori.pb.session.*

internal suspend fun checkTextConversions(session:ExecutionSession,workspace:SourceWorkspace,cycleObserver:suspend()->Unit){
    val directory=Files.createTempDirectory("PB 文字数値変換 ")
    try{
        val path=directory.resolve("文字数値変換.bas")
        val source="10 INPUT$\r\n20 A=VAL($):B$=\"-12.34\":B=VAL(B$):C$=\"+12.34\":C=VAL(C$)\r\n30 D$=STR$(1.2500):E$=STR$(1E-7\r\n40 PRINTSTR$(A):PRINTA\r\n50 END\r\n"
        Files.writeString(path,source);check(workspace.open(path).accepted)
        session.submit(SessionCommand.SetInstructionDelay(10000));session.submit(SessionCommand.Start);session.submit(SessionCommand.Pause)
        session.submit(SessionCommand.Step);val request=session.state.value.input!!
        check(session.submit((prepareInput(request,"12.34") as InputPreparation.Ready).command,expectedRunId=request.runId).accepted)
        var steps=0
        while(session.state.value.nextInstruction?.lineNumber!=40){check(++steps<20);check(session.submit(SessionCommand.Step).accepted)}
        val saved=session.state.value;val arithmetic=EvaluationArithmetic()
        for((name,value) in listOf("A" to "12.34","B" to "-12.34","C" to "12.34"))check(arithmetic.compare(saved.variables[VariableId(name)]!!,DecimalValue.parse(value)!!)==0)
        check(saved.strings[StringVariableId("D$")].escaped()=="1.2500")
        check(saved.strings[StringVariableId("E$")].escaped()=="1E-7")
        repeat(5){cycleObserver()};check(session.state.value.nextInstruction==saved.nextInstruction)
        check(session.submit(SessionCommand.Step).accepted);check(session.state.value.numberOutput==null)
        session.submit(SessionCommand.SetInstructionDelay(1));session.submit(SessionCommand.Resume)
        val stepped=withTimeout(10000){session.state.first{it.status==SessionStatus.COMPLETED}}
        check(stepped.numberOutput!!.readable=="12.34")
        session.submit(SessionCommand.Start)
        val again=withTimeout(10000){session.state.first{it.input!=null}}.input!!
        check(session.submit((prepareInput(again,"12.34") as InputPreparation.Ready).command,expectedRunId=again.runId).accepted)
        val continuous=withTimeout(10000){session.state.first{it.status==SessionStatus.COMPLETED}}
        check(continuous.variables.entries()==stepped.variables.entries())
        val copy=directory.resolve("原文保存.bas");check(workspace.saveCopy(copy).accepted);check(Files.readString(copy)==source)
        for((statement,code) in listOf("A=VAL($)" to "VAL_FORMAT","A$=STR$(12345678)" to "STRING_CAPACITY")){
            Files.writeString(path,"10 A=7:$statement:END\n");check(workspace.reload().accepted);session.submit(SessionCommand.Start)
            val failed=withTimeout(10000){session.state.first{it.status==SessionStatus.FAILED}}
            check(failed.diagnostic!!.code==code);check(failed.variables[VariableId("A")]!!.text=="7")
            if(code=="VAL_FORMAT")check(failed.source!!.slice(failed.diagnostic!!.span!!)=="VAL")
        }
    }finally{directory.toFile().deleteRecursively()}
}
