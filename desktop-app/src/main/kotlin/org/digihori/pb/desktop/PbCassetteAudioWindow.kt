package org.digihori.pb.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.v2.ScrollbarAdapter
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.rememberWindowState
import java.awt.FileDialog
import java.io.File
import java.nio.file.Path
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.prefs.Preferences
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.Mixer
import javax.sound.sampled.SourceDataLine
import javax.sound.sampled.TargetDataLine
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import org.digihori.pb.core.CassetteVariable
import org.digihori.pb.core.escaped
import org.digihori.pb.session.PbConsoleState
import org.digihori.pb.session.ProgramBankFile
import org.digihori.pb.session.prepareOpenedCassetteWave
import org.digihori.pb.session.PbWav as CassetteWav
import org.digihori.pb.core.PbCassetteModel

private val playbackFormat = AudioFormat(22050f, 8, 1, false, false)
private const val maxRecordedSamples = 8_000_000
private const val waveformPointsPerSecond = 100
private const val waveformZoomPreference = "cassette.waveform.seconds"
private val waveformSpans = listOf(1, 2, 5, 10, 20)
private const val maxInputBoostDb = 24
private const val inputPreference = "cassette.input.device"
private const val outputPreference = "cassette.output.device"

private enum class AudioTab {
    Record, Playback, Analysis, Test;

    fun label(t: AtelierText): String = when (this) {
        Record -> t("録音", "Record")
        Playback -> t("再生", "Playback")
        Analysis -> t("解析", "Analysis")
        Test -> t("接続テスト", "Connection Test")
    }
}

internal class CassettePlaybackFile(val path: Path)

private data class PlaybackBasicFile(val file: File, val banks: Map<Int, String>)

private data class EncodedPlayback(val source: String, val playback: PreparedPlayback)

private class AudioTabResult {
    var status by mutableStateOf("")
    var error by mutableStateOf<String?>(null)
}

private class AudioRecordingState {
    val waveform = mutableStateListOf<WaveformPoint>()
    var format by mutableStateOf<AudioFormat?>(null)
    var waveformOffset by mutableStateOf<Double?>(null)
    var elapsed by mutableDoubleStateOf(0.0)
    var inputClipped by mutableStateOf(false)
    var boostClipped by mutableStateOf(false)
    var capture by mutableStateOf<CassetteRecording?>(null)
    var analysis by mutableStateOf<WavAnalysis?>(null)
}

