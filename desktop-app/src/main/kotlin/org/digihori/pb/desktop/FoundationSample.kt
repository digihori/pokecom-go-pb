package org.digihori.pb.desktop

import org.digihori.pb.core.*

/** Built-in BASIC source, compiled using the same path as a loaded file. */
object FoundationSample {
    fun program(): CompiledProgram {
        val document = SourceDocument(SourceId("foundation-sample"), SourceRevision(0), "10 A=1\n20 INPUT B\n30 PRINT B\n40 END\n")
        return BasicCompiler.compile(document).let { compiled ->
            check(compiled.diagnostics.isEmpty()) { compiled.diagnostics.toString() }
            compiled.program!!
        }
    }
}
