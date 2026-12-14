package org.digihori.pb.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.rememberWindowState
import java.awt.FileDialog
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.digihori.pb.session.ProgramBankFile
import org.digihori.pb.core.PbCassetteModel

private enum class View { Content, Raw, Waveform, Diagnostics }

@Composable
internal fun ApplicationScope.PbWavWindow(
    path: Path,
    t: AtelierText,
    model: PbCassetteModel,
    canImport: Boolean,
    importProgram: suspend (CassetteProgram) -> SourceActionResult,
    close: () -> Unit,
) {
    Window(title = t("WAV 解析", "WAV Analysis") + " · ${model.label} — " + path.fileName,
        state = rememberWindowState(width = 920.dp, height = 655.dp), onCloseRequest = close) {
        val scope = rememberCoroutineScope()
        var error by remember { mutableStateOf<String?>(null) }
        var audio by remember { mutableStateOf<WavAudio?>(null) }
        var channel by remember { mutableIntStateOf(0) }
        var analysis by remember { mutableStateOf<WavAnalysis?>(null) }
        var view by remember { mutableStateOf(View.Content) }
        var cursor by remember { mutableIntStateOf(0) }
        var selectedRange by remember { mutableStateOf<IntRange?>(null) }
        var rawPage by remember { mutableIntStateOf(0) }
        var waveFocus by remember { mutableIntStateOf(0) }
        var importing by remember { mutableStateOf(false) }
        LaunchedEffect(path) {
            try { audio = withContext(Dispatchers.IO) { PbWav.read(path) } }
            catch (failure: CancellationException) { throw failure }
            catch (failure: Exception) { error = failure.message }
        }
        LaunchedEffect(audio, channel, model) {
            val input = audio ?: return@LaunchedEffect
            analysis = null
            try { analysis = withContext(Dispatchers.Default) { PbWav.analyze(input, channel, model) } }
            catch (failure: CancellationException) { throw failure }
            catch (failure: Exception) { error = failure.message }
        }
        fun save(name: String, data: () -> ByteArray) {
            val dialog = FileDialog(window, t("解析結果を保存", "Save Analysis Output"), FileDialog.SAVE)
            dialog.file = name
            val destination = try {
                dialog.isVisible = true
                dialog.file?.let { Path.of(dialog.directory, it) }
            } finally { dialog.dispose() } ?: return
            scope.launch {
                try { withContext(Dispatchers.IO) { Files.write(destination, data()) } }
                catch (failure: CancellationException) { throw failure }
                catch (failure: Exception) { error = failure.message }
            }
        }
        MaterialTheme {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    val input = audio
                    val result = analysis
                    if (input == null || result == null) {
                        if (error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                        return@Column
                    }
                    val program = result.program
                    val source = remember(program) { program?.let { ProgramBankFile.encode(it.banks) } }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${input.sampleRate} Hz · ${input.bitDepth} bit · ${input.channels.size} ch · ${input.channels[0].size} " +
                            t("サンプル", "samples") + " · ${result.frames.size} " + t("バイト", "bytes"))
                        if (input.channels.size > 1) {
                            TextButton(onClick = {
                                channel = 1 - channel
                                rawPage = 0
                            }) { Text("CH ${channel + 1}") }
                        }
                    }
                    val validated = program != null || result.variables != null
                    Text(if (validated) t("検証済み", "Validated") else t("未検証", "Unvalidated"),
                        color = if (validated) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    result.variables?.let { file ->
                        Text(listOf("VF", file.name, t("変数 ${file.variables.slots.size} 枠", "${file.variables.slots.size} variable slots"))
                            .filter(String::isNotEmpty).joinToString(" · "))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(enabled = canImport && program != null && !importing, onClick = {
                            if (program != null) scope.launch {
                                importing = true
                                try {
                                    val outcome = importProgram(program)
                                    if (outcome.accepted) close() else error = outcome.message
                                } finally { importing = false }
                            }
                        }) { Text(t("Atelier に読み込む", "Load into Atelier")) }
                        TextButton(enabled = source != null, onClick = {
                            if (source != null) save(path.fileName.toString().substringBeforeLast('.') + ".bas", { source.encodeToByteArray() })
                        }) { Text(t("BASIC を保存", "Save BASIC")) }
                        TextButton(enabled = result.frames.isNotEmpty(), onClick = { save("wav-raw.bin", result::raw) }) {
                            Text(t("Raw を保存", "Save Raw"))
                        }
                        TextButton(onClick = { save("wav-analysis.txt") { report(path, result).encodeToByteArray() } }) {
                            Text(t("レポートを保存", "Save Report"))
                        }
                    }
                    SecondaryTabRow(selectedTabIndex = view.ordinal) {
                        listOf(t("内容", "Content"), "Raw", t("波形", "Waveform"), t("診断", "Diagnostics")).forEachIndexed { index, title ->
                            Tab(selected = view.ordinal == index, onClick = { view = View.entries[index] }, text = { Text(title) })
                        }
                    }
                    when (view) {
                        View.Content -> AtelierVerticalScroll(Modifier.fillMaxSize()) {
                            if (program != null) {
                                Text(listOf(program.format, program.name).filter(String::isNotBlank).joinToString(" · "))
                                Text(result.segments.joinToString(" · ") { "${it.size} B @ ${it.first().start}" })
                                SelectionContainer { Text(source.orEmpty(), fontFamily = FontFamily.Monospace) }
                            } else if (result.variables == null) {
                                Text(t("診断タブで復元できなかった箇所を確認できます。",
                                    "See Diagnostics for details on the failed decode."))
                            }
                        }
                        View.Raw -> {
                            val from = (rawPage * 256).coerceAtMost(result.frames.size)
                            val to = (from + 256).coerceAtMost(result.frames.size)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(enabled = rawPage > 0, onClick = { rawPage-- }) { Text(t("前へ", "Previous")) }
                                TextButton(enabled = to < result.frames.size, onClick = { rawPage++ }) { Text(t("次へ", "Next")) }
                                Text("$from–$to / ${result.frames.size}")
                            }
                            AtelierLazyColumn(Modifier.fillMaxSize()) {
                                items((from until to).step(16).toList()) { index ->
                                    val frames = result.frames.subList(index, (index + 16).coerceAtMost(to))
                                    Row {
                                        Text("%06X  ".format(index), fontFamily = FontFamily.Monospace)
                                        for (frame in frames) {
                                            Text("%02X".format(frame.value),
                                                modifier = Modifier.clickable {
                                                    cursor = frame.start
                                                    selectedRange = frame.start until frame.end
                                                    waveFocus++
                                                    view = View.Waveform
                                                }.padding(horizontal = 6.dp, vertical = 8.dp),
                                                fontFamily = FontFamily.Monospace,
                                                color = if (frame.valid) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                            }
                        }
                        View.Waveform -> WavSignalView(result, cursor, selectedRange, waveFocus, t,
                            onSelection = { point, range -> cursor = point; selectedRange = range },
                            onRaw = { index -> rawPage = index / 256; view = View.Raw })
                        View.Diagnostics -> AtelierLazyColumn(Modifier.fillMaxSize()) {
                            if (result.issues.isEmpty()) item { Text(t("診断事項はありません。", "No diagnostic issues.")) }
                            items(result.issues) { issue ->
                                val sample = issue.sample
                                if (sample == null) Text(issue.message)
                                else TextButton(onClick = {
                                    cursor = sample
                                    selectedRange = null
                                    waveFocus++
                                    view = View.Waveform
                                }) { Text("@ ${issue.sample} · ${issue.message}") }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun report(path: Path, analysis: WavAnalysis): String = buildString {
    appendLine(path.fileName)
    appendLine("${analysis.audio.sampleRate} Hz / ${analysis.audio.bitDepth} bit / CH ${analysis.channel + 1}")
    appendLine(if (analysis.program != null) "Validated" else "Unvalidated")
    var offset = 0
    for ((index, segment) in analysis.segments.withIndex()) {
        appendLine("Segment ${index + 1}: ${segment.size} bytes, raw offset $offset, sample ${segment.first().start}")
        offset += segment.size
    }
    analysis.issues.forEach { appendLine("${it.sample ?: "-"}: ${it.message}") }
    analysis.program?.let { append(ProgramBankFile.encode(it.banks)) }
}

@Composable
private fun ColumnScope.WavSignalView(
    analysis: WavAnalysis,
    cursor: Int,
    selection: IntRange?,
    focus: Int,
    t: AtelierText,
    onSelection: (Int, IntRange?) -> Unit,
    onRaw: (Int) -> Unit,
) {
    val samples = analysis.audio.channels[analysis.channel]
    var span by remember(samples) { mutableIntStateOf(samples.size) }
    var start by remember(samples) { mutableIntStateOf(0) }
    LaunchedEffect(focus, samples) {
        if (focus > 0) {
            span = minOf(samples.size, analysis.audio.sampleRate / 5)
            start = (cursor - span / 2).coerceIn(0, samples.size - span)
        }
    }
    val rawIndex = analysis.frames.binarySearchBy(cursor, selector = WavFrame::start).let {
        if (it >= 0) it else -it - 2
    }.takeIf { it >= 0 && cursor < analysis.frames[it].end }
    fun zoom(step: Int) {
        val preferred = if (cursor in start until start + span) cursor else start + span / 2
        span = step.coerceIn(minOf(samples.size, 32), samples.size)
        start = (preferred - span / 2).coerceIn(0, samples.size - span)
    }

    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(onClick = { zoom(span / 2) }) { Text(t("拡大", "Zoom In")) }
        OutlinedButton(onClick = { zoom(span * 2) }) { Text(t("縮小", "Zoom Out")) }
        OutlinedButton(onClick = { zoom(samples.size) }) { Text(t("全体", "Fit")) }
        TextButton(enabled = rawIndex != null, onClick = { rawIndex?.let(onRaw) }) { Text(t("対応する Raw", "Show Matching Raw")) }
    }
    val trace = MaterialTheme.colorScheme.primary
    val axis = MaterialTheme.colorScheme.outline
    val invalid = MaterialTheme.colorScheme.error
    val selected = MaterialTheme.colorScheme.secondary
    val currentSelect by rememberUpdatedState(onSelection)
    Canvas(Modifier.weight(1f).fillMaxWidth()
        .pointerInput(samples, start, span) {
            detectTapGestures { point ->
                val frame = start + (point.x / size.width * span).toInt().coerceIn(0, span - 1)
                currentSelect(frame, null)
            }
        }.pointerInput(samples, start, span) {
            var anchor = 0
            var x = 0f
            fun at(position: Float) = start + (position / size.width * span).toInt().coerceIn(0, span - 1)
            detectDragGestures(onDragStart = { x = it.x; anchor = at(x) }) { change, delta ->
                change.consume()
                x += delta.x
                val at = at(x)
                currentSelect(at, minOf(anchor, at)..maxOf(anchor, at))
            }
        }) {
        val middle = size.height / 2f
        val amplitude = middle * 0.88f
        fun x(at: Int) = (at - start) * size.width / span
        selection?.let {
            val left = x(it.first).coerceIn(0f, size.width)
            val right = x(it.last + 1).coerceIn(left, size.width)
            drawRect(selected.copy(alpha = 0.22f), Offset(left, 0f), Size(right - left, size.height))
        }
        drawLine(axis, Offset(0f, middle), Offset(size.width, middle))
        val columns = minOf(size.width.toInt(), span)
        for (column in 0 until columns) {
            val begin = start + column * span.toLong() / columns
            val end = start + (column + 1L) * span / columns
            var low = samples[begin.toInt()]
            var high = low
            for (index in begin + 1 until end) {
                val value = samples[index.toInt()]
                low = minOf(low, value)
                high = maxOf(high, value)
            }
            val at = column * size.width / columns
            if (columns == span && column > 0) {
                val previous = samples[begin.toInt() - 1]
                drawLine(trace, Offset((column - 1) * size.width / columns, middle - previous * amplitude),
                    Offset(at, middle - high * amplitude))
            } else {
                drawLine(trace, Offset(at, middle - high * amplitude), Offset(at, middle - low * amplitude + 1f))
            }
        }
        for (frame in analysis.frames) {
            if (frame.end < start) continue
            if (frame.start >= start + span) break
            val color = if (frame.valid) trace else invalid
            drawRect(color.copy(alpha = 0.65f), Offset(x(frame.start).coerceAtLeast(0f), 0f),
                Size((x(frame.end).coerceAtMost(size.width) - x(frame.start).coerceAtLeast(0f)).coerceAtLeast(0f), 4.dp.toPx()))
        }
        if (cursor in start until start + span) drawLine(selected, Offset(x(cursor), 0f), Offset(x(cursor), size.height))
    }
    Slider(value = start.toFloat(), onValueChange = { start = it.toInt() },
        enabled = span < samples.size, valueRange = 0f..(samples.size - span).coerceAtLeast(1).toFloat())
    Text(t("サンプル", "Sample") + " $cursor · " + "%.3f s".format(Locale.ROOT, cursor.toDouble() / analysis.audio.sampleRate) +
        (selection?.let { " · ${it.first}–${it.last}" } ?: ""))
}