@Composable
internal fun ApplicationScope.PbCassetteAudioWindow(
    t: AtelierText,
    model: PbCassetteModel,
    canImport: Boolean,
    panel: PbConsoleState,
    playbackFile: CassettePlaybackFile?,
    atelierSource: suspend (Int?) -> String?,
    prepareImport: suspend (Path?, CassetteProgram, Int) -> PreparedProgramLoad,
    importProgram: suspend (PreparedProgramLoad) -> SourceActionResult,
    request: DesktopCassetteRequest?,
    close: () -> Unit,
) {
    Window(title = t("カセット音声入出力", "Cassette Audio I/O"),
        state = rememberWindowState(width = 760.dp, height = 740.dp), onCloseRequest = close) {
        val scope = rememberCoroutineScope()
        val stop = remember { AtomicBoolean() }
        val preferences = remember { Preferences.userNodeForPackage(AtelierSettings::class.java) }
        var inputs by remember { mutableStateOf(emptyList<Mixer.Info>()) }
        var outputs by remember { mutableStateOf(emptyList<Mixer.Info>()) }
        var input by remember { mutableStateOf<Mixer.Info?>(null) }
        var output by remember { mutableStateOf<Mixer.Info?>(null) }
        var refresh by remember { mutableIntStateOf(0) }
        var volume by remember { mutableFloatStateOf(0.5f) }
        var inputBoostDb by remember { mutableIntStateOf(0) }
        val liveInputBoost = remember { AtomicInteger(0) }
        var plannedFormat by remember { mutableStateOf<AudioFormat?>(null) }
        var waveformSpan by remember {
            mutableIntStateOf(preferences.getInt(waveformZoomPreference, 5).takeIf { it in waveformSpans } ?: 5)
        }
        var recording by remember { mutableStateOf(false) }
        var task by remember { mutableStateOf<Job?>(null) }
        var activeRequest by remember { mutableStateOf<DesktopCassetteRequest?>(null) }
        var busy by remember { mutableStateOf(false) }
        var prepared by remember { mutableStateOf<PreparedPlayback?>(null) }
        var testPlayback by remember { mutableStateOf<PreparedPlayback?>(null) }
        var tab by remember { mutableStateOf(AudioTab.Record) }
        val tabResults = remember { AudioTab.entries.associateWith { AudioTabResult() } }
        val normalRecording = remember { AudioRecordingState() }
        val testRecording = remember { AudioRecordingState() }
        val receive = if (tab == AudioTab.Test) testRecording else normalRecording
        val result = tabResults.getValue(tab)
        var status by result::status
        var error by result::error
        var playing by remember { mutableStateOf(false) }
        var playbackProgress by remember { mutableFloatStateOf(0f) }
        var testProgress by remember { mutableFloatStateOf(0f) }
        val selectedBank = panel.area
        var previewModel by remember { mutableStateOf(model) }
        val atelierPreviews = remember(model) { mutableMapOf<Int?, EncodedPlayback>() }
        val filePreviews = remember(model) { mutableMapOf<Int?, EncodedPlayback>() }
        var basicFile by remember { mutableStateOf<PlaybackBasicFile?>(null) }
        var handledFile by remember { mutableStateOf<CassettePlaybackFile?>(null) }
        var analysisPath by remember { mutableStateOf<Path?>(null) }
        var analysisRevision by remember { mutableIntStateOf(0) }
        var pendingImport by remember { mutableStateOf<PreparedProgramLoad?>(null) }
        var allBanks by remember { mutableStateOf(true) }
        var bankOverride by remember { mutableStateOf<Int?>(null) }
        var bankMenu by remember { mutableStateOf(false) }
        val availableBanks = basicFile?.banks?.keys?.sorted() ?: (0..9).toList()
        val activeBank = bankOverride ?: selectedBank.takeIf { it in availableBanks } ?: availableBanks.first()
        val bodyScroll = rememberScrollState()

        LaunchedEffect(refresh) {
            val previousInput = preferences.get(inputPreference, "")
            val previousOutput = preferences.get(outputPreference, "")
            val (newInputs, newOutputs) = withContext(Dispatchers.IO) {
                val devices = AudioSystem.getMixerInfo().mapNotNull { info ->
                    runCatching { AudioSystem.getMixer(info) }.getOrNull()
                }
                devices.filter { captureFormats(it).isNotEmpty() }.map { it.mixerInfo } to
                    devices.filter { it.isLineSupported(playbackLineInfo) }.map { it.mixerInfo }
            }
            inputs = newInputs
            outputs = newOutputs
            input = inputs.firstOrNull { deviceToken(it) == previousInput }
            output = outputs.firstOrNull { deviceToken(it) == previousOutput }
        }

        LaunchedEffect(input, inputs) {
            val boost = preferences.getInt(inputBoostKey(input), 0).coerceIn(0, maxInputBoostDb)
            liveInputBoost.set(boost)
            inputBoostDb = boost
            plannedFormat = withContext(Dispatchers.IO) {
                runCatching { captureFormats(AudioSystem.getMixer(input)).firstOrNull() }.getOrNull()
            }
        }

        LaunchedEffect(output) {
            volume = preferences.getFloat(volumeKey(output), 0.5f).coerceIn(0f, 1f)
        }

        LaunchedEffect(request) {
            if (prepared?.request != null) prepared = null
            if (busy && activeRequest !== request) task?.cancel()
            if (request != null) {
                tab = if (request.transfer.outgoing == null) AudioTab.Record else AudioTab.Playback
                window.toFront()
                window.requestFocus()
            }
        }

        LaunchedEffect(tab) { bodyScroll.scrollTo(0) }

        fun runAudio(transfer: DesktopCassetteRequest? = null, destination: AudioTabResult = result, operation: suspend () -> Unit) {
            busy = true
            stop.set(false)
            destination.status = ""
            destination.error = null
            activeRequest = transfer
            task = scope.launch {
                try {
                    operation()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    destination.error = generateSequence(failure as Throwable) { it.cause }
                        .joinToString("\n") { cause ->
                            listOfNotNull(cause.javaClass.simpleName, cause.message).joinToString(": ")
                        }
                } finally {
                    recording = false
                    playing = false
                    busy = false
                    activeRequest = null
                }
            }
        }

        fun pickAudioFile(title: String, extension: String): File? {
            val dialog = FileDialog(window, title, FileDialog.LOAD)
            dialog.setFilenameFilter { _, name -> name.endsWith(extension, ignoreCase = true) }
            return try {
                dialog.isVisible = true
                dialog.file?.let { File(dialog.directory, it) }
            } finally { dialog.dispose() }
        }

        fun resetPlayback() {
            prepared = null
            playbackProgress = 0f
        }

        suspend fun encodeBasic(file: PlaybackBasicFile?, bank: Int?, mayEncode: Boolean) {
            val cache = if (file == null) atelierPreviews else filePreviews
            val source = when {
                file == null -> atelierSource(bank)
                bank == null -> ProgramBankFile.encode(file.banks)
                else -> file.banks[bank].orEmpty()
            }
            val cached = cache[bank]
            if (cached != null && source == cached.source) {
                prepared = cached.playback
                return
            }
            if (!mayEncode) {
                status = t("この範囲を再生するには、AtelierのBASICをエンコードしてください。",
                    "Encode Atelier BASIC to play this selection.")
                return
            }
            require(!source.isNullOrBlank()) { t("送信するプログラムがありません。", "There is no program to send.") }
            val name = file?.file?.name
            val preview = withContext(Dispatchers.Default) {
                val segments = PbCassette.encode(source, name ?: "ATELIER", wav = true, allBanks = bank == null, model = model)
                prepareCassettePlayback(name ?: t("AtelierのBASIC", "Atelier BASIC"), segments, model)
            }
            cache[bank] = EncodedPlayback(source, preview)
            prepared = preview
        }

        fun openBasicFile(file: File) {
            resetPlayback()
            runAudio(destination = tabResults.getValue(AudioTab.Playback)) {
                val (banks, headed) = withContext(Dispatchers.IO) {
                    val source = SourceFiles().read(file.toPath()).text
                    ProgramBankFile.decode(source) to ProgramBankFile.hasBankHeadings(source)
                }
                val opened = PlaybackBasicFile(file, banks)
                basicFile = opened
                filePreviews.clear()
                allBanks = headed
                bankOverride = null
                encodeBasic(opened, if (headed) null else 0, mayEncode = true)
            }
        }

        fun selectBasicScope(bank: Int?) {
            resetPlayback()
            val file = basicFile
            runAudio { encodeBasic(file, bank, mayEncode = file != null) }
        }

        LaunchedEffect(model, busy, request) {
            if (model == previewModel || busy || request != null) return@LaunchedEffect
            previewModel = model
            testPlayback = null
            resetPlayback()
            basicFile?.let { file ->
                val bank = activeBank.takeUnless { allBanks }
                runAudio(destination = tabResults.getValue(AudioTab.Playback)) {
                    encodeBasic(file, bank, mayEncode = true)
                }
            }
        }

        LaunchedEffect(panel, request, busy, prepared) {
            val preview = prepared ?: return@LaunchedEffect
            if (busy || request != null || basicFile != null) return@LaunchedEffect
            val bank = activeBank.takeUnless { allBanks }
            val wasEncoded = atelierPreviews.values.any { it.playback === preview }
            if (!wasEncoded) return@LaunchedEffect
            val cached = atelierPreviews[bank]
            val current = try {
                atelierSource(bank)
            } catch (_: IllegalArgumentException) {
                null
            }
            if (cached?.playback !== preview || cached.source != current) {
                resetPlayback()
                tabResults.getValue(AudioTab.Playback).status = t(
                    "AtelierのBASICをエンコードしてください。", "Encode Atelier BASIC to update the preview.")
            }
        }

        LaunchedEffect(playbackFile, request, busy) {
            val file = playbackFile ?: return@LaunchedEffect
            if (file === handledFile || request != null || busy) return@LaunchedEffect
            handledFile = file
            tab = AudioTab.Playback
            window.toFront()
            window.requestFocus()
            openBasicFile(file.path.toFile())
        }

        fun requestImport(path: Path?, program: CassetteProgram) {
            val bank = selectedBank
            runAudio { pendingImport = prepareImport(path, program, bank) }
        }

        fun encodeAtelier() {
            val bank = (bankOverride.takeIf { basicFile == null } ?: selectedBank).takeUnless { allBanks }
            if (basicFile != null) bankOverride = null
            basicFile = null
            resetPlayback()
            runAudio { encodeBasic(null, bank, mayEncode = true) }
        }

        fun encodeTransfer(transfer: DesktopCassetteRequest) {
            resetPlayback()
            runAudio(transfer) {
                prepared = withContext(Dispatchers.Default) {
                    prepareCassettePlayback(transfer.transfer.command, checkNotNull(transfer.transfer.outgoing), model, transfer)
                }
            }
        }

        fun openPlaybackWave(file: File) {
            prepared = null
            playbackProgress = 0f
            runAudio {
                val audio = withContext(Dispatchers.IO) { PbWav.read(file.toPath()) }
                basicFile = null
                bankOverride = null
                prepared = withContext(Dispatchers.Default) {
                    val opened = prepareOpenedCassetteWave(audio, model)
                    PreparedPlayback(file.name, opened.audio, analysis = opened.analysis,
                        automaticLevel = opened.levelRaised)
                }
            }
        }

        fun play(preview: PreparedPlayback?, test: Boolean = false) {
            val device = output
            val gain = volume
            val transfer = preview?.request
            runAudio(transfer) {
                playing = true
                if (test) testProgress = 0f else playbackProgress = 0f
                val uiContext = currentCoroutineContext().minusKey(Job)
                val playback = preview ?: withContext(Dispatchers.Default) {
                    prepareCassettePlayback("TEST", PbCassette.encode("10 END", "TEST", wav = true, allBanks = false, model = model), model)
                }.also { testPlayback = it }
                withContext(Dispatchers.IO) {
                    playCassetteAudio(playback.audio, device, gain, stop) { progress ->
                        withContext(uiContext) {
                            if (test) testProgress = progress else playbackProgress = progress
                        }
                    }
                }
                if (!stop.get()) transfer?.completion?.complete(emptyList())
                status = if (stop.get()) t("停止しました。", "Stopped.") else t("再生完了", "Playback complete")
            }
        }

        fun saveFile(title: String, suggestedName: String, write: (File) -> Unit) {
            val dialog = FileDialog(window, title, FileDialog.SAVE)
            dialog.file = suggestedName
            val path = try {
                dialog.isVisible = true
                dialog.file?.let { java.io.File(dialog.directory, it) }
            } finally { dialog.dispose() }
            if (path != null) runAudio(request) {
                withContext(Dispatchers.IO) { write(path) }
                status = t("保存しました。", "File saved.")
            }
        }

        MaterialTheme {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AudioDevice(t("入力", "Input"), input, inputs, !busy, t, Modifier.weight(1f)) {
                            input = it
                            preferences.put(inputPreference, deviceToken(it))
                        }
                        AudioDevice(t("出力", "Output"), output, outputs, !busy, t, Modifier.weight(1f)) {
                            output = it
                            volume = preferences.getFloat(volumeKey(it), 0.5f).coerceIn(0f, 1f)
                            preferences.put(outputPreference, deviceToken(it))
                        }
                        OutlinedButton(enabled = !busy, onClick = { refresh++ }) { Text(t("更新", "Refresh")) }
                    }
                    val format = if (recording) receive.format ?: plannedFormat else plannedFormat
                    Text(t("録音形式", "Recording format") + "  " +
                        (format?.let { audioFormatLabel(monoFormat(it), t) } ?: t("入力機器を確認してください", "Check input device")))
                    if (format?.channels == 2) {
                        Text(t("機器入力は2チャンネル。復号に使う1チャンネルをWAVに保存します。",
                            "The device provides two input channels. The WAV retains the channel selected for decoding."),
                            style = MaterialTheme.typography.bodySmall)
                    }
                    SecondaryTabRow(selectedTabIndex = tab.ordinal) {
                        AudioTab.entries.forEach { option ->
                            Tab(selected = tab == option, onClick = { tab = option },
                                enabled = request == null && !busy, text = { Text(option.label(t)) })
                        }
                    }
                    if (request != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(t("転送待機中", "Pending transfer") + "  ${request.transfer.command}",
                                modifier = Modifier.weight(1f))
                            TextButton(onClick = { request.completion.complete(null) }) {
                                Text(t("転送を中止", "Cancel Transfer"))
                            }
                        }
                    }
                    if (tab == AudioTab.Analysis) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(enabled = !busy, onClick = {
                                pickAudioFile(t("解析するWAVを開く", "Open WAV for Analysis"), ".wav")?.let {
                                    analysisPath = it.toPath()
                                    analysisRevision++
                                }
                            }) { Text(t("WAVを開く…", "Open WAV…")) }
                            analysisPath?.let { Text(it.fileName.toString()) }
                        }
                        AudioResultReport(t, status, error, emptyList())
                        analysisPath?.let { path ->
                            key(path, analysisRevision) {
                                PbWavAnalysis(window, path, t, model, canImport && !busy,
                                    { requestImport(path, it) }, Modifier.weight(1f).fillMaxWidth())
                            }
                        }
                    } else AtelierVerticalScroll(Modifier.weight(1f).fillMaxWidth(), state = bodyScroll,
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (tab != AudioTab.Record) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(t("再生音量", "Playback volume") + " ${(volume * 100).roundToInt()}%")
                                Slider(value = volume, onValueChange = { volume = it }, enabled = !busy,
                                    modifier = Modifier.weight(1f),
                                    onValueChangeFinished = { preferences.putFloat(volumeKey(output), volume) })
                            }
                        }
                        if (tab != AudioTab.Playback) {
                            if (tab == AudioTab.Test) {
                                Text(t("実機への送信テスト", "Send a Test to the Device"),
                                    style = MaterialTheme.typography.titleMedium)
                                Text(t("実機の空きバンクで LOAD を開始してから再生し、10 END が読み込まれたことを確認してください。",
                                    "Start LOAD in an empty bank, play the test, then verify that the device received 10 END."))
                                PlaybackControls(t, testProgress, testPlayback?.durationSeconds ?: 0.0, playing, !busy, { play(testPlayback, test = true) },
                                    stop = { stop.set(true) })
                                HorizontalDivider()
                                Text(t("実機からの受信テスト", "Test Reception from the Device"),
                                    style = MaterialTheme.typography.titleMedium)
                                Text(t("録音を開始してから実機で送信し、復号結果と診断を確認してください。",
                                    "Start recording, send from the device, then inspect the decode and diagnostics."))
                            }
                            InputWaveform(
                                receive.waveform, receive.elapsed, waveformSpan, receive.waveformOffset, t,
                                changeSpan = { span ->
                                    waveformSpan = span
                                    preferences.putInt(waveformZoomPreference, span)
                                },
                                scroll = { receive.waveformOffset = it },
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(t("録音レベルブースト", "Recording Level Boost") + "  +$inputBoostDb dB")
                                Slider(value = inputBoostDb.toFloat(), onValueChange = { value ->
                                    val boost = value.roundToInt()
                                    liveInputBoost.set(boost)
                                    inputBoostDb = boost
                                }, valueRange = 0f..maxInputBoostDb.toFloat(), steps = maxInputBoostDb - 1,
                                    enabled = !busy || recording, modifier = Modifier.weight(1f),
                                    onValueChangeFinished = { preferences.putInt(inputBoostKey(input), inputBoostDb) })
                            }
                            if (receive.inputClipped) Text(t("入力機器で音割れを検出しました。機器側の入力レベルを下げてください。",
                                "Input clipping detected. Lower the level at the input device."),
                                color = MaterialTheme.colorScheme.error)
                            if (receive.boostClipped) Text(t("ブースト後に音割れを検出しました。ブーストを下げてください。",
                                "Clipping detected after boost. Lower Recording Level Boost."),
                                color = MaterialTheme.colorScheme.error)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(enabled = !busy && request?.transfer?.outgoing == null, onClick = {
                                    val device = input
                                    receive.inputClipped = false
                                    receive.boostClipped = false
                                    receive.capture = null
                                    receive.analysis = null
                                    receive.format = null
                                    receive.waveform.clear()
                                    receive.waveformOffset = null
                                    receive.elapsed = 0.0
                                    recording = true
                                    runAudio(request) {
                                        val uiContext = currentCoroutineContext().minusKey(Job)
                                        receive.capture = withContext(Dispatchers.IO) {
                                            recordCassette(device, stop, liveInputBoost, t) { update ->
                                                withContext(uiContext) {
                                                    receive.format = update.format
                                                    receive.waveform.addAll(update.points)
                                                    receive.elapsed = update.elapsed
                                                    receive.inputClipped = receive.inputClipped || update.inputClipped
                                                    receive.boostClipped = receive.boostClipped || update.boostClipped
                                                }
                                            }
                                        }
                                        status = if (receive.capture != null) t("録音が完了しました。", "Recording complete.")
                                            else t("録音データがありません。", "No audio was recorded.")
                                    }
                                }) { Text(request?.let { t("${it.transfer.command} の録音", "Record ${it.transfer.command}") } ?: t("録音", "Record")) }
                                OutlinedButton(enabled = recording, onClick = { stop.set(true) }) {
                                    Text(t("録音終了", "Stop Recording"))
                                }
                            }
                            AudioResultReport(t, status, error, receive.analysis?.issues.orEmpty())
                            receive.capture?.let { recording ->
                                Button(enabled = !busy, onClick = {
                                    runAudio(request) {
                                        receive.analysis = withContext(Dispatchers.Default) {
                                            analyzeCapture(recording, model, request?.transfer?.accepts)
                                        }
                                        if (receive.analysis?.frames.isNullOrEmpty()) {
                                            status = t("カセットリーダーを検出できませんでした。", "No cassette leader detected.")
                                        }
                                    }
                                }) { Text(if (tab == AudioTab.Test) t("復号診断", "Run Decode Diagnostics")
                                    else t("復号・内容確認", "Decode and Inspect")) }
                                if (tab == AudioTab.Test) {
                                    receive.analysis?.let { decoded ->
                                        val ok = decoded.program != null || decoded.variables != null
                                        Text(if (ok) t("復号OK", "Decode OK") else t("復号失敗", "Decode Failed"),
                                            color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                            style = MaterialTheme.typography.titleMedium)
                                        CassetteContents(t, decoded)
                                    }
                                    return@let
                                }
                                receive.analysis?.let { CassetteContents(t, it) }
                                val segments = remember(receive.analysis, request) {
                                    receive.analysis?.let { CassetteWav.decodedSegments(it.segments) }
                                }
                                val receiving = request != null && request.transfer.outgoing == null
                                val matches = receiving && segments != null && request.transfer.accepts(segments)
                                if (receive.analysis != null || error != null) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(enabled = !busy, onClick = {
                                            saveFile(t("WAVに保存", "Save as WAV"), "cassette-recording.wav") { path ->
                                                recording.writeMonoWave(path, receive.analysis?.channel)
                                            }
                                        }) { Text(t("録音をWAVに保存…", "Save Recording as WAV…")) }
                                        receive.analysis?.program?.let { program ->
                                            OutlinedButton(enabled = !busy, onClick = {
                                                val name = safeCassetteName(program.name)
                                                val source = if (program.format == "SAVE A") ProgramBankFile.encode(program.banks)
                                                    else program.banks[0].orEmpty().let { if (it.isEmpty()) it else "$it\n" }
                                                saveFile(t("BASICを保存", "Save BASIC"), "$name.bas") { path ->
                                                    path.writeText(source)
                                                }
                                            }) { Text(t("BASICを保存…", "Save BASIC…")) }
                                        }
                                        if (receiving && receive.analysis != null) {
                                            Button(enabled = !busy && matches, onClick = {
                                                request.completion.complete(segments)
                                            }) { Text(t("このデータを読み込む", "Load This Data")) }
                                        } else if (request == null) {
                                            receive.analysis?.program?.let { program ->
                                                Button(enabled = canImport && !busy, onClick = {
                                                    requestImport(null, program)
                                                }) { Text(t("Atelierに読み込む", "Load into Atelier")) }
                                            }
                                        }
                                    }
                                }
                                if (receiving && receive.analysis != null && !matches) {
                                    Text(t("待機中の命令に一致するデータがありません。",
                                        "Decoded data does not match the pending command."))
                                }
                            }
                        } else {
                            if (request == null) {
                                AtelierHorizontalScroll(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(enabled = !busy, onClick = ::encodeAtelier) {
                                        Text(t("AtelierのBASICをエンコード", "Encode Atelier BASIC"))
                                    }
                                    OutlinedButton(enabled = !busy, onClick = {
                                        pickAudioFile(t("BASICソースを開く", "Open BASIC Source"), ".bas")?.let(::openBasicFile)
                                    }) { Text(t("BASICソースを開く…", "Open BASIC Source…")) }
                                    OutlinedButton(enabled = !busy, onClick = {
                                        pickAudioFile(t("WAVを開く", "Open WAV"), ".wav")?.let(::openPlaybackWave)
                                    }) { Text(t("WAVを開く…", "Open WAV…")) }
                                }
                                basicFile?.let { Text(it.file.name) }
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(false to "SAVE", true to "SAVE A").forEach { (all, label) ->
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            RadioButton(selected = allBanks == all, enabled = !busy, onClick = {
                                                if (allBanks != all) {
                                                    allBanks = all
                                                    selectBasicScope(activeBank.takeUnless { all })
                                                }
                                            })
                                            Text(label)
                                        }
                                    }
                                    if (!allBanks) Box {
                                        OutlinedButton(enabled = !busy, onClick = { bankMenu = true }) {
                                            Text("P$activeBank")
                                        }
                                        DropdownMenu(expanded = bankMenu, onDismissRequest = { bankMenu = false }) {
                                            availableBanks.forEach { bank ->
                                                DropdownMenuItem(text = { Text("P$bank") }, onClick = {
                                                    bankOverride = bank
                                                    bankMenu = false
                                                    if (bank != activeBank) selectBasicScope(bank)
                                                })
                                            }
                                        }
                                    }
                                }
                            } else if (request.transfer.outgoing != null) {
                                Button(enabled = !busy, onClick = { encodeTransfer(request) }) {
                                    Text(t("${request.transfer.command} をエンコード", "Encode ${request.transfer.command}"))
                                }
                            }
                            prepared?.let { preview ->
                                Text(preview.label, style = MaterialTheme.typography.titleMedium)
                                preview.analysis?.let { CassetteContents(t, it) }
                                if (preview.automaticLevel) {
                                    Text(t("カセット信号の再生レベルを自動補正します。",
                                        "Cassette playback level is adjusted automatically."),
                                        style = MaterialTheme.typography.bodySmall)
                                }
                                if (preview.analysis == null) {
                                    val format = AudioFormat(preview.audio.sampleRate.toFloat(), preview.audio.bitDepth,
                                        preview.audio.channels.size, true, false)
                                    Text(audioFormatLabel(format, t))
                                }
                                val receiveCommand = when {
                                    preview.analysis?.program?.format == "SAVE A" -> "LOAD A"
                                    preview.analysis?.program != null -> "LOAD"
                                    preview.analysis?.variables != null -> "GET"
                                    else -> null
                                }
                                Text(if (receiveCommand != null) {
                                    t("実機で $receiveCommand を開始してから再生します。",
                                        "Start $receiveCommand on the device before playing.")
                                } else t("実機を受信待機にしてから再生します。", "Prepare the device to receive before playing."))
                                PlaybackControls(t, playbackProgress, preview.durationSeconds, playing, !busy, { play(preview) },
                                    stop = { stop.set(true) })
                                preview.wave?.let { wave ->
                                    OutlinedButton(enabled = !busy, onClick = {
                                        saveFile(t("WAVに保存", "Save as WAV"), "cassette.wav") { it.writeBytes(wave) }
                                    }) { Text(t("WAVに保存…", "Save as WAV…")) }
                                }
                            }
                        }
                        if (tab == AudioTab.Playback) {
                            AudioResultReport(t, status, error, prepared?.analysis?.issues.orEmpty())
                        }
                    }
                }
                pendingImport?.let { load ->
                    AtelierProgramLoadConfirmation(load, t, dismiss = { pendingImport = null }, confirm = {
                        pendingImport = null
                        runAudio { status = importProgram(load).message.orEmpty() }
                    })
                }
            }
        }
    }
}

