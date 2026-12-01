package pb.evaluation

import kotlin.test.*
import kotlinx.coroutines.test.*

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class KeyInputProbeTest {
    private fun tap(k: KeyInputProbe,key: String) {k.accept(ProbeInputEvent.Down("soft:$key",key));k.accept(ProbeInputEvent.Up("soft:$key"))}
    @Test fun legacyFacesAndShiftFunctionExtendedHaveSeparateMeaning() {
        val k=KeyInputProbe()
        assertEquals(53,ProbeKeyboardRegistry.keys.size)
        assertTrue(ProbeKeyboardRegistry.keys.all {it.legacyFaces.size==5 && it.faceLabels.size==5})
        tap(k,"SHIFT");tap(k,"L");assertEquals("PRINT",k.snapshot.diagnosticText);assertFalse(k.snapshot.shift)
        tap(k,"FUNC");tap(k,"A");assertEquals("PRINTSIN",k.snapshot.diagnosticText);assertFalse(k.snapshot.function)
        tap(k,"MODE");tap(k,"DOT");tap(k,"A");assertTrue(k.snapshot.extended);assertEquals("PRINTSINa",k.snapshot.diagnosticText)
        tap(k,"SHIFT");tap(k,"A");assertEquals("PRINTSINa\\CI",k.snapshot.diagnosticText)
        k.accept(ProbeInputEvent.ClearDiagnostic);tap(k,"MODE");tap(k,"DOT");tap(k,"SHIFT");tap(k,"DOT")
        assertEquals("^",k.snapshot.diagnosticText)
    }
    @Test fun runProAnglePageAndUnmappedModePairsAreExplicit() {
        val k=KeyInputProbe()
        tap(k,"MODE");tap(k,"1");assertEquals("PRO",k.snapshot.editMode)
        tap(k,"MODE");tap(k,"5");assertEquals("RAD",k.snapshot.angle)
        tap(k,"MODE");tap(k,"6");assertEquals("GRAD",k.snapshot.angle)
        tap(k,"MODE");tap(k,"4");assertEquals("DEG",k.snapshot.angle)
        tap(k,"MODE");tap(k,"0");assertEquals("RUN",k.snapshot.editMode)
        tap(k,"SHIFT");tap(k,"3");assertEquals(3,k.snapshot.page)
        tap(k,"MODE");tap(k,"2");assertEquals("",k.snapshot.diagnosticText);assertFalse(k.snapshot.modePrefix)
    }
    @Test fun logicalCommittedTextIsNotInsertedAgainOnKeyDown() {
        val k=KeyInputProbe()
        val host=ProbeHostKey("keyboard:0","Q","a") // same physical position, different layout text
        k.accept(ProbeHostMapper.down(host,ProbeHostMode.LOGICAL)!!)
        assertEquals("A",k.snapshot.reading?.key);assertEquals("",k.snapshot.diagnosticText)
        k.accept(ProbeInputEvent.Text("a"));assertEquals("a",k.snapshot.diagnosticText)
        k.accept(ProbeInputEvent.Up(host.owner));assertNull(k.snapshot.reading)
        k.accept(ProbeInputEvent.HostMode(ProbeHostMode.PHYSICAL))
        k.accept(ProbeHostMapper.down(host,ProbeHostMode.PHYSICAL)!!)
        assertEquals("Q",k.snapshot.reading?.key);assertEquals("aQ",k.snapshot.diagnosticText)
        assertFalse(k.accept(ProbeInputEvent.Text("a")))
        k.accept(ProbeInputEvent.HostMode(ProbeHostMode.LOGICAL))
        val bang=ProbeHostMapper.down(ProbeHostKey("keyboard:bang","1","!"),ProbeHostMode.LOGICAL)!!
        assertEquals("Q",bang.key);k.accept(bang);k.accept(ProbeInputEvent.Text("!^"))
        assertTrue(k.snapshot.diagnosticText.endsWith("!^"))
    }
    @Test fun releaseOwnershipRepeatAndFocusCannotLeaveKeysStuck() {
        val k=KeyInputProbe()
        k.accept(ProbeInputEvent.Down("kbd:A","A"));k.accept(ProbeInputEvent.Down("pad:1:button:X","A"))
        k.accept(ProbeInputEvent.Up("kbd:A"));assertEquals(setOf("A"),k.snapshot.pressed)
        k.accept(ProbeInputEvent.Down("pad:1:button:X","A",true));assertEquals("AA",k.snapshot.diagnosticText)
        k.accept(ProbeInputEvent.Disconnect("pad:1"));assertTrue(k.snapshot.pressed.isEmpty())
        tap(k,"SHIFT");k.accept(ProbeInputEvent.Focus(false));assertFalse(k.snapshot.shift)
        assertFalse(k.accept(ProbeInputEvent.Down("kbd:A","A")))
        assertFalse(k.accept(ProbeInputEvent.Text("A")))
        k.accept(ProbeInputEvent.Focus(true));assertNull(k.snapshot.reading)
        k.accept(ProbeInputEvent.Down("kbd:SHIFT","HOST_SHIFT"));assertTrue(k.snapshot.shift)
        k.accept(ProbeInputEvent.HostMode(ProbeHostMode.PHYSICAL));assertTrue(k.snapshot.pressed.isEmpty());assertFalse(k.snapshot.shift)
    }
    @Test fun keyPollingUsesNormalFaceAndDeterministicLegacyPriority() {
        val k=KeyInputProbe();tap(k,"SHIFT")
        k.accept(ProbeInputEvent.Down("soft:L","L"));assertEquals("PRINT",k.snapshot.diagnosticText)
        assertEquals('L'.code,k.snapshot.reading?.legacyNumericCode)
        k.accept(ProbeInputEvent.Down("kbd:Q","Q"));assertEquals("Q",k.snapshot.reading?.key)
        k.accept(ProbeInputEvent.Up("kbd:Q"));assertEquals("L",k.snapshot.reading?.key)
        k.accept(ProbeInputEvent.Up("soft:L"));assertNull(k.snapshot.reading)
        val m=BasicProbeMachine(BasicProbeProgram.parse("10 A=KEY:END")) {k.snapshot.reading?.legacyNumericCode ?: 0}
        k.accept(ProbeInputEvent.Down("pad:0:button:X","4"));m.step()
        assertEquals(0,DecimalProbe.parse("52").compareTo(DecimalProbe.parse(m.variables.getValue('A'))))
    }
    @Test fun controllerHysteresisOppositeDirectionsRebindingAndDisconnect() {
        val k=KeyInputProbe();val pad=ProbeGamepad("p1",k)
        pad.axis("LX",0.59f);assertNull(k.snapshot.reading)
        pad.axis("LX",0.7f);assertEquals(setOf("6"),k.snapshot.pressed)
        pad.axis("LX",0.5f);assertEquals(setOf("6"),k.snapshot.pressed)
        pad.axis("LX",-0.7f);assertEquals(setOf("4"),k.snapshot.pressed)
        pad.axis("LY",-0.8f);assertEquals(setOf("4","8"),k.snapshot.pressed)
        pad.axis("LX",0.3f);assertEquals(setOf("8"),k.snapshot.pressed)
        assertFalse(pad.axis("LX",Float.NaN));assertFalse(pad.axis("LX",2f))
        pad.button("SOUTH",true);pad.button("SOUTH",false);assertEquals(setOf("8"),k.snapshot.pressed)
        pad.rebind(mapOf("SOUTH" to "5"));assertTrue(k.snapshot.pressed.isEmpty())
        pad.button("SOUTH",true);assertEquals(setOf("5"),k.snapshot.pressed)
        pad.disconnect();assertTrue(k.snapshot.pressed.isEmpty())
    }
    @Test fun unsupportedTextDoesNotPartiallyCommitAndNoRepeatForModeKeys() {
        val k=KeyInputProbe()
        assertFalse(k.accept(ProbeInputEvent.Text("AあB")));assertEquals("",k.snapshot.diagnosticText)
        k.accept(ProbeInputEvent.Down("soft:SHIFT","SHIFT"));k.accept(ProbeInputEvent.Down("soft:SHIFT","SHIFT",true));assertTrue(k.snapshot.shift)
        k.accept(ProbeInputEvent.Up("soft:SHIFT"));k.accept(ProbeInputEvent.Down("soft:Q","Q"))
        assertEquals("!",k.snapshot.diagnosticText)
        k.accept(ProbeInputEvent.Down("soft:Q","Q",true));assertEquals("!",k.snapshot.diagnosticText)
        k.accept(ProbeInputEvent.Down("kbd:DEL","DEL"));assertEquals(ProbeKeyEffect.Control("DEL"),k.snapshot.lastEffect)
        k.accept(ProbeInputEvent.Down("kbd:DEL","DEL",true));assertEquals(ProbeKeyEffect.Control("DEL"),k.snapshot.lastEffect)
    }
    @Test fun actorKeyboardReachesInputKeyAndStop() = runTest {
        val s=SessionProbe(backgroundScope,program=BasicProbeProgram.parse("10 INPUTA:B=KEY:STOP:END"))
        s.submit(ProbeCommand.Start);advanceTimeBy(301);runCurrent();assertNotNull(s.state.value.request)
        s.submit(ProbeCommand.KeyInput(ProbeInputEvent.Down("soft:2","2")))
        s.submit(ProbeCommand.KeyInput(ProbeInputEvent.Up("soft:2")))
        s.submit(ProbeCommand.KeyInput(ProbeInputEvent.Down("soft:EXE","EXE")))
        s.submit(ProbeCommand.KeyInput(ProbeInputEvent.Up("soft:EXE")))
        assertNull(s.state.value.request);assertEquals(0,DecimalProbe.parse("2").compareTo(DecimalProbe.parse(s.state.value.value)))
        s.submit(ProbeCommand.KeyInput(ProbeInputEvent.Down("kbd:4","4",edit=false)))
        advanceTimeBy(301);runCurrent()
        assertEquals(0,DecimalProbe.parse("52").compareTo(DecimalProbe.parse(s.state.value.variables.getValue('B'))))
        s.submit(ProbeCommand.KeyInput(ProbeInputEvent.PadButton("controller0","EAST",true)))
        assertTrue(s.state.value.paused)
        s.submit(ProbeCommand.Foreground(false));assertTrue(s.state.value.keyboard.pressed.isEmpty())
        s.close();assertFalse(s.state.value.keyboard.focused)
    }
}
