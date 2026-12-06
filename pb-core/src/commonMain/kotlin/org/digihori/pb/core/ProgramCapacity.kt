package org.digihori.pb.core

/** Single-page estimate for compiled source under the published program encoding model. */
object ProgramCapacity {
    const val STANDARD = 544
    const val EXPANDED = 1568

    // Spellings from docs/references/pb-reserved-codes.json, longest first when matching.
    private val keywords = """
        SIN COS TAN ASN ACS ATN LOG LN EXP SQR INT FRAC ABS SGN RND RAN# LEN( VAL( MID( KEY CSR TO STEP
        THEN FOR NEXT GOTO GOSUB RETURN IF PRINT INPUT MODE STOP END VAC SET PUT GET DEFM SAVE LOAD VAR LIST RUN CLEAR
    """.trim().split(Regex("\\s+")).sortedByDescending { it.length }
    private val unmapped = listOf("MID$", "STR$", "KEY$", "PI")
    private val comparisons = listOf(">=", "<=", "<>", "!=")
    private val numberedLine = Regex("^[ \\t]*[0-9]+[ \\t]*(.*)$")

    fun estimate(program: CompiledProgram): Int? {
        val source = program.source
        var total = 0
        for (line in source.lineSpans()) {
            val text = source.slice(line).let { if (line.start == 0) it.removePrefix("\uFEFF") else it }
            if (text.isBlank()) continue
            val body = numberedLine.matchEntire(text)?.groupValues?.get(1) ?: return null
            total += (bodySteps(body) ?: return null) + 3
        }
        return total
    }

    private fun bodySteps(body: String): Int? {
        var quoted = false
        var offset = 0
        var steps = 0
        while (offset < body.length) {
            val char = body[offset]
            if (!quoted && (char == ' ' || char == '\t')) {
                offset++
                continue
            }
            if (!quoted && (char in 'a'..'z' || unmapped.any { body.startsWith(it, offset) })) return null
            val width = when {
                char == '\\' -> PbTextCodec.escapeAt(body, offset)?.length ?: return null
                char == '"' -> { quoted = !quoted; 1 }
                quoted -> if (Pb100CharacterOrder.hasOrdinaryCode(char)) 1 else return null
                else -> comparisons.firstOrNull { body.startsWith(it, offset) }?.length
                    ?: keywords.firstOrNull { body.startsWith(it, offset) }?.length
                    ?: if (char == ':' || Pb100CharacterOrder.hasOrdinaryCode(char)) 1 else return null
            }
            offset += width
            steps++
        }
        return steps.takeUnless { quoted }
    }

}