@Composable
private fun AudioDevice(
    label: String,
    device: Mixer.Info?,
    devices: List<Mixer.Info>,
    enabled: Boolean,
    t: AtelierText,
    modifier: Modifier = Modifier,
    select: (Mixer.Info?) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(enabled = enabled, onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text("$label  ${device?.name ?: t("既定", "Default")}", maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(t("既定", "Default")) }, onClick = { select(null); open = false })
            devices.forEach { option ->
                DropdownMenuItem(text = { Text(option.name) }, onClick = { select(option); open = false })
            }
        }
    }
}

private val playbackLineInfo = DataLine.Info(SourceDataLine::class.java, playbackFormat)

private fun audioLine(device: Mixer.Info?, info: DataLine.Info) =
    if (device == null) AudioSystem.getLine(info) else AudioSystem.getMixer(device).getLine(info)

private fun prepareCassettePlayback(
    label: String,
    segments: List<ByteArray>,
    model: PbCassetteModel,
    request: DesktopCassetteRequest? = null,
): PreparedPlayback {
    val wave = CassetteWav.encodeSegments(segments, model)
    val audio = PbWav.read(wave)
    return PreparedPlayback(label, audio, wave, PbWav.analyze(audio, 0, model), request)
}

private fun safeCassetteName(name: String): String =
    name.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }
        .joinToString("").ifBlank { "cassette" }

