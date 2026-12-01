package pb.evaluation

/** Logical LCD cells; legacy glyph IDs are resolved only at the rendering boundary. */
sealed interface ProbeCell {
    data class Ordinary(val char: Char) : ProbeCell
    data class Special(val id: String) : ProbeCell
}
object DisplayTextProbe {
    fun literal(text: String): List<ProbeCell> = SymbolBoundaryProbe.scan("\"$text\"").drop(1).dropLast(1).map {
        when (val m = it.meaning) {
            is SymbolMeaning.Ordinary -> ProbeCell.Ordinary(m.char)
            is SymbolMeaning.Special -> ProbeCell.Special(m.id)
            else -> error("Not a literal character")
        }
    }
    fun plain(text: String): List<ProbeCell> = text.map { ProbeCell.Ordinary(it) }
    fun columns(cell: ProbeCell): List<Int> = when (cell) {
        is ProbeCell.Ordinary -> ProbeGlyphs.columns(cell.char)
        is ProbeCell.Special -> SymbolBoundaryProbe.glyphColumns(cell.id)
    }
}
