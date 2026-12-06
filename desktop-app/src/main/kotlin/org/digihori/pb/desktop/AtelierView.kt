package org.digihori.pb.desktop

import java.awt.Window
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import org.digihori.pb.core.*
import org.digihori.pb.session.*

@Composable
internal fun AtelierView(
    window: Window,
    session: ExecutionSession,
    workspace: SourceWorkspace,
    console: PbConsole,
    dialogOpen: Boolean,
    fxSkin: Boolean,
    closeDialog: () -> Unit,
    panelAcceptance: ((DesktopKeyBridge, (String) -> Unit) -> Unit)? = null,
) {
    val state by session.state.collectAsState()
    val files by workspace.state.collectAsState()
    val panel by console.state.collectAsState()
    val scope = rememberCoroutineScope()
    var inputDraft by remember { mutableStateOf<Pair<InputRequest, TextFieldValue>?>(null) }
    fun inputFor(request: InputRequest?) =
        inputDraft?.takeIf { it.first == request }?.second ?: TextFieldValue()
    val input = inputFor(state.input)
    var message by remember(state.runId, state.input?.id) { mutableStateOf("") }
    var dialogText by remember(dialogOpen) {
        mutableStateOf(if (state.input == null) panel.draft else input.text)
    }
    var fxFunction by remember(fxSkin) { mutableStateOf(false) }
    val softHolds = remember { mutableSetOf<String>() }

    fun send(command: SessionCommand, runId: Long? = null) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val reply = session.submit(command, expectedRunId = runId)
            message = if (reply.accepted) "" else "操作できません: ${reply.rejection}"
        }
    }

    fun sendHold(command: SessionCommand) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { session.submit(command) }
    }

    fun execute(request: InputRequest, text: String) {
        val current = session.state.value
        if (current.input != request) return
        if (request.target is InputTarget.Numeric) {
            val value = console.evaluateInput(text, current)
            if (value == null) message = "数値または数式を入力してください。"
            else send(SessionCommand.SupplyInput(request.id, value), request.runId)
            return
        }
        when (val prepared = prepareInput(request, text)) {
            is InputPreparation.Invalid -> message = prepared.message
            is InputPreparation.Ready -> send(prepared.command, request.runId)
        }
    }

    fun replaceInput(request: InputRequest, text: String, insertBlank: Boolean = false) {
        val input = inputFor(request)
        val changed = replacePbInput(input.text, input.selection.start, input.selection.end, text, overwrite = !insertBlank)
        val cursor = if (insertBlank) changed.cursor - text.length else changed.cursor
        inputDraft = request to TextFieldValue(changed.text, TextRange(cursor))
    }

    fun pressPanel(id: String) {
        if (id == "FUNCTION") {
            if (fxSkin) fxFunction = !fxFunction
            return
        }
        if (!fxSkin && (id == "UA" || id == "DA")) return
        val current = session.state.value
        val request = current.input
        if (request == null || id in setOf("MODE", "SHIFT", "STOP") || current.paused) {
            val functionSkin = fxSkin && fxFunction
            scope.launch(start = CoroutineStart.UNDISPATCHED) { console.press(id, functionSkin) }
            return
        }
        if (id == "EXE") {
            execute(request, inputFor(request).text)
            return
        }
        val textInput = request.target is InputTarget.Text
        val insertBlank = id == "DEL" && console.state.value.shifted
        val text = console.inputKeyText(id, textInput, functionSkin = fxSkin && fxFunction)
        val edit = softEditControl(PbKeyId(id))
        when {
            insertBlank -> replaceInput(request, " ", insertBlank = true)
            edit != null -> inputDraft = request to editInput(inputFor(request), edit, pbCells = textInput)
            text != null -> replaceInput(request, text)
        }
    }

    fun typePanel(text: String) {
        val request = session.state.value.input
        if (request != null) {
            replaceInput(request, text)
        } else console.typeText(text)
    }

    fun handleKeyboard(event: java.awt.event.KeyEvent, mapped: String?): Boolean {
        if (dialogOpen) return false
        val key = when (event.keyCode) {
            java.awt.event.KeyEvent.VK_F2 -> "MODE"
            java.awt.event.KeyEvent.VK_F4 -> "SHIFT"
            java.awt.event.KeyEvent.VK_F6 -> "ANS"
            java.awt.event.KeyEvent.VK_F7 -> "EXP"
            java.awt.event.KeyEvent.VK_F8 -> "AC"
            else -> mapped
        }
        val directCharacter = event.keyChar.takeIf { it in ' '..'~' && key == null }
        if (directCharacter != null) {
            typePanel(directCharacter.toString())
            return true
        }
        if (key == null) return false
        pressPanel(key)
        return true
    }

    val currentKeyboard by rememberUpdatedState(::handleKeyboard)
    DisposableEffect(window, session) {
        val keys = DesktopKeyBridge(window, ::sendHold, { false }, { false }, releaseSoftKeys = {
            softHolds.forEach { id -> sendHold(SessionCommand.KeyUp("desktop:panel:$id")) }
            softHolds.clear()
        }, frontPanel = { event, id -> currentKeyboard(event, id) })
        panelAcceptance?.invoke(keys, ::pressPanel)
        onDispose { keys.close() }
    }

    val runningDisplay = state.status == SessionStatus.RUNNING && !state.paused && state.input == null
    var sampledFrame by remember(session, state.runId, runningDisplay) { mutableStateOf(state.lcd) }
    LaunchedEffect(session, state.runId, runningDisplay) {
        if (runningDisplay) {
            // The legacy LCD redraws on a 50 ms timer while BASIC runs.
            while (true) {
                delay(50)
                sampledFrame = session.state.value.lcd
            }
        }
    }
    val lcd = if (runningDisplay) PbLcdInput(sampledFrame, null)
        else panel.displayFor(state, input.text, input.selection.end)
    val keyboardPressed = state.keys.holds().filter { it.owner.startsWith("desktop:keyboard:") }.map { it.key.value }.toSet()
    MaterialTheme {
        Surface(Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val panelSize = fitPbPanel(maxWidth.value, maxHeight.value)
                AtelierPanel(lcd, state.angleUnit, panel, panel.stopped || state.programStopped, keyboardPressed, fxSkin, fxFunction,
                    onDown = { id ->
                        val key = PbKeyId(id)
                        if (PbKeyDefinitions.find(key) != null && softHolds.add(id)) sendHold(SessionCommand.KeyDown("desktop:panel:$id", key))
                    },
                    onUp = { id ->
                        if (softHolds.remove(id)) sendHold(SessionCommand.KeyUp("desktop:panel:$id"))
                    },
                    onKey = ::pressPanel,
                    modifier = Modifier.align(Alignment.Center).size(panelSize.width.dp, panelSize.height.dp),
                )
                val diagnostic = message.ifBlank { panel.message ?: files.failedSource?.diagnostics?.firstOrNull()?.message
                    ?: state.diagnostic?.message ?: "" }
                if (diagnostic.isNotBlank()) {
                    Surface(Modifier.align(Alignment.BottomCenter).padding(4.dp), color = MaterialTheme.colorScheme.errorContainer) {
                        Text(diagnostic, Modifier.padding(4.dp), color = MaterialTheme.colorScheme.onErrorContainer)
                    }
                }
            }
            if (dialogOpen) {
                AlertDialog(
                    onDismissRequest = closeDialog,
                    title = { Text(state.input?.let { "INPUT ${it.target.name}" } ?: panel.mode.name) },
                    text = { OutlinedTextField(dialogText, { dialogText = it }, singleLine = true) },
                    dismissButton = { TextButton(onClick = closeDialog) { Text("閉じる") } },
                    confirmButton = { TextButton(onClick = {
                        val request = state.input
                        if (request != null) {
                            inputDraft = request to TextFieldValue(dialogText)
                            execute(request, dialogText)
                        } else {
                            console.replaceDraft(dialogText)
                            pressPanel("EXE")
                        }
                        closeDialog()
                    }) { Text("EXE") } },
                )
            }
        }
    }
}

