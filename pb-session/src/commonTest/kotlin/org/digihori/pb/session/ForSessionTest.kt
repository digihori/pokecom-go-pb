package org.digihori.pb.session

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.digihori.pb.core.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class ForSessionTest {
    private fun program(text: String) = BasicCompiler.compile(SourceDocument(SourceId("for-session"), SourceRevision(9), text)).program!!
    private fun TestScope.session() = ExecutionSession(backgroundScope, SessionClock { testScheduler.currentTime }, 10)
    @Test fun nestedLoopsWithCallsAgreeInContinuousAndInstructionExecution() = runTest {
        val p = program("10 FORI=1TO2:GOSUB100:NEXTI\n20 PRINTA:END\n100 FORJ=2TO1STEP-1:A=A+I*J:NEXTJ:RETURN")
        val automatic = session(); automatic.submit(SessionCommand.Load(p)); automatic.submit(SessionCommand.SetInstructionDelay(1)); automatic.submit(SessionCommand.Start)
        advanceTimeBy(1000); runCurrent(); assertEquals(SessionStatus.COMPLETED, automatic.state.value.status)
        val s = session(); s.submit(SessionCommand.Load(p)); s.submit(SessionCommand.Start); s.submit(SessionCommand.Pause)
        var steps = 0; var sawBoth = false; var saved: SessionSnapshot? = null
        while (s.state.value.status == SessionStatus.RUNNING) {
            assertTrue(++steps < 100)
            val before = s.state.value
            if (before.loops.depth == 2 && before.subroutines.depth == 1) { sawBoth = true; saved = before }
            if (before.waitingForOutput) { advanceTimeBy(11); runCurrent() } else assertTrue(s.submit(SessionCommand.Step).accepted)
        }
        assertTrue(sawBoth); assertEquals(2, saved!!.loops.depth)
        assertEquals(automatic.state.value.variables.entries(), s.state.value.variables.entries())
        assertEquals(0, s.state.value.loops.depth); assertEquals(0, s.state.value.subroutines.depth)
        automatic.close(); s.close()
    }
    @Test fun inputPauseAndResumeKeepTheCurrentLoopUntilNextExecutes() = runTest {
        val s = session(); s.submit(SessionCommand.Load(program("10 FORI=1TO2:INPUTA:NEXTI:END"))); s.submit(SessionCommand.Start); s.submit(SessionCommand.Pause)
        s.submit(SessionCommand.Step); s.submit(SessionCommand.Step)
        val waiting = s.state.value
        assertEquals(1, waiting.loops.entries().single().iteration)
        assertTrue(s.submit(SessionCommand.SupplyInput(waiting.input!!.id, DecimalValue.parse("7")!!)).accepted)
        advanceTimeBy(1000); runCurrent(); assertTrue(s.state.value.paused)
        assertEquals(1, s.state.value.loops.entries().single().iteration)
        s.submit(SessionCommand.Step); assertEquals(2, s.state.value.loops.entries().single().iteration)
        assertEquals(1, waiting.loops.entries().single().iteration)
        s.close()
    }
    @Test fun restartAfterLoopOverflowClearsFramesAndProtectsOldSnapshot() = runTest {
        val s = session(); s.submit(SessionCommand.Load(program("10 FORI=1TO1:FORJ=1TO1:FORK=1TO1:FORL=1TO1:FORM=1TO1:END")))
        s.submit(SessionCommand.Start); s.submit(SessionCommand.Pause); repeat(5) { s.submit(SessionCommand.Step) }
        val old = s.state.value; assertEquals(SessionStatus.FAILED, old.status); assertEquals(4, old.loops.depth)
        s.submit(SessionCommand.Start); s.submit(SessionCommand.Pause)
        assertEquals(0, s.state.value.loops.depth); assertNull(s.state.value.diagnostic); assertEquals(4, old.loops.depth)
        assertEquals(Rejection.STALE_RUN, s.submit(SessionCommand.Step, expectedRunId = old.runId).rejection)
        s.close()
    }
    @Test fun loopWithoutNumericProgressCanStillBePausedAndStepped() = runTest {
        val s = session(); s.submit(SessionCommand.Load(program("10 FORI=1TO2STEP1E-99:NEXTI")))
        s.submit(SessionCommand.SetInstructionDelay(1)); s.submit(SessionCommand.Start); advanceTimeBy(30); runCurrent()
        assertTrue(s.submit(SessionCommand.Pause).accepted); val before = s.state.value
        advanceTimeBy(1000); runCurrent(); assertEquals(before.revision, s.state.value.revision)
        assertTrue(s.submit(SessionCommand.Step).accepted); assertTrue(s.state.value.paused)
        assertTrue(s.state.value.loops.entries().single().iteration > before.loops.entries().single().iteration)
        s.close()
    }
}
