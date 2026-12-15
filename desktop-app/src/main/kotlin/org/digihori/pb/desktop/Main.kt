package org.digihori.pb.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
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
import javax.swing.JFileChooser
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
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.digihori.pb.core.*
import org.digihori.pb.session.*

private const val ATELIER_NAME = "Pokecom PB Atelier"
private const val ATELIER_REPOSITORY = "https://github.com/digihori/pokecom-go-pb"
private class AtelierBuildInfo

private data class AtelierOverwrite(val path: java.nio.file.Path, val confirmation: SourceOverwrite, val bank: Int?)

fun main(args: Array<String>) {
    if (args.size == 2 && args[0] == "--editor-run") {
        runEditorBridge(Paths.get(args[1]))
    } else {
        System.setProperty("apple.awt.application.name", "PokecomPBAtelier")
        launchAtelier(args)
    }
}

private fun launchAtelier(args: Array<String>) {
    val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val session = ExecutionSession(sessionScope, initialRandomSeed = kotlin.random.Random.nextInt(1, Int.MAX_VALUE),
        onBeep = sessionScope::playBasicBeep)
    val settings = AtelierSettings()
    val windowCheck = "--window-check" in args
    val windowBounds = if (args.isEmpty() || windowCheck) AtelierWindowBoundsStore(settings) else null
    val inspectorBounds = windowBounds?.let { AtelierWindowBoundsStore(settings, inspector = true) }
    val splitSizes = if (args.isEmpty()) AtelierSplitSizesStore(settings) else null
    val shutdownHook = windowBounds?.let {
        Thread({
            windowBounds.flush()
            inspectorBounds?.flush()
            splitSizes?.flush()
        }, "atelier-window-settings")
            .also(Runtime.getRuntime()::addShutdownHook)
    }
    try {
        showAtelierWindows(args, session, settings, windowBounds, inspectorBounds, splitSizes)
    } finally {
        windowBounds?.flush()
        inspectorBounds?.flush()
        splitSizes?.flush()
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
    splitSizes: AtelierSplitSizesStore?,
) = application(exitProcessOnExit = false) {
    val scope = rememberCoroutineScope()
    val panelCheck = "--panel-check" in args
    val checking = "--source-check" in args || "--foundation-check" in args
    val console = remember {
        PbConsole(session, scope,
            initialMemorySize = if (panelCheck || checking) PbMemorySize.Standard else settings.loadMemorySize(),
            initialBasicMode = if (panelCheck || checking) BasicMode.Extended else settings.loadBasicMode(),
        ) { areas ->
            checking || panelCheck || withContext(Dispatchers.IO) { settings.saveProgramAreas(areas) }
        }
    }
    val workspace = remember { SourceWorkspace(session, console = console.takeUnless { checking }) }
    var mode by remember { mutableStateOf(if (args.isEmpty()) settings.loadMode() else AtelierMode.Compact) }
    var language by remember { mutableStateOf(settings.loadLanguage()) }
    val t = language.text()
    val development = mode == AtelierMode.Development
    val helpTitle = t("Atelier の使い方", "Atelier Help")
    val aboutTitle = t("$ATELIER_NAME について", "About $ATELIER_NAME")
    val settingsTitle = "$ATELIER_NAME — " + t("設定", "Settings")
    var appearanceSaveError by remember { mutableStateOf(false) }
    var inspectorTextFocused by remember { mutableStateOf(false) }
    var inspectorOpen by remember { mutableStateOf(args.isEmpty() && settings.loadDebugVisible()) }
    fun setDebugVisible(visible: Boolean) {
        inspectorOpen = visible
        if (args.isEmpty()) appearanceSaveError = !settings.saveDebugVisible(visible)
    }
    var cassetteMode by remember { mutableStateOf(settings.loadCassetteMode()) }
    var cassetteModel by remember { mutableStateOf(settings.loadCassetteModel()) }
    var audioRequest by remember { mutableStateOf<DesktopCassetteRequest?>(null) }
    var serialRequest by remember { mutableStateOf<DesktopCassetteRequest?>(null) }
    var cassetteAudioOpen by remember { mutableStateOf(false) }
    var serialOpen by remember { mutableStateOf(false) }
    var serialFileRequest by remember { mutableStateOf<SerialFileRequest?>(null) }
    var cassettePlaybackFile by remember { mutableStateOf<CassettePlaybackFile?>(null) }
    var programQrDisplay by remember { mutableStateOf<ProgramQrDisplay?>(null) }
    var main by remember { mutableStateOf<ComposeWindow?>(null) }
    var inspector by remember { mutableStateOf<ComposeWindow?>(null) }
    val panel by console.state.collectAsState()
    LaunchedEffect(panel.clearAllCount) { workspace.reconcileProgramClear() }
    val snapshot by session.state.collectAsState()
    val files by workspace.state.collectAsState()
    var treeRoot by remember { mutableStateOf<java.nio.file.Path?>(null) }
    LaunchedEffect(files.sync != null) {
        if (files.sync != null) {
            while (true) {
                workspace.syncLinked()
                delay(750)
            }
        }
    }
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
                memoryError = t("使用中のメモリが${size.steps}ステップに収まりません。", "The programs in memory exceed ${size.steps} steps.")
            } else if (!settings.saveMemorySize(size)) {
                memoryError = t("メモリ設定を保存できませんでした。", "Could not save the memory setting.")
            }
        }
    }
    var basicModeError by remember { mutableStateOf<String?>(null) }
    fun selectBasicMode(mode: BasicMode) {
        scope.launch {
            basicModeError = when {
                !workspace.changeBasicMode(mode) ->
                    t("BASIC動作モードを変更できませんでした。", "Could not change the BASIC mode.")
                !settings.saveBasicMode(mode) ->
                    t("BASIC動作モードを保存できませんでした。", "Could not save the BASIC mode.")
                else -> null
            }
        }
    }
    var settingsOpen by remember { mutableStateOf(false) }
    var aboutOpen by remember { mutableStateOf(false) }
    var helpOpen by remember { mutableStateOf(false) }
    val preferenceErrors: @Composable () -> Unit = {
        basicModeError?.let { message ->
            AlertDialog(onDismissRequest = { basicModeError = null }, text = { Text(message) },
                confirmButton = { TextButton(onClick = { basicModeError = null }) { Text(t("閉じる", "Close")) } })
        }
        memoryError?.let { message ->
            AlertDialog(onDismissRequest = { memoryError = null }, text = { Text(message) },
                confirmButton = { TextButton(onClick = { memoryError = null }) { Text(t("閉じる", "Close")) } })
        }
        if (appearanceSaveError) {
            AlertDialog(onDismissRequest = { appearanceSaveError = false },
                title = { Text(t("表示設定を保存できませんでした", "Could not save display settings")) },
                confirmButton = { TextButton(onClick = { appearanceSaveError = false }) { Text(t("閉じる", "Close")) } })
        }
        if (skinSaveError) {
            AlertDialog(onDismissRequest = { skinSaveError = false },
                title = { Text(t("スキン設定を保存できませんでした", "Could not save the skin setting")) },
                confirmButton = { TextButton(onClick = { skinSaveError = false }) { Text(t("閉じる", "Close")) } })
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
    val embeddedDebug = development && inspectorOpen
    var preferredDebugHeight by remember { mutableStateOf((splitSizes?.initial?.debugHeight ?: ATELIER_DEBUG_HEIGHT).dp) }
    var upperWindowHeight by remember { mutableStateOf<Int?>(null) }
    val floating = mainState.placement == WindowPlacement.Floating
    var sidebarWidth by remember { mutableStateOf((splitSizes?.initial?.sidebarWidth ?: ATELIER_SIDEBAR_WIDTH).dp) }
    var sidebarInWindow by remember { mutableStateOf(development) }
    LaunchedEffect(main, development, floating, mainState.isMinimized) {
        val window = main ?: return@LaunchedEffect
        if (!floating || mainState.isMinimized || sidebarInWindow == development) return@LaunchedEffect
        val divider = ATELIER_SIDEBAR_DIVIDER
        val available = if (development) window.width.dp + sidebarWidth else (window.width - divider).coerceAtLeast(0).dp
        val paneWidth = sidebarWidth.coerceIn(sidebarWidths(available)).value.roundToInt() + divider
        val delta = if (development) paneWidth else -paneWidth
        window.setBounds(window.x - delta, window.y, window.width + delta, window.height)
        sidebarInWindow = development
    }
    val floatingDebugHeight = upperWindowHeight?.takeIf { floating }
        ?.let { (mainState.size.height - it.dp).coerceAtLeast(0.dp) }
    LaunchedEffect(main, embeddedDebug, floating, mainState.isMinimized) {
        val window = main ?: return@LaunchedEffect
        if (!floating || mainState.isMinimized) return@LaunchedEffect
        val upper = upperWindowHeight
        if (embeddedDebug && upper == null) {
            upperWindowHeight = window.height
            window.setSize(window.width, window.height + preferredDebugHeight.value.roundToInt())
        } else if (!embeddedDebug && upper != null) {
            val resizedUpper = upperHeightWithDebug(window.height, upper)
            preferredDebugHeight = (window.height - resizedUpper).coerceAtLeast(ATELIER_MIN_DEBUG_HEIGHT).dp
            upperWindowHeight = null
            window.setSize(window.width, resizedUpper)
        }
    }
    fun currentSplitSizes(windowHeight: Int): AtelierSplitSizes {
        val upper = upperWindowHeight
        val height = if (embeddedDebug && floating && upper != null) {
            (windowHeight - upper).coerceAtLeast(ATELIER_MIN_DEBUG_HEIGHT)
        } else preferredDebugHeight.value.roundToInt()
        return AtelierSplitSizes(sidebarWidth.value.roundToInt(), height)
    }

    if (splitSizes != null) {
        val sizes = currentSplitSizes(mainState.size.height.value.roundToInt())
        SideEffect { splitSizes.latest = sizes }
        LaunchedEffect(sizes) {
            delay(350)
            withContext(Dispatchers.IO) { splitSizes.flush() }
        }
    }
    fun captureBounds(window: ComposeWindow, store: AtelierWindowBoundsStore?): Boolean {
        if (store == null || !window.isShowing || window.isMinimized ||
            window.placement != WindowPlacement.Floating) return false
        val bounds = window.bounds
        if (bounds.width <= 0 || bounds.height <= 0) return false
        val storedHeight = if (window === main) {
            upperWindowHeight?.let { upperHeightWithDebug(bounds.height, it) } ?: bounds.height
        } else bounds.height
        store.latest = AtelierWindowBounds(bounds.x, bounds.y, bounds.width, storedHeight)
        return true
    }
    Window(title = files.programSavePath?.let { "$ATELIER_NAME — ${it.fileName}" } ?: ATELIER_NAME, icon = painterResource("atelier-icon.png"), state = mainState, onCloseRequest = {
        main?.let {
            splitSizes?.latest = currentSplitSizes(it.height)
            captureBounds(it, windowBounds)
        }
        inspector?.let { captureBounds(it, inspectorBounds) }
        exitApplication()
    }) {
        DisposableEffect(window) {
            main = window
            onDispose { main = null }
        }
        TrackAtelierBounds(window, windowBounds, ::captureBounds)
        var pendingOverwrite by remember { mutableStateOf<AtelierOverwrite?>(null) }
        var pendingProgramSave by remember { mutableStateOf<PreparedProgramSave?>(null) }
        var confirmCloseProgram by remember { mutableStateOf(false) }
        var preparedProgramLoad by remember { mutableStateOf<PreparedProgramLoad?>(null) }
        var confirmProgramLoad by remember { mutableStateOf<(() -> Unit)?>(null) }
        var programFileError by remember { mutableStateOf<String?>(null) }
        var lastProgramPath by remember { mutableStateOf<java.nio.file.Path?>(null) }
        var confirmReload by remember { mutableStateOf(false) }
        var unopenedHelpAddress by remember { mutableStateOf<String?>(null) }

        fun openHelpAddress(address: String) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val desktop = Desktop.getDesktop()
                        check(desktop.isSupported(Desktop.Action.BROWSE))
                        desktop.browse(java.net.URI.create(address))
                    }
                } catch (failure: CancellationException) {
                    throw failure
                } catch (_: Exception) {
                    unopenedHelpAddress = address
                }
            }
        }

        fun chooseTreeRoot() {
            val chooser = JFileChooser(treeRoot?.toFile())
            chooser.fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
            chooser.dialogTitle = t("BASIC フォルダを開く", "Open BASIC Folder")
            if (chooser.showOpenDialog(window) == JFileChooser.APPROVE_OPTION) {
                treeRoot = chooser.selectedFile.toPath()
            }
        }

        fun openExternalEditor(path: java.nio.file.Path) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val system = Desktop.getDesktop()
                        val file = path.toFile()
                        if (system.isSupported(Desktop.Action.EDIT)) {
                            try {
                                system.edit(file)
                                return@withContext
                            } catch (failure: java.io.IOException) {
                                if (!system.isSupported(Desktop.Action.OPEN)) throw failure
                            }
                        }
                        system.open(file)
                    }
                } catch (failure: CancellationException) {
                    throw failure
                } catch (failure: Exception) {
                    programFileError = t("エディタを開けませんでした。", "Could not open the editor.") + " " + failure.message.orEmpty()
                }
            }
        }

        fun showFileQr(path: java.nio.file.Path) {
            scope.launch {
                try {
                    programQrDisplay = withContext(Dispatchers.IO) {
                        val banks = ProgramBankFile.decode(SourceFiles().read(path).text)
                        ProgramQrDisplay(ProgramQrTransfer.encode(ProgramBankFile.encode(banks), ProgramQrCompression::compress),
                            path.fileName.toString())
                    }
                } catch (failure: CancellationException) {
                    throw failure
                } catch (failure: Exception) {
                    programFileError = t("QRコードを作成できませんでした。", "Could not create the QR code.") + " " + failure.message.orEmpty()
                }
            }
        }

        SideEffect {
            val directMode = cassetteMode
            console.cassetteModel = cassetteModel
            console.cassetteDirect = if (directMode == DesktopCassetteMode.Wav) null else { transfer ->
                val pending = DesktopCassetteRequest(transfer)
                if (directMode == DesktopCassetteMode.Serial) {
                    check(serialRequest == null)
                    serialRequest = pending
                    serialOpen = true
                } else {
                    check(audioRequest == null)
                    audioRequest = pending
                    cassetteAudioOpen = true
                }
                try {
                    pending.completion.await()
                } finally {
                    if (serialRequest === pending) serialRequest = null
                    if (audioRequest === pending) audioRequest = null
                }
            }
            console.cassetteFile = { name, data ->
                val saving = data != null
                val dialog = FileDialog(window,
                    if (saving) t("WAV を保存", "Save WAV") else t("WAV を開く", "Open WAV"),
                    if (saving) FileDialog.SAVE else FileDialog.LOAD)
                dialog.setFilenameFilter { _, file -> file.endsWith(".wav", ignoreCase = true) }
                if (saving) dialog.file = "$name.wav"
                val path = try {
                    dialog.isVisible = true
                    dialog.file?.let { Paths.get(dialog.directory, it) }
                } finally { dialog.dispose() }
                if (path == null) null else withContext(Dispatchers.IO) {
                    if (data == null) java.nio.file.Files.newInputStream(path).use {
                        it.readNBytes(org.digihori.pb.session.PbWav.MAX_FILE + 1)
                    } else {
                        java.nio.file.Files.write(path, data)
                        byteArrayOf()
                    }
                }
            }
        }

        suspend fun applyProgramSave(save: PreparedProgramSave) {
            val result = workspace.overwritePrograms(save)
            if (!result.accepted) programFileError = result.message
        }

        fun saveOpenFile() {
            val bank = panel.area
            scope.launch {
                try {
                    val save = workspace.prepareProgramSave(bank)
                    if (save.needsConfirmation) pendingProgramSave = save else applyProgramSave(save)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    programFileError = failure.message
                }
            }
        }

        fun savePrograms(path: java.nio.file.Path, bank: Int?, confirmation: SourceOverwrite? = null) {
            scope.launch {
                val outcome = workspace.savePrograms(path, confirmation, bank)
                val required = outcome.overwrite
                if (required != null) pendingOverwrite = AtelierOverwrite(path, required, bank)
                else if (outcome.accepted) lastProgramPath = path
                else programFileError = outcome.message
            }
        }

        fun loadLinkedProgramFile(path: java.nio.file.Path, discardLocal: Boolean = false) {
            scope.launch {
                val outcome = workspace.openLinked(path, discardLocal)
                when {
                    outcome.requiresDiscardConfirmation -> confirmProgramLoad = { loadLinkedProgramFile(path, discardLocal = true) }
                    !outcome.accepted -> programFileError = outcome.message
                }
            }
        }

        suspend fun applyProgramLoad(load: PreparedProgramLoad, confirmed: Boolean = false) {
            val outcome = if (confirmed) workspace.loadPreparedPrograms(load)
                else workspace.applyPreparedProgramLoad(load, protectDraft = files.programSavePath != null)
            if (outcome.accepted) lastProgramPath = load.path else programFileError = outcome.message
        }

        fun closeProgram(discardLocal: Boolean = false) {
            scope.launch {
                val outcome = workspace.closeProgramFile(discardLocal)
                if (outcome.requiresDiscardConfirmation) confirmCloseProgram = true
                else if (!outcome.accepted) programFileError = outcome.message
            }
        }

        fun chooseProgramFile(mode: Int, bank: Int? = null) {
            if (workspace.state.value.busy) return
            val loading = mode == FileDialog.LOAD
            val target = panel.area
            val dialog = FileDialog(window, when {
                loading -> t("開く（.bas）", "Open (.bas)")
                bank == null -> t("全バンクを保存", "Save All Banks")
                else -> t("P${bank}を保存", "Save P$bank")
            }, mode)
            lastProgramPath?.let { dialog.directory = it.parent.toString() }
            dialog.file = if (!loading && bank != null) "P$bank.bas"
                else lastProgramPath?.fileName?.toString() ?: if (loading) null else "programs.bas"
            try {
                dialog.isVisible = true
                val file = dialog.file ?: return
                val path = Paths.get(dialog.directory, file)
                if (loading) scope.launch {
                    try {
                        val load = workspace.prepareProgramLoad(path, target)
                        if (workspace.needsProgramLoadConfirmation(load)) preparedProgramLoad = load
                        else applyProgramLoad(load)
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (failure: Exception) {
                        programFileError = failure.message
                    }
                } else savePrograms(path, bank)
            } finally { dialog.dispose() }
        }
        val canRead = !files.busy && snapshot.status != SessionStatus.RUNNING && snapshot.status != SessionStatus.CLOSED
        MenuBar {
            if (!nativeAbout || !nativeSettings) {
                Menu(t("設定", "Settings")) {
                    if (!nativeSettings) Item(t("設定…", "Settings…"), onClick = { settingsOpen = true })
                    if (!nativeAbout) Item(aboutTitle, onClick = { aboutOpen = true })
                }
            }
            Menu(t("ファイル", "File")) {
                Item(t("開く（.bas）…", "Open (.bas)…"), shortcut = KeyShortcut(Key.O, meta = true), enabled = canRead,
                    onClick = { chooseProgramFile(FileDialog.LOAD) })
                Item(t("閉じる", "Close"), enabled = canRead && files.programSavePath != null,
                    onClick = { closeProgram() })
                Item(t("上書き保存", "Save"), shortcut = KeyShortcut(Key.S, meta = true),
                    enabled = canRead && files.programSavePath != null, onClick = ::saveOpenFile)
                Menu(t("名前をつけて保存（.bas）", "Save As (.bas)"), enabled = canRead) {
                    Item(t("全バンク…", "All Banks…"),
                        onClick = { chooseProgramFile(FileDialog.SAVE) })
                    val selectedBank = panel.area
                    Item("P$selectedBank…", onClick = { chooseProgramFile(FileDialog.SAVE, selectedBank) })
                }
                Separator()
                Item(t("PlayerへQRで送る…", "Send to Player via QR…"), enabled = !files.busy, onClick = {
                    scope.launch {
                        val banks = console.programBanks()
                        if (banks.all(String::isBlank)) {
                            programFileError = t("送信するプログラムがありません。", "There are no programs to send.")
                        } else {
                            val text = ProgramBankFile.encode(banks.withIndex().associate { it.index to it.value })
                            try {
                                programQrDisplay = ProgramQrDisplay(ProgramQrTransfer.encode(text, ProgramQrCompression::compress))
                            } catch (failure: IllegalArgumentException) {
                                programFileError = failure.message ?: t("QRコードを作成できません。", "Could not create the QR code.")
                            }
                        }
                    }
                })
            }
            Menu(t("ツール", "Tools")) {
                Item(t("カセット音声入出力…", "Cassette Audio I/O…"), onClick = { cassetteAudioOpen = true })
                Item(t("シリアル入出力…", "Serial I/O…"), onClick = { serialOpen = true })
                Separator()
                Menu(t("カセット変換の機種", "Cassette Model")) {
                    val canChange = !running && !cassetteAudioOpen && !serialOpen
                    for (model in PbCassetteModel.entries) {
                        RadioButtonItem(model.label, selected = cassetteModel == model, enabled = canChange, onClick = {
                            cassetteModel = model
                            appearanceSaveError = !settings.saveCassetteModel(model)
                        })
                    }
                }
                Menu(t("BASICの転送先", "BASIC Transfer")) {
                    for (option in DesktopCassetteMode.entries) {
                        RadioButtonItem(option.label(t), selected = cassetteMode == option,
                            enabled = audioRequest == null && serialRequest == null, onClick = {
                                cassetteMode = option
                                appearanceSaveError = !settings.saveCassetteMode(option)
                            })
                    }
                }
            }
            Menu(t("ウィンドウ", "Window")) {
                for (option in AtelierMode.entries) {
                    RadioButtonItem(option.label(t), selected = mode == option, onClick = {
                        mode = option
                        appearanceSaveError = !settings.saveMode(option)
                    })
                }
                Separator()
                CheckboxItem(
                    if (development) t("デバッグパネル", "Debug Panel") else t("デバッグウィンドウ", "Debug Window"),
                    checked = inspectorOpen,
                    onCheckedChange = ::setDebugVisible,
                )
            }
            Menu(t("ヘルプ", "Help")) {
                Item(t("はじめに", "Getting Started"), onClick = {
                    openHelpAddress("$ATELIER_REPOSITORY/blob/main/" + t("README.ja.md#はじめに", "README.md#getting-started"))
                })
                Item(helpTitle, onClick = { helpOpen = true })
                Item(t("GitHub リポジトリを開く", "Open GitHub Repository"), onClick = { openHelpAddress(ATELIER_REPOSITORY) })
            }
        }
        CompositionLocalProvider(LocalAtelierText provides t) {
            AtelierLayout(
                development,
                inspectorOpen,
                sidebarWidth = sidebarWidth,
                onSidebarWidthChange = { sidebarWidth = it },
                debugHeight = floatingDebugHeight ?: preferredDebugHeight,
                onDebugHeightChange = { height ->
                    preferredDebugHeight = height
                    if (floating) upperWindowHeight = window.height - height.value.roundToInt()
                },
                sidebar = {
                    DevelopmentSidebar(
                        files = files,
                        root = treeRoot,
                        canLoad = canRead,
                        debugOpen = inspectorOpen,
                        onChooseRoot = ::chooseTreeRoot,
                        onLoad = { path -> loadLinkedProgramFile(path) },
                        onEdit = ::openExternalEditor,
                        onQr = ::showFileQr,
                        onWav = { path ->
                            cassettePlaybackFile = CassettePlaybackFile(path)
                            cassetteAudioOpen = true
                        },
                        onSerial = {
                            serialFileRequest = SerialFileRequest(it)
                            serialOpen = true
                        },
                        onSave = ::saveOpenFile,
                        onReload = { confirmReload = true },
                        onStopAndApply = { scope.launch { workspace.syncLinked(endRun = true) } },
                        onDebugToggle = { setDebugVisible(!inspectorOpen) },
                    )
                },
                debug = {
                    InspectorView(session, workspace, panel, onEditorFocus = { inspectorTextFocused = it })
                },
            ) {
                AtelierView(window, session, workspace, console, fxSkin,
                    keyboardEnabled = !confirmReload && !(embeddedDebug && inspectorTextFocused),
                    alignPanelToTop = true,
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
            }
        }
        if (!settingsOpen) MaterialTheme { preferenceErrors() }
        programFileError?.let { message ->
            MaterialTheme {
                AlertDialog(
                    onDismissRequest = { programFileError = null },
                    title = { Text(t("ファイル操作", "File Operation")) },
                    text = { Text(message) },
                    confirmButton = { TextButton(onClick = { programFileError = null }) { Text(t("閉じる", "Close")) } },
                )
            }
        }
        unopenedHelpAddress?.let { address ->
            MaterialTheme {
                AlertDialog(
                    onDismissRequest = { unopenedHelpAddress = null },
                    title = { Text(t("GitHub リポジトリ", "GitHub Repository")) },
                    text = {
                        SelectionContainer { Text(address) }
                    },
                    confirmButton = { TextButton(onClick = { unopenedHelpAddress = null }) { Text(t("閉じる", "Close")) } },
                )
            }
        }
        preparedProgramLoad?.let { load ->
            MaterialTheme {
                AtelierProgramLoadConfirmation(load, t, dismiss = { preparedProgramLoad = null }) {
                    preparedProgramLoad = null
                    scope.launch { applyProgramLoad(load, confirmed = true) }
                }
            }
        }
        if (confirmCloseProgram) MaterialTheme {
            AlertDialog(
                onDismissRequest = { confirmCloseProgram = false },
                title = { Text(t("未保存の変更があります。ファイルを閉じますか？", "Close the file with unsaved changes?")) },
                text = { Text(t("バンク内のプログラムは残ります。", "Programs will remain in the banks.")) },
                dismissButton = { TextButton(onClick = { confirmCloseProgram = false }) { Text(t("キャンセル", "Cancel")) } },
                confirmButton = { TextButton(onClick = {
                    confirmCloseProgram = false
                    closeProgram(discardLocal = true)
                }) { Text(t("閉じる", "Close")) } },
            )
        }
        confirmProgramLoad?.let { load ->
            MaterialTheme {
                AlertDialog(
                    onDismissRequest = { confirmProgramLoad = null },
                    title = { Text(t("未保存の変更があります。読み込みますか？", "Load a file with unsaved changes?")) },
                    text = { Text(t("読み込むと、Atelier の未保存の変更は破棄されます。", "Loading discards unsaved changes in Atelier.")) },
                    dismissButton = { TextButton(onClick = { confirmProgramLoad = null }) { Text(t("いいえ", "No")) } },
                    confirmButton = { TextButton(onClick = {
                        confirmProgramLoad = null
                        load()
                    }) { Text(t("はい", "Yes")) } },
                )
            }
        }
        if (confirmReload) {
            MaterialTheme {
                AlertDialog(
                    onDismissRequest = { confirmReload = false },
                    title = { Text(t("ディスクから読み直しますか？", "Reload from disk?")) },
                    text = { Text(t("Atelier の未保存の変更は破棄されます。", "Unsaved changes in Atelier will be discarded.")) },
                    dismissButton = { TextButton(onClick = { confirmReload = false }) { Text(t("キャンセル", "Cancel")) } },
                    confirmButton = {
                        TextButton(onClick = {
                            confirmReload = false
                            scope.launch {
                                val result = workspace.syncLinked(discardLocal = true)
                                if (result?.accepted == false) programFileError = result.message
                            }
                        }) { Text(t("再読み込み", "Reload")) }
                    },
                )
            }
        }
        pendingProgramSave?.let { save ->
            val name = save.target.source.path.fileName.toString()
            MaterialTheme {
                AlertDialog(
                    onDismissRequest = { pendingProgramSave = null },
                    title = { Text(t("上書き保存の確認", "Confirm Save")) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(t("P${save.bank}の内容で「$name」を上書きしますか？",
                                "Replace $name with the contents of P${save.bank}?"))
                            if (save.text.isEmpty()) Text(t("上書きするとファイルは空になります。", "Saving will make the file empty."))
                        }
                    },
                    dismissButton = { TextButton(onClick = { pendingProgramSave = null }) { Text(t("キャンセル", "Cancel")) } },
                    confirmButton = {
                        TextButton(onClick = {
                            pendingProgramSave = null
                            scope.launch { applyProgramSave(save) }
                        }) { Text(t("上書き保存", "Save")) }
                    },
                )
            }
        }
        pendingOverwrite?.let { overwrite ->
            MaterialTheme {
                AlertDialog(
                    onDismissRequest = { pendingOverwrite = null },
                    title = { Text(t("保存先を上書きしますか？", "Overwrite the destination file?")) },
                    text = { Text(overwrite.confirmation.destination.toString()) },
                    dismissButton = { TextButton(onClick = { pendingOverwrite = null }) { Text(t("キャンセル", "Cancel")) } },
                    confirmButton = {
                        TextButton(onClick = {
                            pendingOverwrite = null
                            savePrograms(overwrite.path, overwrite.bank, overwrite.confirmation)
                        }) { Text(t("上書き", "Overwrite")) }
                    },
                )
            }
        }
    }
    if (settingsOpen) Window(
        title = settingsTitle,
        icon = painterResource("atelier-icon.png"),
        onCloseRequest = { settingsOpen = false },
        state = rememberWindowState(position = WindowPosition(Alignment.Center), width = 370.dp, height = 580.dp),
    ) {
        MaterialTheme {
            Surface(Modifier.fillMaxSize()) {
                CompositionLocalProvider(LocalAtelierText provides t) {
                    AtelierPreferences(
                        language = language,
                        onLanguage = {
                            language = it
                            appearanceSaveError = !settings.saveLanguage(it)
                        },
                        speed = snapshot.pbSpeedPercent ?: PbExecutionTiming.NORMAL_PERCENT,
                        fxSkin = fxSkin,
                        memorySize = panel.memorySize,
                        basicMode = panel.basicMode,
                        canChangeBasicMode = !files.busy && snapshot.status != SessionStatus.CLOSED,
                        onBasicMode = ::selectBasicMode,
                        canChangeMemory = !running && !files.busy,
                        onSpeed = { speed -> scope.launch { settings.applyPbSpeed(session, speed) } },
                        onSkin = ::selectSkin,
                        onMemory = ::selectMemory,
                        close = { settingsOpen = false },
                    )
                }
                preferenceErrors()
            }
        }
    }
    if (helpOpen) AtelierHelpWindow(helpTitle, t) { helpOpen = false }
    if (aboutOpen) Window(
        title = aboutTitle,
        icon = painterResource("atelier-icon.png"),
        onCloseRequest = { aboutOpen = false },
        state = rememberWindowState(position = WindowPosition(Alignment.Center), width = 380.dp, height = 225.dp),
        resizable = false,
    ) {
        MaterialTheme {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(ATELIER_NAME, style = MaterialTheme.typography.headlineSmall)
                    AtelierBuildInfo::class.java.getPackage().implementationVersion?.let { Text(t("バージョン $it", "Version $it")) }
                    Text("Copyright (c) 2026 Y Horiuchi")
                    Text("MIT License")
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { aboutOpen = false }, modifier = Modifier.align(Alignment.End)) { Text(t("閉じる", "Close")) }
                }
            }
        }
    }
    if (cassetteAudioOpen) PbCassetteAudioWindow(t, model = cassetteModel, canImport = !running && !files.busy,
        panel = panel,
        playbackFile = cassettePlaybackFile,
        atelierSource = workspace::cassetteSource,
        prepareImport = workspace::prepareCassetteLoad,
        importProgram = workspace::loadPreparedPrograms,
        request = audioRequest,
        close = {
            audioRequest?.completion?.complete(null)
            cassettePlaybackFile = null
            cassetteAudioOpen = false
        })
    if (serialOpen) PbSerialWindow(t, model = cassetteModel, canImport = !running && !files.busy,
        atelierSource = workspace::sourceForTransfer,
        importProgram = { workspace.loadCassettePrograms(null, it) },
        request = serialRequest,
        fileRequest = serialFileRequest,
        onFileRequestHandled = { serialFileRequest = null },
        close = {
            serialRequest?.completion?.complete(null)
            serialOpen = false
            serialFileRequest = null
        })
    programQrDisplay?.let { display -> ProgramQrWindow(display, t) { programQrDisplay = null } }

    val initialInspectorBounds = remember(inspectorBounds) { inspectorBounds?.initial?.fitTo(atelierUsableScreens()) }
    val inspectorState = rememberWindowState(
        position = initialInspectorBounds?.let { WindowPosition.Absolute(it.x.dp, it.y.dp) } ?: WindowPosition.PlatformDefault,
        width = initialInspectorBounds?.width?.dp ?: 920.dp,
        height = initialInspectorBounds?.height?.dp ?: 560.dp,
    )
    Window(visible = inspectorOpen && !development, title = "$ATELIER_NAME — " + t("デバッグ", "Debug"),
        state = inspectorState, onCloseRequest = {
            if (inspector?.let { captureBounds(it, inspectorBounds) } == true) {
                scope.launch(Dispatchers.IO) { inspectorBounds?.flush() }
            }
            setDebugVisible(false)
            main?.toFront()
            main?.requestFocus()
        }) {
        DisposableEffect(window) {
            window.isAutoRequestFocus = false
            inspector = window
            onDispose { inspector = null }
        }
        TrackAtelierBounds(window, inspectorBounds, ::captureBounds)
        if (inspectorOpen && !development) CompositionLocalProvider(LocalAtelierText provides t) {
            InspectorView(session, workspace, panel)
        }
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
        val logFile = System.getenv("PB_CLOSE_CHECK_LOG")?.let { java.io.File(it) }
        fun logCloseCheck(message: String) {
            logFile?.appendText(message + "\n")
        }
        try {
            logCloseCheck("Wait for the main window")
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
            logCloseCheck("Open and close About")
            aboutOpen = true
            checkAuxiliaryWindow(aboutTitle)
            logCloseCheck("Open and close Settings")
            settingsOpen = true
            checkAuxiliaryWindow(settingsTitle)
            logCloseCheck("Open and close Help")
            helpOpen = true
            checkAuxiliaryWindow(helpTitle)
            logCloseCheck("Open and close Cassette Audio I/O")
            cassetteAudioOpen = true
            checkAuxiliaryWindow(t("カセット音声入出力", "Cassette Audio I/O"))
            logCloseCheck("Open and close Serial I/O")
            serialOpen = true
            checkAuxiliaryWindow(t("シリアル入出力", "Serial I/O"))
            logCloseCheck("Open and close the debugger window")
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
            logCloseCheck("Embed the debugger in Development Mode")
            // Leave room for both panes on runners with a small desktop.
            val testBounds = java.awt.Rectangle(260, 40, 760, 350)
            mainWindow.bounds = testBounds
            withTimeout(5_000) {
                while (mainWindow.bounds != testBounds || mainState.size.height != testBounds.height.dp) delay(20)
            }
            val beforeDebug = mainWindow.bounds
            mode = AtelierMode.Development
            val expectedDebugHeight = beforeDebug.height + ATELIER_DEBUG_HEIGHT
            withTimeout(5_000) {
                while (inspectorWindow.isShowing || mainWindow.height != expectedDebugHeight) delay(20)
            }
            val expandedWidth = beforeDebug.width + ATELIER_SIDEBAR_WIDTH + ATELIER_SIDEBAR_DIVIDER
            val expandedX = beforeDebug.x + beforeDebug.width - expandedWidth
            withTimeout(5_000) { while (mainWindow.width != expandedWidth) delay(20) }
            check(mainWindow.isShowing && mainWindow.x == expandedX && mainWindow.y == beforeDebug.y)
            logCloseCheck("Resize the embedded debugger")
            val resizedDebugHeight = ATELIER_DEBUG_HEIGHT - 60
            mainWindow.setSize(expandedWidth, beforeDebug.height + resizedDebugHeight)
            withTimeout(5_000) { while (mainState.size.height != (beforeDebug.height + resizedDebugHeight).dp) delay(20) }
            check(upperWindowHeight == beforeDebug.height)
            inspectorOpen = false
            withTimeout(5_000) { while (mainWindow.height != beforeDebug.height) delay(20) }
            inspectorOpen = true
            withTimeout(5_000) { while (mainWindow.height != beforeDebug.height + resizedDebugHeight) delay(20) }
            val reducedUpperHeight = beforeDebug.height - 40
            val reducedTotalHeight = reducedUpperHeight + ATELIER_MIN_DEBUG_HEIGHT
            mainWindow.setSize(expandedWidth, reducedTotalHeight)
            withTimeout(5_000) { while (mainState.size.height != reducedTotalHeight.dp) delay(20) }
            check(upperHeightWithDebug(mainWindow.height, checkNotNull(upperWindowHeight)) == reducedUpperHeight)
            logCloseCheck("Return to Compact Mode")
            mode = AtelierMode.Compact
            withTimeout(5_000) { while (mainWindow.height != reducedUpperHeight || mainWindow.width != beforeDebug.width) delay(20) }
            check(mainWindow.x == beforeDebug.x && mainWindow.y == beforeDebug.y)
            withTimeout(5_000) { while (!inspectorWindow.isShowing) delay(20) }
            logCloseCheck("Close Atelier while BASIC is waiting for input")
            val sample = BasicCompiler.compile(SourceDocument(SourceId("pb:close-check"), SourceRevision(0), "10 INPUT A\n20 END")).program
            check(session.submit(SessionCommand.SetInstructionDelay(1)).accepted)
            check(session.submit(SessionCommand.StartProgram(checkNotNull(sample))).accepted)
            withTimeout(5_000) { session.state.first { it.input != null } }
            mainWindow.dispatchEvent(WindowEvent(mainWindow, WindowEvent.WINDOW_CLOSING))
        } catch (failure: Exception) {
            logCloseCheck("main=${main?.bounds}, debuggerVisible=${inspector?.isShowing}, windowSize=${mainState.size}")
            logCloseCheck(failure.stackTraceToString())
            failure.printStackTrace()
            kotlin.system.exitProcess(1)
        }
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