@Composable
private fun PlaybackControls(
    t: AtelierText,
    progress: Float,
    totalSeconds: Double,
    playing: Boolean,
    canPlay: Boolean,
    play: () -> Unit,
    stop: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(enabled = canPlay, onClick = play) { Text(t("再生", "Play")) }
        OutlinedButton(enabled = playing, onClick = stop) { Text(t("停止", "Stop")) }
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.weight(1f))
        val current = playbackTime(totalSeconds * progress)
        val total = playbackTime(totalSeconds)
        Text("$current / $total (${(progress * 100).roundToInt()}%)")
    }
}

private fun playbackTime(seconds: Double): String {
    val whole = seconds.toInt()
    return "${whole / 60}:${(whole % 60).toString().padStart(2, '0')}"
}

private fun openPlayback(device: Mixer.Info?, audio: WavAudio): SourceDataLine {
    val native = if (audio.sampleRate == 22050 && audio.bitDepth == 8 && audio.channels.size == 1) playbackFormat
        else AudioFormat(audio.sampleRate.toFloat(), 16, audio.channels.size, true, false)
    var lastFailure: Exception? = null
    for (format in listOf(native, playbackFormat).distinct()) {
        var line: SourceDataLine? = null
        try {
            line = audioLine(device, DataLine.Info(SourceDataLine::class.java, format)) as SourceDataLine
            line.open(format, (format.sampleRate / 5).roundToInt() * format.frameSize)
            return line
        } catch (failure: LineUnavailableException) {
            line?.close()
            lastFailure = failure
        } catch (failure: IllegalArgumentException) {
            line?.close()
            lastFailure = failure
        }
    }
    throw checkNotNull(lastFailure)
}