@Composable
internal fun InspectorView(
    session: ExecutionSession, workspace: SourceWorkspace, settings: AtelierSettings, applicationScope: CoroutineScope,
    compileFailure: PbProgramCompileFailure?,
) {
    val state by session.state.collectAsState()
    val files by workspace.state.collectAsState()
    val scope = rememberCoroutineScope()
    var seedInput by remember(state.random.seed) { mutableStateOf(state.random.seed.toString()) }
    var seedMessage by remember { mutableStateOf("") }
    var delayInput by remember(state.instructionDelayMillis) { mutableStateOf(state.instructionDelayMillis.toString()) }
    var delayMessage by remember { mutableStateOf("") }
    var savingDelay by remember { mutableStateOf(false) }
    val listing = remember(state.instructions) { state.instructions.entries() }
    val failure = state.diagnostic.takeIf { compileFailure == null }
    val failedInstruction = failure?.span?.let { span ->
        listing.firstOrNull {
            it.span.source == span.source && it.span.revision == span.revision &&
                span.start in it.span.start until it.span.endExclusive
        }
    }
    val activeInstruction = failedInstruction ?: state.nextInstruction
    val instructionScroll = rememberLazyListState()
    LaunchedEffect(state.source?.id, state.source?.revision, activeInstruction?.index) {
        activeInstruction?.let { instructionScroll.scrollToItem(it.index) }
    }
    MaterialTheme { Surface(Modifier.fillMaxSize()) {
        Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("デバッグ情報", style = MaterialTheme.typography.headlineSmall)
            val errorReport = if (compileFailure != null) {
                compileFailure.diagnostics.joinToString("\n") {
                    programDiagnosticLabel(compileFailure.source, it, compileFailure.bank)
                }
            } else if (failure != null) {
                val source = state.source
                val label = source?.let { programDiagnosticLabel(it, failure, failedInstruction?.page) } ?: failure.message
                listOfNotNull(label, failedInstruction?.let { source?.slice(it.span) }).joinToString("\n")
            } else null
            if (errorReport != null) {
                SelectionContainer { Text(errorReport, color = MaterialTheme.colorScheme.error) }
                OutlinedButton(onClick = {
                    Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(errorReport), null)
                }) { Text("エラーをコピー") }
            }
            Text("状態: ${state.status} / run ${state.runId} / revision ${state.revision}")
            Text("ソース版: ${state.source?.id?.value ?: "—"} / ${state.source?.revision?.value ?: "—"}")
            Text("次: ${state.nextInstruction?.let { state.source?.slice(it.span) } ?: "—"}")
            Text("直前: ${state.lastExecuted?.let { state.lastSource?.slice(it.span) } ?: "—"}")
            Text("入力要求: ${state.input?.let { "${it.target.name} / #${it.id}" } ?: "なし"}")
            Text("押下中: ${state.keys.holds().map { it.key.value }.distinct().joinToString().ifEmpty { "なし" }} / KEY: ${state.keys.reading?.numericCode ?: 0}")
            Text("角度モード: ${state.angleUnit}")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val enabled = !savingDelay && state.status != SessionStatus.EMPTY && state.status != SessionStatus.CLOSED
                OutlinedTextField(delayInput, { delayInput = it }, label = { Text("命令間隔（ms）") },
                    singleLine = true, enabled = enabled, modifier = Modifier.weight(1f))
                OutlinedButton(enabled = enabled, onClick = {
                    val millis = delayInput.trim().toLongOrNull()
                    if (millis == null || millis !in InstructionTiming.allowedMillis) {
                        delayMessage = "1〜10000 msの整数を入力してください。"
                    } else {
                        savingDelay = true
                        applicationScope.launch(start = CoroutineStart.UNDISPATCHED) {
                            try {
                                delayMessage = when (settings.applyInstructionDelay(session, millis)) {
                                    AtelierSettings.Update.Saved -> "命令間隔を保存しました。"
                                    AtelierSettings.Update.AppliedOnly -> "命令間隔は反映されましたが、設定ファイルに保存できませんでした。"
                                    AtelierSettings.Update.Rejected -> "命令間隔を更新できませんでした。"
                                }
                            } finally { savingDelay = false }
                        }
                    }
                }) { Text("適用・保存") }
            }
            if (delayMessage.isNotEmpty()) Text(delayMessage)
            Text("乱数（開発用）: 種 ${state.random.seed} / 状態 ${state.random.state} / ${state.random.draws}回")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(seedInput, { seedInput = it }, label = { Text("再現用の種") }, singleLine = true,
                    enabled = state.status != SessionStatus.RUNNING && state.status != SessionStatus.CLOSED, modifier = Modifier.weight(1f))
                OutlinedButton(enabled = state.status != SessionStatus.RUNNING && state.status != SessionStatus.CLOSED, onClick = {
                    val seed = seedInput.trim().toIntOrNull()
                    if (seed == null || !RandomState.validSeed(seed)) seedMessage = "1〜${RandomState.MAX_SEED}の整数を入力してください。"
                    else scope.launch {
                        val reply = session.submit(SessionCommand.SetRandomSeed(seed))
                        seedMessage = if (reply.accepted) "種を設定しました。次のRUNで同じ列を再現できます。" else "設定できません: ${reply.rejection}"
                    }
                }) { Text("種を設定") }
            }
            if (seedMessage.isNotEmpty()) Text(seedMessage)

            Text("表示待ち: ${state.waitingForOutput} / offset ${state.outputOffset}")
            state.numberOutput?.let { number ->
                Text("数値表示（開発用設定）")
                Text("保持値: ${number.value.text} / LCD用: ${number.readable}", fontFamily = FontFamily.Monospace)
                Text("範囲判定: ${rangeLabel(number.range)} / 表示丸め: ${if (number.rounded) "あり" else "なし"}")
            }
            Text("変数")
            LazyColumn(Modifier.fillMaxWidth().height(110.dp)) {
                items(state.variables.entries(), key = { it.variable.value }) {
                    Text("${it.variable.value} = ${if (state.variables.holdsString(it.variable)) "文字列使用中" else it.value.text}")
                }
                items(state.strings.entries(), key = { it.variable.value }) {
                    Text("${it.variable.value} = \"${it.value.escaped()}\" (${it.value.length}/${it.variable.capacity})", fontFamily = FontFamily.Monospace)
                }
            }
            Text("FOR ${state.loops.depth} / ${ExecutionMachine.FOR_LIMIT} 段")
            if (state.loops.depth > 0) LazyColumn(Modifier.fillMaxWidth().height(130.dp)) {
                items(state.loops.entries()) { frame ->
                    Text("${frame.variable.value}=${frame.current.text}  TO ${frame.limit.text}  STEP ${frame.increment.text} / ${frame.iteration}周目", fontFamily = FontFamily.Monospace)
                    Text("FOR ${frame.origin.lineNumber}:${frame.origin.ordinalInLine + 1} → 本体 ${frame.body?.let { "${it.lineNumber}:${it.ordinalInLine + 1}" } ?: "ソース末尾"}")
                }
            }
            Text("GOSUB ${state.subroutines.depth} / ${ExecutionMachine.SUBROUTINE_LIMIT} 段")
            if (state.subroutines.depth > 0) LazyColumn(Modifier.fillMaxWidth().height(100.dp)) {
                items(state.subroutines.entries()) { frame ->
                    Text("${frame.callSite.lineNumber}:${frame.callSite.ordinalInLine + 1} → 戻り ${frame.returnTo?.let { "${it.lineNumber}:${it.ordinalInLine + 1}" } ?: "ソース末尾"}", fontFamily = FontFamily.Monospace)
                }
            }
            Text("命令単位の表示（行番号順）")
            LazyColumn(Modifier.fillMaxWidth().height(190.dp), state = instructionScroll) {
                items(listing, key = { it.index }) { location ->
                    val current = activeInstruction?.index == location.index
                    Text("${if (current) ">" else " "} ${location.lineNumber}:${location.ordinalInLine + 1} ${state.source?.slice(location.span)}",
                        modifier = Modifier.fillMaxWidth().background(if (!current) Color.Transparent else if (failedInstruction != null) Color(0xffffcccc) else Color(0xffffefb0)), fontFamily = FontFamily.Monospace)
                }
            }
            Text("実行対象ソース（読み取り専用）")
            val document = compileFailure?.source ?: state.source
            val diagnostic = compileFailure?.diagnostics?.firstOrNull() ?: failure
            val annotated = remember(document, state.nextInstruction, diagnostic) {
                buildAnnotatedString {
                    append(document?.text ?: "未読込")
                    (diagnostic?.span ?: state.nextInstruction?.span)?.takeIf { document?.id == it.source && document.revision == it.revision }?.let {
                        addStyle(SpanStyle(background = if (diagnostic == null) Color(0xffffefb0) else Color(0xffffcccc)), it.start, it.endExclusive)
                    }
                }
            }
            SelectionContainer { Text(annotated, fontFamily = FontFamily.Monospace) }
            files.failedSource?.let { failed ->
                Text("読込候補: ${failed.path} / 版 ${failed.document.revision.value} / ${failed.encoding.label}", color = MaterialTheme.colorScheme.error)
                SelectionContainer { Text(failed.diagnostics.take(20).joinToString("\n") { diagnosticLabel(failed.document, it) }) }
                if (failed.diagnostics.size > 20) Text("ほか ${failed.diagnostics.size - 20} 件")
            }
        }
    } }
}

