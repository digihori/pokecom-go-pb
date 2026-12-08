package org.digihori.pb.session

import kotlinx.coroutines.test.*
import org.digihori.pb.core.*
import kotlin.test.*

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class NumberSessionTest {
    private fun p(text: String) = BasicCompiler.compile(SourceDocument(SourceId("number-session"), SourceRevision(3), text)).program!!
    private fun TestScope.session() = ExecutionSession(backgroundScope, SessionClock { testScheduler.currentTime }, 10)
    @Test fun displayedRoundingPreservesCalculationPrecisionWhenSignColumnCausesScrolling() = runTest {
        val s = session(); s.submit(SessionCommand.Load(p("10 A=1/3:PRINTA:END")))
        s.submit(SessionCommand.SetInstructionDelay(1)); s.submit(SessionCommand.Start)
        advanceTimeBy(1000); runCurrent()
        val end = s.state.value
        assertEquals(SessionStatus.COMPLETED, end.status)
        assertEquals("0.3333333333", end.numberOutput?.readable); assertTrue(end.numberOutput!!.rounded)
        assertEquals(0, EvaluationArithmetic().compare(DecimalValue.parse("0.333333333333")!!, end.variables[VariableId("A")]!!))
        assertEquals(1, end.outputOffset)
        s.submit(SessionCommand.Start); assertNull(s.state.value.numberOutput)
        assertEquals("0.3333333333", end.numberOutput?.readable)
        s.close()
    }
    @Test fun invalidHostInputKeepsRequestButManualRangeDoesNotBecomeRuntimeError() = runTest {
        val s = session(); s.submit(SessionCommand.Load(p("10 INPUTA:PRINTA:END"))); s.submit(SessionCommand.Start); s.submit(SessionCommand.Pause)
        s.submit(SessionCommand.Step); val request = s.state.value.input!!
        assertEquals(Rejection.INVALID_INPUT, s.submit(SessionCommand.SupplyInput(request.id, DecimalValue.parse("1E1001")!!)).rejection)
        assertEquals(request, s.state.value.input)
        assertTrue(s.submit(SessionCommand.SupplyInput(request.id, DecimalValue.parse("1E100")!!)).accepted)
        s.submit(SessionCommand.Step)
        assertEquals(NumberRange.ABOVE_MAXIMUM, s.state.value.numberOutput?.range)
        assertEquals("1E100", s.state.value.variables[VariableId("A")]?.text)
        assertNull(s.state.value.diagnostic)
        advanceTimeBy(20); runCurrent(); s.submit(SessionCommand.Step)
        assertEquals(SessionStatus.COMPLETED, s.state.value.status)
        s.close()
    }
    @Test fun numberMetadataFollowsActualLcdContentAcrossInputAndTextPrint() = runTest {
        val s = session(); s.submit(SessionCommand.Load(p("10 PRINT1E99:INPUTA:PRINTA:PRINT\"OK\":END")))
        s.submit(SessionCommand.Start); s.submit(SessionCommand.Pause); s.submit(SessionCommand.Step)
        assertEquals("1E+99", s.state.value.numberOutput?.readable)
        assertEquals(PbCharacter.Special(PbSymbol.POSITIVE_EXPONENT), s.state.value.lcd[2])
        advanceTimeBy(20); runCurrent(); s.submit(SessionCommand.Step)
        assertNull(s.state.value.numberOutput); val request = s.state.value.input!!
        s.submit(SessionCommand.SupplyInput(request.id, DecimalValue.parse("2.50")!!)); s.submit(SessionCommand.Step)
        assertEquals("2.5", s.state.value.numberOutput?.readable); assertEquals("2.50", s.state.value.variables[VariableId("A")]?.text)
        advanceTimeBy(20); runCurrent(); s.submit(SessionCommand.Step)
        assertNull(s.state.value.numberOutput); assertEquals(PbCharacter.Text('O'), s.state.value.lcd[0])
        s.close()
    }
}
