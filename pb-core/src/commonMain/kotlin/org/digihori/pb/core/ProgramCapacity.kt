package org.digihori.pb.core

enum class PbMemorySize(val steps: Int) {
    Standard(ProgramCapacity.STANDARD),
    Expanded(ProgramCapacity.EXPANDED),
}

/** BASIC token format of the source or destination hardware. */
enum class PbCassetteModel(val label: String) {
    PB100("PB-100"), PB110("PB-110")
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
    private class TokenTable(val codes: Map<String, Int>) {
        val keywords = codes.keys.sortedByDescending { it.length }
        val spellings = codes.entries.associate { (name, code) -> code to name }
    }

    private val capacityTokens = TokenTable(tokens)
    private val pb100Tokens = TokenTable((tokens - "VAR") + ("VER" to 0xC3))
    // PB-110 codes observed on hardware. Function tokens ending in '(' include that character.
    private val pb110Additions = mapOf(
        "STR\$(" to 0x9A, "MID\$(" to 0x9C, "ALL" to 0x9D, "BEEP" to 0x9E, "LET" to 0x9F,
        "ON" to 0xAB, "READ" to 0xAC, "RESTORE" to 0xAD, "DATA" to 0xAE, "REM" to 0xAF,
        "PASS" to 0xC7, "SRAM" to 0xC8, "LRAM" to 0xC9, "WRITE#" to 0xCA,
        "DIM" to 0xD0, "ERASE" to 0xD1,
    )
    private val pb110Tokens = TokenTable((tokens - setOf("RND", "VAR", "CLEAR")) + pb110Additions + mapOf(
        "RND(" to 0x8E, "CLEAR" to 0xB4, "VERIFY" to 0xC3, "NEW" to 0xC6,
    ))
    // Keep PB-100 codes for shared words and emit the PB-110 code for an added word.
    private val pb100WritingTokens = TokenTable((pb110Tokens.codes - "RND(") + pb100Tokens.codes)
    private const val DATA_CODE = 0xAE
    private const val REM_CODE = 0xAF

    private fun cassetteTokens(model: PbCassetteModel) = when (model) {
        PbCassetteModel.PB100 -> pb100Tokens
        PbCassetteModel.PB110 -> pb110Tokens
    }

    private val cassetteSymbols = PbSymbol.entries.associateBy { Pb100CharacterOrder.encodedCell(PbCharacter.Special(it)) }
    private val cassetteCharacters = (32..126).map(Int::toChar).mapNotNull { char ->
        Pb100CharacterOrder.encodedCharacter(char)?.let { it to char }
    }.toMap()
    private val cassetteAliases = mapOf('×' to 3, '÷' to 4, '↑' to 5, 'π' to 0x1B, '≥' to 0x0B, '≤' to 0x0D, '≠' to 0x0F)

