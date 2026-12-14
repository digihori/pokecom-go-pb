package org.digihori.pb.core

/** REM consumes the remainder of a numbered line, including spaces and punctuation. */
object ProgramRemark {
    const val KEYWORD = "REM"

    fun startsLine(body: String): Boolean = body.startsWith(KEYWORD, ignoreCase = true)

    internal fun statementOffset(body: String): Int {
        var quoted = false
        var data = false
        for ((index, char) in body.withIndex()) {
            if (char == '"') quoted = !quoted
            if (quoted) continue
            if (char == ':') data = false
            if (data) continue
            val boundary = index == 0 || body[index - 1].isWhitespace() || body[index - 1] in ":;" ||
                body.regionMatches(index - 4, "THEN", 0, 4, ignoreCase = true)
            if (!boundary) continue
            if (body.startsWith("DATA", index)) data = true
            if (body.regionMatches(index, KEYWORD, 0, KEYWORD.length, ignoreCase = true)) return index
        }
        return -1
    }
}