internal fun programDiagnosticLabel(document: SourceDocument, diagnostic: Diagnostic, page: Int?): String {
    val bank = page ?: document.id.value.removePrefix("pb:P").toIntOrNull()
    val line = diagnostic.span?.let { span ->
        document.lineSpans().takeWhile { it.start <= span.start }.lastOrNull()?.let {
            document.slice(it).trimStart().takeWhile(Char::isDigit).toIntOrNull()
        }
    }
    val location = listOfNotNull(bank?.let { "P$it" }, line?.let { "BASIC行 $it" })
    return (location + diagnosticLabel(document, diagnostic)).joinToString("  ")
}

internal fun diagnosticLabel(document: SourceDocument, diagnostic: Diagnostic): String {
    val span = diagnostic.span ?: return "${diagnostic.code}: ${diagnostic.message}"
    if (span.source != document.id || span.revision != document.revision || span.start > document.text.length)
        return "${diagnostic.code}: ${diagnostic.message}"
    val (index, physicalLine) = document.lineSpans().withIndex().takeWhile { it.value.start <= span.start }.last()
    val offset = span.start - physicalLine.start
    val bom = if (index == 0 && document.text.startsWith('\uFEFF') && offset > 0) 1 else 0
    return "${index + 1}:${offset + 1 - bom} ${diagnostic.code}: ${diagnostic.message}"
}

private fun rangeLabel(range: NumberRange): String = when (range) {
    NumberRange.ZERO -> "0"
    NumberRange.WITHIN -> "マニュアル範囲内"
    NumberRange.BELOW_MINIMUM -> "絶対値が下限未満"
    NumberRange.ABOVE_MAXIMUM -> "絶対値が上限超過"
}
