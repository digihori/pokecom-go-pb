package org.digihori.pb.desktop

import java.awt.Window
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineStart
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
    fxSkin: Boolean,
    keyboardEnabled: Boolean = true,
    alignPanelToTop: Boolean = false,
    panelAcceptance: ((DesktopKeyBridge, (String) -> Unit) -> Unit)? = null,
) {
    val t = LocalAtelierText.current
    val state by session.state.collectAsState()
    val files by workspace.state.collectAsState()
    val panel by console.state.collectAsState()
    val scope = rememberCoroutineScope()
    var inputDraft by remember { mutableStateOf<Pair<InputRequest, TextFieldValue>?>(null) }
    fun inputFor(request: InputRequest?) =
        inputDraft?.takeIf { it.first == request }?.second ?: TextFieldValue()
    val input = inputFor(state.input)
    var message by remember(state.runId, state.input?.id) { mutableStateOf("") }
    var fxFunction by remember(fxSkin) { mutableStateOf(false) }
    val softHolds = remember { mutableSetOf<String>() }

    fun send(command: SessionCommand, runId: Long? = null) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val reply = session.submit(command, expectedRunId = runId)
            message = if (reply.accepted) "" else t("操作できません: ${reply.rejection}", "Command rejected: ${reply.rejection}")
        }
    }

    fun sendHold(command: SessionCommand) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { session.submit(command) }
    }

    fun execute(request: InputRequest, source: String) {
        val text = takePbCells(source, PB_INPUT_LIMIT)
        val current = session.state.value
        if (current.input != request) return
        if (request.target is InputTarget.Numeric) {
            val value = console.evaluateInput(text, current)
            if (value == null) message = t("数値または数式を入力してください。", "Enter a number or expression.")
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
        val cursor = if (insertBlank) minOf(input.selection.start, input.selection.end) else changed.cursor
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
        val key = when (event.keyCode) {
            java.awt.event.KeyEvent.VK_BACK_SPACE -> "BS"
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
    val currentKeyboardEnabled by rememberUpdatedState(keyboardEnabled)
    DisposableEffect(window, session) {
        val keys = DesktopKeyBridge(window, ::sendHold, { false }, { false }, releaseSoftKeys = {
            softHolds.forEach { id -> sendHold(SessionCommand.KeyUp("desktop:panel:$id")) }
            softHolds.clear()
        }, acceptsKeyPress = { currentKeyboardEnabled }, frontPanel = { event, id -> currentKeyboard(event, id) })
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
            Column(Modifier.fillMaxSize()) {
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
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
                        modifier = Modifier.align(if (alignPanelToTop) Alignment.TopCenter else Alignment.Center)
                            .size(panelSize.width.dp, panelSize.height.dp),
                    )
                    val diagnostic = message.ifBlank { panel.message ?: files.failedSource?.diagnostics?.firstOrNull()?.message
                        ?: state.diagnostic?.message ?: "" }
                    if (diagnostic.isNotBlank()) {
                        Surface(Modifier.align(Alignment.BottomCenter).padding(4.dp), color = MaterialTheme.colorScheme.errorContainer) {
                            Text(diagnostic, Modifier.padding(4.dp), color = MaterialTheme.colorScheme.onErrorContainer)
                        }
                    }
                }
                Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
                    AtelierHorizontalScroll(Modifier.fillMaxWidth()) {
                        Text(
                            t("F2 MODE  ·  F4 SHIFT  ·  Enter EXE  ·  Esc STOP  ·  矢印 移動  ·  Backspace 左を削除  ·  Delete DEL  ·  F6 ANS  ·  F7 指数  ·  F8 AC", "F2 MODE  ·  F4 SHIFT  ·  Enter EXE  ·  Esc STOP  ·  Arrows Move  ·  Backspace Delete Left  ·  Delete DEL  ·  F6 ANS  ·  F7 EXP  ·  F8 AC"),
                            Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            maxLines = 1,
                            softWrap = false,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun InspectorView(
    session: ExecutionSession, workspace: SourceWorkspace,
    panel: PbConsoleState,
    onEditorFocus: (Boolean) -> Unit = {},
) {
    val t = LocalAtelierText.current
    val compileFailure = panel.compileFailure
    val wrt = panel.wrtSource
    val observed by session.state.collectAsState()
    val files by workspace.state.collectAsState()
    val state = if (files.bankLoadRunId == observed.runId) {
        SessionSnapshot(status = SessionStatus.READY, angleUnit = observed.angleUnit, random = RandomState(observed.random.seed))
    } else observed
    val listing = remember(state.instructions) { state.instructions.entries() }
    val failure = state.diagnostic.takeIf { compileFailure == null }
    val failedInstruction = failure?.span?.let { span ->
        listing.firstOrNull {
            it.span.source == span.source && it.span.revision == span.revision &&
                span.start in it.span.start until it.span.endExclusive
        }
    }
    val activeInstruction = failedInstruction ?: state.nextInstruction
    val errorReport = when {
        compileFailure != null -> compileFailure.diagnostics.joinToString("\n") {
            programDiagnosticLabel(compileFailure.source, it, compileFailure.bank, t)
        }
        failure != null -> {
            val source = state.diagnosticSource ?: state.source
            val label = source?.let { programDiagnosticLabel(it, failure, failedInstruction?.page, t) } ?: failure.message
            listOfNotNull(label, failedInstruction?.let { source?.slice(it.span) }).joinToString("\n")
        }
        else -> files.failedSource?.let { failed ->
            failed.diagnostics.joinToString("\n") { diagnosticLabel(failed.document, it) }
        }
    }

    var sourceTab by remember(files.loadedRevision) { mutableStateOf(0) }
    var valuesTab by remember(files.loadedRevision) { mutableStateOf(0) }
    var narrowTab by remember(files.loadedRevision, wrt != null) { mutableStateOf(0) }
    val instructionScroll = rememberLazyListState()
    val sourceScroll = rememberScrollState()

    val sourcePane: @Composable () -> Unit = {
        if (wrt != null) {
            WrtInspectorSource(wrt, panel.draft, panel.cursor)
        } else {
            InspectorTabs(listOf(t("命令一覧", "Instructions"), t("BASICソース", "BASIC Source")), sourceTab) { sourceTab = it }
        }
        if (wrt == null && sourceTab == 0) {
            LaunchedEffect(state.source?.id, state.source?.revision, activeInstruction?.index) {
                activeInstruction?.index?.takeIf { it in listing.indices }?.let { instructionScroll.scrollToItem(it) }
                if (listing.isEmpty()) instructionScroll.scrollToItem(0)
            }
            AtelierLazyColumn(Modifier.fillMaxSize().padding(top = 8.dp), state = instructionScroll) {
                if (listing.isEmpty()) item { Text(t("実行対象の命令はありません。", "No instructions to run.")) }
                items(listing, key = { it.index }) { location ->
                    val current = activeInstruction?.index == location.index
                    val highlight = if (failedInstruction != null) Color(0xffffcccc) else Color(0xffffefb0)
                    Text("${if (current) ">" else " "} ${location.lineNumber}:${location.ordinalInLine + 1} ${state.source?.slice(location.span)}",
                        modifier = Modifier.fillMaxWidth().background(if (current) highlight else Color.Transparent),
                        fontFamily = FontFamily.Monospace)
                }
            }
        } else if (wrt == null) {
            val document = compileFailure?.source ?: state.diagnosticSource ?: state.source
            val diagnostic = compileFailure?.diagnostics?.firstOrNull() ?: failure
            val annotated = remember(document, state.nextInstruction, diagnostic, t) {
                buildAnnotatedString {
                    append(document?.text ?: t("未読込", "No source loaded"))
                    (diagnostic?.span ?: state.nextInstruction?.span)?.takeIf { document?.id == it.source && document.revision == it.revision }?.let {
                        addStyle(SpanStyle(background = if (diagnostic == null) Color(0xffffefb0) else Color(0xffffcccc)), it.start, it.endExclusive)
                    }
                }
            }
            LaunchedEffect(document?.id, document?.revision) { sourceScroll.scrollTo(0) }
            AtelierVerticalScroll(Modifier.fillMaxSize().padding(top = 8.dp), state = sourceScroll) {
                SelectionContainer { Text(annotated, fontFamily = FontFamily.Monospace) }
            }
        }
    }
    val valuesPane: @Composable () -> Unit = {
        InspectorTabs(listOf(t("変数", "Variables"), t("ループ・呼出し", "Loops & Calls"), t("詳細", "Details")), valuesTab) { valuesTab = it }
        when (valuesTab) {
            0 -> AtelierLazyColumn(Modifier.fillMaxSize().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (state.variables.entries().isEmpty() && state.strings.entries().isEmpty()) {
                    item { Text(t("表示する変数はありません。", "No variables to display.")) }
                }
                items(state.variables.entries(), key = { it.variable.value }) {
                    Text("${it.variable.value} = ${if (state.variables.holdsString(it.variable)) t("文字列使用中", "Used as string") else it.value.text}")
                }
                items(state.strings.entries(), key = { it.variable.value }) {
                    Text("${it.variable.value} = \"${it.value.escaped()}\" (${it.value.length}/${it.variable.capacity})", fontFamily = FontFamily.Monospace)
                }
            }
            1 -> AtelierVerticalScroll(Modifier.fillMaxSize().padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(t("FOR ${state.loops.depth} / ${ExecutionMachine.FOR_LIMIT} 段", "FOR depth ${state.loops.depth} / ${ExecutionMachine.FOR_LIMIT}"))
                for (frame in state.loops.entries()) {
                    Text("${frame.variable.value}=${frame.current.text}  TO ${frame.limit.text}  STEP ${frame.increment.text} / ${t("${frame.iteration}周目", "iteration ${frame.iteration}")}", fontFamily = FontFamily.Monospace)
                    Text("FOR ${frame.origin.lineNumber}:${frame.origin.ordinalInLine + 1} → ${t("本体", "Body")} ${frame.body?.let { "${it.lineNumber}:${it.ordinalInLine + 1}" } ?: t("ソース末尾", "End of source")}")
                }
                Text(t("GOSUB ${state.subroutines.depth} / ${ExecutionMachine.SUBROUTINE_LIMIT} 段", "GOSUB depth ${state.subroutines.depth} / ${ExecutionMachine.SUBROUTINE_LIMIT}"))
                for (frame in state.subroutines.entries()) {
                    Text("${frame.callSite.lineNumber}:${frame.callSite.ordinalInLine + 1} → ${t("戻り", "Return")} ${frame.returnTo?.let { "${it.lineNumber}:${it.ordinalInLine + 1}" } ?: t("ソース末尾", "End of source")}", fontFamily = FontFamily.Monospace)
                }
            }
            2 -> InspectorDetails(session, state, onEditorFocus)
        }
    }
    MaterialTheme {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(when {
                    wrt != null -> "WRT · P${wrt.bank} · ${panel.usedSteps}/${panel.memorySize.steps}"
                    files.bankLoadRunId == observed.runId && compileFailure == null -> t("読み込み完了 · 実行待ち", "Loaded · Ready to run")
                    else -> t("${state.status} · RUN ${state.runId} · 版 ${state.revision}", "${state.status} · RUN ${state.runId} · Revision ${state.revision}")
                }, style = MaterialTheme.typography.titleMedium)
                if (errorReport != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        AtelierVerticalScroll(Modifier.weight(1f).heightIn(max = 120.dp)) {
                            SelectionContainer { Text(errorReport, color = MaterialTheme.colorScheme.error) }
                        }
                        OutlinedButton(onClick = {
                            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(errorReport), null)
                        }) { Text(t("エラーをコピー", "Copy Error")) }
                    }
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    if (maxWidth >= 720.dp) {
                        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Column(Modifier.weight(3f)) { sourcePane() }
                            Column(Modifier.weight(2f)) { valuesPane() }
                        }
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            InspectorTabs(listOf(t("実行", "Execution"), t("変数・状態", "Variables & State")), narrowTab) { narrowTab = it }
                            Column(Modifier.weight(1f)) {
                                if (narrowTab == 0) sourcePane() else valuesPane()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WrtInspectorSource(source: PbWrtSource, draft: String, cursor: Int) {
    val t = LocalAtelierText.current
    val scroll = rememberLazyListState()
    val active = source.activeLine
    val numbers = remember(source.lines, active) {
        (source.lines.keys + listOfNotNull(active)).sorted()
    }
    LaunchedEffect(source.bank, active, numbers) {
        if (active == null) {
            if (numbers.isNotEmpty()) scroll.scrollToItem(0)
        } else {
            val index = numbers.indexOf(active)
            if (index >= 0 && scroll.layoutInfo.visibleItemsInfo.none { it.index == index }) {
                scroll.scrollToItem(index)
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(t("BASICソース", "BASIC Source"), style = MaterialTheme.typography.titleSmall)
        if (active != null) {
            val position = pbCellPosition(draft, cursor)
            val total = pbCellPosition(draft, draft.length) - 1
            val positionInLine = position.coerceAtMost(total)
            Text(
                if (draft.isNotEmpty()) t("行番号 $active · $positionInLine/$total バイト", "Line $active · $positionInLine/$total bytes")
                else t("行番号 $active", "Line $active"),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
    SelectionContainer {
        AtelierLazyColumn(Modifier.fillMaxSize().padding(top = 8.dp), state = scroll) {
            if (numbers.isEmpty()) item { Text(t("このバンクにプログラムはありません。", "This bank has no program.")) }
            items(numbers, key = { it }) { number ->
                val selected = number == active
                val editing = selected && draft.isNotEmpty()
                val line = if (editing) draft else "$number ${source.lines[number].orEmpty()}"
                val text = buildAnnotatedString {
                    append(line)
                    if (editing) {
                        val start = cursor.coerceIn(0, line.length)
                        if (start == line.length) append('_')
                        val end = if (start == line.length) length else nextPbCell(line, start)
                        addStyle(SpanStyle(background = Color(0xffffce67)), start, end)
                    }
                }
                Text(text, modifier = Modifier.fillMaxWidth()
                    .background(if (selected) Color(0xffffefb0) else Color.Transparent)
                    .padding(horizontal = 6.dp, vertical = 2.dp), fontFamily = FontFamily.Monospace)
            }
        }
    }
}

@Composable
private fun InspectorTabs(labels: List<String>, selected: Int, select: (Int) -> Unit) {
    TabRow(selectedTabIndex = selected) {
        labels.forEachIndexed { index, label ->
            Tab(selected == index, onClick = { select(index) }, text = { Text(label, maxLines = 1) })
        }
    }
}

@Composable
private fun InspectorDetails(session: ExecutionSession, state: SessionSnapshot, onEditorFocus: (Boolean) -> Unit) {
    val t = LocalAtelierText.current
    val currentOnEditorFocus by rememberUpdatedState(onEditorFocus)
    DisposableEffect(Unit) {
        onDispose { currentOnEditorFocus(false) }
    }
    val scope = rememberCoroutineScope()
    var seedInput by remember(state.random.seed) { mutableStateOf(state.random.seed.toString()) }
    var seedMessage by remember { mutableStateOf("") }
    AtelierVerticalScroll(Modifier.fillMaxSize().padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("${t("ソース版", "Source revision")}: ${state.source?.id?.value ?: "—"} / ${state.source?.revision?.value ?: "—"}")
        Text("${t("次", "Next")}: ${state.nextInstruction?.let { state.source?.slice(it.span) } ?: "—"}")
        Text("${t("直前", "Previous")}: ${state.lastExecuted?.let { state.lastSource?.slice(it.span) } ?: "—"}")
        Text("${t("入力要求", "Input request")}: ${state.input?.let { "${it.target.name} / #${it.id}" } ?: t("なし", "None")}")
        Text("${t("押下中", "Keys held")}: ${state.keys.holds().map { it.key.value }.distinct().joinToString().ifEmpty { t("なし", "None") }} / KEY: ${state.keys.reading?.numericCode ?: 0}")
        Text(t("角度モード: ${state.angleUnit}", "Angle mode: ${state.angleUnit}"))
        Text(t("乱数（開発用）: 種 ${state.random.seed} / 状態 ${state.random.state} / ${state.random.draws}回", "Random: seed ${state.random.seed} / state ${state.random.state} / ${state.random.draws} draws"))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(seedInput, { seedInput = it }, label = { Text(t("再現用の種", "Reproducible seed")) }, singleLine = true,
                enabled = state.status != SessionStatus.RUNNING && state.status != SessionStatus.CLOSED, modifier = Modifier.weight(1f).onFocusChanged { onEditorFocus(it.isFocused) })
            OutlinedButton(enabled = state.status != SessionStatus.RUNNING && state.status != SessionStatus.CLOSED, onClick = {
                val seed = seedInput.trim().toIntOrNull()
                if (seed == null || !RandomState.validSeed(seed)) seedMessage = t("1〜${RandomState.MAX_SEED}の整数を入力してください。", "Enter an integer from 1 to ${RandomState.MAX_SEED}.")
                else scope.launch {
                    val reply = session.submit(SessionCommand.SetRandomSeed(seed))
                    seedMessage = if (reply.accepted) t("種を設定しました。次のRUNで同じ列を再現できます。", "Seed set. The next RUN can reproduce the same sequence.") else t("設定できません: ${reply.rejection}", "Could not set seed: ${reply.rejection}")
                }
            }) { Text(t("種を設定", "Set Seed")) }
        }
        if (seedMessage.isNotEmpty()) Text(seedMessage)

        Text(t("表示待ち: ${state.waitingForOutput} / offset ${state.outputOffset}", "Waiting for display: ${state.waitingForOutput} / offset ${state.outputOffset}"))
        state.numberOutput?.let { number ->
            Text(t("数値表示", "Numeric Display"), style = MaterialTheme.typography.titleSmall)
            Text(t("保持値: ${number.value.text} / LCD用: ${number.readable}", "Stored value: ${number.value.text} / LCD: ${number.readable}"), fontFamily = FontFamily.Monospace)
            Text("${t("範囲判定", "Range")}: ${rangeLabel(number.range, t)} / ${t("表示丸め", "Rounded for display")}: ${if (number.rounded) t("あり", "Yes") else t("なし", "No")}")
        }
    }
}

internal fun programDiagnosticLabel(
    document: SourceDocument,
    diagnostic: Diagnostic,
    page: Int?,
    t: AtelierText = AtelierLanguage.Japanese.text(),
): String {
    val bank = page ?: document.id.value.removePrefix("pb:P").toIntOrNull()
    val line = diagnostic.span?.let(document::pbLineAt)
    val location = listOfNotNull(bank?.let { "P$it" }, line?.let { t("BASIC行 $it", "BASIC line $it") })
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

private fun rangeLabel(range: NumberRange, t: AtelierText): String = when (range) {
    NumberRange.ZERO -> "0"
    NumberRange.WITHIN -> t("マニュアル範囲内", "Within documented range")
    NumberRange.BELOW_MINIMUM -> t("絶対値が下限未満", "Magnitude below minimum")
    NumberRange.ABOVE_MAXIMUM -> t("絶対値が上限超過", "Magnitude above maximum")
}
