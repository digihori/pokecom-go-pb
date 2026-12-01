package org.digihori.pb.desktop

import androidx.compose.runtime.*
import java.awt.FileDialog
import java.nio.file.Paths
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.digihori.pb.core.*
import org.digihori.pb.session.*

fun main(args: Array<String>) = application {
    val scope = rememberCoroutineScope()
    val session = remember { ExecutionSession(CoroutineScope(scope.coroutineContext + Dispatchers.Default), initialRandomSeed = kotlin.random.Random.nextInt(1, Int.MAX_VALUE)) }
    val workspace = remember { SourceWorkspace(session) }
    var inspectorOpen by remember { mutableStateOf(false) }
    var main by remember { mutableStateOf<ComposeWindow?>(null) }
    var inspector by remember { mutableStateOf<ComposeWindow?>(null) }
    LaunchedEffect(Unit) { workspace.loadSample() }
    Window(title = "Pokecom PB Atelier", state = rememberWindowState(width = 700.dp, height = 770.dp),
        onCloseRequest = { scope.launch { session.close(); exitApplication() } }) {
        DisposableEffect(window) {
            main = window
            val keys = DesktopKeyBridge(window) { command -> scope.launch(start = CoroutineStart.UNDISPATCHED) { session.submit(command) } }
            onDispose { keys.close(); main = null }
        }
        fun choose(mode: Int) {
            val dialog = FileDialog(window, if (mode == FileDialog.LOAD) "BASICソースを開く" else "実行対象ソースを別名保存", mode)
            workspace.state.value.loadedPath?.let { dialog.directory = it.parent.toString(); dialog.file = it.fileName.toString() }
            if (mode == FileDialog.SAVE && dialog.file == null) dialog.file = "program.bas"
            try {
                dialog.isVisible = true
                val file = dialog.file ?: return
                val path = Paths.get(dialog.directory, file)
                scope.launch { if (mode == FileDialog.LOAD) workspace.open(path) else workspace.saveCopy(path, overwriteConfirmed = true) }
            } finally { dialog.dispose() }
        }
        AtelierView(session, workspace, { choose(FileDialog.LOAD) }, { choose(FileDialog.SAVE) }) { inspectorOpen = true }
    }
    // One native observer window; hiding it only detaches the UI subscription.
    Window(visible = inspectorOpen, title = "Pokecom PB Atelier — 実行状態",
        state = rememberWindowState(width = 620.dp, height = 650.dp), onCloseRequest = {
            inspectorOpen = false; main?.toFront(); main?.requestFocus()
        }) {
        DisposableEffect(window) { inspector = window; onDispose { inspector = null } }
        if (inspectorOpen) InspectorView(session, workspace)
    }
    if ("--source-check" in args) LaunchedEffect(Unit) {
        var success = false
        try {
            withTimeout(10000) { session.state.first { it.status == SessionStatus.READY } }
            withTimeout(10000) { while (main?.isVisible != true) delay(20) }
            checkSourceFlow(session, workspace) {
                inspectorOpen = true
                withTimeout(5000) { while (inspector?.isVisible != true) delay(20) }
                inspectorOpen = false
                withTimeout(5000) { while (inspector?.isVisible != false) delay(20) }
            }
            checkControlFlow(session, workspace) {
                inspectorOpen = true
                withTimeout(5000) { while (inspector?.isVisible != true) delay(20) }
                inspectorOpen = false
                withTimeout(5000) { while (inspector?.isVisible != false) delay(20) }
            }
            checkForLoops(session, workspace) {
                inspectorOpen = true
                withTimeout(5000) { while (inspector?.isVisible != true) delay(20) }
                inspectorOpen = false
                withTimeout(5000) { while (inspector?.isVisible != false) delay(20) }
            }
            checkNumberDisplay(session, workspace)
            checkBasicMath(session, workspace)
            checkTranscendentals(session, workspace)
            checkTrigonometry(session, workspace) {
                inspectorOpen = true
                withTimeout(5000) { while (inspector?.isVisible != true) delay(20) }
                inspectorOpen = false
                withTimeout(5000) { while (inspector?.isVisible != false) delay(20) }
            }
            checkRoundRandom(session, workspace) {
                inspectorOpen = true
                withTimeout(5000) { while (inspector?.isVisible != true) delay(20) }
                inspectorOpen = false
                withTimeout(5000) { while (inspector?.isVisible != false) delay(20) }
            }
            checkStrings(session, workspace) {
                inspectorOpen = true
                withTimeout(5000) { while (inspector?.isVisible != true) delay(20) }
                inspectorOpen = false
                withTimeout(5000) { while (inspector?.isVisible != false) delay(20) }
            }
            checkStringInput(session, workspace) {
                inspectorOpen = true
                withTimeout(5000) { while (inspector?.isVisible != true) delay(20) }
                inspectorOpen = false
                withTimeout(5000) { while (inspector?.isVisible != false) delay(20) }
            }
            checkStringFunctions(session, workspace) {
                inspectorOpen = true
                withTimeout(5000) { while (inspector?.isVisible != true) delay(20) }
                inspectorOpen = false
                withTimeout(5000) { while (inspector?.isVisible != false) delay(20) }
            }
            checkStringComparison(session, workspace) {
                inspectorOpen = true
                withTimeout(5000) { while (inspector?.isVisible != true) delay(20) }
                inspectorOpen = false
                withTimeout(5000) { while (inspector?.isVisible != false) delay(20) }
            }
            checkTextConversions(session, workspace) {
                inspectorOpen = true
                withTimeout(5000) { while (inspector?.isVisible != true) delay(20) }
                inspectorOpen = false
                withTimeout(5000) { while (inspector?.isVisible != false) delay(20) }
            }
            checkKeys(session, workspace) {
                inspectorOpen = true
                withTimeout(5000) { while (inspector?.isVisible != true) delay(20) }
                inspectorOpen = false
                withTimeout(5000) { while (inspector?.isVisible != false) delay(20) }
            }
            val runtime = System.getProperty("java.home").replace("\\", "\\\\").replace("\"", "\\\"")
            println("PB_SOURCE_CHECK {\"passed\":true,\"windowCycles\":5,\"subroutineWindowCycles\":5,\"controlFlowChecked\":true,\"forLoopsChecked\":true,\"numberDisplayChecked\":true,\"basicMathChecked\":true,\"transcendentalsChecked\":true,\"trigonometryChecked\":true,\"roundRandomChecked\":true,\"stringsChecked\":true,\"stringInputChecked\":true,\"stringFunctionsChecked\":true,\"stringComparisonChecked\":true,\"textConversionsChecked\":true,\"keysChecked\":true,\"keyWindowCycles\":5,\"textConversionWindowCycles\":5,\"stringComparisonWindowCycles\":5,\"stringFunctionWindowCycles\":5,\"stringInputWindowCycles\":5,\"stringWindowCycles\":5,\"randomWindowCycles\":5,\"angleWindowCycles\":5,\"forWindowCycles\":5,\"decimalResult\":\"4.6\",\"reloadedResult\":\"5.2\",\"frozenSource\":true,\"externalEditProtected\":true,\"javaHome\":\"$runtime\"}")
            success = true
        } catch (failure: Throwable) {
            failure.printStackTrace()
            println("PB_SOURCE_CHECK {\"passed\":false}")
        } finally {
            session.close(); exitApplication()
            kotlin.system.exitProcess(if (success) 0 else 1)
        }
    }
    if ("--foundation-check" in args) LaunchedEffect(Unit) {
        var success = false
        fun quoted(text: String) = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""
        try {
            withTimeout(10000) { session.state.first { it.status == SessionStatus.READY } }
            withTimeout(10000) { while (main?.isVisible != true) delay(20) }
            session.submit(SessionCommand.SetInstructionDelay(1))
            session.submit(SessionCommand.Start)
            val waiting = withTimeout(10000) { session.state.first { it.input != null } }
            repeat(5) {
                inspectorOpen = true
                withTimeout(5000) { while (inspector?.isVisible != true) delay(20) }
                inspectorOpen = false
                withTimeout(5000) { while (inspector?.isVisible != false) delay(20) }
                check(session.state.value.runId == waiting.runId && session.state.value.input == waiting.input)
            }
            check(session.submit(SessionCommand.SupplyInput(waiting.input!!.id, DecimalValue.parse("2.50")!!)).accepted)
            val end = withTimeout(10000) { session.state.first { it.status == SessionStatus.COMPLETED } }
            check(end.variables[VariableId("A")]?.text == "1")
            check(end.variables[VariableId("B")]?.text == "2.50")
            check(FixedGlyphs.count == 115)
            println("PB_FOUNDATION_CHECK {\"passed\":true,\"windowCycles\":5,\"inputPreserved\":true,\"value\":\"2.50\",\"glyphs\":115,\"javaHome\":${quoted(System.getProperty("java.home"))},\"arch\":${quoted(System.getProperty("os.arch"))},\"javaRuntime\":${quoted(System.getProperty("java.runtime.version"))}}")
            success = true
        } catch (failure: Throwable) {
            println("PB_FOUNDATION_CHECK {\"passed\":false,\"error\":${quoted(failure.toString())}}")
        } finally {
            session.close(); exitApplication()
            kotlin.system.exitProcess(if (success) 0 else 1)
        }
    }
}
