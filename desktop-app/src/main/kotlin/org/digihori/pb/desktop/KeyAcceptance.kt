package org.digihori.pb.desktop

import java.nio.file.Files
import java.awt.Window
import java.awt.event.InputEvent
import java.awt.event.KeyEvent as K
import java.awt.event.WindowEvent
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.digihori.pb.core.*
import org.digihori.pb.session.*

internal suspend fun checkKeys(session:ExecutionSession,workspace:SourceWorkspace,cycleObserver:suspend()->Unit){
    val directory=Files.createTempDirectory("PB キー確認 ")
    try{
        val path=directory.resolve("キー読取.bas")
        val source="10 A=KEY\r\n20 A$=KEY$:B$=KEY\r\n30 C=KEY:PRINTC\r\n40 D=KEY:E$=KEY$:END\r\n"
        Files.writeString(path,source);check(workspace.open(path).accepted)
        val host=DesktopKeyPolling()
        session.submit(SessionCommand.SetInstructionDelay(10000));session.submit(SessionCommand.Start);session.submit(SessionCommand.Pause)
        host.event(K.KEY_PRESSED,K.VK_A,1).forEach{check(session.submit(it).accepted)}
        check(session.submit(SessionCommand.KeyDown("pad:acceptance:A",PbKeyId("A"))).accepted)
        check(session.submit(SessionCommand.Step).accepted);check(session.state.value.variables[VariableId("A")]!!.text=="65")
        repeat(2){check(session.submit(SessionCommand.Step).accepted)}
        val saved=session.state.value;check(saved.strings[StringVariableId("A$")].escaped()=="A");check(saved.keys.holds().size==2)
        repeat(5){cycleObserver()};check(session.state.value.keys.holds()==saved.keys.holds())
        host.event(K.KEY_RELEASED,K.VK_A,1).forEach{check(session.submit(it).accepted)}
        check(session.state.value.keys.reading!!.numericCode==65)
        repeat(2){check(session.submit(SessionCommand.Step).accepted)}
        check(session.state.value.numberOutput!!.readable=="65")
        session.submit(SessionCommand.KeyUp("pad:acceptance:A"));check(session.state.value.keys.reading==null)
        session.submit(SessionCommand.SetInstructionDelay(1));session.submit(SessionCommand.Resume)
        val stepped=withTimeout(10000){session.state.first{it.status==SessionStatus.COMPLETED}}
        check(stepped.variables[VariableId("D")]!!.text=="0");check(stepped.strings[StringVariableId("E$")].length==0)
        session.submit(SessionCommand.KeyDown("pad:acceptance:A",PbKeyId("A")));session.submit(SessionCommand.Start)
        withTimeout(10000){session.state.first{it.waitingForOutput&&it.numberOutput?.readable=="65"}}
        session.submit(SessionCommand.ClearKeys)
        val continuous=withTimeout(10000){session.state.first{it.status==SessionStatus.COMPLETED}}
        check(continuous.variables.entries()==stepped.variables.entries())
        val copy=directory.resolve("原文保存.bas");check(workspace.saveCopy(copy).accepted);check(Files.readString(copy)==source)
        Files.writeString(path,"10 A$=\"KEEP\":B=KEY:A$=KEY$:END\n");check(workspace.reload().accepted)
        session.submit(SessionCommand.KeyDown("host:exe",PbKeyId("EXE")));session.submit(SessionCommand.Start)
        val failed=withTimeout(10000){session.state.first{it.status==SessionStatus.FAILED}}
        check(failed.diagnostic!!.code=="KEY_TEXT_UNSUPPORTED");check(failed.source!!.slice(failed.diagnostic!!.span!!)=="KEY$")
        check(failed.variables[VariableId("B")]!!.text=="27");check(failed.strings[StringVariableId("A$")].escaped()=="KEEP")
        session.submit(SessionCommand.SetForeground(false));check(session.state.value.keys.reading==null)
        session.submit(SessionCommand.SetForeground(true))
        check(saved.keys.holds().size==2)
    }finally{directory.toFile().deleteRecursively()}
}