private suspend fun playCassetteAudio(
    audio: WavAudio,
    device: Mixer.Info?,
    gain: Float,
    stop: AtomicBoolean,
    onProgress: suspend (Float) -> Unit,
) {
    openPlayback(device, audio).use { line ->
        val format = line.format
        val frameSize = format.frameSize
        val ratio = audio.sampleRate / format.sampleRate.toDouble()
        val sourceFrames = audio.channels.first().size
        val frames = (sourceFrames / ratio).roundToInt().coerceAtLeast(1)
        val buffer = ByteArray((format.sampleRate / 40).roundToInt() * frameSize)
        val tracks = if (format.channels == 1 && audio.channels.size > 1) {
            listOf(audio.channels.maxBy { track -> track.sumOf { sample -> sample.toDouble() * sample } })
        } else audio.channels
        var submitted = 0
        var lastPosition = 0L
        var lastAdvance = System.nanoTime()
        val origin = line.longFramePosition
        line.start()
        while (!stop.get()) {
            currentCoroutineContext().ensureActive()
            val position = (line.longFramePosition - origin).coerceIn(0L, frames.toLong())
            if (position != lastPosition) {
                lastPosition = position
                lastAdvance = System.nanoTime()
            }
            if (position == frames.toLong()) break
            check(System.nanoTime() - lastAdvance < 3_000_000_000L) { "Audio playback stopped advancing" }
            val count = minOf(frames - submitted, buffer.size / frameSize, line.available() / frameSize)
            if (count > 0) {
                for (frame in 0 until count) {
                    val source = ((submitted + frame) * ratio).coerceAtMost((sourceFrames - 1).toDouble())
                    val index = source.toInt()
                    val next = minOf(index + 1, sourceFrames - 1)
                    val fraction = source - index
                    for ((channel, track) in tracks.withIndex()) {
                        val sample = (track[index] + (track[next] - track[index]) * fraction) * gain
                        if (format.sampleSizeInBits == 8) {
                            buffer[frame] = (128 + (sample * 128).roundToInt()).coerceIn(0, 255).toByte()
                        } else {
                            val pcm = (sample * 32768).roundToInt().coerceIn(-32768, 32767)
                            val offset = frame * frameSize + channel * 2
                            buffer[offset] = pcm.toByte()
                            buffer[offset + 1] = (pcm shr 8).toByte()
                        }
                    }
                }
                submitted += line.write(buffer, 0, count * frameSize) / frameSize
            } else if (submitted == frames && frames - position <= buffer.size / frameSize) {
                // Once only the last small chunk remains, let the driver finish it.
                line.drain()
                break
            }
            onProgress(position.toFloat() / frames)
            delay(15)
        }
        if (stop.get()) line.flush() else onProgress(1f)
    }
}

