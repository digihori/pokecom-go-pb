package pb.evaluation.ui

import java.awt.Frame
import java.awt.event.KeyEvent
import pb.evaluation.*
import kotlin.test.*

class DesktopKeyboardProbeTest {
    @Test fun logicalTextAndPhysicalPositionUseDifferentChannels() {
        val frame=Frame();val keys=KeyInputProbe();var mode=ProbeHostMode.LOGICAL
        val adapter=DesktopKeyboardProbe(frame,{keys.accept(it)},{mode},{KeyEvent.VK_Q})
        fun e(id:Int,key:Int,char:Char)=KeyEvent(frame,id,0,0,key,char)
        try {
            adapter.dispatch(e(KeyEvent.KEY_PRESSED,KeyEvent.VK_A,'a'))
            assertEquals("",keys.snapshot.diagnosticText)
            adapter.dispatch(e(KeyEvent.KEY_TYPED,KeyEvent.VK_UNDEFINED,'a'))
            assertEquals("a",keys.snapshot.diagnosticText)
            adapter.dispatch(e(KeyEvent.KEY_RELEASED,KeyEvent.VK_A,'a'))
            mode=ProbeHostMode.PHYSICAL;keys.accept(ProbeInputEvent.HostMode(mode))
            adapter.dispatch(e(KeyEvent.KEY_PRESSED,KeyEvent.VK_A,'a'))
            assertEquals("Q",keys.snapshot.reading?.key);assertEquals("aQ",keys.snapshot.diagnosticText)
            assertFalse(adapter.dispatch(e(KeyEvent.KEY_TYPED,KeyEvent.VK_UNDEFINED,'a')))
        } finally {adapter.close();frame.dispose()}
        assertTrue(keys.snapshot.pressed.isEmpty())
    }
    @Test fun otherWindowsAndShortcutsCannotCaptureOrLeaveHeldKeys() {
        val own=Frame();val other=Frame();val keys=KeyInputProbe()
        val adapter=DesktopKeyboardProbe(own,{keys.accept(it)},{ProbeHostMode.LOGICAL})
        try {
            assertFalse(adapter.dispatch(KeyEvent(other,KeyEvent.KEY_PRESSED,0,0,KeyEvent.VK_A,'a')))
            assertTrue(keys.snapshot.pressed.isEmpty())
            adapter.dispatch(KeyEvent(own,KeyEvent.KEY_PRESSED,0,0,KeyEvent.VK_A,'a'))
            assertEquals(setOf("A"),keys.snapshot.pressed)
            assertFalse(adapter.dispatch(KeyEvent(own,KeyEvent.KEY_PRESSED,0,KeyEvent.CTRL_DOWN_MASK,KeyEvent.VK_C,'c')))
            assertTrue(keys.snapshot.pressed.isEmpty())
            adapter.dispatch(KeyEvent(own,KeyEvent.KEY_RELEASED,0,KeyEvent.CTRL_DOWN_MASK,KeyEvent.VK_A,'a'))
            assertTrue(keys.snapshot.pressed.isEmpty())
        } finally {adapter.close();own.dispose();other.dispose()}
    }
}
