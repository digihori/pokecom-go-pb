package org.digihori.pb.session

import kotlinx.coroutines.test.*
import org.digihori.pb.core.*
import kotlin.test.*

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class StringComparisonSessionTest {
    private fun compile(text:String)=BasicCompiler.compile(SourceDocument(SourceId("string-comparison-session"),SourceRevision(1),text)).program!!
    private fun TestScope.session()=ExecutionSession(backgroundScope,SessionClock{testScheduler.currentTime},10)
    @Test fun typedInputAndStringIfAgreeInContinuousAndSteppedExecution()=runTest {
        val p=compile("10 INPUTA$:B=0\n20 IFA$=\"PB\"THENB=1\n30 IF\"+\"<\"!\";B=B+1\n40 PRINTA$=\"PB\":PRINTB:END")
        suspend fun execute(s:ExecutionSession,stepped:Boolean){
            s.submit(SessionCommand.Load(p));s.submit(SessionCommand.SetInstructionDelay(1));s.submit(SessionCommand.Start)
            if(stepped)s.submit(SessionCommand.Pause)
            var cycles=0
            while(s.state.value.status==SessionStatus.RUNNING){
                assertTrue(++cycles<40);val request=s.state.value.input
                if(request!=null)s.submit(SessionCommand.SupplyStringInput(request.id,LcdText.plain("PB")))
                else if(stepped&&!s.state.value.waitingForOutput)s.submit(SessionCommand.Step)
                else{advanceTimeBy(100);runCurrent()}
            }
            assertEquals(SessionStatus.COMPLETED,s.state.value.status)
        }
        val a=session();execute(a,false);val b=session();execute(b,true)
        assertEquals(a.state.value.variables.entries(),b.state.value.variables.entries())
        assertEquals("2",b.state.value.numberOutput!!.readable);a.close();b.close()
    }
    @Test fun textAndComparisonOutputsSwitchNumericMetadataWithoutChangingStoredStrings()=runTest {
        val s=session();s.submit(SessionCommand.Load(compile("10 A$=\"PB\":PRINTA$:PRINTA$=\"PB\":PRINTA$:END")))
        s.submit(SessionCommand.Start);s.submit(SessionCommand.Pause);s.submit(SessionCommand.Step);s.submit(SessionCommand.Step)
        assertNull(s.state.value.numberOutput);advanceTimeBy(11);runCurrent();s.submit(SessionCommand.Step)
        assertEquals("1",s.state.value.numberOutput!!.readable);advanceTimeBy(11);runCurrent();s.submit(SessionCommand.Step)
        assertNull(s.state.value.numberOutput);assertEquals("PB",s.state.value.strings[StringVariableId("A$")].escaped());s.close()
    }
    @Test fun comparisonArgumentFailurePreservesValuesAndNextRunClearsDiagnostic()=runTest {
        val p=compile("10 $=\"PB\":A=7:A=MID(1,1/0)=\"P\":END");val s=session()
        s.submit(SessionCommand.Load(p));s.submit(SessionCommand.Start);s.submit(SessionCommand.Pause);repeat(3){s.submit(SessionCommand.Step)}
        val saved=s.state.value;assertEquals(SessionStatus.FAILED,saved.status);assertEquals("/",p.source.slice(saved.diagnostic!!.span!!))
        assertEquals("7",saved.variables[VariableId("A")]!!.text);assertEquals("PB",saved.strings[StringVariableId("$")].escaped())
        s.submit(SessionCommand.Start);s.submit(SessionCommand.Pause);assertNull(s.state.value.diagnostic)
        assertEquals("7",saved.variables[VariableId("A")]!!.text);s.close()
    }
}
