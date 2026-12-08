package org.digihori.pb.desktop

import kotlinx.coroutines.test.*
import org.digihori.pb.core.*
import org.digihori.pb.session.*
import kotlin.test.*

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class AtelierFlowTest {
    @Test fun sampleMetadataAndSessionReachTheDisplayedValue() = runTest {
        val sample = FoundationSample.program()
        assertEquals("INPUT B", sample.source.slice(sample[1].location.span))
        assertEquals(listOf(10, 20, 30, 40), (0 until sample.size).map { sample[it].location.lineNumber })
        val session = ExecutionSession(backgroundScope, SessionClock { testScheduler.currentTime }, 10)
        session.submit(SessionCommand.Load(sample))
        session.submit(SessionCommand.SetInstructionDelay(1)); session.submit(SessionCommand.Start)
        advanceTimeBy(5); runCurrent()
        val request = session.state.value.input!!
        session.submit(SessionCommand.SupplyInput(request.id, DecimalValue.parse("2.50")!!), expectedRunId = request.runId)
        advanceTimeBy(100); runCurrent()
        assertEquals(SessionStatus.COMPLETED, session.state.value.status)
        assertEquals("2.50", session.state.value.variables[VariableId("B")]?.text)
        assertEquals(PbCharacter.Text(' '), session.state.value.lcd[0])
        assertEquals(PbCharacter.Text('2'), session.state.value.lcd[1])
        assertEquals(PbCharacter.Text(' '), session.state.value.lcd[4])
        assertEquals("2.5", session.state.value.numberOutput?.readable)
        session.close()
    }
}
