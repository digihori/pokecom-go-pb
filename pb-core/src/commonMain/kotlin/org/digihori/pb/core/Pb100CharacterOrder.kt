package org.digihori.pb.core

/** Generated comparison metadata; logical cells and imported glyph IDs remain independent.
 * Source: docs/references/pb100-character-order.json; tools/generate_character_order.py --check.
 */
object Pb100CharacterOrder {
    const val PROFILE = "pb100-published-character-order-v1"
    private val ordinary = mapOf(
        32 to 0x00,
        43 to 0x01,
        45 to 0x02,
        42 to 0x03,
        47 to 0x04,
        33 to 0x06,
        34 to 0x07,
        35 to 0x08,
        36 to 0x09,
        62 to 0x0A,
        61 to 0x0C,
        60 to 0x0E,
        48 to 0x10,
        49 to 0x11,
        50 to 0x12,
        51 to 0x13,
        52 to 0x14,
        53 to 0x15,
        54 to 0x16,
        55 to 0x17,
        56 to 0x18,
        57 to 0x19,
        46 to 0x1A,
        41 to 0x1C,
        40 to 0x1D,
        65 to 0x20,
        66 to 0x21,
        67 to 0x22,
        68 to 0x23,
        69 to 0x24,
        70 to 0x25,
        71 to 0x26,
        72 to 0x27,
        73 to 0x28,
        74 to 0x29,
        75 to 0x2A,
        76 to 0x2B,
        77 to 0x2C,
        78 to 0x2D,
        79 to 0x2E,
        80 to 0x2F,
        81 to 0x30,
        82 to 0x31,
        83 to 0x32,
        84 to 0x33,
        85 to 0x34,
        86 to 0x35,
        87 to 0x36,
        88 to 0x37,
        89 to 0x38,
        90 to 0x39,
        97 to 0x40,
        98 to 0x41,
        99 to 0x42,
        100 to 0x43,
        101 to 0x44,
        102 to 0x45,
        103 to 0x46,
        104 to 0x47,
        105 to 0x48,
        106 to 0x49,
        107 to 0x4A,
        108 to 0x4B,
        109 to 0x4C,
        110 to 0x4D,
        111 to 0x4E,
        112 to 0x4F,
        113 to 0x50,
        114 to 0x51,
        115 to 0x52,
        116 to 0x53,
        117 to 0x54,
        118 to 0x55,
        119 to 0x56,
        120 to 0x57,
        121 to 0x58,
        122 to 0x59,
        63 to 0x5C,
        44 to 0x5D,
        59 to 0x5E,
        58 to 0x5F,
        64 to 0x64,
        37 to 0x70,
        92 to 0x71,
        91 to 0x73,
        38 to 0x74,
        95 to 0x75,
        39 to 0x76,
        93 to 0x78,
        94 to 0x05,
    )
    internal fun hasOrdinaryCode(char: Char): Boolean = char.code in ordinary
    internal fun encodedCharacter(char: Char): Int? = ordinary[char.code]
    internal fun encodedCell(cell: PbCharacter): Int? = when (cell) {
        is PbCharacter.Text -> encodedCharacter(cell.value)
        is PbCharacter.Special -> rank(cell)
    }

    private fun rank(cell: PbCharacter): Int = when (cell) {
        is PbCharacter.Text -> ordinary[cell.value.code] ?: throw CharacterOrderFailure("Character has no PB-100 comparison rank")
        is PbCharacter.Special -> when (cell.symbol) {
            PbSymbol.UP_ARROW -> 0x05
            PbSymbol.GREATER_EQUAL -> 0x0B
            PbSymbol.LESS_EQUAL -> 0x0D
            PbSymbol.NOT_EQUAL -> 0x0F
            PbSymbol.PI -> 0x1B
            PbSymbol.NEGATIVE_EXPONENT -> 0x1E
            PbSymbol.POSITIVE_EXPONENT -> 0x1F
            PbSymbol.CIRCLE -> 0x60
            PbSymbol.SIGMA -> 0x61
            PbSymbol.DEGREE -> 0x62
            PbSymbol.TRIANGLE -> 0x63
            PbSymbol.MULTIPLY_SIGN -> 0x65
            PbSymbol.DIVIDE_SIGN -> 0x66
            PbSymbol.SPADE -> 0x67
            PbSymbol.LEFT_ARROW -> 0x68
            PbSymbol.HEART -> 0x69
            PbSymbol.DIAMOND -> 0x6A
            PbSymbol.CLUB -> 0x6B
            PbSymbol.MU -> 0x6C
            PbSymbol.OMEGA -> 0x6D
            PbSymbol.DOWN_ARROW -> 0x6E
            PbSymbol.RIGHT_ARROW -> 0x6F
            PbSymbol.SQUARE -> 0x72
            PbSymbol.DOT -> 0x77
            PbSymbol.BOX -> 0x79
        }
    }
    /** Lexicographic PB character-code order; shorter equal prefix sorts first. No case folding. */
    fun compare(left: LcdText, right: LcdText): Int {
        // Validate whole values before returning, so an unmapped suffix is never silently ignored.
        val a = List(left.length) { rank(left[it]) }; val b = List(right.length) { rank(right[it]) }
        for (index in 0 until minOf(a.size, b.size)) {
            val comparison = a[index].compareTo(b[index])
            if (comparison != 0) return comparison
        }
        return a.size.compareTo(b.size)
    }
}
class CharacterOrderFailure(message: String) : IllegalArgumentException(message)
