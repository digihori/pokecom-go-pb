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
    @Test fun positionedPrintOverwritesOnlyTheSpecifiedCellsAndContinues() = runTest {
        val s = session()
        val p = program("10 PRINT \"ABCDEFGHIJKL\"\n20 FOR A=0 TO 2\n30 PRINT CSR A;\"\\BX\";\n40 NEXT A\n50 PRINT CSR 11;\"YZ\"")
        s.submit(SessionCommand.SetInstructionDelay(1))
        s.submit(SessionCommand.StartProgram(p, pauseAtPrint = true))
        advanceTimeBy(10)
        assertTrue(s.state.value.waitingForPrintConfirmation)
        s.submit(SessionCommand.Resume)
        advanceTimeBy(30)
        val result = s.state.value
        assertTrue(result.waitingForPrintConfirmation)
        assertEquals(PbCharacter.Special(PbSymbol.BOX), result.lcd[0])
        assertEquals(PbCharacter.Special(PbSymbol.BOX), result.lcd[2])
        assertEquals(PbCharacter.Text(' '), result.lcd[3])
        assertEquals(PbCharacter.Text('Y'), result.lcd[11])
        s.submit(SessionCommand.Resume)
        assertEquals(SessionStatus.COMPLETED, s.state.value.status)
        s.close()
    }

    @Test fun vacAndMultipleCsrItemsUseTheSameBankMemoryAndFrame() = runTest {
        val s = session()
        val p = program("10 N=7:A$=\"STALE\":VAC\n20 B$=\"Y\":PRINT CSR 0;\"abc\";CSR 1;A$(1);CSR 8;N;\n30 STOP:PRINT")
        s.submit(SessionCommand.SetInstructionDelay(1))
        s.submit(SessionCommand.StartProgram(p, pauseAtPrint = true))
        advanceTimeBy(20)
        val result = s.state.value
        assertTrue(result.programStopped)
        assertFalse(result.waitingForPrintConfirmation)
        assertEquals(PbCharacter.Text('a'), result.lcd[0])
        assertEquals(PbCharacter.Text('Y'), result.lcd[1])
        assertEquals(PbCharacter.Text('c'), result.lcd[2])
        assertEquals(PbCharacter.Text('0'), result.lcd[8])
        assertEquals(0, result.strings[StringVariableId("A$")].length)
        s.submit(SessionCommand.Resume)
        advanceTimeBy(10)
        assertEquals(SessionStatus.COMPLETED, s.state.value.status)
        assertEquals(PbCharacter.Text(' '), s.state.value.lcd[1])
        s.close()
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
