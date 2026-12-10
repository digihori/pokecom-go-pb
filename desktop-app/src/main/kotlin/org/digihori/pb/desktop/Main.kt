package org.digihori.pb.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.event.WindowEvent
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import javax.swing.Timer
import java.nio.file.Paths
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyShortcut
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.digihori.pb.core.*
import org.digihori.pb.session.*

private const val ATELIER_NAME = "Pokecom PB Atelier"
private const val ABOUT_TITLE = "$ATELIER_NAME について"
private const val SETTINGS_TITLE = "$ATELIER_NAME — 設定"
private class AtelierBuildInfo

private data class AtelierOverwrite(val path: java.nio.file.Path, val confirmation: SourceOverwrite)

fun main(args: Array<String>) {
    if (args.size == 2 && args[0] == "--editor-run") {
        runEditorBridge(Paths.get(args[1]))
    } else {
        System.setProperty("apple.awt.application.name", ATELIER_NAME)
        launchAtelier(args)
    }
}

private fun launchAtelier(args: Array<String>) {
    val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val session = ExecutionSession(sessionScope, initialRandomSeed = kotlin.random.Random.nextInt(1, Int.MAX_VALUE))
    val settings = AtelierSettings()
    val windowCheck = "--window-check" in args
    val windowBounds = if (args.isEmpty() || windowCheck) AtelierWindowBoundsStore(settings) else null
    val inspectorBounds = windowBounds?.let { AtelierWindowBoundsStore(settings, inspector = true) }
    val shutdownHook = windowBounds?.let {
        Thread({ windowBounds.flush(); inspectorBounds?.flush() }, "atelier-window-settings")
            .also(Runtime.getRuntime()::addShutdownHook)
    }
    try {
        showAtelierWindows(args, session, settings, windowBounds, inspectorBounds)
    } finally {
        windowBounds?.flush()
        inspectorBounds?.flush()
        shutdownHook?.let(Runtime.getRuntime()::removeShutdownHook)
        runBlocking {
            withTimeoutOrNull(2_000) { session.close() }
        }
        sessionScope.cancel()
    }
    if (windowCheck) println("""PB_WINDOW_CHECK {"passed":true}""")
    if ("--close-check" in args) {
        check(session.state.value.status == SessionStatus.CLOSED)
        println("""PB_CLOSE_CHECK {"passed":true}""")
    }
    kotlin.system.exitProcess(0)
}