@Composable
private fun AudioResultReport(t: AtelierText, status: String, error: String?, diagnostics: List<WavIssue>) {
    val report = buildList {
        error?.let(::add)
        if (status.isNotEmpty()) add(status)
        diagnostics.forEach { issue ->
            val position = issue.sample?.let { sample -> t("サンプル $sample", "Sample $sample") }
            add(listOfNotNull(position, issue.message).joinToString(" · "))
        }
    }.joinToString("\n")
    if (report.isNotEmpty()) {
        CopyableAudioReport(t, report, isError = error != null || diagnostics.isNotEmpty())
    }
}

@Composable
private fun CopyableAudioReport(t: AtelierText, report: String, isError: Boolean) {
    var clipboardStatus by remember(report) { mutableStateOf("") }
    ScrollableAudioText(report, t("処理結果・診断", "Result and Diagnostics"), maxLines = 4, isError = isError)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = {
            clipboardStatus = try {
                Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(report), null)
                t("コピーしました", "Copied")
            } catch (_: IllegalStateException) {
                t("クリップボードを使用できません。上の欄から選択してコピーしてください。",
                    "Clipboard is busy. Select and copy the text above.")
            }
        }) { Text(t("診断をコピー", "Copy Diagnostics")) }
        if (clipboardStatus.isNotEmpty()) Text(clipboardStatus)
    }
}

@Composable
private fun ScrollableAudioText(
    value: String,
    label: String,
    maxLines: Int,
    isError: Boolean = false,
    monospace: Boolean = false,
) {
    key(value) {
        val state = rememberTextFieldState(initialText = value)
        val scroll = rememberScrollState()
        Box(Modifier.fillMaxWidth()) {
            OutlinedTextField(
                state = state,
                readOnly = true,
                label = { Text(label) },
                modifier = Modifier.fillMaxWidth().padding(end = 12.dp),
                lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = maxLines),
                scrollState = scroll,
                isError = isError,
                textStyle = if (monospace) LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace)
                    else LocalTextStyle.current,
            )
            if (scroll.canScrollBackward || scroll.canScrollForward) {
                Box(Modifier.matchParentSize().padding(top = 10.dp, bottom = 4.dp),
                    contentAlignment = Alignment.CenterEnd) {
                    VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.fillMaxHeight())
                }
            }
        }
    }
}

private fun captureFormats(mixer: Mixer): List<AudioFormat> {
    val advertised = mixer.targetLineInfo.filterIsInstance<DataLine.Info>().flatMap { it.formats.asList() }
    val native = advertised.filter { format ->
        format.encoding == AudioFormat.Encoding.PCM_SIGNED && format.sampleSizeInBits == 16 &&
            format.channels in 1..2 && !format.isBigEndian && format.sampleRate in 8000f..192000f
    }
    val fallback = listOf(48000f, 44100f).flatMap { rate ->
        (1..2).map { channels -> AudioFormat(rate, 16, channels, true, false) }
    }
    return (native + fallback).distinctBy { it.sampleRate to it.channels }
        .filter { mixer.isLineSupported(DataLine.Info(TargetDataLine::class.java, it)) }
}

