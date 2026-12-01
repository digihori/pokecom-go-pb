package pb.evaluation.ui

import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.window.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import pb.evaluation.*

fun main(args: Array<String>) = application {
    val scope = rememberCoroutineScope()
    val session = remember { SessionProbe(CoroutineScope(scope.coroutineContext + Dispatchers.Default), program = BasicProbeProgram.parse(BasicProbeSamples.source)) }
    var inputOpen by remember { mutableStateOf("--input-probe" in args) }
    val liveState by session.state.collectAsState()
    val currentHostMode by rememberUpdatedState(liveState.keyboard.hostMode)
    var debugOpen by remember { mutableStateOf(false) }
    var mainWindow by remember { mutableStateOf<ComposeWindow?>(null) }
    var debugWindow by remember { mutableStateOf<ComposeWindow?>(null) }
    fun closeDebug() { debugOpen = false; mainWindow?.toFront(); mainWindow?.requestFocus() }
    Window(onCloseRequest = { scope.launch { session.close(); exitApplication() } },
        title = "Pokecom GO PB — technical probe", state = rememberWindowState(width = 660.dp, height = 850.dp)) {
        DisposableEffect(window) { mainWindow = window; onDispose { mainWindow = null } }
        ProbeScreen(session, openDebug = { debugOpen = true },openInput={inputOpen=true})
    }
    // Keep the native tool window, but detach its observation when hidden.
    Window(visible = debugOpen, onCloseRequest = { closeDebug() }, title = "PB — debug observer",
        state = rememberWindowState(width = 700.dp, height = 620.dp)) {
        DisposableEffect(window) { debugWindow = window; onDispose { debugWindow = null } }
        if (debugOpen) ProbeDebugScreen(session)
    }
    if(inputOpen) Window(onCloseRequest={inputOpen=false},title="PB — input probe",state=rememberWindowState(width=850.dp,height=920.dp)) {
        var physicalSupported by remember {mutableStateOf(false)}
        DisposableEffect(window) {
            val adapter=DesktopKeyboardProbe(window,{ event -> scope.launch {session.submit(ProbeCommand.KeyInput(event))} },{currentHostMode})
            physicalSupported=adapter.physicalSupported
            onDispose {adapter.close()}
        }
        InputProbeScreen(session,physicalSupported)
    }
    if ("--distribution-probe" in args) LaunchedEffect(Unit) {
        var succeeded=false
        fun quote(value:String)="\""+value.replace("\\","\\\\").replace("\"","\\\"").replace("\n","\\n")+"\""
        try {
            withTimeout(10000) {while(mainWindow?.isVisible!=true) delay(20)}
            val smoke=runProbeSmoke()
            check(smoke.contains("\"passed\":4")) {"Core smoke failed: $smoke"}
            val physical=com.jetbrains.JBR.isKeyboardSupported()
            check(physical) {"Bundled runtime does not provide JBR Keyboard"}
            session.submit(ProbeCommand.Speed(1));session.submit(ProbeCommand.Start)
            val waiting=withTimeout(10000) {session.state.first {it.request!=null}}
            repeat(5) {
                debugOpen=true
                withTimeout(5000) {while(debugWindow?.isVisible!=true) delay(20)}
                closeDebug()
                withTimeout(5000) {while(debugWindow?.isVisible!=false) delay(20)}
                check(session.state.value.runId==waiting.runId && session.state.value.request==waiting.request)
            }
            session.submit(ProbeCommand.Input(waiting.request!!.id,"2"))
            val end=withTimeout(10000) {session.state.first {!it.running}}
            check(end.error==null)
            check(probeNumbersEqual(end.value,"6.66666666667"))
            println("PB_MAC_DISTRIBUTION {\"passed\":true,\"coreSmoke\":$smoke,\"physicalApi\":$physical,\"windowCycles\":5,\"result\":${quote(end.value)},\"javaHome\":${quote(System.getProperty("java.home"))},\"javaVersion\":${quote(System.getProperty("java.runtime.version"))},\"osArch\":${quote(System.getProperty("os.arch"))}}")
            succeeded=true
        } catch(failure:Throwable) {
            println("PB_MAC_DISTRIBUTION {\"passed\":false,\"error\":${quote(failure.toString())}}")
        } finally {
            session.close();exitApplication()
            kotlin.system.exitProcess(if(succeeded) 0 else 1)
        }
    }
    if ("--window-cycle-probe" in args) LaunchedEffect(Unit) {
        session.submit(ProbeCommand.Speed(1)); session.submit(ProbeCommand.Start)
        val waiting = withTimeout(10000) { session.state.first { it.request != null } }
        repeat(10) {
            debugOpen = true
            withTimeout(5000) { while (debugWindow?.isVisible != true) delay(20) }
            delay(100)
            closeDebug()
            withTimeout(5000) { while (debugWindow?.isVisible != false) delay(20) }
            delay(100)
            check(session.state.value.runId == waiting.runId && session.state.value.request == waiting.request)
            check(mainWindow?.isVisible == true)
        }
        println("PB_WINDOW_CYCLE {\"cycles\":10,\"sameRunAndInput\":true,\"mainVisible\":true}")
        session.close(); exitApplication()
    }
}