/** Synthetic AWT events exercise routing with real windows and deterministic US-position inputs. */
internal fun checkKeyboardBridge(window: Window, otherWindow: Window): Boolean {
    val commands = mutableListOf<SessionCommand>()
    val actions = mutableListOf<DesktopKeyAction>()
    var editing = true
    var usPosition: Int? = K.VK_L
    var softReleases = 0
    fun event(id: Int, code: Int, char: Char, modifiers: Int = 0, source: Window = window) =
        K(source, id, 0, modifiers, code, char,
            if (id == K.KEY_TYPED) K.KEY_LOCATION_UNKNOWN else K.KEY_LOCATION_STANDARD)

    DesktopKeyBridge(window, { commands.add(it) }, { actions.add(it) }, { editing },
        { softReleases++ }, { usPosition }).use { bridge ->
        val down = event(K.KEY_PRESSED, K.VK_M, 'm', InputEvent.SHIFT_DOWN_MASK)
        val typed = event(K.KEY_TYPED, K.VK_UNDEFINED, 'M')
        check(!bridge.dispatch(event(K.KEY_PRESSED, K.VK_A, 'a', source = otherWindow)))
        check(commands.isEmpty())
        check(!bridge.dispatch(down) && !bridge.dispatch(typed))
        val logical = commands.single() as SessionCommand.KeyDown
        check(logical.key == PbKeyId("M") && actions.isEmpty())
        bridge.select(HostKeyMode.Physical)
        check(commands.last() == SessionCommand.KeyUp(logical.owner))
        check(bridge.dispatch(down) && bridge.dispatch(down) && bridge.dispatch(typed))
        val physical = commands.last() as SessionCommand.KeyDown
        check(physical.key == PbKeyId("L"))
        check(actions.single() == DesktopKeyAction.Insert("PRINT"))
        usPosition = null
        check(bridge.dispatch(event(K.KEY_RELEASED, K.VK_M, K.CHAR_UNDEFINED)))
        check(commands.last() == SessionCommand.KeyUp(physical.owner))
        usPosition = K.VK_L
        check(bridge.dispatch(down))
        check(bridge.dispatch(event(K.KEY_RELEASED, K.VK_L, K.CHAR_UNDEFINED)))
        check(commands.last() == SessionCommand.KeyUp(physical.owner))
        check(actions == List(2) { DesktopKeyAction.Insert("PRINT") })
        usPosition = null
        commands.clear()
        check(!bridge.dispatch(down) && bridge.dispatch(typed) && commands.isEmpty())
        editing = false
        check(!bridge.dispatch(typed))
        check(bridge.dispatch(event(K.KEY_PRESSED, K.VK_ENTER, '\n')))
        check(bridge.dispatch(event(K.KEY_PRESSED, K.VK_ESCAPE, K.CHAR_UNDEFINED)))
        check(actions.drop(2) == listOf(DesktopKeyAction.Execute, DesktopKeyAction.Stop))
    }
    check(commands.filterIsInstance<SessionCommand.KeyUp>().size == 2 && softReleases == 1)
    commands.clear()
    actions.clear()
    editing = true
    usPosition = K.VK_A
    val f3Down = event(K.KEY_PRESSED, K.VK_F3, K.CHAR_UNDEFINED)
    val f3Up = event(K.KEY_RELEASED, K.VK_F3, K.CHAR_UNDEFINED)
    val aDown = event(K.KEY_PRESSED, K.VK_A, 'a')
    val aUp = event(K.KEY_RELEASED, K.VK_A, 'a')
    DesktopKeyBridge(window, { commands.add(it) }, { actions.add(it) }, { editing },
        {}, { usPosition }).use { bridge ->
        bridge.select(HostKeyMode.Physical)
        val focusListener = window.windowFocusListeners.last()
        check(bridge.dispatch(f3Down) && bridge.dispatch(f3Down) && commands.isEmpty())
        check(bridge.dispatch(aDown) && bridge.dispatch(aDown))
        check((commands.single() as SessionCommand.KeyDown).key == PbKeyId("A"))
        check(bridge.dispatch(f3Up) && bridge.dispatch(aUp))
        check(bridge.dispatch(aDown) && bridge.dispatch(aUp))
        check(bridge.dispatch(f3Down))
        focusListener.windowLostFocus(java.awt.event.WindowEvent(window, java.awt.event.WindowEvent.WINDOW_LOST_FOCUS))
        check(bridge.dispatch(aDown) && bridge.dispatch(aUp))
        check(bridge.dispatch(f3Down))
        bridge.select(HostKeyMode.Logical)
        check(!bridge.dispatch(f3Down))
        bridge.select(HostKeyMode.Physical)
        check(bridge.dispatch(aDown) && bridge.dispatch(aUp))
        check(actions == listOf("SIN", "A", "A", "A").map(DesktopKeyAction::Insert))
    }
    return DesktopKeyBridge(window, {}, { false }, { false }, {}).use { it.physicalSupported }
}