private fun openCapture(device: Mixer.Info?, t: AtelierText): TargetDataLine {
    val mixer = AudioSystem.getMixer(device)
    val label = device?.name ?: t("既定の入力機器", "Default input")
    val formats = captureFormats(mixer)
    check(formats.isNotEmpty()) {
        t("$label で録音できる形式が見つかりません。入力機器を選び直してください。",
            "No supported recording format for $label. Select a different input device.")
    }
    var lastFailure: Exception? = null
    for (format in formats) {
        var line: TargetDataLine? = null
        try {
            line = mixer.getLine(DataLine.Info(TargetDataLine::class.java, format)) as TargetDataLine
            line.open(format)
            return line
        } catch (failure: LineUnavailableException) {
            line?.close()
            lastFailure = failure
        } catch (failure: IllegalArgumentException) {
            line?.close()
            lastFailure = failure
        }
    }
    throw IllegalStateException(t("$label を録音用に開けませんでした。", "Could not open $label for recording."), lastFailure)
}

private suspend fun CoroutineScope.recordCassette(
    device: Mixer.Info?,
    stop: AtomicBoolean,
    boostDb: AtomicInteger,
    t: AtelierText,
    onUpdate: suspend (CaptureUpdate) -> Unit,
): CassetteRecording? {
    val captured = ByteArrayOutputStream()
    val format = openCapture(device, t).use { line ->
        val format = line.format
        val frameSize = format.frameSize
        val buffer = ByteArray((format.sampleRate / 20).toInt() * frameSize)
        val limit = maxRecordedSamples * frameSize
        val framesPerPoint = (format.sampleRate / waveformPointsPerSecond).roundToInt()
        var framesInPoint = 0
        var low = 0
        var high = 0
        line.start()
        onUpdate(CaptureUpdate(format, emptyList(), 0.0, inputClipped = false, boostClipped = false))
        var lastRead = System.nanoTime()
        while (!stop.get() && captured.size() < limit) {
            ensureActive()
            val available = line.available()
            val size = minOf(buffer.size, limit - captured.size(), available - available % frameSize)
            val count = if (size > 0) line.read(buffer, 0, size) else 0
            if (count <= 0) {
                if (stop.get()) break
                check(line.isOpen && System.nanoTime() - lastRead < 3_000_000_000L) {
                    t("入力機器から音声データが届きません。接続とマイクのアクセス許可を確認してください。",
                        "No audio data arrived. Check the input connection and microphone permissions.")
                }
                delay(20)
                continue
            }
            lastRead = System.nanoTime()
            val gain = 10.0.pow(boostDb.get() / 20.0)
            var inputClipped = false
            var boostClipped = false
            val points = mutableListOf<WaveformPoint>()
            for (frame in 0 until count step frameSize) {
                for (channel in 0 until frameSize step 2) {
                    val offset = frame + channel
                    val inputSample = recordSample(buffer, offset)
                    val boostedSample = (inputSample * gain).roundToInt()
                    val sample = boostedSample.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    inputClipped = inputClipped || inputSample == Short.MIN_VALUE.toInt() || inputSample == Short.MAX_VALUE.toInt()
                    boostClipped = boostClipped || (gain > 1.0 && boostedSample != sample)
                    buffer[offset] = sample.toByte()
                    buffer[offset + 1] = (sample shr 8).toByte()
                    low = minOf(low, sample)
                    high = maxOf(high, sample)
                }
                if (++framesInPoint == framesPerPoint) {
                    points += WaveformPoint(low / 32768f, high / 32768f)
                    framesInPoint = 0
                    low = 0
                    high = 0
                }
            }
            captured.write(buffer, 0, count)
            onUpdate(CaptureUpdate(format, points,
                (captured.size() / frameSize) / format.sampleRate.toDouble(), inputClipped, boostClipped))
            delay(20)
        }
        format
    }
    if (captured.size() == 0) return null
    return CassetteRecording(captured.toByteArray(), format)
}

private fun analyzeCapture(
    recording: CassetteRecording,
    model: PbCassetteModel,
    accepts: ((List<List<Int>>) -> Boolean)?,
): WavAnalysis {
    val (pcm, format) = recording
    val tracks = List(format.channels) { channel ->
        FloatArray(pcm.size / format.frameSize) { frame ->
            recordSample(pcm, frame * format.frameSize + channel * 2) / 32768f
        }
    }
    val audio = WavAudio(format.sampleRate.toInt(), 16, tracks)
    val analyses = tracks.indices.map { PbWav.analyze(audio, it, model) }
    val matching = accepts?.let { match ->
        analyses.firstOrNull { CassetteWav.decodedSegments(it.segments)?.let(match) == true }
    }
    return matching ?: analyses.maxWith(compareBy<WavAnalysis> {
        it.program != null || it.variables != null
    }.thenBy { it.frames.count(WavFrame::valid) }.thenBy { recording.signalEnergy(it.channel) })
}

private data class CassetteRecording(val pcm: ByteArray, val format: AudioFormat) {
    fun signalEnergy(channel: Int): Double {
        var energy = 0.0
        for (offset in channel * 2 until pcm.size - 1 step format.frameSize) {
            val sample = recordSample(pcm, offset).toDouble()
            energy += sample * sample
        }
        return energy
    }

    fun writeMonoWave(path: java.io.File, channel: Int?) {
        val selected = channel ?: (0 until format.channels).maxBy(::signalEnergy)
        val frames = pcm.size / format.frameSize
        val mono = if (format.channels == 1) pcm else ByteArray(frames * 2).also { bytes ->
            repeat(frames) { frame ->
                val sample = frame * format.frameSize + selected * 2
                bytes[frame * 2] = pcm[sample]
                bytes[frame * 2 + 1] = pcm[sample + 1]
            }
        }
        AudioInputStream(ByteArrayInputStream(mono), monoFormat(format), frames.toLong()).use { stream ->
            AudioSystem.write(stream, AudioFileFormat.Type.WAVE, path)
        }
    }
}

private fun monoFormat(format: AudioFormat): AudioFormat = AudioFormat(format.sampleRate, 16, 1, true, false)
private data class PreparedPlayback(
    val label: String,
    val audio: WavAudio,
    val wave: ByteArray? = null,
    val analysis: WavAnalysis? = null,
    val request: DesktopCassetteRequest? = null,
    val automaticLevel: Boolean = false,
) {
    val durationSeconds: Double get() = audio.channels.first().size / audio.sampleRate.toDouble()
}
private data class WaveformPoint(val low: Float, val high: Float)
private data class CaptureUpdate(
    val format: AudioFormat,
    val points: List<WaveformPoint>,
    val elapsed: Double,
    val inputClipped: Boolean,
    val boostClipped: Boolean,
)

