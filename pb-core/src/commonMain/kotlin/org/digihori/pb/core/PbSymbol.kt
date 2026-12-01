package org.digihori.pb.core

// Logical symbols. The enum ordinal is never a PB wire code or glyph identity.
// Imported from docs/references/symbol-definitions-draft.json; mapping stays provisional.
enum class PbSymbol(val escape: String, internal val legacyGlyphId: Int) {
    UP_ARROW("\\UA", 0x5E),
    GREATER_EQUAL("\\GE", 0xF5),
    LESS_EQUAL("\\LE", 0xF4),
    NOT_EQUAL("\\NE", 0xF2),
    PI("\\PI", 0xF3),
    NEGATIVE_EXPONENT("\\EM", 0xF1),
    POSITIVE_EXPONENT("\\EX", 0xF0),
    CIRCLE("\\CI", 0xE0),
    SIGMA("\\SG", 0xEC),
    DEGREE("\\DG", 0xEB),
    TRIANGLE("\\TR", 0xE2),
    MULTIPLY_SIGN("\\CR", 0xE3),
    DIVIDE_SIGN("\\DV", 0xE4),
    SPADE("\\SP", 0xE5),
    LEFT_ARROW("\\LA", 0xF6),
    HEART("\\HT", 0xE6),
    DIAMOND("\\DI", 0xE7),
    CLUB("\\CL", 0xE8),
    MU("\\MU", 0xEE),
    OMEGA("\\OM", 0xED),
    DOWN_ARROW("\\DA", 0xF7),
    RIGHT_ARROW("\\RA", 0xF8),
    SQUARE("\\SQ", 0xE1),
    DOT("\\DT", 0xEA),
    BOX("\\BX", 0xE9);
}
