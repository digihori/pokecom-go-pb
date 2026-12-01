package pb.evaluation

/** Boundary experiment only: no BASIC keyword tokenization, program records or WAV framing. */
enum class SymbolOperation { Power, GreaterEqual, LessEqual, NotEqual }
data class SymbolDefinition(
    val id: String, val escape: String, val wire: Int, val glyph: Int,
    val expressionSpellings: List<String>, val operation: SymbolOperation?, val stringAliases: List<String>
)
sealed interface SymbolMeaning {
    data class Ordinary(val char: Char) : SymbolMeaning
    data class Special(val id: String) : SymbolMeaning
    data class Operator(val operation: SymbolOperation) : SymbolMeaning
    data object Separator : SymbolMeaning
}
data class LocatedSymbol(val meaning: SymbolMeaning, val start: Int, val end: Int)
class SymbolInputError(val offset: Int, message: String) : IllegalArgumentException("$message at $offset")
object SymbolBoundaryProbe {
    private val definitions = ProbeSymbolRegistry.definitions
    private val byId = definitions.associateBy { it.id }
    private val byWire = definitions.associateBy { it.wire }
    private val ordinary = ProbeSymbolRegistry.ordinaryWireByCodePoint
    private val reverseOrdinary = ordinary.entries.associate { it.value to it.key.toChar() }

    /** Offsets refer to the unchanged UTF-16 source. Reject unknown input rather than silently losing it.
     * Strict rejection and canonical escape output are evaluation policies, not adopted product behavior.
     */
    fun scan(source: String): List<LocatedSymbol> {
        val result = mutableListOf<LocatedSymbol>()
        var quoted = false
        var at = 0
        while (at < source.length) {
            val start = at
            val c = source[at]
            var meaning: SymbolMeaning
            if (c == '\\') {
                if (source.getOrNull(at+1) == '\\') {
                    meaning = SymbolMeaning.Ordinary('\\'); at += 2
                } else {
                    val def = definitions.firstOrNull { source.startsWith(it.escape, at) }
                        ?: throw SymbolInputError(at, "Unknown or incomplete PB escape")
                    meaning = if (!quoted && def.operation != null) SymbolMeaning.Operator(def.operation) else SymbolMeaning.Special(def.id)
                    at += def.escape.length
                }
            } else {
                val alias = definitions.firstNotNullOfOrNull { def ->
                    val spellings = if (quoted) def.stringAliases else def.expressionSpellings
                    spellings.firstOrNull { source.startsWith(it, at) }?.let { def to it }
                }
                if (alias != null) {
                    val (def, spelling) = alias
                    meaning = if (!quoted && def.operation != null) SymbolMeaning.Operator(def.operation) else SymbolMeaning.Special(def.id)
                    at += spelling.length
                } else {
                    if (c.code !in ordinary) throw SymbolInputError(at, "Unsupported PB character")
                    meaning = if (c == ':' && !quoted) SymbolMeaning.Separator else SymbolMeaning.Ordinary(c)
                    if (c == '"') quoted = !quoted
                    at++
                }
            }
            result += LocatedSymbol(meaning, start, at)
        }
        if (quoted) throw SymbolInputError(source.length, "Unclosed string")
        return result
    }
    fun encode(symbols: List<LocatedSymbol>): List<Int> = symbols.map { located -> when (val m = located.meaning) {
        is SymbolMeaning.Ordinary -> ordinary.getValue(m.char.code)
        is SymbolMeaning.Special -> byId.getValue(m.id).wire
        is SymbolMeaning.Operator -> definitions.single { it.operation == m.operation }.wire
        SymbolMeaning.Separator -> 0xFE
    } }
    /** Canonical boundary text; intentionally does not reconstruct original spelling. */
    fun decode(bytes: List<Int>): String = buildString {
        bytes.forEachIndexed { index, byte ->
            when {
                byte == 0xFE -> append(':')
                byte == 0x71 -> append("\\\\")
                byte in byWire -> append(byWire.getValue(byte).escape)
                byte in reverseOrdinary -> append(reverseOrdinary.getValue(byte))
                else -> throw SymbolInputError(index, "Unsupported segment byte: $byte")
            }
        }
    }
    fun glyphColumns(id: String): List<Int> = ProbeGlyphs.columns(byId.getValue(id).glyph)
}
