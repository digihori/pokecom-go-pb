package org.digihori.pb.session

import kotlinx.coroutines.test.*
import org.digihori.pb.core.*
import kotlin.test.*

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class StringFunctionsSessionTest {
    private fun compile(text: String) = BasicCompiler.compile(SourceDocument(SourceId("string-functions-session"), SourceRevision(1), text)).program!!
    private fun TestScope.session() = ExecutionSession(backgroundScope, SessionClock { testScheduler.currentTime }, 10)
    @Test fun inputAndStringFunctionsAgreeBetweenContinuousAndInstructionExecution() = runTest {
        val p = compile("10 INPUT$:A=LEN($):B$=MID(2,2):C=LEN(B$+\"X\"):PRINTB$:PRINTC:END")
        suspend fun execute(s: ExecutionSession, stepped: Boolean) {
            s.submit(SessionCommand.Load(p)); s.submit(SessionCommand.SetInstructionDelay(1)); s.submit(SessionCommand.Start)
            if (stepped) s.submit(SessionCommand.Pause)
            var cycles = 0
            while (s.state.value.status == SessionStatus.RUNNING) {
                assertTrue(++cycles < 30)
                val request = s.state.value.input
                if (request != null) s.submit(SessionCommand.SupplyStringInput(request.id, LcdText.plain("ABCDE")))
                else if (stepped && !s.state.value.waitingForOutput) s.submit(SessionCommand.Step)
                else { advanceTimeBy(100); runCurrent() }
            }
            assertEquals(SessionStatus.COMPLETED, s.state.value.status)
        }
        val a = session(); execute(a, false); val b = session(); execute(b, true)
        assertEquals(a.state.value.variables.entries(), b.state.value.variables.entries())
        assertEquals("BC", b.state.value.strings[StringVariableId("B$")].escaped())
        assertEquals("5", b.state.value.variables[VariableId("A")]!!.text)
        assertEquals("3", b.state.value.variables[VariableId("C")]!!.text)
        assertEquals("3", b.state.value.numberOutput!!.readable); a.close(); b.close()
    }
    @Test fun numericAndStringOutputsSwitchMetadataAndScrollLongMidResult() = runTest {
        val s = session(); s.submit(SessionCommand.Load(compile("10 $=\"1234567890123\":PRINTLEN($):PRINTMID(1):END")))
        s.submit(SessionCommand.Start); s.submit(SessionCommand.Pause); s.submit(SessionCommand.Step); s.submit(SessionCommand.Step)
        assertEquals("13", s.state.value.numberOutput!!.readable); advanceTimeBy(11); runCurrent()
        s.submit(SessionCommand.Step); assertNull(s.state.value.numberOutput)
        advanceTimeBy(11); runCurrent(); assertEquals(1, s.state.value.outputOffset)
        advanceTimeBy(11); runCurrent(); s.submit(SessionCommand.Step)
        assertEquals(SessionStatus.COMPLETED, s.state.value.status); s.close()
    }
    @Test fun argumentFailurePreservesInspectableVariablesAndOriginalSpan() = runTest {
        val p = compile("10 $=\"ABCD\":A$=\"KEEP\":A$=MID(1,1/0):END")
        val s = session(); s.submit(SessionCommand.Load(p)); s.submit(SessionCommand.Start); s.submit(SessionCommand.Pause)
        s.submit(SessionCommand.Step); s.submit(SessionCommand.Step); val saved = s.state.value; s.submit(SessionCommand.Step)
        assertEquals(SessionStatus.FAILED, s.state.value.status)
        assertEquals("/", p.source.slice(s.state.value.diagnostic!!.span!!))
        assertEquals("KEEP", s.state.value.strings[StringVariableId("A$")].escaped())
        assertEquals("KEEP", saved.strings[StringVariableId("A$")].escaped()); s.close()
    }
    @Test fun forBoundsSeeTheProvisionallyClearedStringCounter() = runTest {
        val s = session(); s.submit(SessionCommand.Load(compile("10 I$=\"OLD\":FORI=1TO LEN(I$)+2:NEXTI:END")))
        s.submit(SessionCommand.SetInstructionDelay(1)); s.submit(SessionCommand.Start); advanceTimeBy(100); runCurrent()
        assertEquals(SessionStatus.COMPLETED, s.state.value.status)
        assertEquals(0, EvaluationArithmetic().compare(DecimalValue.parse("3")!!, s.state.value.variables[VariableId("I")]!!))
        assertEquals(0, s.state.value.strings[StringVariableId("I$")].length); s.close()
    }
}
