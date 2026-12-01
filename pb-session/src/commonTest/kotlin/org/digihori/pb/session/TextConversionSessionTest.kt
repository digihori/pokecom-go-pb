package org.digihori.pb.session

import kotlinx.coroutines.test.*
import org.digihori.pb.core.*
import kotlin.test.*

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class TextConversionSessionTest {
    private fun compile(text:String)=BasicCompiler.compile(SourceDocument(SourceId("conversion-session"),SourceRevision(1),text)).program!!
    private fun TestScope.session()=ExecutionSession(backgroundScope,SessionClock{testScheduler.currentTime},10)
    @Test fun inputValStrAndComparisonAgreeBetweenContinuousAndSteppedExecution()=runTest {
        val p=compile("10 INPUT$:A=VAL($):A$=STR$(A):B=VAL(A$):C=A$=\"12.34\":PRINTA$:PRINTB:END")
        suspend fun execute(s:ExecutionSession,stepped:Boolean){
            s.submit(SessionCommand.Load(p));s.submit(SessionCommand.SetInstructionDelay(1));s.submit(SessionCommand.Start)
            if(stepped)s.submit(SessionCommand.Pause)
            var cycles=0
            while(s.state.value.status==SessionStatus.RUNNING){
                assertTrue(++cycles<30);val request=s.state.value.input
                if(request!=null)s.submit(SessionCommand.SupplyStringInput(request.id,LcdText.plain("12.34")))
                else if(stepped&&!s.state.value.waitingForOutput)s.submit(SessionCommand.Step)
                else{advanceTimeBy(100);runCurrent()}
            }
            assertEquals(SessionStatus.COMPLETED,s.state.value.status)
        }
        val a=session();execute(a,false);val b=session();execute(b,true)
        assertEquals(a.state.value.variables.entries(),b.state.value.variables.entries())
        assertEquals("12.34",b.state.value.strings[StringVariableId("A$")].escaped())
        assertEquals("12.34",b.state.value.numberOutput!!.readable);a.close();b.close()
    }
    @Test fun valJunkIsRuntimeErrorAndDoesNotCommitAssignment()=runTest {
        val p=compile("10 A=7:A=VAL(\"12PB\"):END");val s=session()
        s.submit(SessionCommand.Load(p));s.submit(SessionCommand.Start);s.submit(SessionCommand.Pause);s.submit(SessionCommand.Step);val saved=s.state.value;s.submit(SessionCommand.Step)
        assertEquals(SessionStatus.FAILED,s.state.value.status);assertEquals("VAL_FORMAT",s.state.value.diagnostic!!.code)
        assertEquals("VAL",p.source.slice(s.state.value.diagnostic!!.span!!));assertEquals("7",s.state.value.variables[VariableId("A")]!!.text)
        assertEquals("7",saved.variables[VariableId("A")]!!.text);s.close()
    }
    @Test fun longStrResultScrollsAsTextAndDoesNotLeaveNumericMetadata()=runTest {
        val s=session();s.submit(SessionCommand.Load(compile("10 PRINT1:PRINTSTR$(1234567890123):END")))
        s.submit(SessionCommand.Start);s.submit(SessionCommand.Pause);s.submit(SessionCommand.Step);advanceTimeBy(11);runCurrent();s.submit(SessionCommand.Step)
        assertNull(s.state.value.numberOutput);advanceTimeBy(11);runCurrent();assertEquals(1,s.state.value.outputOffset)
        advanceTimeBy(11);runCurrent();s.submit(SessionCommand.Step);assertEquals(SessionStatus.COMPLETED,s.state.value.status);s.close()
    }
}
