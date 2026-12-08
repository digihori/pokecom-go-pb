package org.digihori.pb.desktop

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import java.awt.FileDialog
import java.awt.event.WindowEvent
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import javax.swing.Timer
import java.nio.file.Paths
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyShortcut
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.digihori.pb.core.*
import org.digihori.pb.session.*

private data class AtelierOverwrite(val path: java.nio.file.Path, val confirmation: SourceOverwrite)

fun main(args: Array<String>) {
    if (args.size == 2 && args[0] == "--editor-run") {
        runEditorBridge(Paths.get(args[1]))
    } else {
        launchAtelier(args)
    }
}

private fun launchAtelier(args: Array<String>) {
    val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val session = ExecutionSession(sessionScope, initialRandomSeed = kotlin.random.Random.nextInt(1, Int.MAX_VALUE))
    val settings = AtelierSettings()
    val windowCheck = "--window-check" in args
    val windowBounds = if (args.isEmpty() || windowCheck) AtelierWindowBoundsStore(settings) else null
    val shutdownHook = windowBounds?.let { store ->
        Thread(store::flush, "atelier-window-settings").also(Runtime.getRuntime()::addShutdownHook)
    }
    try {
        showAtelierWindows(args, session, settings, windowBounds)
    } finally {
        windowBounds?.flush()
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
    var main by remember { mutableStateOf<ComposeWindow?>(null) }
    var inspector by remember { mutableStateOf<ComposeWindow?>(null) }
    val run by session.state.collectAsState()
    val panel by console.state.collectAsState()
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
    val autoOpenDebugger = !checking && "--close-check" !in args
    LaunchedEffect(run.runId) {
        if (autoOpenDebugger && run.runId > 0) inspectorOpen = true
    }
    LaunchedEffect(panel.compileFailure) {
        if (autoOpenDebugger && panel.compileFailure != null) inspectorOpen = true
    }
    LaunchedEffect(Unit) {
        val speed = withContext(Dispatchers.IO) { settings.loadPbSpeed() }
        session.submit(SessionCommand.SetPbSpeed(speed))
        if (checking) workspace.loadSample()
        else if (!panelCheck && "--close-check" !in args) console.restoreAreas(withContext(Dispatchers.IO) { settings.loadProgramAreas() })
    }
    val initialBounds = remember(windowBounds) { windowBounds?.initial?.fitTo(atelierUsableScreens()) }
    val mainState = rememberWindowState(
        position = initialBounds?.let { WindowPosition.Absolute(it.x.dp, it.y.dp) } ?: WindowPosition.PlatformDefault,
        width = initialBounds?.width?.dp ?: 1020.dp,
        height = initialBounds?.height?.dp ?: 510.dp,
    )
    fun captureMainBounds(window: ComposeWindow): Boolean {
        if (windowBounds == null || !window.isShowing || window.isMinimized ||
            window.placement != WindowPlacement.Floating) return false
        val bounds = window.bounds
        if (bounds.width <= 0 || bounds.height <= 0) return false
        windowBounds.latest = AtelierWindowBounds.from(bounds)
        return true
    }
    Window(title = "Pokecom PB Atelier", icon = painterResource("atelier-icon.png"), state = mainState, onCloseRequest = {
        main?.let(::captureMainBounds)
        exitApplication()
    }) {
        DisposableEffect(window) {
            main = window
            val saveTimer = Timer(350) { scope.launch(Dispatchers.IO) { windowBounds?.flush() } }.apply {
                isRepeats = false
            }
            val boundsListener = object : ComponentAdapter() {
                private fun capture() {
                    if (captureMainBounds(window)) saveTimer.restart()
                }

                override fun componentShown(event: ComponentEvent) = capture()
                override fun componentMoved(event: ComponentEvent) = capture()
                override fun componentResized(event: ComponentEvent) = capture()
            }
            if (windowBounds != null) window.addComponentListener(boundsListener)
            onDispose {
                window.removeComponentListener(boundsListener)
                saveTimer.stop()
                main = null
            }
        }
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
        val snapshot by session.state.collectAsState()
        val files by workspace.state.collectAsState()
        val panel by console.state.collectAsState()
        val canRead = !files.busy && snapshot.status != SessionStatus.RUNNING && snapshot.status != SessionStatus.CLOSED
        val running = snapshot.status == SessionStatus.RUNNING
        var inputDialogOpen by remember(snapshot.input?.id) { mutableStateOf(false) }
        var keyboardHelpOpen by remember { mutableStateOf(false) }
        fun execute(command: SessionCommand) {
            val runId = snapshot.runId
            scope.launch { session.submit(command, expectedRunId = runId) }
        }
        MenuBar {
            Menu("ファイル") {
                Item("全バンクを読み込む（LOAD）…", shortcut = KeyShortcut(Key.O, meta = true), enabled = canRead,
                    onClick = { chooseProgramFile(FileDialog.LOAD) })
                Item("全バンクを保存（SAVE）…", shortcut = KeyShortcut(Key.S, meta = true), enabled = !files.busy,
                    onClick = { chooseProgramFile(FileDialog.SAVE) })
                Separator()
                Item("内蔵サンプルを開く", enabled = canRead, onClick = { scope.launch { workspace.loadSample() } })
            }
            Menu("実行") {
                Item("RUN", enabled = !running && !files.busy && panel.mode == PbMode.RUN, onClick = {
                    scope.launch { console.replaceDraft("RUN"); console.press("EXE") }
                })
                Item("実行終了", enabled = running, onClick = { execute(SessionCommand.EndRun) })
                Item("入力欄…", enabled = !running || snapshot.input != null, onClick = { inputDialogOpen = true })
                Separator()
                Item("一時停止", enabled = running && !snapshot.paused, onClick = { execute(SessionCommand.Pause) })
                Item("再開", enabled = running && snapshot.paused, onClick = { execute(SessionCommand.Resume) })
                Item("1命令", enabled = running && snapshot.paused && snapshot.foreground &&
                    snapshot.input == null && !snapshot.waitingForOutput && !snapshot.waitingForPrintConfirmation, onClick = { execute(SessionCommand.Step) })
            }
            Menu("実行速度") {
                for (speed in PbExecutionTiming.speedOptions) {
                    RadioButtonItem("PB-100相当 $speed%", selected = snapshot.pbSpeedPercent == speed, onClick = {
                        scope.launch { settings.applyPbSpeed(session, speed) }
                    })
                }
            }
            Menu("表示") {
                RadioButtonItem("PB-100 スキン", selected = !fxSkin, onClick = { selectSkin(false) })
                RadioButtonItem("FX-700P スキン", selected = fxSkin, onClick = { selectSkin(true) })
            }
            Menu("メモリ") {
                RadioButtonItem("標準（544ステップ）", selected = panel.memorySize == PbMemorySize.Standard,
                    enabled = !running && !files.busy, onClick = { selectMemory(PbMemorySize.Standard) })
                RadioButtonItem("拡張（1568ステップ）", selected = panel.memorySize == PbMemorySize.Expanded,
                    enabled = !running && !files.busy, onClick = { selectMemory(PbMemorySize.Expanded) })
            }
            Menu("ウィンドウ") {
                Item("デバッグ情報を表示", onClick = {
                    inspectorOpen = true
                    inspector?.takeIf { it.isVisible }?.toFront()
                })
            }
            Menu("ヘルプ") {
                Item("PCキーボード操作…", onClick = { keyboardHelpOpen = true })
            }
        }
        AtelierView(window, session, workspace, console, inputDialogOpen, fxSkin, { inputDialogOpen = false },
            panelAcceptance = if (panelCheck) { bridge, press ->
                scope.launch {
                    val success = runCatching {
                        checkAtelierPanel(window, session, console, bridge, press)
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
        if (keyboardHelpOpen) {
            MaterialTheme {
                AlertDialog(
                    onDismissRequest = { keyboardHelpOpen = false },
                    title = { Text("PCキーボード操作") },
                    text = { Text("F2  MODE\nF4  SHIFT\nEnter  EXE\nEsc  STOP\n矢印キー  カーソル移動\nBackspace  左の文字を削除\nDelete  DEL\nF6  ANS\nF7  指数\nF8  AC") },
                    confirmButton = { TextButton(onClick = { keyboardHelpOpen = false }) { Text("閉じる") } },
                )
            }
        }
        memoryError?.let { message ->
            AlertDialog(onDismissRequest = { memoryError = null }, text = { Text(message) },
                confirmButton = { TextButton(onClick = { memoryError = null }) { Text("閉じる") } })
        }
        if (skinSaveError) {
            AlertDialog(onDismissRequest = { skinSaveError = false },
                title = { Text("スキン設定を保存できませんでした") },
                confirmButton = { TextButton(onClick = { skinSaveError = false }) { Text("閉じる") } })
        }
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
    // One native observer window; hiding it only detaches the UI subscription.
    Window(visible = inspectorOpen, title = "Pokecom PB Atelier — デバッグ",
        state = rememberWindowState(width = 620.dp, height = 650.dp), onCloseRequest = {
            inspectorOpen = false; main?.toFront(); main?.requestFocus()
        }) {
        DisposableEffect(window) {
            window.isAutoRequestFocus = false
            inspector = window
            onDispose { inspector = null }
        }
        if (inspectorOpen) InspectorView(session, workspace, panel.compileFailure)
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
