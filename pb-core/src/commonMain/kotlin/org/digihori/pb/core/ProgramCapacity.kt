package org.digihori.pb.core

enum class PbMemorySize(val steps: Int) {
    Standard(ProgramCapacity.STANDARD),
    Expanded(ProgramCapacity.EXPANDED),
}

/** Single-page estimate for compiled source under the published program encoding model. */
object ProgramCapacity {
    const val STANDARD = 544
    const val EXPANDED = 1568

    // Spellings from docs/references/pb-reserved-codes.json, longest first when matching.
    private val tokens = mapOf(
        "SIN" to 0x80, "COS" to 0x81, "TAN" to 0x82, "ASN" to 0x83, "ACS" to 0x84,
        "ATN" to 0x85, "LOG" to 0x86, "LN" to 0x87, "EXP" to 0x88, "SQR" to 0x89,
        "INT" to 0x8A, "FRAC" to 0x8B, "ABS" to 0x8C, "SGN" to 0x8D, "RND" to 0x8E,
        "RAN#" to 0x8F, "LEN(" to 0x90, "VAL(" to 0x91, "MID(" to 0x92, "KEY" to 0x93,
        "CSR" to 0x94, "TO" to 0x95, "STEP" to 0x96, "THEN" to 0x97, "FOR" to 0xA0,
        "NEXT" to 0xA1, "GOTO" to 0xA2, "GOSUB" to 0xA3, "RETURN" to 0xA4, "IF" to 0xA5,
        "PRINT" to 0xA6, "INPUT" to 0xA7, "MODE" to 0xA8, "STOP" to 0xA9, "END" to 0xAA,
        "VAC" to 0xB0, "SET" to 0xB1, "PUT" to 0xB2, "GET" to 0xB3, "DEFM" to 0xC0,
        "SAVE" to 0xC1, "LOAD" to 0xC2, "VAR" to 0xC3, "LIST" to 0xC4, "RUN" to 0xC5,
        "CLEAR" to 0xC6,
    )
    private val keywords = tokens.keys.sortedByDescending { it.length }
    private val cassetteTokens = (tokens - "VAR") + ("VER" to 0xC3)
    private val cassetteKeywords = cassetteTokens.keys.sortedByDescending { it.length }
    private val cassetteTokenNames = cassetteTokens.entries.associate { (name, code) -> code to name }
    private val cassetteSymbols = PbSymbol.entries.associateBy { Pb100CharacterOrder.encodedCell(PbCharacter.Special(it)) }
    private val cassetteCharacters = (32..126).map(Int::toChar).mapNotNull { char ->
        Pb100CharacterOrder.encodedCharacter(char)?.let { it to char }
    }.toMap()
    private val cassetteAliases = mapOf('×' to 3, '÷' to 4, '↑' to 5, 'π' to 0x1B, '≥' to 0x0B, '≤' to 0x0D, '≠' to 0x0F)

    private val unmapped = listOf("MID$", "STR$", "KEY$", "PI")
    private val sourceKeywords = (keywords.map { it.removeSuffix("(") } + unmapped + "NEW")
        .sortedByDescending { it.length }
    private val infixKeywords = setOf("TO", "STEP", "THEN")
    private val parenthesizedArguments = setOf("PRINT", "CSR", "IF", "GOTO", "GOSUB", "THEN", "TO", "STEP", "MODE", "DEFM")
    private val argumentlessKeywords = setOf("KEY", "KEY$", "RAN#", "PI", "RETURN", "STOP", "END", "VAC")
    private val comparisons = listOf(">=", "<=", "<>", "!=")
    private val numberedLine = Regex("^[ \\t]*([0-9]+)[ \\t]*(.*)$")

    fun estimate(program: CompiledProgram): Int? {
        val source = program.source
        var total = 0
        for (line in source.lineSpans()) {
            val text = source.slice(line).let { if (line.start == 0) it.removePrefix("\uFEFF") else it }
            if (text.isBlank()) continue
            val row = numberedLine.matchEntire(text) ?: return null
            total += encodeLine(row.groupValues[1].toIntOrNull() ?: return null, row.groupValues[2])?.size ?: return null
        }
        return total
    }

