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
}
