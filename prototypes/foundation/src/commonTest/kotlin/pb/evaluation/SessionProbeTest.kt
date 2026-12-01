package pb.evaluation

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class SessionProbeTest {
    @Test fun inputRequestSurvivesPauseAndResubscription() = runTest {
        val session = SessionProbe(backgroundScope)
        session.submit(ProbeCommand.Start)
        advanceTimeBy(901); runCurrent()
        val request = assertNotNull(session.state.value.request)
        session.submit(ProbeCommand.Pause)
        assertEquals(request, session.state.first().request)
        advanceTimeBy(5000)
        assertEquals(request, session.state.value.request)
        assertTrue(session.submit(ProbeCommand.Input(request.id, "2")).accepted)
        assertFalse(session.submit(ProbeCommand.Input(request.id, "9")).accepted)
        assertTrue(session.state.value.paused)
        val result = session.submit(ProbeCommand.Step)
        assertTrue(result.accepted)
        assertEquals(result.revision, session.state.value.revision)
        assertEquals(0, DecimalProbe.parse(session.state.value.value).compareTo(DecimalProbe.parse("0.666666666667")))
        session.close()
    }
    @Test fun oldRunInputIsRejected() = runTest {
        val session = SessionProbe(backgroundScope, listOf(ProbeInstruction.Input))
        session.submit(ProbeCommand.Start); advanceTimeBy(301); runCurrent()
        val old = assertNotNull(session.state.value.request)
        session.submit(ProbeCommand.Start); advanceTimeBy(301); runCurrent()
        assertNotEquals(old.id, session.state.value.request?.id)
        assertFalse(session.submit(ProbeCommand.Input(old.id, "7")).accepted)
        session.close()
    }
    @Test fun slowExecutionDoesNotDelayPauseAndBackgroundHoldsState() = runTest {
        val session = SessionProbe(backgroundScope)
        session.submit(ProbeCommand.Speed(10000)); session.submit(ProbeCommand.Start)
        val before = currentTime
        session.submit(ProbeCommand.Pause)
        assertEquals(before, currentTime)
        advanceTimeBy(20000); assertEquals(0, session.state.value.instruction)
        session.submit(ProbeCommand.Resume); session.submit(ProbeCommand.Foreground(false))
        advanceTimeBy(20000); assertEquals(0, session.state.value.instruction)
        session.submit(ProbeCommand.Foreground(true)); advanceTimeBy(10001); runCurrent()
        assertEquals(1, session.state.value.instruction)
        session.close()
    }
    @Test fun longOutputScrollsAndPausePreservesPosition() = runTest {
        val session = SessionProbe(backgroundScope, listOf(ProbeInstruction.Print("123456789012345")))
        session.submit(ProbeCommand.Start); advanceTimeBy(301); runCurrent()
        assertEquals("123456789012", session.state.value.lcd)
        advanceTimeBy(300); runCurrent(); assertEquals("234567890123", session.state.value.lcd)
        session.submit(ProbeCommand.Pause)
        advanceTimeBy(5000); assertEquals(1, session.state.value.scroll)
        session.submit(ProbeCommand.Resume); advanceTimeBy(1501); runCurrent()
        assertEquals("456789012345", session.state.value.lcd)
        assertFalse(session.state.value.running)
        session.close()
    }
    @Test fun concurrentOperationsHaveDistinctAcknowledgedRevisions() = runTest {
        val session = SessionProbe(backgroundScope)
        val results = (1..100).map { n -> async { session.submit(ProbeCommand.Speed(n.toLong())) } }.awaitAll()
        assertTrue(results.all { it.accepted })
        assertEquals(100, results.map { it.revision }.toSet().size)
        assertEquals(100, session.state.value.revision)
        session.close()
    }
    @Test fun closingDuringInputAndInvalidInputDoNotLeakSession() = runTest {
        val session = SessionProbe(backgroundScope, listOf(ProbeInstruction.Input))
        session.submit(ProbeCommand.Start); advanceTimeBy(301); runCurrent()
        val request = assertNotNull(session.state.value.request)
        assertFalse(session.submit(ProbeCommand.Input(request.id, "NOT A NUMBER")).accepted)
        assertEquals(request, session.state.value.request)
        session.close()
        assertTrue(session.state.value.closed)
        assertNull(session.state.value.request)
        assertFails { session.submit(ProbeCommand.Resume) }
    }
    @Test fun arithmeticFailureStillAcknowledgesAndAllowsRestart() = runTest {
        val session = SessionProbe(backgroundScope, listOf(ProbeInstruction.Divide("0")))
        session.submit(ProbeCommand.Start); session.submit(ProbeCommand.Pause)
        val result = session.submit(ProbeCommand.Step)
        assertFalse(result.accepted)
        assertNotNull(session.state.value.error)
        assertFalse(session.state.value.running)
        assertTrue(session.submit(ProbeCommand.Start).accepted)
        assertNull(session.state.value.error)
        session.close()
    }
    @Test fun cancellingOwnerCompletesQueuedRequestsAndClosesState() = runTest {
        val owner = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val session = SessionProbe(owner)
        val pending = async(start = CoroutineStart.UNDISPATCHED) { runCatching { session.submit(ProbeCommand.Start) } }
        owner.cancel(); runCurrent()
        assertTrue(pending.await().isFailure)
        assertTrue(session.state.value.closed)
        assertFails { session.submit(ProbeCommand.Start) }
    }
}
