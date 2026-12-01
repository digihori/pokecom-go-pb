package org.digihori.pb.session

import kotlinx.coroutines.test.*
import org.digihori.pb.core.*
import kotlin.test.*

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class RandomSessionTest {
    private fun p(text:String)=BasicCompiler.compile(SourceDocument(SourceId("random-session"),SourceRevision(16),text)).program!!
    private fun TestScope.session()=ExecutionSession(backgroundScope,SessionClock{testScheduler.currentTime},10,initialRandomSeed=42)
    @Test fun sameSeedMakesContinuousAndInstructionRunsAgree()=runTest {
        val program=p("10 INPUTN\n20 A=RND(PI,-3)\n30 FORI=1TON\n40 B=INT(RAN#*6)+1:C=C+B\n50 NEXTI\n60 PRINTC:END")
        val auto=session();auto.submit(SessionCommand.Load(program));auto.submit(SessionCommand.SetInstructionDelay(1));auto.submit(SessionCommand.Start)
        advanceTimeBy(2);runCurrent();auto.submit(SessionCommand.SupplyInput(auto.state.value.input!!.id,DecimalValue.parse("3")!!));advanceTimeBy(1000);runCurrent()
        val s=session();s.submit(SessionCommand.Load(program));s.submit(SessionCommand.Start);s.submit(SessionCommand.Pause);s.submit(SessionCommand.Step)
        assertEquals(Rejection.INVALID_STATE,s.submit(SessionCommand.SetRandomSeed(43)).rejection)
        s.submit(SessionCommand.SupplyInput(s.state.value.input!!.id,DecimalValue.parse("3")!!))
        var steps=0
        while(s.state.value.status==SessionStatus.RUNNING){
            assertTrue(++steps<50)
            if(s.state.value.waitingForOutput){advanceTimeBy(11);runCurrent()}else assertTrue(s.submit(SessionCommand.Step).accepted)
        }
        assertEquals(auto.state.value.variables.entries(),s.state.value.variables.entries());assertEquals(auto.state.value.random,s.state.value.random)
        assertEquals(3,s.state.value.random.draws);assertEquals("7",s.state.value.numberOutput?.readable)
        auto.close();s.close()
    }
    @Test fun streamContinuesAcrossRunsAndLoadWhileReseedingCanReplay()=runTest {
        val s=session();val program=p("10 A=RAN#:END");s.submit(SessionCommand.Load(program));s.submit(SessionCommand.Start);s.submit(SessionCommand.Pause)
        s.submit(SessionCommand.Step);val first=s.state.value;s.submit(SessionCommand.Step)
        s.submit(SessionCommand.Start);s.submit(SessionCommand.Pause);assertEquals(first.random,s.state.value.random)
        s.submit(SessionCommand.Step);s.submit(SessionCommand.Step);assertEquals(2,s.state.value.random.draws)
        s.submit(SessionCommand.Load(program));assertEquals(2,s.state.value.random.draws)
        val old=s.state.value.random
        assertEquals(Rejection.INVALID_SEED,s.submit(SessionCommand.SetRandomSeed(0)).rejection)
        assertEquals(Rejection.INVALID_SEED,s.submit(SessionCommand.SetRandomSeed(Int.MAX_VALUE)).rejection)
        assertEquals(old,s.state.value.random)
        assertTrue(s.submit(SessionCommand.SetRandomSeed(42)).accepted);assertEquals(RandomState(42),s.state.value.random)
        s.submit(SessionCommand.Start);s.submit(SessionCommand.Pause);s.submit(SessionCommand.Step)
        assertEquals(first.variables.entries(),s.state.value.variables.entries());assertEquals(first.random,s.state.value.random)
        assertEquals(1,first.random.draws);s.close()
    }
    @Test fun failureRetainsConsumedRandomAndBothStacksWhileRestartContinuesStream()=runTest {
        val s=session();s.submit(SessionCommand.Load(p("10 FORI=1TO2:GOSUB100:NEXTI:END\n100 A=7:A=RND(RAN#,100):RETURN")))
        s.submit(SessionCommand.Start);s.submit(SessionCommand.Pause);repeat(4){s.submit(SessionCommand.Step)}
        val failed=s.state.value
        assertEquals(SessionStatus.FAILED,failed.status);assertEquals("RND_POSITION_RANGE",failed.diagnostic?.code)
        assertEquals(1,failed.random.draws);assertEquals(1,failed.loops.depth);assertEquals(1,failed.subroutines.depth)
        assertEquals("7",failed.variables[VariableId("A")]?.text)
        s.submit(SessionCommand.Start);s.submit(SessionCommand.Pause)
        assertEquals(failed.random,s.state.value.random);assertEquals(0,s.state.value.loops.depth)
        assertEquals(1,failed.random.draws);s.close()
    }
    @Test fun displayInputAndForegroundDoNotConsumeRandom()=runTest {
        val s=session();s.submit(SessionCommand.Load(p("10 PRINTRAN#:INPUTA:END")));s.submit(SessionCommand.Start);s.submit(SessionCommand.Pause)
        s.submit(SessionCommand.Step);val printed=s.state.value
        repeat(10){s.state.value};s.submit(SessionCommand.SetForeground(false));advanceTimeBy(1000);runCurrent()
        assertEquals(printed.random,s.state.value.random)
        s.submit(SessionCommand.SetForeground(true));advanceTimeBy(100);runCurrent();s.submit(SessionCommand.Step)
        assertNotNull(s.state.value.input);assertEquals(printed.random,s.state.value.random)
        s.submit(SessionCommand.SupplyInput(s.state.value.input!!.id,DecimalValue.parse("1")!!));s.submit(SessionCommand.Step)
        assertEquals(printed.random,s.state.value.random);s.close()
    }
}
