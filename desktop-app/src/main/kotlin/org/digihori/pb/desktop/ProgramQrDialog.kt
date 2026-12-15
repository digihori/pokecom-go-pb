package org.digihori.pb.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.awt.Dimension
import kotlin.math.floor

internal data class ProgramQrDisplay(val payload: String, val filename: String? = null)

@Composable
internal fun ApplicationScope.ProgramQrWindow(display: ProgramQrDisplay, text: AtelierText, close: () -> Unit) {
    val payload = display.payload
    val matrix = remember(payload) {
        val correction = if (payload.length <= 2300) ErrorCorrectionLevel.M else ErrorCorrectionLevel.L
        QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, 0, 0,
            mapOf(EncodeHintType.ERROR_CORRECTION to correction))
    }
    Window(
        title = text("PlayerへQRで送る", "Send to Player via QR"),
        icon = painterResource("atelier-icon.png"),
        onCloseRequest = close,
        state = rememberWindowState(position = WindowPosition(Alignment.Center), width = 520.dp, height = 560.dp),
    ) {
        DisposableEffect(window) {
            window.minimumSize = Dimension(320, 360)
            onDispose {}
        }
        MaterialTheme {
            Surface(Modifier.fillMaxSize()) {
                Column(
                    Modifier.fillMaxSize().padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(text("Playerの「プログラム」→「QR読込」を選びます。", "In Player, choose Programs → Scan QR."), textAlign = TextAlign.Center)
                    Text(
                        display.filename?.let { name -> text("送信元ファイル　$name", "Source file: $name") }
                            ?: text("送信対象　全バンク（P0〜P9）", "Sending all banks (P0–P9)"),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Canvas(Modifier.fillMaxWidth().weight(1f)) {
                        val scale = floor(size.minDimension / matrix.width)
                        if (scale < 1f) return@Canvas
                        val side = matrix.width * scale
                        val left = floor((size.width - side) / 2)
                        val top = floor((size.height - side) / 2)
                        drawRect(Color.White, Offset(left, top), Size(side, side))
                        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
                            if (matrix[x, y]) drawRect(Color.Black, Offset(left + x * scale, top + y * scale), Size(scale, scale))
                        }
                    }
                }
            }
        }
    }
}
