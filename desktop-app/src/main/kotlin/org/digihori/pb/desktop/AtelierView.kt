package org.digihori.pb.desktop

import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.digihori.pb.core.*
import org.digihori.pb.session.*

@Composable
fun AtelierView(session: ExecutionSession, workspace: SourceWorkspace, openSource: () -> Unit, saveSource: () -> Unit, openInspector: () -> Unit) {
    val state by session.state.collectAsState()
    val files by workspace.state.collectAsState()
    val scope = rememberCoroutineScope()
    var input by remember(state.runId, state.input?.id) { mutableStateOf("") }
    var message by remember(state.runId, state.input?.id) { mutableStateOf("") }
    fun send(command: SessionCommand, run: Long? = null) {
        scope.launch {
            val reply = session.submit(command, expectedRunId = run)
            message = if (reply.accepted) "" else if (reply.rejection == Rejection.INVALID_INPUT) "入力形式・文字数または数値範囲を確認してください。" else "操作できません: ${reply.rejection}"
        }
    }
    MaterialTheme { Surface(Modifier.fillMaxSize()) {
        Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Pokecom PB Atelier", style = MaterialTheme.typography.headlineSmall)
            Text("BASICソースを読み込み、命令ごとに動きを追えます。")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = !files.busy && state.status != SessionStatus.RUNNING, onClick = openSource) { Text("開く…") }
                OutlinedButton(enabled = !files.busy && files.loadedPath != null && state.status != SessionStatus.RUNNING,
                    onClick = { scope.launch { workspace.reload() } }) { Text("再読込") }
                OutlinedButton(enabled = !files.busy && state.source != null, onClick = saveSource) { Text("別名保存…") }
            }
            Text("${files.loadedPath?.fileName ?: "内蔵サンプル"} / ソース版 ${state.source?.revision?.value ?: "—"}")
            Text(files.message)
            files.failedSource?.let { failed ->
                failed.diagnostics.take(3).forEach { diagnostic -> Text(diagnosticLabel(failed.document, diagnostic), color = MaterialTheme.colorScheme.error) }
                Text("実行状態ウィンドウで診断を確認できます。正常に読み直すまでRUNはできません。")
            }
            Text("角度: ${state.angleUnit}")
            LcdDisplay(state.lcd)
            state.numberOutput?.takeIf { it.notation == NumberNotation.RANGE_MARKER || it.notation == NumberNotation.UNRESOLVED_CARRY }?.let {
                Text(if (it.notation == NumberNotation.RANGE_MARKER) "マニュアル範囲外の開発用表示です。保持値は状態ウィンドウで確認できます。" else "指数の桁上がり時の表示規則が未確認です。保持値は状態ウィンドウで確認できます。")
            }
            Text("${state.status}  ${if (state.paused) "一時停止" else ""}  ${if (state.waitingForOutput) "表示待ち" else ""}")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !files.busy && files.failedSource == null && state.status in setOf(SessionStatus.READY, SessionStatus.RUNNING, SessionStatus.COMPLETED, SessionStatus.FAILED),
                    onClick = { send(SessionCommand.Start) }) { Text("RUN") }
                Button(enabled = state.status == SessionStatus.RUNNING && !state.paused,
                    onClick = { send(SessionCommand.Pause, state.runId) }) { Text("一時停止") }
                Button(enabled = state.status == SessionStatus.RUNNING && state.paused,
                    onClick = { send(SessionCommand.Resume, state.runId) }) { Text("再開") }
                Button(enabled = state.status == SessionStatus.RUNNING && state.paused && state.input == null && !state.waitingForOutput,
                    onClick = { send(SessionCommand.Step, state.runId) }) { Text("1命令") }
            }
            state.input?.let { request ->
                (request.target as? InputTarget.Text)?.let { target ->
                    Text("文字列：最大${target.variable.capacity}文字。特殊記号は \\HT などの表記で入力できます。空文字も送信できます。")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(input, { input = it }, label = { Text("${request.target.name} ?") }, singleLine = true, modifier = Modifier.weight(1f))
                    Button(onClick = {
                        when (val prepared = prepareInput(request, input)) {
                            is InputPreparation.Invalid -> message = prepared.message
                            is InputPreparation.Ready -> send(prepared.command, request.runId)
                        }
                    }) { Text("EXE") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = openInspector) { Text("状態ウィンドウ") }
                OutlinedButton(enabled = !files.busy && state.status != SessionStatus.RUNNING,
                    onClick = { scope.launch { workspace.loadSample() } }) { Text("サンプル読込") }
            }
            Text("次の命令: ${state.nextInstruction?.lineNumber ?: "—"} / 実行 ${state.runId}")
            Text(message)
            state.diagnostic?.let { Text(state.source?.let { document -> diagnosticLabel(document, it) } ?: "${it.code}: ${it.message}", color = MaterialTheme.colorScheme.error) }
            Text("対応: 文字変数・文字列連結/比較・LEN・MID/MID$・VAL・STR$・KEY/KEY$・数値／文字列INPUT・PI・RND・RAN#・べき乗・ABS/SGN/INT/FRAC・SQR/LOG/LN/EXP・三角/逆三角関数・MODE・代入・四則・比較・IF・GOTO・GOSUB／RETURN・FOR／NEXT・PRINT・INPUT・END。数値の実機互換性は検証中です。", style = MaterialTheme.typography.bodySmall)
        }
    } }
}

