package org.digihori.pb.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ContextMenuState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class TreeEntry(val path: Path, val folder: Boolean, val depth: Int, val children: FolderContents? = null)

internal enum class FolderContents { Empty, Unavailable }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.AtelierFileTree(
    root: Path?,
    onChooseRoot: () -> Unit,
    canLoad: Boolean,
    onLoad: (Path) -> Unit,
    onEdit: (Path) -> Unit,
    onQr: (Path) -> Unit,
    onWav: (Path) -> Unit,
    onSerial: (Path) -> Unit,
) {
    val t = LocalAtelierText.current
    var expanded by remember(root) { mutableStateOf(emptySet<Path>()) }
    var selected by remember(root) { mutableStateOf<Path?>(null) }
    var refresh by remember(root) { mutableIntStateOf(0) }
    var actions by remember { mutableStateOf(false) }
    var entries by remember(root) { mutableStateOf<Result<List<TreeEntry>>?>(null) }
    val openFolders = expanded
    LaunchedEffect(root, openFolders, refresh) {
        val folder = root ?: return@LaunchedEffect
        entries = withContext(Dispatchers.IO) {
            try { Result.success(treeEntries(folder, openFolders)) }
            catch (failure: IOException) { Result.failure(failure) }
            catch (failure: java.io.UncheckedIOException) { Result.failure(failure) }
            catch (failure: SecurityException) { Result.failure(failure) }
        }
    }

    fun toggleFolder(path: Path) {
        expanded = toggleExpandedFolder(expanded, path)
    }

    fun fileActions(path: Path): List<Pair<String, () -> Unit>> = buildList {
        if (canLoad) add(t("Atelier に読み込む", "Load into Atelier") to { onLoad(path) })
        add(t("編集", "Edit") to { onEdit(path) })
        add(t("QRコード表示", "Show QR Code") to { onQr(path) })
        add(t("カセット音声入出力で開く…", "Open in Cassette Audio I/O…") to { onWav(path) })
        add(t("シリアル送信…", "Send via Serial…") to { onSerial(path) })
    }

    TextButton(onClick = onChooseRoot) { Text(t("フォルダを開く…", "Open Folder…")) }
    if (root == null) return
    Text(root.fileName?.toString() ?: root.toString(), maxLines = 1, overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.titleSmall)
    Row {
        TextButton(onClick = { refresh++ }) { Text(t("更新", "Refresh")) }
        Box {
            val file = selected?.takeIf { path -> entries?.getOrNull()?.any { it.path == path } == true }
            TextButton(enabled = file != null, onClick = { actions = true }) { Text(t("操作", "Actions")) }
            DropdownMenu(expanded = actions && file != null, onDismissRequest = { actions = false }) {
                if (file != null) {
                    for ((label, invoke) in fileActions(file)) {
                        DropdownMenuItem(text = { Text(label) }, onClick = { actions = false; invoke() })
                    }
                }
            }
        }
    }
    val listed = entries?.getOrNull()
    if (entries?.isFailure == true) Text(t("フォルダを読み込めません", "Could not read the folder"))
    else if (listed?.isEmpty() == true) Text(t("BASIC ファイルがありません", "No BASIC files"))
    val treeBackground = lerp(MaterialTheme.colorScheme.surface, Color.Black, 0.06f)
    AtelierLazyColumn(Modifier.weight(1f).fillMaxWidth().background(treeBackground)) {
        items(listed.orEmpty(), key = { it.path.toString() }) { entry ->
            val active = selected == entry.path
            val indent = 4 + entry.depth * 14 + if (entry.folder) 0 else 28
            val prefix = if (!entry.folder) "" else if (entry.path in expanded) "▾ " else "▸ "
            val menu = remember { ContextMenuState() }
            LaunchedEffect(menu.status) {
                if (!entry.folder && menu.status is ContextMenuState.Status.Open) selected = entry.path
            }
            Column {
                ContextMenuArea(state = menu, items = {
                    if (entry.folder) listOf(ContextMenuItem(
                        if (entry.path in expanded) t("折りたたむ", "Collapse") else t("展開", "Expand"),
                    ) { toggleFolder(entry.path) })
                    else fileActions(entry.path).map { (label, invoke) -> ContextMenuItem(label, invoke) }
                }) {
                    Surface(
                        onClick = { if (entry.folder) toggleFolder(entry.path) else selected = entry.path },
                        modifier = Modifier.fillMaxWidth(),
                        color = if (active) MaterialTheme.colorScheme.secondaryContainer else treeBackground,
                    ) {
                        Text(prefix + entry.path.fileName, Modifier.padding(start = indent.dp, top = 5.dp, bottom = 5.dp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (entry.path in expanded) {
                    val detail = when (entry.children) {
                        FolderContents.Empty -> t("BASIC ファイルがありません", "No BASIC files")
                        FolderContents.Unavailable -> t("フォルダを読み込めません", "Could not read the folder")
                        null -> null
                    }
                    detail?.let {
                        Text(it, Modifier.padding(start = (indent + 28).dp),
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

internal fun toggleExpandedFolder(expanded: Set<Path>, folder: Path): Set<Path> =
    expanded.toMutableSet().apply { if (!remove(folder)) add(folder) }

internal fun treeEntries(root: Path, expanded: Set<Path>): List<TreeEntry> {
    fun visit(folder: Path, depth: Int, ancestors: Set<Path>): List<TreeEntry> = buildList {
        val resolved = folder.toRealPath()
        if (resolved in ancestors) throw IOException("Directory cycle: $folder")
        val children = Files.list(folder).use { paths ->
            paths.filter { !it.fileName.toString().startsWith(".") }
                .map { TreeEntry(it, Files.isDirectory(it), depth) }
                .filter { it.folder || (it.path.fileName.toString().endsWith(".bas", ignoreCase = true) && Files.isRegularFile(it.path)) }
                .toList()
        }
        for (entry in children.sortedWith(compareBy({ !it.folder }, { it.path.fileName.toString().lowercase() }))) {
            if (!entry.folder || entry.path !in expanded) {
                add(entry)
                continue
            }
            val nested = try { visit(entry.path, depth + 1, ancestors + resolved) }
            catch (_: IOException) { null }
            catch (_: java.io.UncheckedIOException) { null }
            catch (_: SecurityException) { null }
            val status = when {
                nested == null -> FolderContents.Unavailable
                nested.isEmpty() -> FolderContents.Empty
                else -> null
            }
            add(entry.copy(children = status))
            if (nested != null) addAll(nested)
        }
    }

    return visit(root, 0, emptySet())
}
