package org.digihori.pb.session

import kotlinx.coroutines.test.*
import org.digihori.pb.core.*
import kotlin.test.*

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class StringInputSessionTest {
    private fun compile(text: String) = BasicCompiler.compile(SourceDocument(SourceId("string-input-session"), SourceRevision(1), text)).program!!
    private fun TestScope.session() = ExecutionSession(backgroundScope, SessionClock { testScheduler.currentTime }, 10)
    @Test fun confirmedLevelPromptDisappearsBeforePositionedPrint() = runTest {
        val s = session()
        val program = compile(
            """80 INPUT "LV(1-3)",K$
                |85 L=1:IF K$\GE"1";IF K$\LE"3";L=VAL(K$)
                |90 PRINT CSR 2;"o":END""".trimMargin(),
        )
        s.submit(SessionCommand.SetPbSpeed(100))
        s.submit(SessionCommand.StartProgram(program, pauseAtPrint = true))
        advanceTimeBy(8)
        runCurrent()
        val request = assertNotNull(s.state.value.input)
        assertEquals(PbCharacter.Text('L'), s.state.value.lcd[0])
        assertTrue(s.submit(SessionCommand.SupplyStringInput(request.id, LcdText.plain("2"))).accepted)
        assertNull(s.state.value.input)
        assertTrue((0 until LcdFrame.WIDTH).all { s.state.value.lcd[it] == PbCharacter.Text(' ') })
        advanceTimeBy(100)
        runCurrent()
        assertEquals(PbCharacter.Text('o'), s.state.value.lcd[2])
        s.close()
    }

    @Test fun correctionKeepsRequestValueAndOriginalInstruction() = runTest {
        val s = session(); val p = compile("10 A=7:INPUTA$:END")
        s.submit(SessionCommand.Load(p)); s.submit(SessionCommand.Start); s.submit(SessionCommand.Pause)
        s.submit(SessionCommand.Step); s.submit(SessionCommand.Step); val waiting = s.state.value; val request = waiting.input!!
        assertEquals(InputTarget.Text(StringVariableId("A$")), request.target)
        assertEquals("INPUTA$", p.source.slice(request.location.span))
        for (command in listOf(SessionCommand.SupplyInput(request.id, DecimalValue.parse("2")!!), SessionCommand.SupplyStringInput(request.id, LcdText.plain("12345678")))) {
            assertEquals(Rejection.INVALID_INPUT, s.submit(command).rejection)
            assertEquals(waiting, s.state.value)
        }
        assertTrue(s.submit(SessionCommand.SupplyStringInput(request.id, LcdText.plain("PB"))).accepted)
        assertNull(s.state.value.input); assertTrue(s.state.value.paused)
        assertEquals("PB", s.state.value.strings[StringVariableId("A$")].escaped())
        assertEquals("0", s.state.value.variables[VariableId("A")]!!.text)
        assertEquals("7", waiting.variables[VariableId("A")]!!.text)
        s.close()
    }
    @Test fun staleRequestAndPreviousRunCannotWriteNewDestination() = runTest {
        val s = session(); s.submit(SessionCommand.Load(compile("10 INPUTA$:INPUTB$:END"))); s.submit(SessionCommand.Start); s.submit(SessionCommand.Pause)
        s.submit(SessionCommand.Step); val old = s.state.value.input!!
        s.submit(SessionCommand.SupplyStringInput(old.id, LcdText.plain("A"))); s.submit(SessionCommand.Step)
        val current = s.state.value.input!!
        assertEquals(Rejection.STALE_INPUT, s.submit(SessionCommand.SupplyStringInput(old.id, LcdText.plain("BAD"))).rejection)
        assertEquals(current, s.state.value.input)
        s.submit(SessionCommand.Start); s.submit(SessionCommand.Pause); s.submit(SessionCommand.Step)
        assertEquals(Rejection.STALE_RUN, s.submit(SessionCommand.SupplyStringInput(current.id, LcdText.plain("BAD")), expectedRunId = current.runId).rejection)
        assertEquals(Rejection.STALE_INPUT, s.submit(SessionCommand.SupplyStringInput(current.id, LcdText.plain("BAD"))).rejection)
        assertEquals(0, s.state.value.strings[StringVariableId("B$")].length)
        s.close()
    }
    @Test fun stringInputSurvivesPauseBackgroundAndRejectsSteppingUntilReady() = runTest {
        val s = session(); s.submit(SessionCommand.Load(compile("10 INPUT$:PRINT$:END"))); s.submit(SessionCommand.SetInstructionDelay(1)); s.submit(SessionCommand.Start)
        advanceTimeBy(2); runCurrent(); val request = s.state.value.input!!
        s.submit(SessionCommand.Pause); s.submit(SessionCommand.SetForeground(false)); advanceTimeBy(1000); runCurrent()
        assertEquals(request, s.state.value.input); assertEquals(Rejection.INVALID_STATE, s.submit(SessionCommand.Step).rejection)
        s.submit(SessionCommand.SetForeground(true)); assertEquals(request, s.state.value.input)
        assertTrue(s.submit(SessionCommand.SupplyStringInput(request.id, LcdText.plain("1234567890123"))).accepted)
        assertTrue(s.state.value.paused); assertEquals(0, s.state.value.outputOffset)
        s.submit(SessionCommand.Step); assertTrue(s.state.value.waitingForOutput)
        advanceTimeBy(11); runCurrent(); assertEquals(1, s.state.value.outputOffset)
        advanceTimeBy(11); runCurrent(); s.submit(SessionCommand.Step)
        assertEquals(SessionStatus.COMPLETED, s.state.value.status); s.close()
    }
    @Test fun continuousAndSteppedInputLoopsProduceTheSameStrings() = runTest {
        val p = compile("10 $=\"\":FORI=1TO2:INPUTA$:$=$+A$:NEXTI:PRINT$:END")
        suspend fun execute(s: ExecutionSession, stepped: Boolean) {
            s.submit(SessionCommand.Load(p)); s.submit(SessionCommand.SetInstructionDelay(1)); s.submit(SessionCommand.Start)
            if (stepped) s.submit(SessionCommand.Pause)
            var inputs = 0; var cycles = 0
            while (s.state.value.status == SessionStatus.RUNNING) {
                assertTrue(++cycles < 50)
                val request = s.state.value.input
                if (request != null) {
                    val value = if (inputs++ == 0) "PB" else "100"
                    assertTrue(s.submit(SessionCommand.SupplyStringInput(request.id, LcdText.plain(value))).accepted)
                } else if (stepped && !s.state.value.waitingForOutput) s.submit(SessionCommand.Step)
                else { advanceTimeBy(100); runCurrent() }
            }
            assertEquals(2, inputs); assertEquals(SessionStatus.COMPLETED, s.state.value.status)
        }
        val a = session(); execute(a, false); val b = session(); execute(b, true)
        assertEquals("PB100", a.state.value.strings[StringVariableId("$")].escaped())
        assertEquals(a.state.value.strings[StringVariableId("$")].escaped(), b.state.value.strings[StringVariableId("$")].escaped())
        assertEquals(a.state.value.variables.entries(), b.state.value.variables.entries()); a.close(); b.close()
    }
    @Test fun emptyInputAndNumericInputRemainDifferentTypes() = runTest {
        val s = session(); s.submit(SessionCommand.Load(compile("10 INPUTA$:INPUTB:END"))); s.submit(SessionCommand.Start); s.submit(SessionCommand.Pause); s.submit(SessionCommand.Step)
        s.submit(SessionCommand.SupplyStringInput(s.state.value.input!!.id, LcdText.plain(""))); s.submit(SessionCommand.Step)
        val request = s.state.value.input!!
        assertEquals(InputTarget.Numeric(VariableId("B")), request.target)
        assertEquals(Rejection.INVALID_INPUT, s.submit(SessionCommand.SupplyStringInput(request.id, LcdText.plain("2"))).rejection)
        assertTrue(s.submit(SessionCommand.SupplyInput(request.id, DecimalValue.parse("2")!!)).accepted)
        assertEquals("2", s.state.value.variables[VariableId("B")]!!.text); s.close()
    }
}
