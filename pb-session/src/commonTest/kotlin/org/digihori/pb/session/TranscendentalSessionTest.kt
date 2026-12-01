package org.digihori.pb.session

import kotlinx.coroutines.test.*
import org.digihori.pb.core.*
import kotlin.test.*

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class TranscendentalSessionTest {
    private fun compile(text: String) = BasicCompiler.compile(SourceDocument(SourceId("functions"), SourceRevision(12), text)).program!!
    private fun TestScope.session() = ExecutionSession(backgroundScope, SessionClock { testScheduler.currentTime }, 10)
    @Test fun functionsInsideLoopsAgreeInContinuousAndInstructionExecution() = runTest {
        val p = compile("10 INPUTB\n20 FORI=1TOB\n30 A=A+SQR(I^2)\n40 NEXTI\n50 C=LOG100:D=EXP1\n60 E=LN2:PRINT(A+C+D+E\n70 END")
        val continuous = session(); continuous.submit(SessionCommand.Load(p)); continuous.submit(SessionCommand.SetInstructionDelay(1)); continuous.submit(SessionCommand.Start)
        advanceTimeBy(2); runCurrent(); continuous.submit(SessionCommand.SupplyInput(continuous.state.value.input!!.id, DecimalValue.parse("2")!!))
        advanceTimeBy(1000); runCurrent(); assertEquals(SessionStatus.COMPLETED, continuous.state.value.status)
        val s = session(); s.submit(SessionCommand.Load(p)); s.submit(SessionCommand.Start); s.submit(SessionCommand.Pause); s.submit(SessionCommand.Step)
        s.submit(SessionCommand.SupplyInput(s.state.value.input!!.id, DecimalValue.parse("2")!!))
        var steps = 0
        while (s.state.value.status == SessionStatus.RUNNING) {
            assertTrue(++steps < 50)
            if (s.state.value.waitingForOutput) { advanceTimeBy(11); runCurrent() } else assertTrue(s.submit(SessionCommand.Step).accepted)
        }
        assertEquals(continuous.state.value.variables.entries(), s.state.value.variables.entries())
        assertEquals("8.411429009", s.state.value.numberOutput?.readable)
        assertEquals(0, s.state.value.loops.depth)
        s.close(); continuous.close()
    }
    @Test fun domainFailureInsideSubroutinePreservesBothStacksAndRestartClearsThem() = runTest {
        val p = compile("10 FORI=1TO2:GOSUB100:NEXTI:END\n100 A=7:A=LN0:RETURN")
        val s = session(); s.submit(SessionCommand.Load(p)); s.submit(SessionCommand.Start); s.submit(SessionCommand.Pause)
        repeat(4) { s.submit(SessionCommand.Step) }
        val failed = s.state.value
        assertEquals(SessionStatus.FAILED, failed.status); assertEquals("LOG_DOMAIN", failed.diagnostic?.code)
        assertEquals("LN", p.source.slice(failed.diagnostic!!.span!!))
        assertEquals("7", failed.variables[VariableId("A")]?.text)
        assertEquals(1, failed.loops.depth); assertEquals(1, failed.subroutines.depth)
        s.submit(SessionCommand.Start); s.submit(SessionCommand.Pause)
        assertEquals(0, s.state.value.loops.depth); assertEquals(0, s.state.value.subroutines.depth)
        assertEquals(1, failed.loops.depth); assertEquals(1, failed.subroutines.depth)
        s.close()
    }
}