    private val unmapped = listOf("MID$", "STR$", "KEY$", "PI")
    private val dataBankWords = listOf("SAVE#", "LOAD#", "READ#", "LIST#", "NEW#", "RESTORE#")
    private val sourceKeywords = ((capacityTokens.keywords + pb110Tokens.keywords).map { it.removeSuffix("(") } +
        unmapped + dataBankWords).distinct().sortedByDescending { it.length }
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
            val number = row.groupValues[1].toIntOrNull() ?: return null
            val body = row.groupValues[2]
            val bytes = encodeForCapacity(number, body, program.basicMode)
            total += bytes?.size ?: return null
        }
        return total
    }

    /** Restore readable separators to a body whose whitespace outside literals has been removed. */
    fun formatSourceBody(compact: String): String =
        if (ProgramRemark.startsLine(compact)) compact else formatStatements(compact)

    /** PB-110 LIST spacing for compact statements, including the original DATA fields. */
    fun formatV2ListBody(compact: String): String =
        if (ProgramRemark.startsLine(compact)) compact else formatStatements(compact, v2List = true)

    private fun formatStatements(compact: String, v2List: Boolean = false): String = buildString {
        var offset = 0
        var previousKeyword: String? = null
        while (offset < compact.length) {
            val char = compact[offset]
            val escapeLength = PbTextCodec.escapeAt(compact, offset)?.length
            val keyword = if (escapeLength == null) sourceKeywords.firstOrNull { compact.startsWith(it, offset) } else null
            val afterKeyword = previousKeyword?.let { previous ->
                previous !in argumentlessKeywords && (
                    char.isLetterOrDigit() || char in "\"#$.+-" || escapeLength != null ||
                        (char == '(' && previous in parenthesizedArguments)
                    )
            } == true
            if (isNotEmpty()) {
                val code = keyword?.let { pb110Tokens.codes[it] ?: pb110Tokens.codes["$it("] }
                val v2Prefix = v2List && keyword != null && (code == null || code >= 0x90)
                val beforeKeyword = keyword in infixKeywords || v2Prefix
                val after = afterKeyword || (v2List && previousKeyword != null && char == ':')
                if (beforeKeyword || after) append(' ')
                // On PB-110, infix TO/STEP can follow a token that already adds a trailing space.
                if (v2List && beforeKeyword && after && (keyword == "TO" || keyword == "STEP")) append(' ')
            }
            if (keyword == "DATA") {
                val start = offset + keyword.length
                var end = start
                var quoted = false
                while (end < compact.length && (quoted || compact[end] != ':')) {
                    if (compact[end] == '"') quoted = !quoted
                    end++
                }
                append(keyword)
                if (!v2List && start < end && !compact[start].isWhitespace() && compact[start] != ',') append(' ')
                append(compact, start, end)
                offset = end
                previousKeyword = null
                continue
            }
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
    fun encodeLine(number: Int, body: String): ByteArray? = encodeLine(number, body, model = null)

    fun encodeCassetteLine(number: Int, body: String, model: PbCassetteModel = PbCassetteModel.PB100): ByteArray? =
        encodeLine(number, body, model)

    fun cassetteCharacter(code: Int): String? = when (code) {
        0x71 -> "\\\\"
        else -> cassetteSymbols[code]?.escape ?: cassetteCharacters[code]?.toString()
    }

    fun cassetteCharacterCode(char: Char): Int? = cassetteAliases[char] ?: Pb100CharacterOrder.encodedCharacter(char)

    fun cassetteCharacterCode(cell: PbCharacter): Int? = Pb100CharacterOrder.encodedCell(cell)

    fun decodeCassetteBody(bytes: ByteArray, model: PbCassetteModel = PbCassetteModel.PB100): String? {
        val table = cassetteTokens(model)
        if (model == PbCassetteModel.PB110 && bytes.firstOrNull()?.toInt()?.and(0xFF) == REM_CODE) {
            return buildString {
                append(ProgramRemark.KEYWORD)
                for (index in 1 until bytes.size) {
                    append(cassetteCharacter(bytes[index].toInt() and 0xFF) ?: return null)
                }
            }
        }
        val compact = buildString {
            var quoted = false
            var data = false
            for (byte in bytes) {
                val code = byte.toInt() and 0xFF
                if (!quoted) {
                    if (code == REM_CODE && !data) return null
                    if (code == DATA_CODE && model == PbCassetteModel.PB110) data = true
                    if (code == 0xFE) data = false
                }
                val token = if (!quoted) table.spellings[code] else null
                append(token ?: (if (!quoted && code == 0xFE) ":" else cassetteCharacter(code)) ?: return null)
                if (code == 0x07) quoted = !quoted
            }
            if (quoted) return null
        }
        return formatSourceBody(compact)
    }

    private fun encodeLine(number: Int, body: String, model: PbCassetteModel?): ByteArray? {
        if (number !in 1..9999) return null
        val cassette = model != null
        val table = when (model) {
            PbCassetteModel.PB100 -> pb100WritingTokens
            PbCassetteModel.PB110 -> pb110Tokens
            null -> capacityTokens
        }
        val first = body.indexOfFirst { it != ' ' && it != '\t' }
        val literalRemark = body.regionMatches(first, ProgramRemark.KEYWORD, 0, ProgramRemark.KEYWORD.length, ignoreCase = true)
        if (literalRemark && !cassette) return null

        fun bcd(part: Int) = ((part / 10 shl 4) or (part % 10)).toByte()
        val encoded = mutableListOf(bcd(number % 100), bcd(number / 100))
        var quoted = false
        var data = false
        var offset = if (literalRemark) {
            encoded += REM_CODE.toByte()
            first + ProgramRemark.KEYWORD.length
        } else 0
        while (offset < body.length) {
            val char = body[offset]
            val statementSeparator = char == ':' && !quoted && !literalRemark
            if (statementSeparator) data = false
            val inLiteral = quoted || literalRemark || data
            if (!inLiteral && (char == ' ' || char == '\t')) {
                offset++
                continue
            }
            if (!inLiteral && model == null && unmapped.any { body.startsWith(it, offset) }) return null
            val escape = PbTextCodec.escapeAt(body, offset) ?: if (cassette && char == '\\') {
                PbSymbol.entries.firstOrNull { body.regionMatches(offset, it.escape, 0, it.escape.length, ignoreCase = true) }
                    ?.let { PbTextCodec.Escape(PbCharacter.Special(it), it.escape.length) }
            } else null
            val comparison = if (inLiteral) null else comparisons.firstOrNull { body.startsWith(it, offset) }
            val keyword = if (inLiteral) null else matchKeyword(table, body, offset, cassette)
            if (keyword?.code == REM_CODE) return null
            val code = when {
                escape != null -> Pb100CharacterOrder.encodedCell(escape.cell)
                comparison != null -> when (comparison) { ">=" -> 0x0B; "<=" -> 0x0D; else -> 0x0F }
                keyword != null -> keyword.code
                statementSeparator -> 0xFE
                cassette && (char != '\\' || inLiteral) -> cassetteCharacterCode(char)
                !cassette -> Pb100CharacterOrder.encodedCharacter(char)
                else -> null
            } ?: return null
            if (!literalRemark && char == '"') quoted = !quoted
            offset += escape?.length ?: comparison?.length ?: keyword?.length ?: 1
            if (keyword?.code == DATA_CODE) {
                data = true
                while (body.getOrNull(offset) == ' ' || body.getOrNull(offset) == '\t') offset++
            }
            encoded += code.toByte()
        }
        if (quoted) return null
        return (encoded + 0xFF.toByte()).toByteArray()
    }

    private data class MatchedKeyword(val code: Int, val length: Int)

    private fun matchKeyword(table: TokenTable, body: String, offset: Int, cassette: Boolean): MatchedKeyword? {
        for (keyword in table.keywords) {
            if (body.regionMatches(offset, keyword, 0, keyword.length, ignoreCase = cassette)) {
                return MatchedKeyword(table.codes.getValue(keyword), keyword.length)
            }
            if (cassette && keyword.endsWith('(') &&
                body.regionMatches(offset, keyword, 0, keyword.length - 1, ignoreCase = true)) {
                var end = offset + keyword.length - 1
                while (body.getOrNull(end) == ' ' || body.getOrNull(end) == '\t') end++
                if (body.getOrNull(end) == '(') return MatchedKeyword(table.codes.getValue(keyword), end - offset + 1)
            }
        }
        return null
    }

    private fun encodeForCapacity(number: Int, body: String, mode: BasicMode): ByteArray? =
        if (mode == BasicMode.V2 || ProgramRemark.startsLine(body)) encodeCassetteLine(number, body, PbCassetteModel.PB110)
        else encodeLine(number, body)

    fun lineSteps(number: Int, body: String, mode: BasicMode = BasicMode.Extended): Int =
        encodeForCapacity(number, body, mode)?.size ?: (3 + PbTextCodec.preview(body).length)
}
