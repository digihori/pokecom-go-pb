package org.digihori.pb.desktop

import java.awt.event.KeyEvent as K
import org.digihori.pb.core.*
import org.digihori.pb.session.*
import kotlin.test.*

class DesktopKeyPollingTest {
    @Test fun mapsLetterDigitKeypadAndControlKeysToLogicalIds() {
        assertEquals("A",DesktopKeyPolling.map(K.VK_A));assertEquals("4",DesktopKeyPolling.map(K.VK_4));assertEquals("4",DesktopKeyPolling.map(K.VK_NUMPAD4))
        assertEquals("EXE",DesktopKeyPolling.map(K.VK_ENTER));assertEquals("UA",DesktopKeyPolling.map(K.VK_UP));assertNull(DesktopKeyPolling.map(K.VK_F12))
    }
    @Test fun repeatAndTypedEventsDoNotDuplicatePollingOrEditing() {
        val p=DesktopKeyPolling();val first=assertIs<SessionCommand.KeyDown>(p.event(K.KEY_PRESSED,K.VK_A,1).single());assertEquals(PbKeyId("A"),first.key)
        assertTrue(p.event(K.KEY_PRESSED,K.VK_A,1).isEmpty());assertTrue(p.event(K.KEY_TYPED,K.VK_UNDEFINED,0).isEmpty())
        assertEquals(first.owner,assertIs<SessionCommand.KeyUp>(p.event(K.KEY_RELEASED,K.VK_A,1,true).single()).owner)
        assertTrue(p.event(K.KEY_RELEASED,K.VK_A,1).isEmpty())
    }
    @Test fun shortcutModifiersAndFocusReleaseOnlyTheAdaptersOwnHolds() {
        val p=DesktopKeyPolling();p.event(K.KEY_PRESSED,K.VK_A,1);p.event(K.KEY_PRESSED,K.VK_4,1)
        val ups=p.event(K.KEY_PRESSED,K.VK_C,1,true);assertEquals(2,ups.size);assertTrue(ups.all{it is SessionCommand.KeyUp})
        assertTrue(p.releaseAll().isEmpty());p.event(K.KEY_PRESSED,K.VK_B,1);assertEquals(1,p.releaseAll().size)
    }
    @Test fun independentKeyLocationsHaveIndependentOwnersAndCleanup() {
        val p=DesktopKeyPolling();val a=assertIs<SessionCommand.KeyDown>(p.event(K.KEY_PRESSED,K.VK_ENTER,1).single());val b=assertIs<SessionCommand.KeyDown>(p.event(K.KEY_PRESSED,K.VK_ENTER,4).single())
        assertNotEquals(a.owner,b.owner);assertEquals(a.key,b.key);assertEquals(2,p.releaseAll().size)
    }
    @Test fun logicalPollingUsesOsCharacterAndKeepsStableControls() {
        assertEquals("A", DesktopKeyPolling.logicalKey(K.VK_Q, 'a'))
        assertEquals("PLS", DesktopKeyPolling.logicalKey(K.VK_EQUALS, '+'))
        assertEquals("EXE", DesktopKeyPolling.logicalKey(K.VK_ENTER, '\n'))
        assertNull(DesktopKeyPolling.logicalKey(K.VK_A, 'あ'))
    }

    @Test fun physicalPollingRequiresUsPositionForPrintableKeys() {
        assertEquals("L", DesktopKeyPolling.physicalKey(K.VK_M, K.VK_L))
        assertNull(DesktopKeyPolling.physicalKey(K.VK_M, null))
        assertNull(DesktopKeyPolling.physicalKey(K.VK_M, K.VK_UNDEFINED))
        assertEquals("STOP", DesktopKeyPolling.physicalKey(K.VK_ESCAPE, null))
    }

    @Test fun physicalShiftTransformsEditTextOnlyAndReleaseUsesTheRecordedOwner() {
        val polling = DesktopKeyPolling()
        val down = assertIs<SessionCommand.KeyDown>(
            polling.event(K.KEY_PRESSED, K.VK_M, K.KEY_LOCATION_STANDARD, mappedKey = "L").single()
        )
        assertEquals(DesktopKeyAction.Insert("PRINT"), keyAction(down.key, shifted = true))
        val reading = KeySnapshot(listOf(KeyHold(down.owner, down.key))).reading
        assertEquals(76, reading?.numericCode)
        assertEquals(PbCharacter.Text('L'), reading?.textCell)
        val up = assertIs<SessionCommand.KeyUp>(
            polling.event(K.KEY_RELEASED, K.VK_M, K.KEY_LOCATION_STANDARD, mappedKey = null).single()
        )
        assertEquals(down.owner, up.owner)
    }
    @Test fun shiftFaceInsertsCommandsAsTextAndLeavesPageKeysWithoutAnEditAction() {
        assertEquals(DesktopKeyAction.Insert("STOP"), keyAction(PbKeyId("X"), shifted = true))
        assertEquals(DesktopKeyAction.Stop, keyAction(PbKeyId("STOP"), shifted = true))
        assertEquals(DesktopKeyAction.Insert("INPUT"), keyAction(PbKeyId("M"), shifted = true))
        assertEquals(DesktopKeyAction.Insert("\""), keyAction(PbKeyId("W"), shifted = true))
        for (digit in '0'..'9') {
            val key = PbKeyId(digit.toString())
            assertNull(keyAction(key, shifted = true))
            assertEquals(DesktopKeyAction.Insert(digit.toString()), keyAction(key))
        }
    }

