package org.digihori.pb.session

import org.digihori.pb.core.ProgramRemark

/** Atelier's text exchange format, using the legacy [P0]–[P9] bank headers. */
object ProgramBankFile {
    private val header = Regex("\\[P([0-9])\\]") // Canonical form is uppercase.
    private val row = Regex("([0-9]+)[ \\t]*(.*)")

    fun hasBankHeadings(text: String): Boolean = text.removePrefix("\uFEFF").lineSequence()
        .any { header.matches(it.trim()) }

    /** Numbered source without bank headers belongs to P0. */
    fun decode(text: String): Map<Int, String> {
        val banks = linkedMapOf<Int, MutableMap<Int, String>>()
        var current = 0
        text.removePrefix("\uFEFF").lineSequence().forEachIndexed { index, physicalLine ->
            val line = physicalLine.trimStart()
            if (line.isBlank()) return@forEachIndexed
            when (line.firstOrNull()) {
                '\'', '"', '#' -> return@forEachIndexed
            }
            val heading = header.matchEntire(line.trimEnd())
            if (heading != null) {
                val bank = heading.groupValues[1].toInt()
                if (banks.containsKey(bank)) invalid(index, "バンク P$bank が重複しています。")
                banks[bank] = linkedMapOf()
                current = bank
                return@forEachIndexed
            }
            val match = row.matchEntire(line) ?: invalid(index, "バンク見出しまたは行番号付きのソースが必要です。")
            val number = match.groupValues[1].toIntOrNull()
            val rawBody = match.groupValues[2]
            val body = if (ProgramRemark.startsLine(rawBody)) rawBody else rawBody.trimEnd()
            if (number == null || number !in 1..9999 || body.isBlank()) {
                invalid(index, "1〜9999の行番号とプログラムの本文が必要です。")
            }
            val program = banks.getOrPut(current) { linkedMapOf() }
            if (program.put(number, body) != null) invalid(index, "行番号 $number が重複しています。")
        }
        if (banks.isEmpty()) throw IllegalArgumentException("プログラムがありません。")
        return banks.mapValues { (_, lines) ->
            lines.entries.sortedBy { it.key }.joinToString("\n") { "${it.key} ${it.value}" }
        }
    }

    fun replacementsForOpen(text: String, selectedBank: Int): Map<Int, String> {
        val source = text.removePrefix("\uFEFF")
        val banks = if (source.isBlank()) emptyMap() else decode(source)
        return if (hasBankHeadings(source)) (0..9).associateWith { banks[it].orEmpty() }
        else mapOf(selectedBank to banks[0].orEmpty())
    }

    fun encodeSelection(banks: List<String>, bank: Int?): String =
        if (bank == null) encode(banks.withIndex().associate { it.index to it.value })
        else banks[bank].let { if (it.isEmpty()) "" else "$it\n" }

    fun encode(banks: Map<Int, String>): String = buildString {
        banks.entries.sortedBy { it.key }.forEach { (bank, source) ->
            appendLine("[P$bank]")
            if (source.isNotEmpty()) appendLine(source)
        }
    }

    private fun invalid(index: Int, message: String): Nothing =
        throw IllegalArgumentException("${index + 1}行目: $message")
}
