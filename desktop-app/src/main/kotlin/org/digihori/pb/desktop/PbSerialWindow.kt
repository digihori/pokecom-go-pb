package org.digihori.pb.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.rememberWindowState
import java.awt.FileDialog
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.digihori.pb.session.ProgramBankFile

internal class SerialFileRequest(val path: Path)

private class SerialPreview(
    val name: String,
    val bytes: ByteArray,
    val basic: SerialTransmission? = null,
)

@Composable
internal fun ApplicationScope.PbSerialWindow(
    t: AtelierText,
    canImport: Boolean,
    atelierSource: suspend () -> String?,
    importProgram: suspend (CassetteProgram) -> SourceActionResult,
    fileRequest: SerialFileRequest?,
    onFileRequestHandled: () -> Unit,
    close: () -> Unit,
) {
    Window(title = t("シリアル転送", "Serial Transfer"),
        state = rememberWindowState(width = 860.dp, height = 610.dp), onCloseRequest = close) {
        val scope = rememberCoroutineScope()
        val portLifetime = remember { Mutex() }
        var ports by remember { mutableStateOf(emptyList<DesktopSerialPort>()) }
        var selected by remember { mutableStateOf<DesktopSerialPort?>(null) }
        var requested by remember { mutableStateOf<DesktopSerialPort?>(null) }
        var connection by remember { mutableStateOf<DesktopSerialConnection?>(null) }
        var portMenu by remember { mutableStateOf(false) }
        var refresh by remember { mutableIntStateOf(0) }
        var task by remember { mutableStateOf<Job?>(null) }
        var preview by remember { mutableStateOf<SerialPreview?>(null) }
        var preparing by remember { mutableStateOf(false) }
        var sending by remember { mutableStateOf(false) }
        var sent by remember { mutableIntStateOf(0) }
        var sendSize by remember { mutableIntStateOf(0) }
        var operationMessage by remember { mutableStateOf<String?>(null) }
        var importing by remember { mutableStateOf(false) }
        val received = remember { ByteArrayOutputStream() }
        val sendResponse = remember { ByteArrayOutputStream() }
        var sendResponseSize by remember { mutableIntStateOf(0) }
        var receivedSize by remember { mutableIntStateOf(0) }
        var receiveVersion by remember { mutableIntStateOf(0) }
        var overflow by remember { mutableStateOf(false) }
        var program by remember { mutableStateOf<CassetteProgram?>(null) }
        var decodeMessage by remember { mutableStateOf<String?>(null) }

        LaunchedEffect(refresh) {
            try {
                ports = withContext(Dispatchers.IO) { DesktopSerialPort.list() }
                selected = ports.firstOrNull { it.path == selected?.path } ?: ports.firstOrNull()
            } catch (failure: CancellationException) { throw failure }
            catch (failure: LinkageError) { operationMessage = failure.message }
            catch (failure: Exception) { operationMessage = failure.message }
        }

        LaunchedEffect(requested) {
            val device = requested ?: return@LaunchedEffect
            portLifetime.withLock {
                var opened: DesktopSerialConnection? = null
                try {
                    withContext(Dispatchers.IO) { opened = device.connect() }
                    val port = checkNotNull(opened)
                    connection = port
                    val block = ByteArray(4096)
                    while (true) {
                        val readDuringSend = sending
                        val size = withContext(Dispatchers.IO) { port.read(block) }
                        if (size > 0 && (readDuringSend || sending)) {
                            val remaining = PbSerial.MAX_RECEIVE_BYTES - sendResponse.size()
                            sendResponse.write(block, 0, minOf(size, remaining))
                            sendResponseSize = sendResponse.size()
                        } else if (size > 0 && !overflow) {
                            val remaining = PbSerial.MAX_RECEIVE_BYTES - received.size()
                            received.write(block, 0, minOf(size, remaining))
                            overflow = size > remaining
                            receivedSize = received.size()
                            program = null
                            decodeMessage = null
                            receiveVersion++
                        }
                        delay(20)
                    }
                } catch (failure: CancellationException) { throw failure }
                catch (failure: LinkageError) { operationMessage = failure.message }
                catch (failure: Exception) { operationMessage = failure.message }
                finally {
                    task?.cancel()
                    connection = null
                    withContext(NonCancellable + Dispatchers.IO) { opened?.close() }
                    if (requested === device && currentCoroutineContext().isActive) requested = null
                }
            }
        }

        fun decodeReceived() {
            if (receivedSize == 0 || overflow) return
            val version = receiveVersion
            val bytes = received.toByteArray()
            scope.launch {
                try {
                    val decoded = withContext(Dispatchers.Default) { PbSerial.decode(bytes) }
                    if (receiveVersion != version) return@launch
                    program = decoded
                    decodeMessage = null
                } catch (failure: IllegalArgumentException) {
                    if (receiveVersion != version) return@launch
                    program = null
                    decodeMessage = failure.message
                }
            }
        }

        fun pickFile(mode: Int, title: String, suggested: String? = null, basicOnly: Boolean = false): Path? {
            val dialog = FileDialog(window, title, mode)
            dialog.file = suggested
            if (basicOnly) dialog.setFilenameFilter { _, name -> name.endsWith(".bas", ignoreCase = true) }
            return try {
                dialog.isVisible = true
                dialog.file?.let { Path.of(dialog.directory, it) }
            } finally { dialog.dispose() }
        }

        fun prepareTransmission(load: suspend () -> SerialPreview) {
            if (sending || preparing) return
            preparing = true
            preview = null
            operationMessage = null
            scope.launch {
                try {
                    preview = load()
                } catch (failure: CancellationException) { throw failure }
                catch (failure: Exception) { operationMessage = failure.message }
                finally { preparing = false }
            }
        }

        fun prepare(file: Path? = null) = prepareTransmission {
            val source = if (file == null) atelierSource() else withContext(Dispatchers.IO) { SourceFiles().read(file).text }
            require(!source.isNullOrBlank()) { t("送信する BASIC がありません。", "There is no BASIC source to send.") }
            val name = file?.fileName?.toString() ?: t("Atelier の BASIC", "Atelier BASIC")
            val basic = withContext(Dispatchers.Default) { PbSerial.prepare(source) }
            SerialPreview(name, basic.bytes, basic)
        }

        LaunchedEffect(fileRequest, sending, preparing) {
            if (fileRequest != null && !sending && !preparing) {
                window.toFront()
                window.requestFocus()
                onFileRequestHandled()
                prepare(fileRequest.path)
            }
        }

        fun send(bytes: ByteArray) {
            val port = connection ?: return
            if (sending || preparing || requested == null) return
            preview = null
            sendResponse.reset()
            sendResponseSize = 0
            sending = true
            sent = 0
            sendSize = bytes.size
            operationMessage = null
            task = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    PbSerial.send(bytes, port::write, progress = { sent = it })
                    operationMessage = t("送信が完了しました。", "Transmission complete.")
                } catch (failure: CancellationException) { throw failure }
                catch (failure: Exception) { operationMessage = failure.message }
                finally { sending = false }
            }
        }

        fun save(name: String, data: ByteArray) {
            val path = pickFile(FileDialog.SAVE, t("受信結果を保存", "Save Received Data"), name) ?: return
            scope.launch {
                try { withContext(Dispatchers.IO) { Files.write(path, data) } }
                catch (failure: CancellationException) { throw failure }
                catch (failure: Exception) { operationMessage = failure.message }
            }
        }

        MaterialTheme {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("9600 bps · 8N1 · " + t("フロー制御なし", "No flow control"))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1f)) {
                            OutlinedButton(enabled = requested == null && ports.isNotEmpty(), onClick = { portMenu = true }) {
                                Text(selected?.let { "${it.path} · ${it.description}" } ?: t("ポートがありません", "No ports found"),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            DropdownMenu(expanded = portMenu, onDismissRequest = { portMenu = false }) {
                                ports.forEach { port ->
                                    DropdownMenuItem(text = { Text("${port.path} · ${port.description}") },
                                        onClick = { selected = port; portMenu = false })
                                }
                            }
                        }
                        TextButton(enabled = requested == null, onClick = {
                            operationMessage = null
                            refresh++
                        }) { Text(t("更新", "Refresh")) }
                        Button(enabled = selected != null || requested != null, onClick = {
                            operationMessage = null
                            requested = if (requested == null) selected else null
                        }) { Text(if (requested == null) t("開く", "Open") else t("閉じる", "Close")) }
                    }
                    Text(when {
                        connection != null -> t("接続中", "Connected")
                        requested != null -> t("接続しています…", "Connecting…")
                        else -> t("未接続", "Disconnected")
                    })
                    AtelierHorizontalScroll(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val canSend = connection != null && requested != null && !sending && !preparing
                        OutlinedButton(enabled = canSend, onClick = { prepare() }) { Text(t("Atelier の BASIC を送信", "Send Atelier BASIC")) }
                        OutlinedButton(enabled = canSend, onClick = {
                            pickFile(FileDialog.LOAD, t("送信する BASIC を開く", "Open BASIC for Transmission"),
                                basicOnly = true)?.let { prepare(it) }
                        }) { Text(t("ファイルから送信…", "Send File…")) }
                        OutlinedButton(enabled = canSend, onClick = {
                            val path = pickFile(FileDialog.LOAD,
                                t("送信するRawファイルを開く", "Open Raw File for Transmission"))
                            if (path != null) prepareTransmission {
                                val bytes = withContext(Dispatchers.IO) { Files.readAllBytes(path) }
                                SerialPreview(path.fileName.toString(), bytes)
                            }
                        }) { Text(t("Rawファイル送信", "Send Raw File")) }
                        if (sending) TextButton(onClick = {
                            task?.cancel()
                            operationMessage = t("送信を中止しました。", "Transmission cancelled.")
                        }) { Text(t("送信を中止", "Cancel Send")) }
                    }
                    if (sending || sendSize > 0) Text("$sent / $sendSize " + t("バイト送信", "bytes sent"))
                    operationMessage?.let { Text(it) }
                    HorizontalDivider()
                    val transmission = preview
                    if (transmission != null) {
                        Text(t("送信プレビュー", "Transmission Preview"), style = MaterialTheme.typography.titleMedium)
                        Text(transmission.name)
                        val command = transmission.basic?.loadCommand
                        if (command != null) {
                            Text(t("実機を $command で待機させてください。", "Put the device in $command standby."),
                                style = MaterialTheme.typography.titleSmall)
                        } else {
                            val size = transmission.bytes.size
                            Text(t("$size バイト", "$size bytes"))
                            if (size > 1024) Text(t("先頭の 1024 バイトを表示", "Showing the first 1024 bytes"))
                        }
                        if (connection == null || requested == null) {
                            Text(t("ポートを選んで開いてください。", "Select and open a serial port."))
                        }
                        AtelierVerticalScroll(Modifier.weight(1f).fillMaxWidth()) {
                            val contents = remember(transmission) {
                                transmission.basic?.source ?: transmission.bytes.take(1024).chunked(16)
                                    .joinToString("\n") { row ->
                                        row.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }
                                    }
                            }
                            SelectionContainer { Text(contents, fontFamily = FontFamily.Monospace) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { preview = null }) { Text(t("キャンセル", "Cancel")) }
                            Button(enabled = connection != null && requested != null && !sending,
                                onClick = { send(transmission.bytes) }) { Text(t("送信", "Send")) }
                        }
                    } else if (!sending) {
                        Text("$receivedSize " + t("バイト受信", "bytes received"))
                        if (overflow) Text(t("受信バッファがいっぱいです。消去してから再受信してください。",
                            "Receive buffer is full. Clear it and receive the transfer again."), color = MaterialTheme.colorScheme.error)
                        decodeMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        val decoded = program
                        val source = remember(decoded) { decoded?.let { ProgramBankFile.encode(it.banks) } }
                        if (decoded != null) Text(listOf(decoded.format, decoded.name).filter(String::isNotBlank).joinToString(" · "))
                        AtelierHorizontalScroll(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(enabled = receivedSize > 0, onClick = {
                                received.reset()
                                receivedSize = 0
                                overflow = false
                                program = null
                                decodeMessage = null
                                receiveVersion++
                            }) { Text(t("受信を消去", "Clear Receive Buffer")) }
                            TextButton(enabled = receivedSize > 0 && !overflow, onClick = ::decodeReceived) {
                                Text(t("デコード", "Decode"))
                            }
                            TextButton(enabled = receivedSize > 0, onClick = { save("pb-receive.bin", received.toByteArray()) }) {
                                Text(t("Raw 保存", "Save Raw"))
                            }
                            if (sendResponseSize > 0) {
                                TextButton(onClick = { save("pb-send-response.bin", sendResponse.toByteArray()) }) {
                                    Text(t("送信時の応答を保存", "Save Send Response"))
                                }
                            }
                            TextButton(enabled = source != null, onClick = {
                                if (source != null) save("pb-receive.bas", source.encodeToByteArray())
                            }) { Text(t("BASIC を保存", "Save BASIC")) }
                            Button(enabled = canImport && decoded != null && !importing, onClick = {
                                if (decoded != null) scope.launch {
                                    importing = true
                                    try {
                                        val result = importProgram(decoded)
                                        operationMessage = if (result.accepted) t("Atelier に読み込みました。", "Loaded into Atelier.") else result.message
                                    } finally { importing = false }
                                }
                            }) { Text(t("Atelier に読み込む", "Load into Atelier")) }
                        }
                        val tail = remember(receiveVersion, source) {
                            if (source != null) source else {
                                val bytes = received.toByteArray()
                                bytes.takeLast(1024).chunked(16).joinToString("\n") { row ->
                                    row.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }
                                }
                            }
                        }
                        AtelierVerticalScroll(Modifier.weight(1f).fillMaxWidth()) {
                            SelectionContainer { Text(tail, fontFamily = FontFamily.Monospace) }
                        }
                    }
                }
            }
        }
    }
}
