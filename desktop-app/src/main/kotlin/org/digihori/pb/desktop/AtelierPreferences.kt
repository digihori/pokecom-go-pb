package org.digihori.pb.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.digihori.pb.core.PbMemorySize
import org.digihori.pb.session.PbExecutionTiming

@Composable
internal fun AtelierPreferences(
    speed: Int,
    fxSkin: Boolean,
    memorySize: PbMemorySize,
    canChangeMemory: Boolean,
    onSpeed: (Int) -> Unit,
    onSkin: (Boolean) -> Unit,
    onMemory: (PbMemorySize) -> Unit,
    close: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text("設定") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("実行速度", style = MaterialTheme.typography.titleSmall)
                for (percent in PbExecutionTiming.speedOptions) {
                    PreferenceOption("PB-100相当 $percent%", speed == percent) { onSpeed(percent) }
                }
                HorizontalDivider()
                Text("スキン", style = MaterialTheme.typography.titleSmall)
                PreferenceOption("PB-100", !fxSkin) { onSkin(false) }
                PreferenceOption("FX-700P", fxSkin) { onSkin(true) }
                HorizontalDivider()
                Text("メモリ", style = MaterialTheme.typography.titleSmall)
                PreferenceOption("標準（544ステップ）", memorySize == PbMemorySize.Standard, canChangeMemory) {
                    onMemory(PbMemorySize.Standard)
                }
                PreferenceOption("拡張（1568ステップ）", memorySize == PbMemorySize.Expanded, canChangeMemory) {
                    onMemory(PbMemorySize.Expanded)
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("閉じる") } },
    )
}

@Composable
private fun PreferenceOption(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, enabled, Role.RadioButton, onClick = onClick)
            .heightIn(min = 32.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RadioButton(selected, onClick = null, enabled = enabled)
        Text(label, color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f))
    }
}