/** Replay focus loss before key-up, then verify the released owners at the session boundary. */
internal suspend fun checkFocusRelease(window: Window, otherWindow: Window, session: ExecutionSession) {
    val keyboardKey = PbKeyId("A")
    val softOwner = "desktop:soft:acceptance"
    val independentOwner = "pad:acceptance:focus"
    val commands = mutableListOf<SessionCommand>()
    suspend fun applyCommands() {
        commands.forEach { check(session.submit(it).accepted) }
        commands.clear()
    }
    val existingListeners = window.windowFocusListeners.toSet()
    check(session.submit(SessionCommand.KeyDown(softOwner, keyboardKey)).accepted)
    check(session.submit(SessionCommand.KeyDown(independentOwner, keyboardKey)).accepted)
    try {
        DesktopKeyBridge(window, commands::add, { false }, { false },
            { commands.add(SessionCommand.KeyUp(softOwner)) }).use { bridge ->
            val listener = window.windowFocusListeners.single { it !in existingListeners }
            val down = K(window, K.KEY_PRESSED, 0, 0, K.VK_A, 'a', K.KEY_LOCATION_STANDARD)
            repeat(4) { check(!bridge.dispatch(down)) }
            val owner = (commands.single() as SessionCommand.KeyDown).owner
            applyCommands()
            check(session.state.value.keys.holds().map { it.owner }.toSet() == setOf(owner, softOwner, independentOwner))
            listener.windowLostFocus(WindowEvent(window, WindowEvent.WINDOW_LOST_FOCUS, otherWindow))
            check(commands.toSet() == setOf(SessionCommand.KeyUp(owner), SessionCommand.KeyUp(softOwner)))
            applyCommands()
            val delayedRelease = K(window, K.KEY_RELEASED, 0, 0, K.VK_A, 'a', K.KEY_LOCATION_STANDARD)
            check(!bridge.dispatch(delayedRelease) && commands.isEmpty())
            check(session.state.value.keys.holds() == listOf(KeyHold(independentOwner, keyboardKey)))
            check(session.state.value.keys.reading?.numericCode == 65)
        }
    } finally {
        session.submit(SessionCommand.KeyUp(softOwner))
        session.submit(SessionCommand.KeyUp(independentOwner))
    }
    check(session.state.value.keys.reading == null)
}

/** Runs the window's production key dispatcher and its soft-key action callback. */
internal suspend fun checkAtelierPanel(
    window: Window,
    session: ExecutionSession,
    console: PbConsole,
    bridge: DesktopKeyBridge,
    press: (String) -> Unit,
) {
    fun key(code: Int, char: Char = K.CHAR_UNDEFINED) {
        val down = K(window, K.KEY_PRESSED, 0, 0, code, char, K.KEY_LOCATION_STANDARD)
        val up = K(window, K.KEY_RELEASED, 0, 0, code, char, K.KEY_LOCATION_STANDARD)
        check(bridge.dispatch(down)) { "Panel did not accept key ${K.getKeyText(code)}" }
        bridge.dispatch(up)
    }

    fun read(frame: LcdFrame) = (0 until LcdFrame.WIDTH).joinToString("") {
        (frame[it] as PbCharacter.Text).value.toString()
    }.trim()

    suspend fun awaitDisplay(expected: String) {
        withTimeout(5_000) {
            while (read(console.state.value.frameFor(session.state.value)) != expected) delay(20)
        }
    }

    awaitDisplay("READY P0")
    listOf("2", "PLS", "3", "EXE").forEach(press)
    awaitDisplay("5")
    key(K.VK_F2)
    key(K.VK_1, '1')
    awaitDisplay("P 0123456789")
    key(K.VK_F4)
    key(K.VK_0, '0')
    awaitDisplay("P 0123456789")
    "10 PRINT 13".forEach { key(K.getExtendedKeyCodeForChar(it.code), it) }
    key(K.VK_ENTER, '\n')
    awaitDisplay("10 PRINT 13")
    listOf("MODE", "0", "SHIFT", "0").forEach(press)
    awaitDisplay("13")
    val stopped = session.state.value
    check(stopped.waitingForPrintConfirmation && stopped.programStopped)
    check(console.state.value.displayFor(stopped, "", 0).cursorColumn == null)
    key(K.VK_ENTER, '\n')
    awaitDisplay("")
    val ended = session.state.value
    check(ended.status == SessionStatus.COMPLETED && !ended.programStopped)
    check(console.state.value.displayFor(ended, "", 0).cursorColumn == 0)

    console.importSource("10 INPUT N:INPUT A$:PRINT A$:PRINT N")
    listOf("SHIFT", "0").forEach(press)
    awaitDisplay("?")
    check(console.state.value.displayFor(session.state.value, "", 0).cursorColumn == null)
    press("7")
    key(K.VK_ENTER, '\n')
    withTimeout(5_000) {
        while (session.state.value.input?.target !is InputTarget.Text) delay(20)
    }
    awaitDisplay("?")
    check(console.state.value.displayFor(session.state.value, "", 0).cursorColumn == null)
    key(K.VK_P, 'p')
    press("B")
    press("EXE")
    awaitDisplay("PB")
    press("EXE")
    awaitDisplay("7")
    press("EXE")
    awaitDisplay("")
}
