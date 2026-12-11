package org.digihori.pb.desktop

import com.jetbrains.JBR
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.Window
import java.awt.event.KeyEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import javax.swing.SwingUtilities
import org.digihori.pb.core.*
import org.digihori.pb.session.*

internal enum class HostKeyMode { Logical, Physical }

internal sealed interface DesktopKeyAction {
    sealed interface Edit : DesktopKeyAction
    data class Insert(val text: String) : Edit
    data object InsertExponent : Edit
    data object InsertPi : Edit
    enum class EditControl : Edit { Left, Right, Delete, ForwardDelete, Clear, InsertBlank }
    data object RecallAnswer : DesktopKeyAction
    data object Execute : DesktopKeyAction
    data object Stop : DesktopKeyAction
}

internal fun softEditControl(key: PbKeyId): DesktopKeyAction.EditControl? = when (key.value) {
    "LA" -> DesktopKeyAction.EditControl.Left
    "RA" -> DesktopKeyAction.EditControl.Right
    "DEL" -> DesktopKeyAction.EditControl.ForwardDelete
    "BS" -> DesktopKeyAction.EditControl.Delete
    "AC" -> DesktopKeyAction.EditControl.Clear
    else -> null
}

// Text faces from the pinned legacy Keyboard.java/Common.java profile.
private val shiftedInput = mapOf(
    "Q" to "!", "W" to "\"", "E" to "#", "R" to "$",
    "T" to "(", "Y" to ")", "U" to "?", "I" to ":",
    "O" to ";", "P" to ",",
    "A" to "GOSUB", "S" to "FOR", "D" to "TO", "F" to "STEP",
    "G" to "NEXT", "H" to "GOTO", "J" to "IF", "K" to "THEN", "L" to "PRINT",
    "Z" to "RETURN", "X" to "STOP", "C" to "END", "V" to "DEFM",
    "B" to "RUN", "N" to "LIST", "M" to "INPUT",
    "SPC" to " ", "DOT" to "^", "MLT" to ">", "DIV" to "<",
    "EQ" to PbSymbol.NOT_EQUAL.escape,
    "PLS" to PbSymbol.GREATER_EQUAL.escape,
    "MINUS" to PbSymbol.LESS_EQUAL.escape,
)

private val extendedShiftInput = mapOf(
    "Q" to "%", "W" to "'", "E" to "@", "R" to "\\\\",
    "T" to "[", "Y" to "]", "U" to "&",
    "I" to PbSymbol.LEFT_ARROW.escape, "O" to PbSymbol.DOWN_ARROW.escape, "P" to PbSymbol.RIGHT_ARROW.escape,
    "A" to PbSymbol.CIRCLE.escape, "S" to PbSymbol.SQUARE.escape, "D" to PbSymbol.TRIANGLE.escape,
    "F" to PbSymbol.MULTIPLY_SIGN.escape, "G" to PbSymbol.DIVIDE_SIGN.escape, "H" to PbSymbol.SPADE.escape,
    "J" to PbSymbol.HEART.escape, "K" to PbSymbol.DIAMOND.escape, "L" to PbSymbol.CLUB.escape,
    "Z" to PbSymbol.BOX.escape, "X" to PbSymbol.DOT.escape, "C" to PbSymbol.DEGREE.escape,
    "V" to "_", "B" to PbSymbol.SIGMA.escape, "N" to PbSymbol.OMEGA.escape, "M" to PbSymbol.MU.escape,
)