    @Test fun shiftFaceComparisonSymbolsUseInputEscapesAndStillPollTheNormalFace() {
        val key = PbKeyId("EQ")
        val input = assertIs<DesktopKeyAction.Insert>(keyAction(key, shifted = true))
        val decoded = assertIs<PbTextDecoding.Value>(PbTextCodec.decodeEscaped(input.text))
        assertEquals(PbSymbol.NOT_EQUAL.escape, decoded.text.escaped())
        val reading = KeySnapshot(listOf(KeyHold("desktop:keyboard:eq", key))).reading
        assertEquals(61, reading?.numericCode)
        assertEquals(PbCharacter.Text('='), reading?.textCell)
    }
    @Test fun functionFaceHasPriorityOverShiftAndKeepsControlActions() {
        assertEquals(DesktopKeyAction.Insert("SIN"), keyAction(PbKeyId("A"), shifted = true, functionHeld = true))
        assertEquals(DesktopKeyAction.Insert("RAN#"), keyAction(PbKeyId("N"), functionHeld = true))
        assertNull(keyAction(PbKeyId("Q"), functionHeld = true))
        assertEquals(DesktopKeyAction.Execute, keyAction(PbKeyId("EXE"), functionHeld = true))
        assertEquals(DesktopKeyAction.Stop, keyAction(PbKeyId("STOP"), functionHeld = true))
    }
    @Test fun extendedFaceTakesPriorityAndKeepsNormalKeyReading() {
        val key = PbKeyId("A")
        assertEquals(DesktopKeyAction.Insert("a"), keyAction(key, functionHeld = true, extended = true))
        assertEquals(DesktopKeyAction.Insert(PbSymbol.CIRCLE.escape),
            keyAction(key, shifted = true, functionHeld = true, extended = true))
        assertNull(keyAction(PbKeyId("DOT"), extended = true))
        assertNull(keyAction(PbKeyId("4"), shifted = true, extended = true))
        assertEquals(PbCharacter.Text('A'), KeySnapshot(listOf(KeyHold("desktop:keyboard:a", key))).reading?.textCell)
    }

    @Test fun extendedShiftInsertsAPbEscapeForTheLiteralBackslash() {
        val action = assertIs<DesktopKeyAction.Insert>(
            keyAction(PbKeyId("R"), shifted = true, extended = true)
        )
        val decoded = assertIs<PbTextDecoding.Value>(PbTextCodec.decodeEscaped(action.text))
        assertEquals(LcdText.plain("\\").escaped(), decoded.text.escaped())
        assertEquals(1, decoded.text.length)
    }
    @Test fun physicalPositionSurvivesVirtualCodeChangesDuringAHold() {
        val polling = DesktopKeyPolling()
        val location = K.KEY_LOCATION_STANDARD
        val down = assertIs<SessionCommand.KeyDown>(
            polling.event(K.KEY_PRESSED, K.VK_Q, location, mappedKey = "Q", usPosition = K.VK_Q).single()
        )
        assertTrue(polling.event(K.KEY_PRESSED, K.VK_A, location, mappedKey = "Q", usPosition = K.VK_Q).isEmpty())
        val up = polling.event(K.KEY_RELEASED, K.VK_A, location, usPosition = K.VK_Q).single()
        assertEquals(SessionCommand.KeyUp(down.owner), up)
        assertTrue(polling.releaseAll().isEmpty())
    }

    @Test fun missingReleasePositionUsesOnlyAnUnambiguousCapturedVirtualCode() {
        val polling = DesktopKeyPolling()
        val location = K.KEY_LOCATION_STANDARD
        val down = assertIs<SessionCommand.KeyDown>(
            polling.event(K.KEY_PRESSED, K.VK_A, location, mappedKey = "Q", usPosition = K.VK_Q).single()
        )
        assertTrue(polling.event(K.KEY_RELEASED, K.VK_A, location, usPosition = K.VK_W).isEmpty())
        assertEquals(listOf(SessionCommand.KeyUp(down.owner)), polling.event(K.KEY_RELEASED, K.VK_A, location))
    }
}
