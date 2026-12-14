package org.digihori.pb.desktop

import java.nio.file.Path
import java.util.Base64
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.takeWhile
import org.digihori.pb.core.*
import org.digihori.pb.session.*

/** A line-oriented UTF-8 connection for the first VS Code host prototype. */
internal fun runEditorBridge(path: Path) = runBlocking {
    val file = SourceFiles().read(path, SourceEncoding.Utf8)
    val document = SourceDocument(SourceId(file.path.toUri().toString()), SourceRevision(1), file.text)
    val compilation = BasicCompiler.compile(document, mode = AtelierSettings().loadBasicMode())
    val program = compilation.program
    if (program == null) {
        compilation.diagnostics.forEach { println(it.editorLine()) }
        return@runBlocking
    }

    val session = ExecutionSession(this, onBeep = this::playBasicBeep)
    check(session.submit(SessionCommand.Load(program)).accepted)
    check(session.submit(SessionCommand.Start).accepted)
    val reader = System.`in`.bufferedReader(Charsets.UTF_8)
    val commands = launch(Dispatchers.IO) {
        // Closing the child process or its stdin ends the editor run.
        while (true) {
            val line = runInterruptible { reader.readLine() } ?: break
            val fields = line.split('\t', limit = 4)
            val snapshot = session.state.value
            val command = when (fields.first()) {
                "STOP" -> SessionCommand.EndRun
                "INPUT" -> {
                    val request = snapshot.input
                    val value = fields.getOrNull(3)?.let { encoded ->
                        runCatching { Base64.getDecoder().decode(encoded).toString(Charsets.UTF_8) }.getOrNull()
                    }
                    if (request?.id?.toString() != fields.getOrNull(1) ||
                        request?.runId?.toString() != fields.getOrNull(2) || value == null
                    ) null
                    else (prepareInput(checkNotNull(request), value) as? InputPreparation.Ready)?.command
                }
                else -> null
            }
            val reply = command?.let { session.submit(it, expectedRunId = snapshot.runId) }
            if (reply?.accepted != true) println("REJECTED\t${reply?.rejection ?: "INVALID_INPUT"}")
        }
        session.close()
    }
    try {
        session.state.takeWhile { it.status != SessionStatus.CLOSED }.collect { snapshot ->
            val lcd = (0 until LcdFrame.WIDTH).joinToString("") { index ->
                val glyph = FixedGlyphs.glyph(snapshot.lcd[index])
                (0 until 5).joinToString("") { glyph[it].toString(16).padStart(2, '0') }
            }
            println(listOf("STATE", snapshot.status, snapshot.runId, snapshot.input?.id ?: "", snapshot.input?.target?.name.orEmpty(),
                snapshot.nextInstruction?.span?.start ?: "", snapshot.nextInstruction?.span?.endExclusive ?: "",
                lcd).joinToString("\t"))
            snapshot.diagnostic?.let { println(it.editorLine()) }
        }
    } finally {
        commands.cancel()
        withContext(NonCancellable) { session.close() }
    }
}

private fun Diagnostic.editorLine(): String =
    listOf("DIAGNOSTIC", span?.start ?: "", span?.endExclusive ?: "", code,
        Base64.getEncoder().encodeToString(message.toByteArray(Charsets.UTF_8))).joinToString("\t")
