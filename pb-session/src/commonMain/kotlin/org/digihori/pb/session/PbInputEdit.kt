package org.digihori.pb.session

import org.digihori.pb.core.PbTextCodec

const val PB_INPUT_LIMIT = 62
const val PB_BLOCK_CURSOR_AT = 55

data class PbInputEdit(val text: String, val cursor: Int)

/** A PB escape occupies one editable cell even when several source characters encode it. */
private fun cellBoundaries(text: String): List<Int> = buildList {
    var offset = 0
    add(offset)
    while (offset < text.length) {
        val escape = PbTextCodec.escapeAt(text, offset)
        offset += escape?.length ?: if (text[offset].isHighSurrogate() &&
            text.getOrNull(offset + 1)?.isLowSurrogate() == true) 2 else 1
        add(offset)
    }
}

fun takePbCells(text: String, count: Int): String = text.take(cellBoundaries(text).getOrElse(count.coerceAtLeast(0)) { text.length })

fun previousPbCell(text: String, cursor: Int): Int =
    cellBoundaries(text).lastOrNull { it < cursor } ?: 0

fun nextPbCell(text: String, cursor: Int): Int =
    cellBoundaries(text).firstOrNull { it > cursor } ?: text.length

/** One-based position of the editable PB cell, including an insertion position at end of line. */
fun pbCellPosition(text: String, cursor: Int): Int =
    cellBoundaries(text).indexOfLast { it <= cursor.coerceIn(0, text.length) } + 1

fun replacePbInput(
    text: String,
    selectionStart: Int,
    selectionEnd: Int,
    replacement: String,
    overwrite: Boolean = true,
    limit: Int = PB_INPUT_LIMIT,
): PbInputEdit {
    val start = minOf(selectionStart, selectionEnd).coerceIn(0, text.length)
    val end = maxOf(selectionStart, selectionEnd).coerceIn(0, text.length)
    val boundaries = cellBoundaries(text)
    val first = if (start == end) boundaries.indexOfFirst { it >= start } else boundaries.indexOfLast { it <= start }
    val selectedEnd = if (start != end) boundaries.indexOfFirst { it >= end } else first
    val available = if (start == end && overwrite) limit - first
        else limit - boundaries.lastIndex + selectedEnd - first
    val accepted = takePbCells(replacement, available)
    val last = if (start == end && overwrite)
        (first + cellBoundaries(accepted).lastIndex).coerceAtMost(boundaries.lastIndex)
        else selectedEnd
    val from = boundaries[first]
    return PbInputEdit(text.replaceRange(from, boundaries[last], accepted), from + accepted.length)
}

const val PB_KEY_REPEAT_DELAY_MS = 400L
const val PB_KEY_REPEAT_INTERVAL_MS = 80L

fun isPbRepeatableKey(id: String): Boolean =
    id.singleOrNull()?.isLetterOrDigit() == true ||
        id in setOf("DEL", "BS", "LA", "RA", "UA", "DA", "SPC", "DOT", "DIV", "MLT", "MINUS", "PLS", "EQ", "EXP")
