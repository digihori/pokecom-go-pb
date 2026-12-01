package org.digihori.pb.session

import kotlinx.coroutines.test.*
import org.digihori.pb.core.*
import kotlin.test.*

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class KeySessionTest {
    private fun compile(text:String)=BasicCompiler.compile(SourceDocument(SourceId("key-session"),SourceRevision(1),text)).program!!
    private fun TestScope.session()=ExecutionSession(backgroundScope,SessionClock{testScheduler.currentTime},10)
    @Test fun independentSourcesReadThroughActorAndReleaseWithoutAdvancingProgram()=runTest {
        val s=session();s.submit(SessionCommand.Load(compile("10 A=KEY:B$=KEY$:C=KEY:END")));s.submit(SessionCommand.Start);s.submit(SessionCommand.Pause)
        val next=s.state.value.nextInstruction
        s.submit(SessionCommand.KeyDown("keyboard:A",PbKeyId("A")));s.submit(SessionCommand.KeyDown("pad:1",PbKeyId("A")));s.submit(SessionCommand.KeyUp("keyboard:A"))
        assertEquals(next,s.state.value.nextInstruction);s.submit(SessionCommand.Step);s.submit(SessionCommand.Step)
        assertEquals("65",s.state.value.variables[VariableId("A")]!!.text);assertEquals("A",s.state.value.strings[StringVariableId("B$")].escaped())
        s.submit(SessionCommand.KeyUp("pad:1"));s.submit(SessionCommand.Step);assertEquals("0",s.state.value.variables[VariableId("C")]!!.text);s.close()
    }
    @Test fun pausePreservesKeysButBackgroundClearsAndRejectsNewPresses()=runTest {
        val s=session();s.submit(SessionCommand.Load(compile("10 A=KEY:END")));s.submit(SessionCommand.KeyDown("host:A",PbKeyId("A")))
        s.submit(SessionCommand.Start);s.submit(SessionCommand.Pause);val held=s.state.value.keys
        assertEquals(65,held.reading!!.numericCode);s.submit(SessionCommand.SetForeground(false));assertNull(s.state.value.keys.reading)
        assertEquals(Rejection.INVALID_STATE,s.submit(SessionCommand.KeyDown("host:B",PbKeyId("B"))).rejection)
        s.submit(SessionCommand.SetForeground(true));s.submit(SessionCommand.Step);assertEquals("0",s.state.value.variables[VariableId("A")]!!.text)
        assertEquals(65,held.reading!!.numericCode);s.close()
    }
    @Test fun runKeepsLiveHoldWhileLoadAndCloseClearIt()=runTest {
        val s=session();val p=compile("10 END");s.submit(SessionCommand.Load(p));s.submit(SessionCommand.KeyDown("host:A",PbKeyId("A")))
        s.submit(SessionCommand.Start);s.submit(SessionCommand.Pause);assertNotNull(s.state.value.keys.reading);s.submit(SessionCommand.Step)
        s.submit(SessionCommand.Load(p));assertNull(s.state.value.keys.reading)
        s.submit(SessionCommand.KeyDown("host:B",PbKeyId("B")));val closed=s.submit(SessionCommand.Close);assertNull(s.state.value.keys.reading)
        assertEquals(closed.stateRevision,s.state.value.revision);s.close()
    }
    @Test fun pollingKeysDoNotInsertOrAcknowledgeInputEvenForExe()=runTest {
        val s=session();s.submit(SessionCommand.Load(compile("10 INPUTA:B=KEY:END")));s.submit(SessionCommand.Start);s.submit(SessionCommand.Pause);s.submit(SessionCommand.Step)
        val request=s.state.value.input!!;s.submit(SessionCommand.KeyDown("host:exe",PbKeyId("EXE")))
        assertEquals(request,s.state.value.input);assertEquals("0",s.state.value.variables[VariableId("A")]!!.text)
        s.submit(SessionCommand.SupplyInput(request.id,DecimalValue.parse("2")!!));s.submit(SessionCommand.Step)
        assertEquals("27",s.state.value.variables[VariableId("B")]!!.text);s.close()
    }
    @Test fun invalidAndRepeatedEventsDoNotMutateOrLeakIntoNewRun()=runTest {
        val s=session();s.submit(SessionCommand.Load(compile("10 A=KEY:END")));s.submit(SessionCommand.Start);s.submit(SessionCommand.Pause)
        val run=s.state.value.runId;s.submit(SessionCommand.KeyDown("host:A",PbKeyId("A")));val saved=s.state.value
        assertTrue(s.submit(SessionCommand.KeyDown("host:A",PbKeyId("A"))).accepted);assertEquals(saved,s.state.value)
        assertEquals(Rejection.INVALID_KEY,s.submit(SessionCommand.KeyDown("host:A",PbKeyId("B"))).rejection)
        assertEquals(saved,s.state.value);s.submit(SessionCommand.Start);s.submit(SessionCommand.Pause)
        assertEquals(Rejection.STALE_RUN,s.submit(SessionCommand.KeyDown("stale:B",PbKeyId("B")),expectedRunId=run).rejection)
        s.submit(SessionCommand.KeyUp("host:A"));assertNull(s.state.value.keys.reading);s.close()
    }
    @Test fun boundedOwnerQueueAndControlTextFailureRemainInspectable()=runTest {
        val s=session();s.submit(SessionCommand.Load(compile("10 A$=\"KEEP\":A$=KEY$:END")));s.submit(SessionCommand.Start);s.submit(SessionCommand.Pause)
        repeat(KeyMatrix.MAX_OWNERS){assertTrue(s.submit(SessionCommand.KeyDown("pad:$it",PbKeyId("EXE"))).accepted)}
        assertEquals(Rejection.KEY_RESOURCE_LIMIT,s.submit(SessionCommand.KeyDown("extra",PbKeyId("A"))).rejection)
        s.submit(SessionCommand.Step);s.submit(SessionCommand.Step);assertEquals("KEY_TEXT_UNSUPPORTED",s.state.value.diagnostic!!.code)
        assertEquals("KEEP",s.state.value.strings[StringVariableId("A$")].escaped());s.submit(SessionCommand.ClearKeys);assertNull(s.state.value.keys.reading);s.close()
    }
}
