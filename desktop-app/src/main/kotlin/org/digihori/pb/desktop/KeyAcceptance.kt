package org.digihori.pb.desktop

import java.nio.file.Files
import java.awt.event.KeyEvent as K
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.digihori.pb.core.*
import org.digihori.pb.session.*

internal suspend fun checkKeys(session:ExecutionSession,workspace:SourceWorkspace,cycleObserver:suspend()->Unit){
    val directory=Files.createTempDirectory("PB キー確認 ")
    try{
        val path=directory.resolve("キー読取.bas")
        val source="10 A=KEY\r\n20 A$=KEY$:B$=KEY\r\n30 C=KEY:PRINTC\r\n40 D=KEY:E$=KEY$:END\r\n"
        Files.writeString(path,source);check(workspace.open(path).accepted)
        val host=DesktopKeyPolling()
        session.submit(SessionCommand.SetInstructionDelay(10000));session.submit(SessionCommand.Start);session.submit(SessionCommand.Pause)
        host.event(K.KEY_PRESSED,K.VK_A,1).forEach{check(session.submit(it).accepted)}
        check(session.submit(SessionCommand.KeyDown("pad:acceptance:A",PbKeyId("A"))).accepted)
        check(session.submit(SessionCommand.Step).accepted);check(session.state.value.variables[VariableId("A")]!!.text=="65")
        repeat(2){check(session.submit(SessionCommand.Step).accepted)}
        val saved=session.state.value;check(saved.strings[StringVariableId("A$")].escaped()=="A");check(saved.keys.holds().size==2)
        repeat(5){cycleObserver()};check(session.state.value.keys.holds()==saved.keys.holds())
        host.event(K.KEY_RELEASED,K.VK_A,1).forEach{check(session.submit(it).accepted)}
        check(session.state.value.keys.reading!!.numericCode==65)
        repeat(2){check(session.submit(SessionCommand.Step).accepted)}
        check(session.state.value.numberOutput!!.readable=="65")
        session.submit(SessionCommand.KeyUp("pad:acceptance:A"));check(session.state.value.keys.reading==null)
        session.submit(SessionCommand.SetInstructionDelay(1));session.submit(SessionCommand.Resume)
        val stepped=withTimeout(10000){session.state.first{it.status==SessionStatus.COMPLETED}}
        check(stepped.variables[VariableId("D")]!!.text=="0");check(stepped.strings[StringVariableId("E$")].length==0)
        session.submit(SessionCommand.KeyDown("pad:acceptance:A",PbKeyId("A")));session.submit(SessionCommand.Start)
        withTimeout(10000){session.state.first{it.waitingForOutput&&it.numberOutput?.readable=="65"}}
        session.submit(SessionCommand.ClearKeys)
        val continuous=withTimeout(10000){session.state.first{it.status==SessionStatus.COMPLETED}}
        check(continuous.variables.entries()==stepped.variables.entries())
        val copy=directory.resolve("原文保存.bas");check(workspace.saveCopy(copy).accepted);check(Files.readString(copy)==source)
        Files.writeString(path,"10 A$=\"KEEP\":B=KEY:A$=KEY$:END\n");check(workspace.reload().accepted)
        session.submit(SessionCommand.KeyDown("host:exe",PbKeyId("EXE")));session.submit(SessionCommand.Start)
        val failed=withTimeout(10000){session.state.first{it.status==SessionStatus.FAILED}}
        check(failed.diagnostic!!.code=="KEY_TEXT_UNSUPPORTED");check(failed.source!!.slice(failed.diagnostic!!.span!!)=="KEY$")
        check(failed.variables[VariableId("B")]!!.text=="27");check(failed.strings[StringVariableId("A$")].escaped()=="KEEP")
        session.submit(SessionCommand.SetForeground(false));check(session.state.value.keys.reading==null)
        session.submit(SessionCommand.SetForeground(true))
        check(saved.keys.holds().size==2)
    }finally{directory.toFile().deleteRecursively()}
}