internal fun keyAction(
    key: PbKeyId, shifted: Boolean = false, functionHeld: Boolean = false, extended: Boolean = false,
): DesktopKeyAction? {
    when (key.value) {
        "EXP" -> return when {
            functionHeld && !extended -> null
            shifted -> DesktopKeyAction.InsertPi
            else -> DesktopKeyAction.InsertExponent
        }
        "ANS" -> return DesktopKeyAction.RecallAnswer
        "EXE" -> return DesktopKeyAction.Execute
        "STOP" -> return DesktopKeyAction.Stop
        "DEL" -> if (shifted && !extended && !functionHeld) return DesktopKeyAction.EditControl.InsertBlank
    }
    val normal = (PbKeyDefinitions.find(key)?.textCell as? PbCharacter.Text)?.value
    val text = when {
        extended && key.value == "DOT" -> null
        extended && shifted -> extendedShiftInput[key.value] ?: shiftedInput[key.value]
        extended -> normal?.lowercaseChar()?.toString()
        functionHeld -> pbFunctionLegend(key.value)
        shifted -> shiftedInput[key.value]
        else -> normal?.toString()
    }
    return text?.let(DesktopKeyAction::Insert)
}

/** A press captures its owner until release, across modifier and layout changes. */
internal class DesktopKeyPolling {
    private val held = mutableMapOf<String, String>()
    @Synchronized fun event(
        id: Int, code: Int, location: Int, modified: Boolean = false,
        mappedKey: String? = map(code),
        usPosition: Int? = null,
    ): List<SessionCommand> {
        val virtualOwner = owner(code, location, null)
        val owner = owner(code, location, usPosition)
        if (id == KeyEvent.KEY_RELEASED) {
            val released = when {
                owner in held -> owner
                usPosition == null -> held.entries.singleOrNull { it.value == virtualOwner }?.key
                else -> null
            }
            return if (released != null) {
                held.remove(released)
                listOf(SessionCommand.KeyUp(released))
            } else emptyList()
        }
        if (id != KeyEvent.KEY_PRESSED) return emptyList()
        if (modified) return releaseAll()
        val key = mappedKey ?: return emptyList()
        if (owner in held) return emptyList()
        held[owner] = virtualOwner
        return listOf(SessionCommand.KeyDown(owner, PbKeyId(key)))
    }
    @Synchronized fun releaseAll(): List<SessionCommand> = held.keys.map { SessionCommand.KeyUp(it) }.also { held.clear() }
    companion object {
        fun owner(code: Int, location: Int, usPosition: Int?): String =
            if (usPosition == null) "desktop:keyboard:$code:$location" else "desktop:keyboard:us:$usPosition:$location"

        private val controls = setOf("EXE", "DEL", "STOP", "LA", "RA", "UA", "DA")

        fun logicalKey(code: Int, char: Char): String? {
            val virtual = map(code)
            if (virtual in controls) return virtual
            if (char.code >= 128) return null
            val normal = char.uppercaseChar()
            return PbKeyDefinitions.all.firstOrNull {
                (it.textCell as? PbCharacter.Text)?.value == normal
            }?.id?.value
        }

        fun usesUsPosition(code: Int): Boolean = map(code) !in controls

        fun physicalKey(code: Int, usCode: Int?): String? {
            val virtual = map(code)
            if (virtual in controls) return virtual
            return usCode?.let(::map)
        }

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

/** Routes only main-window events. Logical text remains on the native text-field path. */
internal class DesktopKeyBridge(
    private val window: Window,
    private val send: (SessionCommand) -> Unit,
    private val act: (DesktopKeyAction) -> Boolean,
    private val interceptPhysicalText: () -> Boolean,
    private val releaseSoftKeys: () -> Unit,
    private val resolveUsCode: ((KeyEvent) -> Int?)? = null,
    private val extended: () -> Boolean = { false },
    private val acceptsKeyPress: () -> Boolean = { true },
    private val frontPanel: ((KeyEvent, String?) -> Boolean)? = null,
) : AutoCloseable {
    private val keyboard = JBR.getKeyboard()
    val physicalSupported: Boolean get() = keyboard != null || resolveUsCode != null
    var mode = HostKeyMode.Logical
        private set
    private val polling = DesktopKeyPolling()
    private var functionHeld = false
    private val consumed = mutableSetOf<String>()
    private val dispatcher = KeyEventDispatcher(::dispatch)
    private val focus = object : WindowAdapter() {
        override fun windowLostFocus(event: WindowEvent) { release(); releaseSoftKeys() }
    }

    init {
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(dispatcher)
        window.addWindowFocusListener(focus)
    }

    fun select(next: HostKeyMode) {
        if (next == mode || (next == HostKeyMode.Physical && !physicalSupported)) return
        release()
        mode = next
    }

    fun dispatch(event: KeyEvent): Boolean {
        if (event.component !== window && SwingUtilities.getWindowAncestor(event.component) !== window) return false
        if (event.id != KeyEvent.KEY_RELEASED && !acceptsKeyPress()) return false
        val shortcut = event.isControlDown || event.isMetaDown || event.isAltDown
        val physical = mode == HostKeyMode.Physical
        val editing = physical && interceptPhysicalText()
        if (physical && event.keyCode == KeyEvent.VK_F3) {
            if (event.id == KeyEvent.KEY_RELEASED) {
                functionHeld = false
                return !shortcut
            }
            if (event.id == KeyEvent.KEY_PRESSED && !shortcut) {
                functionHeld = true
                return true
            }
        }
        // Physical INPUT accepts text solely through resolved key presses, including when an event has no US code.
        if (event.id == KeyEvent.KEY_TYPED) return editing && !shortcut
        val position = if (physical && DesktopKeyPolling.usesUsPosition(event.keyCode) &&
            (event.id == KeyEvent.KEY_RELEASED || (event.id == KeyEvent.KEY_PRESSED && !shortcut)))
            usCode(event)?.takeUnless { it == KeyEvent.VK_UNDEFINED } else null
        val key = if (event.id != KeyEvent.KEY_PRESSED || shortcut) null
            else if (physical) DesktopKeyPolling.physicalKey(event.keyCode, position)
            else DesktopKeyPolling.logicalKey(event.keyCode, event.keyChar)
        val commands = polling.event(event.id, event.keyCode, event.keyLocation, shortcut, key, position)
        commands.forEach(send)
        val hostKey = DesktopKeyPolling.owner(event.keyCode, event.keyLocation, position)
        if (shortcut && event.id == KeyEvent.KEY_PRESSED) {
            consumed.clear()
            functionHeld = false
        }
        if (event.id == KeyEvent.KEY_RELEASED) {
            val released = commands.singleOrNull() as? SessionCommand.KeyUp
            return consumed.remove(released?.owner ?: hostKey)
        }
        if (event.id != KeyEvent.KEY_PRESSED || shortcut) return false
        if (frontPanel != null) {
            val repeatable = key?.let(::isPbRepeatableKey) ?: (event.keyChar in ' '..'~')
            if (hostKey in consumed && commands.isEmpty() && !repeatable) return true
            if (frontPanel.invoke(event, key)) {
                consumed.add(hostKey)
                return true
            }
        }
        if (key == null) return false
        if (commands.isEmpty()) return hostKey in consumed
        val action = keyAction(
            PbKeyId(key), shifted = physical && event.isShiftDown, functionHeld = functionHeld,
            extended = physical && extended(),
        ) ?: return false
        if (action is DesktopKeyAction.Edit && !editing) return false
        if (!act(action)) return false
        consumed.add(hostKey)
        return true
    }

    private fun usCode(event: KeyEvent): Int? = try {
        if (resolveUsCode == null) keyboard?.getKeyEventUSKeyCode(event) else resolveUsCode.invoke(event)
    } catch (_: UnsupportedOperationException) {
        null
    }

    private fun release() {
        polling.releaseAll().forEach(send)
        consumed.clear()
        functionHeld = false
    }

    override fun close() {
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(dispatcher)
        window.removeWindowFocusListener(focus)
        release()
        releaseSoftKeys()
    }
}