private fun showAtelierWindows(
    args: Array<String>,
    session: ExecutionSession,
    settings: AtelierSettings,
    windowBounds: AtelierWindowBoundsStore?,
    inspectorBounds: AtelierWindowBoundsStore?,
) = application(exitProcessOnExit = false) {
    val scope = rememberCoroutineScope()
    val panelCheck = "--panel-check" in args
    val checking = "--source-check" in args || "--foundation-check" in args
    val console = remember {
        PbConsole(session, scope, if (panelCheck || checking) PbMemorySize.Standard else settings.loadMemorySize()) { areas ->
            checking || panelCheck || withContext(Dispatchers.IO) { settings.saveProgramAreas(areas) }
        }
    }
    val workspace = remember { SourceWorkspace(session, console = console.takeUnless { checking }) }
    var inspectorOpen by remember { mutableStateOf(false) }
    var programQrPayload by remember { mutableStateOf<String?>(null) }
    var main by remember { mutableStateOf<ComposeWindow?>(null) }
    var inspector by remember { mutableStateOf<ComposeWindow?>(null) }
    val panel by console.state.collectAsState()
    val snapshot by session.state.collectAsState()
    val files by workspace.state.collectAsState()
    val running = snapshot.status == SessionStatus.RUNNING
    var fxSkin by remember { mutableStateOf(settings.loadFxSkin()) }
    var skinSaveError by remember { mutableStateOf(false) }
    fun selectSkin(enabled: Boolean) {
        fxSkin = enabled
        skinSaveError = !settings.saveFxSkin(enabled)
    }
    var memoryError by remember { mutableStateOf<String?>(null) }
    fun selectMemory(size: PbMemorySize) {
        scope.launch {
            if (!console.changeMemorySize(size)) {
                memoryError = "使用中のメモリが${size.steps}ステップに収まりません。"
            } else if (!settings.saveMemorySize(size)) {
                memoryError = "メモリ設定を保存できませんでした。"
            }
        }
    }
    var settingsOpen by remember { mutableStateOf(false) }
    var aboutOpen by remember { mutableStateOf(false) }
    val preferenceErrors: @Composable () -> Unit = {
        memoryError?.let { message ->
            AlertDialog(onDismissRequest = { memoryError = null }, text = { Text(message) },
                confirmButton = { TextButton(onClick = { memoryError = null }) { Text("閉じる") } })
        }
        if (skinSaveError) {
            AlertDialog(onDismissRequest = { skinSaveError = false },
                title = { Text("スキン設定を保存できませんでした") },
                confirmButton = { TextButton(onClick = { skinSaveError = false }) { Text("閉じる") } })
        }
    }
    val desktop = remember {
        if (System.getProperty("os.name").startsWith("Mac") && Desktop.isDesktopSupported()) Desktop.getDesktop()
        else null
    }
    val nativeAbout = desktop?.isSupported(Desktop.Action.APP_ABOUT) == true
    val nativeSettings = desktop?.isSupported(Desktop.Action.APP_PREFERENCES) == true
    DisposableEffect(desktop) {
        if (nativeAbout) desktop?.setAboutHandler { aboutOpen = true }
        if (nativeSettings) desktop?.setPreferencesHandler { settingsOpen = true }
        onDispose {
            if (nativeAbout) desktop?.setAboutHandler(null)
            if (nativeSettings) desktop?.setPreferencesHandler(null)
        }
    }
    LaunchedEffect(Unit) {
        val speed = withContext(Dispatchers.IO) { settings.loadPbSpeed() }
        session.submit(SessionCommand.SetPbSpeed(speed))
        if (checking) session.submit(SessionCommand.Load(FoundationSample.program()))
        else if (!panelCheck && "--close-check" !in args) console.restoreAreas(withContext(Dispatchers.IO) { settings.loadProgramAreas() })
    }
    val initialBounds = remember(windowBounds) { windowBounds?.initial?.fitTo(atelierUsableScreens()) }
    val mainState = rememberWindowState(
        position = initialBounds?.let { WindowPosition.Absolute(it.x.dp, it.y.dp) } ?: WindowPosition.PlatformDefault,
        width = initialBounds?.width?.dp ?: 1020.dp,
        height = initialBounds?.height?.dp ?: 510.dp,
    )
    fun captureBounds(window: ComposeWindow, store: AtelierWindowBoundsStore?): Boolean {
        if (store == null || !window.isShowing || window.isMinimized ||
            window.placement != WindowPlacement.Floating) return false
        val bounds = window.bounds
        if (bounds.width <= 0 || bounds.height <= 0) return false
        store.latest = AtelierWindowBounds.from(bounds)
        return true
    }
    Window(title = ATELIER_NAME, icon = painterResource("atelier-icon.png"), state = mainState, onCloseRequest = {
        main?.let { captureBounds(it, windowBounds) }
        inspector?.let { captureBounds(it, inspectorBounds) }
        exitApplication()
    }) {
        DisposableEffect(window) {
            main = window
            onDispose { main = null }
        }
        TrackAtelierBounds(window, windowBounds, ::captureBounds)
        var pendingOverwrite by remember { mutableStateOf<AtelierOverwrite?>(null) }
        var programFileError by remember { mutableStateOf<String?>(null) }
        var lastProgramPath by remember { mutableStateOf<java.nio.file.Path?>(null) }

        fun savePrograms(path: java.nio.file.Path, confirmation: SourceOverwrite? = null) {
            scope.launch {
                val outcome = workspace.savePrograms(path, confirmation)
                val required = outcome.overwrite
                if (required != null) pendingOverwrite = AtelierOverwrite(path, required)
                else if (outcome.accepted) lastProgramPath = path
                else programFileError = outcome.message
            }
        }

        fun chooseProgramFile(mode: Int) {
            if (workspace.state.value.busy) return
            val loading = mode == FileDialog.LOAD
            val dialog = FileDialog(window, if (loading) "全バンクを読み込む" else "全バンクを保存", mode)
            lastProgramPath?.let { dialog.directory = it.parent.toString() }
            dialog.file = lastProgramPath?.fileName?.toString() ?: if (loading) null else "programs.bas"
            try {
                dialog.isVisible = true
                val file = dialog.file ?: return
                val path = Paths.get(dialog.directory, file)
                if (loading) {
                    scope.launch {
                        val outcome = workspace.loadPrograms(path)
                        if (outcome.accepted) lastProgramPath = path else programFileError = outcome.message
                    }
                } else savePrograms(path)
            } finally { dialog.dispose() }
        }
        val canRead = !files.busy && snapshot.status != SessionStatus.RUNNING && snapshot.status != SessionStatus.CLOSED
        MenuBar {
            if (!nativeAbout || !nativeSettings) {
                Menu("設定") {
                    if (!nativeSettings) Item("設定…", onClick = { settingsOpen = true })
                    if (!nativeAbout) Item("${ATELIER_NAME}について", onClick = { aboutOpen = true })
                }
            }
            Menu("ファイル") {
                Item("全バンクを読み込む（LOAD）…", shortcut = KeyShortcut(Key.O, meta = true), enabled = canRead,
                    onClick = { chooseProgramFile(FileDialog.LOAD) })
                Item("全バンクを保存（SAVE）…", shortcut = KeyShortcut(Key.S, meta = true), enabled = !files.busy,
                    onClick = { chooseProgramFile(FileDialog.SAVE) })
                Item("PlayerへQRで送る…", enabled = !files.busy, onClick = {
                    scope.launch {
                        val banks = console.programBanks()
                        if (banks.all(String::isBlank)) {
                            programFileError = "送信するプログラムがありません。"
                        } else {
                            val text = ProgramBankFile.encode(banks.withIndex().associate { it.index to it.value })
                            try {
                                programQrPayload = ProgramQrTransfer.encode(text, ProgramQrCompression::compress)
                            } catch (failure: IllegalArgumentException) {
                                programFileError = failure.message ?: "QRコードを作成できません。"
                            }
                        }
                    }
                })
            }
            Menu("ウィンドウ") {
                CheckboxItem("デバッグウィンドウ", checked = inspectorOpen, onCheckedChange = { inspectorOpen = it })
            }
        }
        AtelierView(window, session, workspace, console, fxSkin,
            panelAcceptance = if (panelCheck) { bridge, press ->
                scope.launch {
                    val success = runCatching {
                        checkAtelierPanel(window, session, console, bridge, press)
                        check(!inspectorOpen && inspector?.isShowing != true)
                        inspectorOpen = true
                        withTimeout(5_000) { while (inspector?.isShowing != true) delay(20) }
                        console.importSource("100 A=1/0")
                        console.press("SHIFT")
                        console.press("0")
                        val failed = withTimeout(5_000) { session.state.first { it.status == SessionStatus.FAILED } }
                        check(programDiagnosticLabel(checkNotNull(failed.source), checkNotNull(failed.diagnostic), 0)
                            .startsWith("P0  BASIC行 100"))
                        console.importSource("200 INVALID")
                        console.press("SHIFT")
                        console.press("0")
                        val compileFailure = checkNotNull(console.state.value.compileFailure)
                        check(programDiagnosticLabel(compileFailure.source, compileFailure.diagnostics.first(), compileFailure.bank)
                            .startsWith("P0  BASIC行 200"))
                    }
                        .onFailure(Throwable::printStackTrace).isSuccess
                    println("""PB_ATELIER_PANEL_CHECK {"passed":$success}""")
                    session.close()
                    exitApplication()
                    kotlin.system.exitProcess(if (success) 0 else 1)
                }
            } else null,
        )
        if (!settingsOpen) MaterialTheme { preferenceErrors() }
        programFileError?.let { message ->
            MaterialTheme {
                AlertDialog(
                    onDismissRequest = { programFileError = null },
                    title = { Text("ファイル操作") },
                    text = { Text(message) },
                    confirmButton = { TextButton(onClick = { programFileError = null }) { Text("閉じる") } },
                )
            }
        }
        pendingOverwrite?.let { overwrite ->
            MaterialTheme {
                AlertDialog(
                    onDismissRequest = { pendingOverwrite = null },
                    title = { Text("保存先を上書きしますか？") },
                    text = { Text(overwrite.confirmation.destination.toString()) },
                    dismissButton = { TextButton(onClick = { pendingOverwrite = null }) { Text("キャンセル") } },
                    confirmButton = {
                        TextButton(onClick = {
                            pendingOverwrite = null
                            savePrograms(overwrite.path, overwrite.confirmation)
                        }) { Text("上書き") }
                    },
                )
            }
        }
    }
    if (settingsOpen) Window(
        title = SETTINGS_TITLE,
        icon = painterResource("atelier-icon.png"),
        onCloseRequest = { settingsOpen = false },
        state = rememberWindowState(position = WindowPosition(Alignment.Center), width = 370.dp, height = 580.dp),
    ) {
        MaterialTheme {
            Surface(Modifier.fillMaxSize()) {
                AtelierPreferences(
                    speed = snapshot.pbSpeedPercent ?: PbExecutionTiming.NORMAL_PERCENT,
                    fxSkin = fxSkin,
                    memorySize = panel.memorySize,
                    canChangeMemory = !running && !files.busy,
                    onSpeed = { speed -> scope.launch { settings.applyPbSpeed(session, speed) } },
                    onSkin = ::selectSkin,
                    onMemory = ::selectMemory,
                    close = { settingsOpen = false },
                )
                preferenceErrors()
            }
        }
    }
    if (aboutOpen) Window(
        title = ABOUT_TITLE,
        icon = painterResource("atelier-icon.png"),
        onCloseRequest = { aboutOpen = false },
        state = rememberWindowState(position = WindowPosition(Alignment.Center), width = 380.dp, height = 225.dp),
        resizable = false,
    ) {
        MaterialTheme {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(ATELIER_NAME, style = MaterialTheme.typography.headlineSmall)
                    AtelierBuildInfo::class.java.getPackage().implementationVersion?.let { Text("バージョン $it") }
                    Text("Copyright (c) 2026 Y Horiuchi")
                    Text("MIT License")
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { aboutOpen = false }, modifier = Modifier.align(Alignment.End)) { Text("閉じる") }
                }
            }
        }
    }
    programQrPayload?.let { payload -> ProgramQrWindow(payload) { programQrPayload = null } }

    val initialInspectorBounds = remember(inspectorBounds) { inspectorBounds?.initial?.fitTo(atelierUsableScreens()) }
    val inspectorState = rememberWindowState(
        position = initialInspectorBounds?.let { WindowPosition.Absolute(it.x.dp, it.y.dp) } ?: WindowPosition.PlatformDefault,
        width = initialInspectorBounds?.width?.dp ?: 920.dp,
        height = initialInspectorBounds?.height?.dp ?: 560.dp,
    )
    Window(visible = inspectorOpen, title = "Pokecom PB Atelier — デバッグ",
        state = inspectorState, onCloseRequest = {
            if (inspector?.let { captureBounds(it, inspectorBounds) } == true) {
                scope.launch(Dispatchers.IO) { inspectorBounds?.flush() }
            }
            inspectorOpen = false
            main?.toFront()
            main?.requestFocus()
        }) {
        DisposableEffect(window) {
            window.isAutoRequestFocus = false
            inspector = window
            onDispose { inspector = null }
        }
        TrackAtelierBounds(window, inspectorBounds, ::captureBounds)
        if (inspectorOpen) InspectorView(session, workspace, panel)
    }
    if ("--window-check" in args) LaunchedEffect(Unit) {
        val store = checkNotNull(windowBounds)
        try {
            val window = withTimeout(5_000) {
                while (main?.isShowing != true) delay(20)
                checkNotNull(main)
            }
            val saved = initialBounds
            if (saved == null) {
                val screen = atelierUsableScreens().first()
                val target = AtelierWindowBounds(screen.x + 47, screen.y + 39, 810, 430)
                    .fitTo(listOf(screen))
                window.setBounds(target.x, target.y, target.width, target.height)
                withTimeout(5_000) { while (store.latest != target) delay(20) }
                println("PB_WINDOW_CHECK saved $target")
            } else {
                check(AtelierWindowBounds.from(window.bounds) == saved) { "Restored bounds: ${window.bounds}; expected $saved" }
                println("PB_WINDOW_CHECK restored $saved")
            }
            exitApplication()
        } catch (failure: Exception) {
            failure.printStackTrace()
            kotlin.system.exitProcess(1)
        }
    }
    if ("--close-check" in args) LaunchedEffect(Unit) {
        val mainWindow = withTimeout(10_000) {
            while (main?.isShowing != true) delay(20)
            checkNotNull(main)
        }
        suspend fun checkAuxiliaryWindow(title: String) {
            val auxiliary = withTimeout(5_000) {
                var visibleWindow: ComposeWindow?
                do {
                    visibleWindow = java.awt.Window.getWindows().filterIsInstance<ComposeWindow>()
                        .firstOrNull { it.isShowing && it.title == title }
                    if (visibleWindow == null) delay(20)
                } while (visibleWindow == null)
                checkNotNull(visibleWindow)
            }
            check(auxiliary !== mainWindow && mainWindow.isShowing)
            auxiliary.dispatchEvent(WindowEvent(auxiliary, WindowEvent.WINDOW_CLOSING))
            withTimeout(5_000) { while (auxiliary.isShowing) delay(20) }
            check(mainWindow.isShowing)
        }
        aboutOpen = true
        checkAuxiliaryWindow(ABOUT_TITLE)
        settingsOpen = true
        checkAuxiliaryWindow(SETTINGS_TITLE)
        inspectorOpen = true
        val inspectorWindow = withTimeout(5_000) {
            while (inspector?.isShowing != true) delay(20)
            checkNotNull(inspector)
        }
        inspectorWindow.dispatchEvent(WindowEvent(inspectorWindow, WindowEvent.WINDOW_CLOSING))
        withTimeout(5_000) { while (inspectorWindow.isShowing) delay(20) }
        check(mainWindow.isShowing)
        inspectorOpen = true
        withTimeout(5_000) { while (!inspectorWindow.isShowing) delay(20) }
        val sample = BasicCompiler.compile(SourceDocument(SourceId("pb:close-check"), SourceRevision(0), "10 INPUT A\n20 END")).program
        check(session.submit(SessionCommand.SetInstructionDelay(1)).accepted)
        check(session.submit(SessionCommand.StartProgram(checkNotNull(sample))).accepted)
        withTimeout(5_000) { session.state.first { it.input != null } }
        mainWindow.dispatchEvent(WindowEvent(mainWindow, WindowEvent.WINDOW_CLOSING))
    }
    if ("--source-check" in args) LaunchedEffect(Unit) {
        var success = false
        try {
            val startupSpeed = withTimeout(10000) { session.state.first { it.status == SessionStatus.READY } }.pbSpeedPercent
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
            val desktopCapacityEstimate = checkDesktopCapacity(session, workspace)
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
            checkFocusRelease(checkNotNull(main), checkNotNull(inspector), session)
            val bundledPhysicalAvailable = checkKeyboardBridge(checkNotNull(main), checkNotNull(inspector))
            println("PB_SOURCE_CHECK {\"passed\":true,\"startupPbSpeedPercent\":$startupSpeed,\"desktopCapacityEstimatedSteps\":$desktopCapacityEstimate,\"windowCycles\":5,\"subroutineWindowCycles\":5,\"controlFlowChecked\":true,\"forLoopsChecked\":true,\"numberDisplayChecked\":true,\"basicMathChecked\":true,\"transcendentalsChecked\":true,\"trigonometryChecked\":true,\"roundRandomChecked\":true,\"stringsChecked\":true,\"stringInputChecked\":true,\"stringFunctionsChecked\":true,\"stringComparisonChecked\":true,\"textConversionsChecked\":true,\"keysChecked\":true,\"keyboardBridgeChecked\":true,\"focusReleaseChecked\":true,\"bundledPhysicalAvailable\":$bundledPhysicalAvailable,\"keyWindowCycles\":5,\"textConversionWindowCycles\":5,\"stringComparisonWindowCycles\":5,\"stringFunctionWindowCycles\":5,\"stringInputWindowCycles\":5,\"stringWindowCycles\":5,\"randomWindowCycles\":5,\"angleWindowCycles\":5,\"forWindowCycles\":5,\"decimalResult\":\"4.6\",\"reloadedResult\":\"5.2\",\"frozenSource\":true,\"externalEditProtected\":true,\"javaHome\":\"$runtime\"}")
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


@Composable
private fun TrackAtelierBounds(
    window: ComposeWindow,
    store: AtelierWindowBoundsStore?,
    capture: (ComposeWindow, AtelierWindowBoundsStore?) -> Boolean,
) {
    if (store == null) return
    val scope = rememberCoroutineScope()
    DisposableEffect(window, store) {
        val timer = Timer(350) { scope.launch(Dispatchers.IO) { store.flush() } }.apply { isRepeats = false }
        val listener = object : ComponentAdapter() {
            private fun changed() {
                if (capture(window, store)) timer.restart()
            }
            override fun componentShown(event: ComponentEvent) = changed()
            override fun componentMoved(event: ComponentEvent) = changed()
            override fun componentResized(event: ComponentEvent) = changed()
        }
        window.addComponentListener(listener)
        onDispose {
            window.removeComponentListener(listener)
            timer.stop()
        }
    }
}
