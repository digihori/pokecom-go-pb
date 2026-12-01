package org.digihori.pb.desktop

import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.Window
import java.awt.event.KeyEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import javax.swing.SwingUtilities
import org.digihori.pb.core.*
import org.digihori.pb.session.*

/** Initial host-key polling adapter, not the final Logical/Physical editor mapping. */
internal class DesktopKeyPolling {
    private val held = mutableSetOf<String>()
    @Synchronized fun event(id: Int, code: Int, location: Int, modified: Boolean = false): List<SessionCommand> {
        val owner = "desktop:keyboard:$code:$location"
        if (id == KeyEvent.KEY_RELEASED) return if (held.remove(owner)) listOf(SessionCommand.KeyUp(owner)) else emptyList()
        if (id != KeyEvent.KEY_PRESSED) return emptyList()
        if (modified) return releaseAll()
        val key = map(code) ?: return emptyList()
        if (!held.add(owner)) return emptyList()
        return listOf(SessionCommand.KeyDown(owner, PbKeyId(key)))
    }
    @Synchronized fun releaseAll(): List<SessionCommand> = held.map { SessionCommand.KeyUp(it) }.also { held.clear() }
    companion object {
        fun map(code: Int): String? = when (code) {
            in KeyEvent.VK_A..KeyEvent.VK_Z -> ('A' + code - KeyEvent.VK_A).toString()
            in KeyEvent.VK_0..KeyEvent.VK_9 -> (code - KeyEvent.VK_0).toString()
            in KeyEvent.VK_NUMPAD0..KeyEvent.VK_NUMPAD9 -> (code - KeyEvent.VK_NUMPAD0).toString()
            KeyEvent.VK_ENTER -> "EXE"
            KeyEvent.VK_BACK_SPACE, KeyEvent.VK_DELETE -> "DEL"
            KeyEvent.VK_ESCAPE -> "STOP"
            KeyEvent.VK_LEFT -> "LA"; KeyEvent.VK_RIGHT -> "RA"; KeyEvent.VK_UP -> "UA"; KeyEvent.VK_DOWN -> "DA"
            KeyEvent.VK_SPACE -> "SPC"; KeyEvent.VK_PERIOD, KeyEvent.VK_DECIMAL -> "DOT"; KeyEvent.VK_EQUALS -> "EQ"
            KeyEvent.VK_ADD -> "PLS"; KeyEvent.VK_SUBTRACT, KeyEvent.VK_MINUS -> "MINUS"
            KeyEvent.VK_MULTIPLY -> "MLT"; KeyEvent.VK_DIVIDE, KeyEvent.VK_SLASH -> "DIV"
            else -> null
        }
    }
}

/** Observes only the main window; text fields keep ordinary OS editing and KEY_TYPED behavior. */
internal class DesktopKeyBridge(private val window: Window, private val send: (SessionCommand) -> Unit): AutoCloseable {
    private val polling = DesktopKeyPolling()
    private val dispatcher = KeyEventDispatcher { event ->
        if (event.component === window || event.component?.let { SwingUtilities.getWindowAncestor(it) } === window)
            polling.event(event.id, event.keyCode, event.keyLocation, event.isControlDown || event.isMetaDown || event.isAltDown).forEach(send)
        false
    }
    private val focus = object: WindowAdapter() {
        override fun windowLostFocus(event: WindowEvent) { polling.releaseAll().forEach(send) }
    }
    init { KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(dispatcher); window.addWindowFocusListener(focus) }
    override fun close() {
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(dispatcher)
        window.removeWindowFocusListener(focus); polling.releaseAll().forEach(send)
    }
}
