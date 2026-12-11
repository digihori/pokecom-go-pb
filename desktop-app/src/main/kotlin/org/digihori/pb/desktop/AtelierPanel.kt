package org.digihori.pb.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.decodeToImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.digihori.pb.core.*
import org.digihori.pb.session.*

private fun loadPanel(file: String): ImageBitmap =
    checkNotNull(PbPanelKey::class.java.getResourceAsStream("/$file"))
        .use { it.readBytes().decodeToImageBitmap() }

@Composable
internal fun AtelierPanel(
    lcd: PbLcdInput,
    angle: AngleUnit,
    panel: PbConsoleState,
    stopped: Boolean,
    keyboardPressed: Set<String>,
    fxSkin: Boolean,
    fxFunction: Boolean,
    onDown: (String) -> Unit,
    onUp: (String) -> Unit,
    onKey: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val bitmaps = remember { mutableMapOf<String, ImageBitmap>() }
    val file = when {
        fxSkin && fxFunction -> "fx700p-f-skin.png"
        fxSkin -> "fx700p-skin.png"
        else -> "pb100-skin.png"
    }
    val bitmap = bitmaps.getOrPut(file) { loadPanel(file) }
    BoxWithConstraints(modifier) {
        val panelWidth = maxWidth
        val panelHeight = maxHeight
        fun bounds(area: PbPanelRegion): Modifier = Modifier
            .offset(x = panelWidth * (area.left / PB_PANEL_WIDTH), y = panelHeight * (area.top / PB_PANEL_HEIGHT))
            .size(panelWidth * ((area.right - area.left) / PB_PANEL_WIDTH),
                panelHeight * ((area.bottom - area.top) / PB_PANEL_HEIGHT))
        Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        PanelLcd(lcd, angle, panel, stopped, fxFunction, bounds(pbPanelLcd))
        for (button in if (fxSkin) fxPanelKeys else pbPanelKeys) {
            key(button.id) {
                var pressed by remember { mutableStateOf(false) }
                val down by rememberUpdatedState(onDown)
                val up by rememberUpdatedState(onUp)
                val click by rememberUpdatedState(onKey)
                Box(bounds(button.area)
                    .background(if (pressed || button.id in keyboardPressed) Color(0x58000000) else Color.Transparent)
                    .pointerInput(button.id) {
                        detectTapGestures(onPress = {
                            pressed = true
                            down(button.id)
                            coroutineScope {
                                var repeated = false
                                val repeatJob = if (isPbRepeatableKey(button.id)) launch {
                                    delay(PB_KEY_REPEAT_DELAY_MS)
                                    while (true) {
                                        repeated = true
                                        click(button.id)
                                        delay(PB_KEY_REPEAT_INTERVAL_MS)
                                    }
                                } else null
                                try {
                                    if (tryAwaitRelease() && !repeated) click(button.id)
                                } finally {
                                    repeatJob?.cancel()
                                    pressed = false
                                    up(button.id)
                                }
                            }
                        }, onTap = {})
                    }
                    .semantics {
                        contentDescription = button.label
                        role = Role.Button
                        onClick { click(button.id); true }
                    })
            }
        }
    }
}

@Composable
private fun PanelLcd(lcd: PbLcdInput, angle: AngleUnit, panel: PbConsoleState, stopped: Boolean, fxFunction: Boolean, modifier: Modifier) {
    val active = Color(0xff384240)
    val inactive = Color(0xffd8dede)
    val frame = lcd.frame
    var cursorVisible by remember { mutableStateOf(false) }
    LaunchedEffect(lcd.cursorColumn, lcd.blinkDigitColumn) {
        val blinking = lcd.cursorColumn != null || lcd.blinkDigitColumn != null
        cursorVisible = blinking
        while (blinking) {
            delay(500)
            cursorVisible = !cursorVisible
        }
    }
    val description = (0 until LcdFrame.WIDTH).joinToString("") {
        when (val cell = frame[it]) {
            is PbCharacter.Text -> cell.value.toString()
            is PbCharacter.Special -> cell.symbol.escape
        }
    }.trim()
    val remaining = panel.remainingSteps.takeIf { panel.mode == PbMode.WRT }
    val memorySegments = remember(remaining) { remaining?.let(::pbMemorySegments).orEmpty() }
    val t = LocalAtelierText.current
    BoxWithConstraints(modifier.background(Color(0xffebfdfe)).semantics {
        contentDescription = "LCD $description" + (remaining?.let { t(" 残り$it ステップ", " $it steps remaining") } ?: "")
    }) {
        val lcdWidth = maxWidth
        val lcdHeight = maxHeight
        val legends = listOf(
            Triple("EXT", 28f, panel.extended), Triple("S", 77f, panel.shifted), Triple("F", 77f, fxFunction),
            Triple("RUN", 98f, panel.mode == PbMode.RUN), Triple("WRT", 98f, panel.mode == PbMode.WRT),
            Triple("DEG", 153f, angle == AngleUnit.DEG), Triple("RAD", 198f, angle == AngleUnit.RAD),
            Triple("GRA", 244f, angle == AngleUnit.GRAD), Triple("TR", 309f, panel.trace),
            Triple("PRT", 465f, false), Triple("STOP", 519f, stopped),
        )
        for ((label, x, lit) in legends) {
            val top = when (label) {
                "S", "RUN" -> 0.01f
                "F", "WRT" -> 0.16f
                else -> 0.09f
            }
            Text(label, Modifier.offset(lcdWidth * (x / 589f), lcdHeight * top),
                color = if (lit) active else inactive, fontWeight = FontWeight.Bold,
                fontSize = (lcdWidth.value / 31).sp, lineHeight = (lcdWidth.value / 29).sp)
        }
        Canvas(Modifier.fillMaxSize()) {
            val xScale = size.width / 589f
            val yScale = size.height / 141f
            for (segment in memorySegments) {
                drawRect(active, Offset(segment.left * xScale, segment.top * yScale),
                    Size((segment.right - segment.left) * xScale, (segment.bottom - segment.top) * yScale))
            }
            for (index in 0 until LcdFrame.WIDTH) {
                val glyph = FixedGlyphs.glyph(frame[index])
                for (column in 0 until 5) {
                    for (row in 0 until 7) {
                        val lit = when {
                            cursorVisible && lcd.cursorColumn == index -> lcd.blockCursor || row == 6
                            !cursorVisible && lcd.blinkDigitColumn == index -> false
                            else -> glyph[column] and (1 shl row) != 0
                        }
                        val color = if (lit) active else inactive
                        drawRect(color, Offset((17 + index * 47 + column * 8) * xScale, (64 + row * 9.4f) * yScale),
                            Size(6.5f * xScale, 7.7f * yScale))
                    }
                }
            }
        }
    }
}