private fun recordSample(pcm: ByteArray, offset: Int): Int =
    (pcm[offset].toInt() and 255) or (pcm[offset + 1].toInt() shl 8)

private fun volumeKey(device: Mixer.Info?): String {
    if (device == null) return "cassette.volume.default"
    val hash = MessageDigest.getInstance("SHA-256").digest(device.toString().encodeToByteArray())
    return "cassette.volume." + hash.take(12).joinToString("") { "%02x".format(it) }
}

private fun inputBoostKey(device: Mixer.Info?): String =
    "cassette.input.boost." + volumeKey(device).substringAfterLast('.')

private fun deviceToken(device: Mixer.Info?): String =
    device?.let { listOf(it.name, it.vendor, it.description, it.version).joinToString("\n") }.orEmpty()

private fun audioFormatLabel(format: AudioFormat, t: AtelierText): String {
    val rate = format.sampleRate / 1000
    val rateLabel = if (rate == rate.toInt().toFloat()) rate.toInt().toString() else rate.toString()
    val channels = if (format.channels == 1) t("モノラル", "Mono") else t("ステレオ", "Stereo")
    return "$rateLabel kHz / ${format.sampleSizeInBits} bit / $channels"
}

@Composable
private fun InputWaveform(
    points: List<WaveformPoint>,
    elapsed: Double,
    seconds: Int,
    offset: Double?,
    t: AtelierText,
    changeSpan: (Int) -> Unit,
    scroll: (Double?) -> Unit,
) {
    val outline = MaterialTheme.colorScheme.outlineVariant
    val signal = MaterialTheme.colorScheme.primary
    val limit = (elapsed - seconds).coerceAtLeast(0.0)
    val start = offset?.coerceIn(0.0, limit) ?: limit
    val currentStart by rememberUpdatedState(start)
    val currentLimit by rememberUpdatedState(limit)
    val move by rememberUpdatedState(scroll)
    val levelStyle = MaterialTheme.typography.labelSmall
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.width(40.dp).height(92.dp), verticalArrangement = Arrangement.SpaceBetween) {
                    Text("+100%", style = levelStyle)
                    Text("0%", style = levelStyle)
                    Text("−100%", style = levelStyle)
                }
                Canvas(Modifier.height(92.dp).weight(1f).pointerInput(seconds) {
                    var dragStart = 0.0
                    detectHorizontalDragGestures(
                        onDragStart = { dragStart = currentStart },
                        onHorizontalDrag = { change, pixels ->
                            change.consume()
                            dragStart = (dragStart - pixels / size.width * seconds).coerceIn(0.0, currentLimit)
                            move(dragStart)
                        },
                    )
                }) {
                    for (division in 0..5) {
                        val x = size.width * division / 5
                        drawLine(outline, Offset(x, 0f), Offset(x, size.height))
                    }
                    for (fraction in listOf(0f, 0.5f, 1f)) {
                        val y = size.height * fraction
                        drawLine(outline, Offset(0f, y), Offset(size.width, y))
                    }
                    val first = (start * waveformPointsPerSecond).toInt()
                    val end = minOf(points.size, ((start + seconds) * waveformPointsPerSecond).toInt())
                    val step = size.width / (seconds * waveformPointsPerSecond)
                    for (index in first until end) {
                        val point = points[index]
                        val x = (index - first + 0.5f) * step
                        drawLine(signal, Offset(x, (1f - point.high) * size.height / 2),
                            Offset(x, (1f - point.low) * size.height / 2), strokeWidth = step.coerceAtLeast(1f))
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = 40.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("%.1f s".format(start), style = levelStyle)
                Text("%.1f s".format(start + seconds), style = levelStyle)
            }
            val timelineDuration by rememberUpdatedState(maxOf(elapsed, seconds.toDouble()))
            val timeSpan by rememberUpdatedState(seconds.toDouble())
            val timelineAdapter = remember {
                object : ScrollbarAdapter {
                    override val scrollOffset: Double get() = currentStart
                    override val contentSize: Double get() = timelineDuration
                    override val viewportSize: Double get() = timeSpan
                    override suspend fun scrollTo(scrollOffset: Double) {
                        move(scrollOffset.coerceIn(0.0, currentLimit))
                    }
                }
            }
            if (limit > 0) HorizontalScrollbar(timelineAdapter, Modifier.fillMaxWidth().padding(start = 40.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(t("表示幅", "Time span"), style = levelStyle)
                for (span in waveformSpans) {
                    FilterChip(selected = seconds == span, onClick = { changeSpan(span) },
                        label = { Text("$span s") })
                }
                TextButton(enabled = offset != null, onClick = { scroll(null) }) {
                    Text(t("末尾に追従", "Follow End"))
                }
            }
        }
    }
}

@Composable
private fun CassetteContents(t: AtelierText, analysis: WavAnalysis) {
    val program = analysis.program
    val file = analysis.variables
    val contents = remember(analysis) {
        when {
            program != null -> ProgramBankFile.encode(program.banks)
            file != null -> buildString {
                file.variables.dedicated?.let { appendLine("$ = \"${it.escaped()}\"") }
                file.variables.slots.forEachIndexed { index, variable ->
                    val value = when (variable) {
                        is CassetteVariable.Number -> variable.value.text
                        is CassetteVariable.Text -> "\"${variable.value.escaped()}\""
                    }
                    appendLine("${index + 1}  $value")
                }
            }.trimEnd()
            else -> ""
        }
    }
    val header = when {
        program != null -> listOf(program.format, program.name)
        file != null -> listOf("VF", file.name, t("変数 ${file.variables.slots.size} 枠", "${file.variables.slots.size} variable slots"))
        else -> emptyList()
    }
    if (header.isNotEmpty()) Text(header.filter(String::isNotEmpty).joinToString(" · "))
    if (analysis.frames.isNotEmpty()) {
        Text(t("区間 ${analysis.segments.size} / 有効フレーム", "${analysis.segments.size} segments / Valid frames") +
            " ${analysis.frames.count { it.valid }}/${analysis.frames.size}")
    }
    if (contents.isNotEmpty()) {
        ScrollableAudioText(contents, t("カセットの内容", "Cassette Contents"), maxLines = 7, monospace = true)
    }
}
