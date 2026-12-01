package org.digihori.pb.session

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.digihori.pb.core.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class ControlFlowSessionTest {
    private fun program(text: String) = BasicCompiler.compile(SourceDocument(SourceId("flow-session"), SourceRevision(4), text)).program!!
    private fun TestScope.session() = ExecutionSession(backgroundScope, SessionClock { testScheduler.currentTime }, 10)
    @Test fun continuousAndInstructionRunsAgreeAndExposeFrozenReturnLocations() = runTest {
        val p = program("10 A=0\n20 GOSUB100:A=A+10\n30 PRINTA:END\n100 A=A+1\n110 IFA<3THEN100\n120 RETURN")
        val continuous = session(); continuous.submit(SessionCommand.Load(p))
        continuous.submit(SessionCommand.SetInstructionDelay(1)); continuous.submit(SessionCommand.Start)
        advanceTimeBy(1000); runCurrent(); assertEquals(SessionStatus.COMPLETED, continuous.state.value.status)
        val stepped = session(); stepped.submit(SessionCommand.Load(p)); stepped.submit(SessionCommand.Start); stepped.submit(SessionCommand.Pause)
        stepped.submit(SessionCommand.Step); stepped.submit(SessionCommand.Step)
        val inCall = stepped.state.value
        assertEquals(1, inCall.subroutines.depth)
        assertEquals("A=A+10", p.source.slice(inCall.subroutines.entries().single().returnTo!!.span))
        var steps = 0
        while (stepped.state.value.status == SessionStatus.RUNNING) {
            assertTrue(++steps < 100)
            if (stepped.state.value.waitingForOutput) { advanceTimeBy(11); runCurrent() }
            else assertTrue(stepped.submit(SessionCommand.Step).accepted)
        }
        assertEquals(0, EvaluationArithmetic().compare(DecimalValue.parse("13")!!, stepped.state.value.variables[VariableId("A")]!!))
        assertEquals(continuous.state.value.variables.entries(), stepped.state.value.variables.entries())
        assertEquals(0, stepped.state.value.subroutines.depth); assertEquals(1, inCall.subroutines.depth)
        continuous.close(); stepped.close()
    }
    @Test fun infiniteGotoCanBePausedAndSteppedWithoutBlockingActor() = runTest {
        val s = session(); s.submit(SessionCommand.Load(program("10 GOTO10")))
        s.submit(SessionCommand.SetInstructionDelay(1)); s.submit(SessionCommand.Start)
        advanceTimeBy(30); runCurrent()
        assertTrue(s.submit(SessionCommand.Pause).accepted)
        val paused = s.state.value
        advanceTimeBy(1000); runCurrent(); assertEquals(paused.revision, s.state.value.revision)
        assertTrue(s.submit(SessionCommand.Step).accepted)
        assertEquals(0, s.state.value.nextInstruction?.index); assertTrue(s.state.value.paused)
        s.close()
    }
    @Test fun restartAfterOverflowClearsCallsWhileOldSnapshotStaysInspectable() = runTest {
        val s = session(); s.submit(SessionCommand.Load(program("10 GOSUB10"))); s.submit(SessionCommand.Start); s.submit(SessionCommand.Pause)
        repeat(9) { assertTrue(s.submit(SessionCommand.Step).accepted) }
        val failed = s.state.value
        assertEquals(SessionStatus.FAILED, failed.status); assertEquals(8, failed.subroutines.depth)
        assertTrue(s.submit(SessionCommand.Start).accepted); s.submit(SessionCommand.Pause)
        assertEquals(0, s.state.value.subroutines.depth); assertNull(s.state.value.diagnostic)
        assertEquals(8, failed.subroutines.depth)
        assertEquals(Rejection.STALE_RUN, s.submit(SessionCommand.Step, expectedRunId = failed.runId).rejection)
        s.close()
    }
}
