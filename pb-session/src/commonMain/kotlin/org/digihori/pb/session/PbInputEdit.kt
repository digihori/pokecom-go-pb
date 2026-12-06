package org.digihori.pb.session

import org.digihori.pb.core.PbTextCodec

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

fun previousPbCell(text: String, cursor: Int): Int =
    cellBoundaries(text).lastOrNull { it < cursor } ?: 0

fun nextPbCell(text: String, cursor: Int): Int =
    cellBoundaries(text).firstOrNull { it > cursor } ?: text.length

fun replacePbInput(
    text: String,
    selectionStart: Int,
    selectionEnd: Int,
    replacement: String,
    overwrite: Boolean = true,
): PbInputEdit {
    val start = minOf(selectionStart, selectionEnd).coerceIn(0, text.length)
    val end = maxOf(selectionStart, selectionEnd).coerceIn(0, text.length)
    val boundaries = cellBoundaries(text)
    val first = if (start == end) boundaries.indexOfFirst { it >= start } else boundaries.indexOfLast { it <= start }
    val last = when {
        start != end -> boundaries.indexOfFirst { it >= end }
        overwrite -> (first + cellBoundaries(replacement).lastIndex).coerceAtMost(boundaries.lastIndex)
        else -> first
    }
    val from = boundaries[first]
    return PbInputEdit(text.replaceRange(from, boundaries[last], replacement), from + replacement.length)
}
