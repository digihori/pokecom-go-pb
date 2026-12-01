package org.digihori.pb.core

sealed interface PbCharacter {
    data class Text(val value: Char) : PbCharacter {
        init { require(value.code in 0x20..0x7e && LegacyGlyphs.packed(value.code) != null) { "Unsupported LCD character" } }
    }
    data class Special(val symbol: PbSymbol) : PbCharacter
}

class LcdText(characters: List<PbCharacter>) {
    private val data = characters.toList()
    val length: Int get() = data.size
    operator fun get(index: Int): PbCharacter = data[index]

    fun window(offset: Int = 0): LcdFrame {
        require(offset in 0..(length - LcdFrame.WIDTH).coerceAtLeast(0))
        return LcdFrame(List(LcdFrame.WIDTH) { index -> data.getOrNull(offset + index) ?: PbCharacter.Text(' ') })
    }

    companion object {
        fun plain(text: String): LcdText = LcdText(text.map { PbCharacter.Text(it) })
    }
}

class LcdFrame(characters: List<PbCharacter>) {
    private val data = characters.toList()
    init { require(data.size == WIDTH) }
    operator fun get(index: Int): PbCharacter = data[index]
    companion object {
        const val WIDTH = 12
        fun blank(): LcdFrame = LcdText.plain("").window()
    }
}

/** Five columns with seven visible rows. The imported packed asset remains unchanged. */
class DotGlyph internal constructor(columns: List<Int>) {
    private val data = columns.map { it and 0x7f }
    init { require(data.size == 5) }
    operator fun get(column: Int): Int = data[column]
}

object FixedGlyphs {
    const val SOURCE_COMMIT = "9deb46a3c37c6cc2ae860cfc42df4297a4cf3988"
    val count: Int get() = LegacyGlyphs.codes.size
    fun glyph(character: PbCharacter): DotGlyph = DotGlyph(LegacyGlyphs.columns(when (character) {
        is PbCharacter.Text -> character.value.code
        is PbCharacter.Special -> character.symbol.legacyGlyphId
    }))
}
