package org.digihori.pb.core

fun Diagnostic.pbErrorNumber(): Int = when (code) {
    "MEMORY_OVERFLOW" -> 1
    "VAL_FORMAT", "DIRECT_ONLY", "CASSETTE_ARGUMENT", "READ_DATA_TYPE" -> 2
    "UNDEFINED_LINE", "UNDEFINED_BANK", "OUT_OF_DATA", "UNDEFINED_DATA_LINE" -> 4
    "INVALID_BANK", "CSR_COLUMN_OUT_OF_RANGE", "MID_ARGUMENT", "SET_ARGUMENT", "DEFM_ARGUMENT", "BEEP_ARGUMENT",
    "RND_POSITION_RANGE", "INVALID_MODE", "ZERO_FOR_STEP" -> 5
    "VARIABLE_TYPE", "UNDEFINED_VARIABLE", "VARIABLE_INDEX_OUT_OF_RANGE", "STRING_CAPACITY" -> 6
    "FOR_STACK_OVERFLOW", "FOR_WITHOUT_NEXT", "NEXT_WITHOUT_FOR", "SUBROUTINE_STACK_OVERFLOW", "RETURN_WITHOUT_GOSUB" -> 7
    "OPTION_UNAVAILABLE" -> 9
    else -> if (kind == DiagnosticKind.SYNTAX) 2 else 3
}

fun Diagnostic.pbErrorText(bank: Int? = null, line: Int? = null): String = buildString {
    append("ERR")
    append(pbErrorNumber())
    if (bank != null && line != null) append(" P${bank}-${line}")
}

fun SourceDocument.pbLineAt(span: SourceSpan): Int? {
    if (span.source != id || span.revision != revision) return null
    val line = lineSpans().lastOrNull { it.start <= span.start } ?: return null
    return slice(line).removePrefix("\uFEFF").trimStart().takeWhile(Char::isDigit).toIntOrNull()
}
