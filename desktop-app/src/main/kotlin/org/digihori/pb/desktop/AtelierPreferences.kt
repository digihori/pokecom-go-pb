package org.digihori.pb.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.digihori.pb.core.BasicMode
import org.digihori.pb.core.PbMemorySize
import org.digihori.pb.session.PbExecutionTiming

@Composable
internal fun AtelierPreferences(
    language: AtelierLanguage,
    onLanguage: (AtelierLanguage) -> Unit,
    speed: Int,
    fxSkin: Boolean,
    memorySize: PbMemorySize,
    basicMode: BasicMode,
    canChangeBasicMode: Boolean,
    onBasicMode: (BasicMode) -> Unit,
    canChangeMemory: Boolean,
    onSpeed: (Int) -> Unit,
    onSkin: (Boolean) -> Unit,
    onMemory: (PbMemorySize) -> Unit,
    close: () -> Unit,
) {
    val t = LocalAtelierText.current
    Column(Modifier.fillMaxSize().padding(20.dp)) {
        AtelierVerticalScroll(
            Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(t("表示言語", "Display Language"), style = MaterialTheme.typography.titleSmall)
            for (option in AtelierLanguage.entries) {
                PreferenceOption(option.label(t), language == option) { onLanguage(option) }
            }
            HorizontalDivider()
            Text(t("BASIC動作モード", "BASIC Mode"), style = MaterialTheme.typography.titleSmall)
            for (mode in BasicMode.entries) {
                PreferenceOption(t(mode.japaneseLabel, mode.englishLabel), basicMode == mode, canChangeBasicMode) {
                    onBasicMode(mode)
                }
            }
            HorizontalDivider()
            Text(t("実行速度", "Execution Speed"), style = MaterialTheme.typography.titleSmall)
            for (percent in PbExecutionTiming.speedOptions) {
                PreferenceOption(t("PB-100相当 $percent%", "PB-100 speed $percent%"), speed == percent) { onSpeed(percent) }
            }
            HorizontalDivider()
            Text(t("スキン", "Skin"), style = MaterialTheme.typography.titleSmall)
            PreferenceOption("PB-100", !fxSkin) { onSkin(false) }
            PreferenceOption("FX-700P", fxSkin) { onSkin(true) }
            HorizontalDivider()
            Text(t("メモリ", "Memory"), style = MaterialTheme.typography.titleSmall)
            PreferenceOption(t("標準（544ステップ）", "Standard (544 steps)"), memorySize == PbMemorySize.Standard, canChangeMemory) {
                onMemory(PbMemorySize.Standard)
            }
            PreferenceOption(t("拡張（1568ステップ）", "Expanded (1568 steps)"), memorySize == PbMemorySize.Expanded, canChangeMemory) {
                onMemory(PbMemorySize.Expanded)
            }
        }
        TextButton(onClick = close, modifier = Modifier.align(Alignment.End)) { Text(t("閉じる", "Close")) }
    }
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
