package org.digihori.pb.core

import kotlin.jvm.JvmInline

@JvmInline
value class SourceId(val value: String) {
    init { require(value.isNotBlank()) }
}

@JvmInline
value class SourceRevision(val value: Long) {
    init { require(value >= 0) }
}

data class SourceSpan(
    val source: SourceId,
    val revision: SourceRevision,
    val start: Int,
    val endExclusive: Int,
) {
    init { require(start >= 0 && endExclusive >= start) }
}

data class SourceDocument(val id: SourceId, val revision: SourceRevision, val text: String) {
    fun span(start: Int, endExclusive: Int): SourceSpan {
        require(endExclusive <= text.length)
        return SourceSpan(id, revision, start, endExclusive)
    }

    /** Physical source lines, with offsets into the original text and without their line terminators. */
    fun lineSpans(): Sequence<SourceSpan> = sequence {
        var start = 0
        for (line in text.lineSequence()) {
            val end = start + line.length
            yield(span(start, end))
            if (end == text.length) break
            start = end + if (text[end] == '\r' && text.getOrNull(end + 1) == '\n') 2 else 1
        }
    }

    fun slice(span: SourceSpan): String {
        require(span.source == id && span.revision == revision) { "Source revision does not match" }
        require(span.endExclusive <= text.length)
        return text.substring(span.start, span.endExclusive)
    }
}

data class InstructionLocation(
    val index: Int,
    val span: SourceSpan,
    val page: Int? = null,
    val lineNumber: Int? = null,
    val ordinalInLine: Int = 0,
) {
    init {
        require(index >= 0 && ordinalInLine >= 0)
        require(page == null || page >= 0)
        require(lineNumber == null || lineNumber > 0)
    }
}

enum class DiagnosticKind { INPUT, SYNTAX, EXECUTION, INTERNAL }

data class Diagnostic(
    val code: String,
    val message: String,
    val kind: DiagnosticKind,
    val span: SourceSpan? = null,
)

class InstructionListing(locations: List<InstructionLocation>) {
    private val data = locations.toList()
    fun entries(): List<InstructionLocation> = data.toList()
    val size: Int get() = data.size
}
