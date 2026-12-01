package org.digihori.pb.session

import kotlinx.coroutines.test.*
import org.digihori.pb.core.*
import kotlin.test.*

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class StringSessionTest {
    private fun compile(text: String) = BasicCompiler.compile(SourceDocument(SourceId("strings-session"), SourceRevision(1), text)).program!!
    private fun TestScope.session() = ExecutionSession(backgroundScope, SessionClock { testScheduler.currentTime }, 10)
    @Test fun steppingAndContinuousExecutionAgreeAndRunResetsStrings() = runTest {
        val source = "10 A$=\"PB\":$=A$+\"\\HT\":FORI=1TO2:$=$+A$:NEXTI:PRINT$:END"
        val p = compile(source)
        val continuous = session(); continuous.submit(SessionCommand.Load(p)); continuous.submit(SessionCommand.SetInstructionDelay(1)); continuous.submit(SessionCommand.Start)
        advanceTimeBy(1000); runCurrent()
        assertEquals(SessionStatus.COMPLETED, continuous.state.value.status)
        val stepped = session(); stepped.submit(SessionCommand.Load(p)); stepped.submit(SessionCommand.Start); stepped.submit(SessionCommand.Pause)
        var steps = 0
        while (stepped.state.value.status == SessionStatus.RUNNING) {
            assertTrue(++steps < 30)
            if (stepped.state.value.waitingForOutput) { advanceTimeBy(11); runCurrent() }
            else assertTrue(stepped.submit(SessionCommand.Step).accepted)
        }
        assertEquals("PB\\HTPBPB", stepped.state.value.strings[StringVariableId("$")].escaped())
        assertEquals(continuous.state.value.strings[StringVariableId("$")].escaped(), stepped.state.value.strings[StringVariableId("$")].escaped())
        assertNull(stepped.state.value.numberOutput)
        val old = stepped.state.value
        stepped.submit(SessionCommand.Start); stepped.submit(SessionCommand.Pause)
        assertEquals(0, stepped.state.value.strings[StringVariableId("$")].length)
        assertEquals("PB\\HTPBPB", old.strings[StringVariableId("$")].escaped())
        continuous.close(); stepped.close()
    }
    @Test fun overCapacityAndNumericTypeFailureKeepInspectableStringState() = runTest {
        for ((statement, code) in listOf("A$=A$+\"123456\"" to "STRING_CAPACITY", "B=A+1" to "VARIABLE_TYPE")) {
            val s = session(); s.submit(SessionCommand.Load(compile("10 A$=\"PB\":$statement:END"))); s.submit(SessionCommand.Start); s.submit(SessionCommand.Pause)
            s.submit(SessionCommand.Step); val saved = s.state.value; s.submit(SessionCommand.Step)
            assertEquals(SessionStatus.FAILED, s.state.value.status)
            assertEquals(code, s.state.value.diagnostic?.code)
            assertEquals("PB", s.state.value.strings[StringVariableId("A$")].escaped())
            assertEquals("PB", saved.strings[StringVariableId("A$")].escaped())
            s.close()
        }
    }
    @Test fun longerThanLcdStringScrollsAndNumericMetadataIsCleared() = runTest {
        val s = session(); s.submit(SessionCommand.Load(compile("10 PRINT1:$=\"1234567890123\":PRINT$:END")))
        s.submit(SessionCommand.Start); s.submit(SessionCommand.Pause); s.submit(SessionCommand.Step)
        assertNotNull(s.state.value.numberOutput); advanceTimeBy(11); runCurrent()
        s.submit(SessionCommand.Step); s.submit(SessionCommand.Step)
        assertNull(s.state.value.numberOutput)
        assertEquals(PbCharacter.Text('1'), s.state.value.lcd[0])
        advanceTimeBy(11); runCurrent(); assertEquals(1, s.state.value.outputOffset)
        assertEquals(PbCharacter.Text('2'), s.state.value.lcd[0])
        advanceTimeBy(11); runCurrent(); assertFalse(s.state.value.waitingForOutput)
        s.submit(SessionCommand.Step); assertEquals(SessionStatus.COMPLETED, s.state.value.status)
        s.close()
    }
    @Test fun numericInputClearsStringThroughActorAndReloadDiscardsPreviousStrings() = runTest {
        val s = session(); val p = compile("10 A$=\"PB\":INPUTA:PRINTA$:END")
        s.submit(SessionCommand.Load(p)); s.submit(SessionCommand.Start); s.submit(SessionCommand.Pause)
        s.submit(SessionCommand.Step); s.submit(SessionCommand.Step)
        assertEquals("PB", s.state.value.strings[StringVariableId("A$")].escaped())
        s.submit(SessionCommand.SupplyInput(s.state.value.input!!.id, DecimalValue.parse("2")!!))
        assertEquals(0, s.state.value.strings[StringVariableId("A$")].length)
        s.submit(SessionCommand.Step); advanceTimeBy(11); runCurrent(); s.submit(SessionCommand.Step)
        assertEquals(SessionStatus.COMPLETED, s.state.value.status)
        s.submit(SessionCommand.Load(p)); assertTrue(s.state.value.strings.entries().isEmpty())
        s.close()
    }
}
