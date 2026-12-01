package org.digihori.pb.session

import kotlinx.coroutines.test.*
import org.digihori.pb.core.*
import kotlin.test.*

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class AngleSessionTest {
    private fun p(text: String) = BasicCompiler.compile(SourceDocument(SourceId("angles"), SourceRevision(14), text)).program!!
    private fun TestScope.session() = ExecutionSession(backgroundScope, SessionClock { testScheduler.currentTime }, 10)
    @Test fun modesAndTrigInsideLoopsAgreeInContinuousAndInstructionExecution() = runTest {
        val program=p("10 MODE4:INPUTB\n20 FORI=1TOB\n30 A=A+SIN30\n40 NEXTI\n50 MODE5:C=ATN1\n60 MODE6:D=ASN1\n70 MODE4:E=ATN1:PRINT(A+D+E\n80 END")
        val auto=session();auto.submit(SessionCommand.Load(program));auto.submit(SessionCommand.SetInstructionDelay(1));auto.submit(SessionCommand.Start)
        advanceTimeBy(3);runCurrent();auto.submit(SessionCommand.SupplyInput(auto.state.value.input!!.id,DecimalValue.parse("2")!!));advanceTimeBy(1000);runCurrent()
        assertEquals(SessionStatus.COMPLETED,auto.state.value.status)
        val s=session();s.submit(SessionCommand.Load(program));s.submit(SessionCommand.Start);s.submit(SessionCommand.Pause)
        repeat(2){s.submit(SessionCommand.Step)};s.submit(SessionCommand.SupplyInput(s.state.value.input!!.id,DecimalValue.parse("2")!!))
        var steps=0;var rad:SessionSnapshot?=null
        while(s.state.value.status==SessionStatus.RUNNING){
            assertTrue(++steps<60)
            if(s.state.value.angleUnit==AngleUnit.RAD) rad=s.state.value
            if(s.state.value.waitingForOutput){advanceTimeBy(11);runCurrent()}else assertTrue(s.submit(SessionCommand.Step).accepted)
        }
        assertEquals(auto.state.value.variables.entries(),s.state.value.variables.entries());assertEquals("146",s.state.value.numberOutput?.readable)
        assertEquals(AngleUnit.RAD,rad!!.angleUnit);assertEquals(AngleUnit.DEG,s.state.value.angleUnit)
        s.close();auto.close()
    }
    @Test fun angleSurvivesInputWaitForegroundRestartAndSourceLoad()=runTest {
        val s=session();s.submit(SessionCommand.Load(p("10 MODE5:INPUTA:END")));s.submit(SessionCommand.Start);s.submit(SessionCommand.Pause)
        s.submit(SessionCommand.Step);s.submit(SessionCommand.Step);val waiting=s.state.value
        s.submit(SessionCommand.SetForeground(false));advanceTimeBy(100);runCurrent();s.submit(SessionCommand.SetForeground(true))
        assertEquals(AngleUnit.RAD,s.state.value.angleUnit)
        s.submit(SessionCommand.SupplyInput(waiting.input!!.id,DecimalValue.parse("9")!!));s.submit(SessionCommand.Step)
        assertEquals(SessionStatus.COMPLETED,s.state.value.status)
        s.submit(SessionCommand.Load(p("10 A=SIN1:END")));assertEquals(AngleUnit.RAD,s.state.value.angleUnit)
        s.submit(SessionCommand.Start);s.submit(SessionCommand.Pause);s.submit(SessionCommand.Step)
        assertEquals(0,EvaluationArithmetic().compare(DecimalValue.parse("0.841470984808")!!,s.state.value.variables[VariableId("A")]!!))
        s.submit(SessionCommand.Step);s.submit(SessionCommand.Start);s.submit(SessionCommand.Pause)
        assertEquals(AngleUnit.RAD,s.state.value.angleUnit);assertEquals(AngleUnit.RAD,waiting.angleUnit)
        s.close()
        assertEquals(AngleUnit.DEG,session().also{it.close()}.state.value.angleUnit)
    }
    @Test fun invalidModePreservesAngleAndBothStacksUntilFreshRun()=runTest {
        val s=session();s.submit(SessionCommand.Load(p("10 MODE5:FORI=1TO2:GOSUB100:NEXTI:END\n100 MODE(0):RETURN")))
        s.submit(SessionCommand.Start);s.submit(SessionCommand.Pause);repeat(4){s.submit(SessionCommand.Step)}
        val failed=s.state.value
        assertEquals(SessionStatus.FAILED,failed.status);assertEquals("INVALID_MODE",failed.diagnostic?.code)
        assertEquals(AngleUnit.RAD,failed.angleUnit);assertEquals(1,failed.loops.depth);assertEquals(1,failed.subroutines.depth)
        s.submit(SessionCommand.Start);s.submit(SessionCommand.Pause)
        assertEquals(AngleUnit.RAD,s.state.value.angleUnit);assertEquals(0,s.state.value.loops.depth);assertEquals(0,s.state.value.subroutines.depth)
        assertEquals(1,failed.loops.depth);s.close()
    }
}
