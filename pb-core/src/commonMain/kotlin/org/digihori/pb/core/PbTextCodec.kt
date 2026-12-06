package org.digihori.pb.core

sealed interface PbTextDecoding {
    data class Value(val text: LcdText) : PbTextDecoding
    /** Offsets are UTF-16 positions in the supplied text, without any source quoting. */
    data class Invalid(val code: String, val message: String, val start: Int, val endExclusive: Int) : PbTextDecoding
}

/** Shared source/input boundary. Neither tokenizes expressions nor exposes cassette/font codes. */
object PbTextCodec {
    const val MAX_SOURCE_CHARACTERS = 8192
    data class Escape(val cell: PbCharacter, val length: Int)

    /** A recognized escape beginning at a UTF-16 offset, including a doubled backslash. */
    fun escapeAt(text: String, offset: Int): Escape? {
        if (text.getOrNull(offset) != '\\') return null
        if (text.getOrNull(offset + 1) == '\\') return Escape(PbCharacter.Text('\\'), 2)
        val symbol = PbSymbol.entries.firstOrNull { text.startsWith(it.escape, offset) } ?: return null
        return Escape(PbCharacter.Special(symbol), symbol.escape.length)
    }

    fun decodeEscaped(text: String): PbTextDecoding {
        if (text.length > MAX_SOURCE_CHARACTERS) return PbTextDecoding.Invalid("STRING_RESOURCE_LIMIT", "Text exceeds the host input limit", 0, text.length)
        return decode(text, preview = false)
    }

    /** The editor can show complete escapes while the user is still typing another one. */
    fun preview(text: String): LcdText = (decode(text, preview = true) as PbTextDecoding.Value).text

    private fun decode(text: String, preview: Boolean): PbTextDecoding {
        val cells = mutableListOf<PbCharacter>()
        var offset = 0
        while (offset < text.length) {
            val char = text[offset]
            val escape = escapeAt(text, offset)
            if (escape != null) {
                cells += escape.cell
                offset += escape.length
                continue
            }
            if (char == '\\' && !preview) {
                return PbTextDecoding.Invalid("INVALID_ESCAPE", "Unknown or incomplete PB escape", offset, minOf(offset + 3, text.length))
            }
            val width = if (char.isHighSurrogate() && text.getOrNull(offset + 1)?.isLowSurrogate() == true) 2 else 1
            cells += if (char == '^') PbCharacter.Special(PbSymbol.UP_ARROW) else try {
                PbCharacter.Text(char)
            } catch (_: IllegalArgumentException) {
                if (!preview) return PbTextDecoding.Invalid("UNSUPPORTED_CHARACTER", "Character cannot be displayed by the PB LCD", offset, offset + width)
                PbCharacter.Text('?')
            }
            offset += width
        }
        return PbTextDecoding.Value(LcdText(cells))
    }
}
