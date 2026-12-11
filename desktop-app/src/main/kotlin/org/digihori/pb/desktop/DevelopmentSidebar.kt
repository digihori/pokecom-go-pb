package org.digihori.pb.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.nio.file.Path

@Composable
internal fun DevelopmentSidebar(
    files: WorkspaceSnapshot,
    root: Path?,
    canLoad: Boolean,
    debugOpen: Boolean,
    onChooseRoot: () -> Unit,
    onLoad: (Path) -> Unit,
    onEdit: (Path) -> Unit,
    onQr: (Path) -> Unit,
    onWav: (Path) -> Unit,
    onSerial: (Path) -> Unit,
    onSave: () -> Unit,
    onReload: () -> Unit,
    onStopAndApply: () -> Unit,
    onDebugToggle: () -> Unit,
) {
    val t = LocalAtelierText.current
    var openActions by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp)) {
        Text(t("Atelier で開いているファイル", "File Open in Atelier"), style = MaterialTheme.typography.titleSmall)
        Text(files.loadedPath?.fileName?.toString() ?: t("ファイルを開いていません", "No file open"),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        files.sync?.let { sync ->
            Text(when (sync) {
                SourceSync.Current -> t("反映済み", "Up to date")
                SourceSync.LocalChanges -> t("Atelier で未保存", "Unsaved in Atelier")
                SourceSync.Pending -> t("外部で更新・反映待ち", "External update pending")
                SourceSync.Conflict -> t("外部更新と未保存の変更あり", "External update and unsaved edits")
                SourceSync.Error -> t("読み込みエラー", "Reload failed")
            }, style = MaterialTheme.typography.bodySmall)
            files.syncDetail?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            Box {
                TextButton(onClick = { openActions = true }) { Text(t("開いているファイルの操作", "Open File Actions")) }
                DropdownMenu(expanded = openActions, onDismissRequest = { openActions = false }) {
                    DropdownMenuItem(text = { Text(t("ファイルに保存", "Save to File")) }, enabled = canLoad,
                        onClick = { openActions = false; onSave() })
                    if (sync == SourceSync.Pending) {
                        DropdownMenuItem(text = {
                            Text(if (canLoad) t("外部の更新を反映", "Apply External Update")
                                else t("停止して反映", "Stop and Apply"))
                        },
                            onClick = { openActions = false; onStopAndApply() })
                    }
                    DropdownMenuItem(text = { Text(t("ディスクから再読み込み…", "Reload from Disk…")) }, enabled = canLoad,
                        onClick = { openActions = false; onReload() })
                }
            }
        }
        HorizontalDivider()
        AtelierFileTree(root, onChooseRoot, canLoad, onLoad, onEdit, onQr, onWav, onSerial)
        if (root == null) Spacer(Modifier.weight(1f))
        TextButton(onClick = onDebugToggle) {
            Text(if (debugOpen) t("デバッグを隠す", "Hide Debug") else t("デバッグを表示", "Show Debug"))
        }
    }
}
