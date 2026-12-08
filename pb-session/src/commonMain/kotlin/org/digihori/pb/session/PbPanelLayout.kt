package org.digihori.pb.session

/** Hit regions and LCD opening measured on the 900 × 428 preview of the supplied artwork. */
const val PB_PANEL_WIDTH = 900f
const val PB_PANEL_HEIGHT = 428f

data class PbPanelKey(
    val id: String,
    val label: String,
    val area: PbPanelRegion,
)

data class PbPanelRegion(val left: Float, val top: Float, val right: Float, val bottom: Float)
val pbPanelLcd = PbPanelRegion(33f, 15f, 622f, 156f)

private fun key(id: String, x: Int, y: Int, width: Int, height: Int, label: String = id) =
    PbPanelKey(id, label, PbPanelRegion(x.toFloat(), y.toFloat(), (x + width).toFloat(), (y + height).toFloat()))

private fun keyRow(ids: List<String>, centers: List<Int>, top: Int) =
    ids.zip(centers).map { (id, center) ->
        val label = when (id) { "SPC" -> "空白"; "EQ" -> "="; "EXP" -> "指数"; else -> id }
        key(id, center - 25, top, 50, 32, label)
    }

private val keyCenters = listOf(31, 95, 159, 224, 288, 353, 417, 483, 549, 614)
val pbPanelKeys: List<PbPanelKey> =
    keyRow("QWERTYUIOP".map(Char::toString), keyCenters, 249) +
    keyRow("ASDFGHJKL".map(Char::toString) + "ANS", keyCenters, 315) +
    keyRow("ZXCVBNM".map(Char::toString) + listOf("SPC", "EQ", "EXP"), keyCenters, 379) +
    listOf(
        key("MODE", 326, 184, 52, 33),
        key("LA", 392, 184, 52, 33, "左"),
        key("RA", 458, 184, 51, 33, "右"),
        key("SHIFT", 523, 184, 52, 33, "S（シフト）"),
        key("AC", 659, 133, 53, 41),
        key("DEL", 720, 133, 53, 41),
        key("STOP", 782, 133, 53, 41),
        key("DIV", 843, 133, 53, 41, "/"),
        key("MLT", 843, 193, 53, 42, "×"),
        key("MINUS", 843, 255, 53, 42, "−"),
        key("PLS", 843, 316, 53, 42, "+"),
        key("0", 659, 378, 53, 41),
        key("DOT", 720, 378, 53, 41, "."),
        key("EXE", 782, 378, 114, 41),
    ) + listOf(193, 255, 316).flatMapIndexed { row, top ->
        List(3) { column -> key((7 - row * 3 + column).toString(), 659 + column * 61, top, 53, 42) }
    }

val fxPanelKeys = pbPanelKeys + listOf(
    key("DA", 198, 184, 51, 33, "下"),
    key("UA", 262, 184, 51, 33, "上"),
    key("FUNCTION", 588, 184, 52, 33, "F（関数）"),
)

data class PbPanelSize(val width: Float, val height: Float)

fun fitPbPanel(width: Float, height: Float): PbPanelSize {
    val imageAspect = 1218f / 579f
    val fittedWidth = minOf(width, height * imageAspect)
    return PbPanelSize(fittedWidth, fittedWidth / imageAspect)
}

private val sevenSegmentMasks = intArrayOf(0x3f, 0x06, 0x5b, 0x4f, 0x66, 0x6d, 0x7d, 0x07, 0x7f, 0x6f)
private val sevenSegments = listOf(
    PbPanelRegion(3f, 0f, 13f, 3f), PbPanelRegion(13f, 3f, 16f, 12f),
    PbPanelRegion(13f, 15f, 16f, 24f), PbPanelRegion(3f, 24f, 13f, 27f),
    PbPanelRegion(0f, 15f, 3f, 24f), PbPanelRegion(0f, 3f, 3f, 12f),
    PbPanelRegion(3f, 12f, 13f, 15f),
)

/** Lit segments in LCD coordinates (589 × 141), to the right of TR. */
fun pbMemorySegments(steps: Int): List<PbPanelRegion> = buildList {
    steps.toString().padStart(4).forEachIndexed { digit, char ->
        val number = char.digitToIntOrNull() ?: return@forEachIndexed
        val x = 357f + digit * 22f
        val y = 7f
        sevenSegments.forEachIndexed { bit, segment ->
            if (sevenSegmentMasks[number] and (1 shl bit) != 0) {
                add(PbPanelRegion(x + segment.left, y + segment.top, x + segment.right, y + segment.bottom))
            }
        }
    }
}
