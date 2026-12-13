package org.digihori.pb.desktop

import kotlinx.coroutines.CompletableDeferred
import org.digihori.pb.session.CassetteTransfer

internal enum class DesktopCassetteMode {
    Wav, Serial, Audio;

    fun label(t: AtelierText): String = when (this) {
        Wav -> t("WAVファイル", "WAV File")
        Serial -> t("USBシリアル", "USB Serial")
        Audio -> t("アナログ音声", "Analog Audio")
    }
}

internal class DesktopCassetteRequest(val transfer: CassetteTransfer) {
    val completion = CompletableDeferred<List<List<Int>>?>()
}
