package pb.evaluation
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class BasicSessionProbeTest {
    @Test fun sourceProgramCanRunOrStepWithSameResultAndEditWhilePaused() = runTest {
        val program = BasicProbeProgram.parse(BasicProbeSamples.source)
        suspend fun execute(stepping: Boolean): ProbeState {
            val session = SessionProbe(backgroundScope, program = program)
            session.submit(ProbeCommand.Start)
            if (stepping) session.submit(ProbeCommand.Pause)
            var guard = 0
            while (session.state.value.request == null) {
                assertTrue(++guard < 100)
                if (stepping) session.submit(ProbeCommand.Step) else { advanceTimeBy(301); runCurrent() }
            }
            assertEquals(50, session.state.value.location?.line)
            val request = session.state.value.request!!
            session.submit(ProbeCommand.Input(request.id, "2"))
            if (stepping) assertTrue(session.submit(ProbeCommand.SetVariable('B', "2")).accepted)
            if (stepping) session.submit(ProbeCommand.Resume)
            advanceTimeBy(10000); runCurrent()
            val final = session.state.value
            assertFalse(final.running); assertNull(final.error)
            session.close(); return final
        }
        val continuous = execute(false); val stepped = execute(true)
        assertEquals(continuous.variables, stepped.variables)
        assertEquals(0, DecimalProbe.parse(continuous.value).compareTo(DecimalProbe.parse("6.66666666667")))
    }
    @Test fun manualEditRequiresPauseAndDoesNotConsumePendingInput() = runTest {
        val session = SessionProbe(backgroundScope, program = BasicProbeProgram.parse("10 INPUTA:A=A+1:END"))
        session.submit(ProbeCommand.Start); advanceTimeBy(301); runCurrent()
        val request = session.state.value.request!!
        assertFalse(session.submit(ProbeCommand.SetVariable('A',"9")).accepted)
        session.submit(ProbeCommand.Pause)
        assertTrue(session.submit(ProbeCommand.SetVariable('A',"9")).accepted)
        assertEquals(request,session.state.value.request)
        session.submit(ProbeCommand.Input(request.id,"2")); session.submit(ProbeCommand.Step)
        assertEquals(0,DecimalProbe.parse(session.state.value.value).compareTo(DecimalProbe.parse("3")))
        session.close()
    }
    @Test fun longButAllowedInputStillCompletesItsAcknowledgement() = runTest {
        val session = SessionProbe(backgroundScope, program = BasicProbeProgram.parse("10 INPUTA:END"))
        session.submit(ProbeCommand.Start); advanceTimeBy(301); runCurrent()
        val request = session.state.value.request!!
        assertTrue(session.submit(ProbeCommand.Input(request.id,"1".repeat(100))).accepted)
        assertNull(session.state.value.request)
        session.close()
    }
}
