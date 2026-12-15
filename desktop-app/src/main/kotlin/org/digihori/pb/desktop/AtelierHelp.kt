package org.digihori.pb.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState

@Composable
internal fun ApplicationScope.AtelierHelpWindow(title: String, t: AtelierText, close: () -> Unit) {
    Window(
        title = title,
        icon = painterResource("atelier-icon.png"),
        state = rememberWindowState(position = WindowPosition(Alignment.Center), width = 690.dp, height = 620.dp),
        onCloseRequest = close,
    ) {
        MaterialTheme {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().padding(20.dp)) {
                    Text(title, style = MaterialTheme.typography.headlineSmall)
                    AtelierVerticalScroll(Modifier.weight(1f).fillMaxWidth().padding(top = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        SelectionContainer {
                            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                HelpSection(t("画面モードとデバッグ", "Display modes and debugging"),
                                    t("「ウィンドウ」メニューでコンパクトモードと開発モードを切り替えます。デバッグはコンパクトモードでは別ウィンドウに、開発モードでは下部に表示されます。開発モードでは区切り線をドラッグして各領域の大きさを調整できます。",
                                        "Switch between Compact Mode and Development Mode from the Window menu. The debugger opens in a separate window in Compact Mode and below the emulator in Development Mode. Drag the dividers in Development Mode to resize the panes."))
                                HelpSection(t("BASIC ファイルと外部編集", "BASIC files and external editing"),
                                    t("開発モードで「フォルダを開く…」を選びます。ツリーの .bas ファイルを右クリックすると、Atelier への読み込み、編集、QR コード表示、カセット音声入出力で開く操作、シリアル送信が選べます。",
                                        "In Development Mode, choose Open Folder. Right-click a .bas file to load it into Atelier, open it in an editor, show its QR code, open it in Cassette Audio I/O, or send it over serial."),
                                    t("外部エディタで保存した変更は停止中に反映されます。Atelier の編集を元ファイルに反映するには「ファイルに保存」を選びます。両方に変更がある場合は反映を保留します。",
                                        "Changes saved in an external editor are applied while the program is stopped. Choose Save to File to write edits from Atelier back to the source file. When both copies have changes, Atelier waits for you to resolve them."))
                                HelpSection(t("WAV の保存と解析", "WAV export and analysis"),
                                    t("「ツール」→「カセット音声入出力」の「再生」で SAVE（対象バンクを選択）または SAVE A（全バンク）を選び、BASIC をエンコードして WAV に保存できます。「解析」では WAV の BASIC、波形、Raw データ、診断を確認できます。検証済みの BASIC は Atelier に読み込むか、.bas ファイルに保存できます。",
                                        "In Tools → Cassette Audio I/O → Playback, select SAVE and a bank, or SAVE A for all banks, then encode BASIC and save it as WAV. The Analysis tab shows the BASIC source, waveform, raw bytes, and diagnostics. You can load validated BASIC into Atelier or save it as a .bas file."),
                                    t("WAV の書き出しは 22,050 Hz です。実機の音声を PC で録音する場合は、48,000 Hz・16 ビット・モノラル PCM を使用できます。",
                                        "WAV export uses 22,050 Hz. For recording audio from a pocket computer, use 48,000 Hz, 16-bit mono PCM."))
                                HelpSection(t("シリアル転送", "Serial transfer"),
                                    t("「ファイル」→「シリアル転送…」でポートを選んで開きます。設定は 9600 bps・8N1、フロー制御なしです。送信プレビューの LOAD または LOAD A の案内に従って実機を待機させ、「送信」を押します。",
                                        "Choose File → Serial Transfer and open a port. The settings are 9600 bps, 8N1, and no flow control. Put the device in LOAD or LOAD A standby as shown in the preview, then select Send."),
                                    t("実機から送る前に受信バッファを消去します。受信が終わったら「デコード」を押します。デコードした BASIC は Atelier に読み込むか、.bas ファイルに保存できます。",
                                        "Clear the receive buffer before sending from the device. Select Decode once the transfer has finished. You can load the decoded BASIC into Atelier or save it as a .bas file."))
                                HelpSection(t("キーボード操作", "Keyboard shortcuts"),
                                    t("F2 MODE、F4 SHIFT、Enter EXE、Esc STOP、矢印で移動、Backspace で左を削除、Delete DEL、F6 ANS、F7 指数、F8 AC。",
                                        "F2 MODE, F4 SHIFT, Enter EXE, Esc STOP, arrows to move, Backspace to delete left, Delete DEL, F6 ANS, F7 EXP, and F8 AC."))
                            }
                        }
                    }
                    TextButton(onClick = close, modifier = Modifier.align(Alignment.End)) {
                        Text(t("閉じる", "Close"))
                    }
                }
            }
        }
    }
}

@Composable
private fun HelpSection(title: String, vararg paragraphs: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        for (paragraph in paragraphs) {
            Text(paragraph, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