@Composable
fun LcdDisplay(frame: LcdFrame) {
    Canvas(Modifier.fillMaxWidth().height(100.dp).background(Color(0xffb7c8a5))) {
        val unit = minOf(size.width / 75f, size.height / 11f)
        val left = (size.width - unit * 71) / 2
        val top = (size.height - unit * 7) / 2
        repeat(LcdFrame.WIDTH) { cell ->
            val glyph = FixedGlyphs.glyph(frame[cell])
            repeat(5) { column -> repeat(7) { row ->
                drawRect(if (glyph[column] and (1 shl row) != 0) Color(0xff263b27) else Color(0xffacbd9c),
                    Offset(left + (cell * 6 + column) * unit, top + row * unit), Size(unit * 0.8f, unit * 0.8f))
            } }
        }
    }
}

@Composable
fun InspectorView(session: ExecutionSession, workspace: SourceWorkspace) {
    val state by session.state.collectAsState()
    val files by workspace.state.collectAsState()
    val scope = rememberCoroutineScope()
    var seedInput by remember(state.random.seed) { mutableStateOf(state.random.seed.toString()) }
    var seedMessage by remember { mutableStateOf("") }
    val listing = remember(state.instructions) { state.instructions.entries() }
    val instructionScroll = rememberLazyListState()
    LaunchedEffect(state.source?.id, state.source?.revision, state.nextInstruction?.index) {
        state.nextInstruction?.let { instructionScroll.scrollToItem(it.index) }
    }
    MaterialTheme { Surface(Modifier.fillMaxSize()) {
        Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("実行状態", style = MaterialTheme.typography.headlineSmall)
            Text("状態: ${state.status} / run ${state.runId} / revision ${state.revision}")
            Text("ソース版: ${state.source?.id?.value ?: "—"} / ${state.source?.revision?.value ?: "—"}")
            Text("次: ${state.nextInstruction?.let { state.source?.slice(it.span) } ?: "—"}")
            Text("直前: ${state.lastExecuted?.let { state.source?.slice(it.span) } ?: "—"}")
            Text("入力要求: ${state.input?.let { "${it.target.name} / #${it.id}" } ?: "なし"}")
            Text("押下中: ${state.keys.holds().map { it.key.value }.distinct().joinToString().ifEmpty { "なし" }} / KEY: ${state.keys.reading?.numericCode ?: 0}")
            Text("角度モード: ${state.angleUnit}")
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
                    val current = state.nextInstruction?.index == location.index
                    Text("${if (current) ">" else " "} ${location.lineNumber}:${location.ordinalInLine + 1} ${state.source?.slice(location.span)}",
                        modifier = Modifier.fillMaxWidth().background(if (current) Color(0xffffefb0) else Color.Transparent), fontFamily = FontFamily.Monospace)
                }
            }
            Text("実行対象ソース（読み取り専用）")
            val document = state.source
            val annotated = remember(document, state.nextInstruction, state.diagnostic) {
                buildAnnotatedString {
                    append(document?.text ?: "未読込")
                    (state.diagnostic?.span ?: state.nextInstruction?.span)?.takeIf { document?.id == it.source && document.revision == it.revision }?.let {
                        addStyle(SpanStyle(background = if (state.diagnostic == null) Color(0xffffefb0) else Color(0xffffcccc)), it.start, it.endExclusive)
                    }
                }
            }
            SelectionContainer { Text(annotated, fontFamily = FontFamily.Monospace) }
            files.failedSource?.let { failed ->
                Text("読込候補の診断（実行対象には未適用）", color = MaterialTheme.colorScheme.error)
                failed.diagnostics.take(20).forEach { Text(diagnosticLabel(failed.document, it)) }
                if (failed.diagnostics.size > 20) Text("ほか ${failed.diagnostics.size - 20} 件")
            }
            state.diagnostic?.let { Text(document?.let { source -> diagnosticLabel(source, it) } ?: "${it.code}: ${it.message}") }
        }
    } }
}

internal fun diagnosticLabel(document: SourceDocument, diagnostic: Diagnostic): String {
    val span = diagnostic.span ?: return "${diagnostic.code}: ${diagnostic.message}"
    val preceding = document.text.substring(0, span.start)
    val line = preceding.count { it == '\n' } + 1
    val column = span.start - preceding.lastIndexOf('\n') - if (line == 1 && document.text.startsWith('\uFEFF') && span.start > 0) 1 else 0
    return "$line:$column ${diagnostic.code}: ${diagnostic.message}"
}

private fun rangeLabel(range: NumberRange): String = when (range) {
    NumberRange.ZERO -> "0"
    NumberRange.WITHIN -> "マニュアル範囲内"
    NumberRange.BELOW_MINIMUM -> "絶対値が下限未満"
    NumberRange.ABOVE_MAXIMUM -> "絶対値が上限超過"
}
