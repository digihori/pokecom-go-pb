package org.digihori.pb.session

import kotlinx.coroutines.test.*
import org.digihori.pb.core.*
import kotlin.test.*

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class BasicMathSessionTest {
    private fun compile(text: String) = BasicCompiler.compile(SourceDocument(SourceId("math-session"), SourceRevision(10), text)).program!!
    private fun TestScope.session() = ExecutionSession(backgroundScope, SessionClock { testScheduler.currentTime }, 10)
    @Test fun inputLoopAndMathAgreeInContinuousAndInstructionExecution() = runTest {
        val text = "10 A=0\n20 INPUTB\n30 FORI=1TOB\n40 A=A+I\\UA2\n50 NEXTI\n60 C=ABS(INT(-1.2\n70 D=FRAC(-1.2:PRINT(A+C+D\n80 END\n"
        val p = compile(text)
        assertEquals(text, p.source.text)
        val continuous = session(); continuous.submit(SessionCommand.Load(p)); continuous.submit(SessionCommand.SetInstructionDelay(1)); continuous.submit(SessionCommand.Start)
        advanceTimeBy(10); runCurrent()
        continuous.submit(SessionCommand.SupplyInput(continuous.state.value.input!!.id, DecimalValue.parse("2")!!))
        advanceTimeBy(1000); runCurrent(); assertEquals(SessionStatus.COMPLETED, continuous.state.value.status)
        val s = session(); s.submit(SessionCommand.Load(p)); s.submit(SessionCommand.Start); s.submit(SessionCommand.Pause)
        s.submit(SessionCommand.Step); s.submit(SessionCommand.Step)
        s.submit(SessionCommand.SupplyInput(s.state.value.input!!.id, DecimalValue.parse("2")!!))
        var steps = 0
        while (s.state.value.status == SessionStatus.RUNNING) {
            assertTrue(++steps < 50)
            if (s.state.value.waitingForOutput) { advanceTimeBy(11); runCurrent() } else assertTrue(s.submit(SessionCommand.Step).accepted)
        }
        assertEquals(continuous.state.value.variables.entries(), s.state.value.variables.entries())
        assertEquals("6.8", s.state.value.numberOutput?.readable)
        assertEquals(0, s.state.value.loops.depth)
        continuous.close(); s.close()
    }
    @Test fun negativeBaseFractionalPowerPreservesCounterAndAssignmentForInspection() = runTest {
        val p = compile("10 FORI=1TO2:A=7:A=(-2)↑0.5:NEXTI:END")
        val s = session(); s.submit(SessionCommand.Load(p)); s.submit(SessionCommand.Start); s.submit(SessionCommand.Pause)
        repeat(3) { s.submit(SessionCommand.Step) }
        val failed = s.state.value
        assertEquals(SessionStatus.FAILED, failed.status)
        assertEquals("POWER_DOMAIN", failed.diagnostic?.code)
        assertEquals("↑", p.source.slice(failed.diagnostic!!.span!!))
        assertEquals("7", failed.variables[VariableId("A")]?.text); assertEquals(1, failed.loops.depth)
        s.submit(SessionCommand.Start); s.submit(SessionCommand.Pause)
        assertNull(s.state.value.diagnostic); assertEquals(0, s.state.value.loops.depth)
        assertEquals(1, failed.loops.depth)
        s.close()
    }
}
