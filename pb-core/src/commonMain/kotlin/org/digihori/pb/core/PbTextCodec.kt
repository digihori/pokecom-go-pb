package org.digihori.pb.core

sealed interface PbTextDecoding {
    data class Value(val text: LcdText) : PbTextDecoding
    /** Offsets are UTF-16 positions in the supplied text, without any source quoting. */
    data class Invalid(val code: String, val message: String, val start: Int, val endExclusive: Int) : PbTextDecoding
}

/** Shared source/input boundary. Neither tokenizes expressions nor exposes cassette/font codes. */
object PbTextCodec {
    const val MAX_SOURCE_CHARACTERS = 8192
    fun decodeEscaped(text: String): PbTextDecoding {
        if (text.length > MAX_SOURCE_CHARACTERS) return PbTextDecoding.Invalid("STRING_RESOURCE_LIMIT", "Text exceeds the host input limit", 0, text.length)
        val cells = mutableListOf<PbCharacter>(); var i = 0
        while (i < text.length) {
            val start = i; val char = text[i]
            if (char == '\\') {
                if (text.getOrNull(i + 1) == '\\') { cells += PbCharacter.Text('\\'); i += 2 }
                else {
                    val symbol = PbSymbol.entries.firstOrNull { text.startsWith(it.escape, i) }
                        ?: return PbTextDecoding.Invalid("INVALID_ESCAPE", "Unknown or incomplete PB escape", i, minOf(i + 3, text.length))
                    cells += PbCharacter.Special(symbol); i += symbol.escape.length
                }
            } else {
                if (char == '^') cells += PbCharacter.Special(PbSymbol.UP_ARROW)
                else try { cells += PbCharacter.Text(char) }
                catch (_: IllegalArgumentException) { return PbTextDecoding.Invalid("UNSUPPORTED_CHARACTER", "Character cannot be displayed by the PB LCD", start, start + 1) }
                i++
            }
        }
        return PbTextDecoding.Value(LcdText(cells))
    }
}