    /** Restore readable separators to a body whose whitespace outside literals has been removed. */
    fun formatSourceBody(compact: String): String = buildString {
        var offset = 0
        var previousKeyword: String? = null
        while (offset < compact.length) {
            val char = compact[offset]
            val escapeLength = PbTextCodec.escapeAt(compact, offset)?.length
            val keyword = if (escapeLength == null) sourceKeywords.firstOrNull { compact.startsWith(it, offset) } else null
            val separate = keyword in infixKeywords || previousKeyword?.let { previous ->
                previous !in argumentlessKeywords && (
                    char.isLetterOrDigit() || char in "\"#$.+-" || escapeLength != null ||
                        (char == '(' && previous in parenthesizedArguments)
                    )
            } == true
            if (isNotEmpty() && separate) append(' ')
            val end = when {
                char == '"' -> compact.indexOf('"', offset + 1).let { if (it < 0) compact.length else it + 1 }
                escapeLength != null -> offset + escapeLength
                keyword != null -> offset + keyword.length
                else -> offset + 1
            }
            append(compact, offset, end)
            previousKeyword = keyword
            offset = end
        }
    }

    /** Two little-endian BCD bytes, tokenized body, then the PB line separator. */
    fun encodeLine(number: Int, body: String): ByteArray? = encodeLine(number, body, cassette = false)

    fun encodeCassetteLine(number: Int, body: String): ByteArray? = encodeLine(number, body, cassette = true)

    fun cassetteCharacter(code: Int): String? = when (code) {
        0x71 -> "\\\\"
        else -> cassetteSymbols[code]?.escape ?: cassetteCharacters[code]?.toString()
    }

    fun cassetteCharacterCode(char: Char): Int? = cassetteAliases[char] ?: Pb100CharacterOrder.encodedCharacter(char)

    fun cassetteCharacterCode(cell: PbCharacter): Int? = Pb100CharacterOrder.encodedCell(cell)

    fun decodeCassetteBody(bytes: ByteArray): String? {
        val compact = buildString {
            var quoted = false
            for (byte in bytes) {
                val code = byte.toInt() and 0xFF
                val token = if (!quoted) cassetteTokenNames[code] else null
                append(token ?: (if (!quoted && code == 0xFE) ":" else cassetteCharacter(code)) ?: return null)
                if (code == 0x07) quoted = !quoted
            }
            if (quoted) return null
        }
        return formatSourceBody(compact)
    }

    private fun encodeLine(number: Int, body: String, cassette: Boolean): ByteArray? {
        if (number !in 1..9999) return null
        fun bcd(part: Int) = ((part / 10 shl 4) or (part % 10)).toByte()
        val encoded = mutableListOf(bcd(number % 100), bcd(number / 100))
        var quoted = false
        var offset = 0
        while (offset < body.length) {
            val char = body[offset]
            if (!quoted && (char == ' ' || char == '\t')) {
                offset++
                continue
            }
            if (!cassette && !quoted && unmapped.any { body.startsWith(it, offset) }) return null
            val escape = PbTextCodec.escapeAt(body, offset) ?: if (cassette && char == '\\') {
                PbSymbol.entries.firstOrNull { body.regionMatches(offset, it.escape, 0, it.escape.length, ignoreCase = true) }
                    ?.let { PbTextCodec.Escape(PbCharacter.Special(it), it.escape.length) }
            } else null
            val comparison = if (quoted) null else comparisons.firstOrNull { body.startsWith(it, offset) }
            val keyword = if (quoted) null else (if (cassette) cassetteKeywords else keywords).firstOrNull {
                body.regionMatches(offset, it, 0, it.length, ignoreCase = cassette)
            }
            val code = when {
                escape != null -> Pb100CharacterOrder.encodedCell(escape.cell)
                comparison != null -> when (comparison) { ">=" -> 0x0B; "<=" -> 0x0D; else -> 0x0F }
                keyword != null -> (if (cassette) cassetteTokens else tokens).getValue(keyword)
                char == ':' && !quoted -> 0xFE
                else -> if (cassette && (char != '\\' || quoted)) cassetteCharacterCode(char)
                    else if (!cassette) Pb100CharacterOrder.encodedCharacter(char) else null
            } ?: return null
            if (char == '"') quoted = !quoted
            offset += escape?.length ?: comparison?.length ?: keyword?.length ?: 1
            encoded += code.toByte()
        }
        if (quoted) return null
        return (encoded + 0xFF.toByte()).toByteArray()
    }

    fun lineSteps(number: Int, body: String): Int =
        encodeLine(number, body)?.size ?: (3 + PbTextCodec.preview(body).length)
}
