package pb.evaluation.ui

import com.jetbrains.JBR
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.Window
import java.awt.event.KeyEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import pb.evaluation.*

/** Only events from the input probe's own window. Uses JBR's public US-position API. */
class DesktopKeyboardProbe(private val window: Window,private val send: (ProbeInputEvent)->Unit,private val mode: ()->ProbeHostMode,private val physicalCodeOverride: ((KeyEvent)->Int?)? = null): AutoCloseable {
    private val keyboard=JBR.getKeyboard()
    val physicalSupported get()=keyboard!=null
    private val active=mutableSetOf<String>()
    private val dispatcher=KeyEventDispatcher {event -> dispatch(event)}
    fun dispatch(event:KeyEvent):Boolean {
        return if(event.component?.let {javax.swing.SwingUtilities.getWindowAncestor(it)}!==window && event.component!==window) false
        else if(event.id==KeyEvent.KEY_RELEASED && owner(event) in active) handle(event)
        else if(event.isMetaDown || event.isControlDown || event.isAltDown) {
            active.clear();send(ProbeInputEvent.Disconnect("keyboard"));false
        }
        else handle(event)
    }
    private val listener=object:WindowAdapter() {
        override fun windowLostFocus(e:WindowEvent) {active.clear();send(ProbeInputEvent.Focus(false))}
        override fun windowGainedFocus(e:WindowEvent) {send(ProbeInputEvent.Focus(true))}
    }
    init {KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(dispatcher);window.addWindowFocusListener(listener)}
    private fun owner(e:KeyEvent)="keyboard:${e.keyCode}:${e.keyLocation}"
    fun handle(e:KeyEvent): Boolean {
        if(e.id==KeyEvent.KEY_TYPED) {
            if(mode()!=ProbeHostMode.LOGICAL || e.keyChar==KeyEvent.CHAR_UNDEFINED || e.keyChar.isISOControl()) return false
            send(ProbeInputEvent.Text(e.keyChar.toString()));return true
        }
        if(e.id==KeyEvent.KEY_RELEASED) {val id=owner(e);if(!active.remove(id))return false;send(ProbeInputEvent.Up(id));return true}
        if(e.id!=KeyEvent.KEY_PRESSED) return false
        val physicalCode=if(mode()==ProbeHostMode.PHYSICAL) {
            try {if(physicalCodeOverride!=null) physicalCodeOverride.invoke(e) ?: return false else keyboard?.getKeyEventUSKeyCode(e) ?: return false}
            catch(_:UnsupportedOperationException) {return false}
        } else e.keyCode
        val physical=mapKey(physicalCode) ?: return false
        val id=owner(e)
        val logical=if(e.keyChar!=KeyEvent.CHAR_UNDEFINED && !e.keyChar.isISOControl()) e.keyChar.toString() else null
        val event=ProbeHostMapper.down(ProbeHostKey(id,physical,logical,id in active),mode()) ?: return false
        active+=id;send(event);return true
    }
    override fun close() {
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(dispatcher)
        window.removeWindowFocusListener(listener);active.clear();send(ProbeInputEvent.Disconnect("keyboard"))
    }
    companion object {
        fun mapKey(code:Int):String?=when(code) {
            in KeyEvent.VK_A..KeyEvent.VK_Z -> ('A'+(code-KeyEvent.VK_A)).toString()
            in KeyEvent.VK_0..KeyEvent.VK_9 -> (code-KeyEvent.VK_0).toString()
            in KeyEvent.VK_NUMPAD0..KeyEvent.VK_NUMPAD9 -> (code-KeyEvent.VK_NUMPAD0).toString()
            KeyEvent.VK_SHIFT -> "HOST_SHIFT";KeyEvent.VK_F1 -> "SHIFT";KeyEvent.VK_F2 -> "MODE";KeyEvent.VK_F3 -> "FUNC"
            KeyEvent.VK_ENTER -> "EXE";KeyEvent.VK_BACK_SPACE,KeyEvent.VK_DELETE -> "DEL";KeyEvent.VK_ESCAPE -> "STOP"
            KeyEvent.VK_LEFT -> "LA";KeyEvent.VK_RIGHT -> "RA";KeyEvent.VK_UP -> "UA";KeyEvent.VK_DOWN -> "DA"
            KeyEvent.VK_SPACE -> "SPC";KeyEvent.VK_PERIOD,KeyEvent.VK_DECIMAL -> "DOT";KeyEvent.VK_EQUALS -> "EQ"
            KeyEvent.VK_ADD -> "PLS";KeyEvent.VK_SUBTRACT,KeyEvent.VK_MINUS -> "MINUS";KeyEvent.VK_MULTIPLY -> "MLT";KeyEvent.VK_DIVIDE,KeyEvent.VK_SLASH -> "DIV"
            else -> null
        }
    }
}
