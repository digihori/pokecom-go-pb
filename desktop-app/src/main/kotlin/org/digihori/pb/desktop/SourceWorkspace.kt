package org.digihori.pb.desktop

import java.nio.file.Path
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.digihori.pb.core.*
import org.digihori.pb.session.*

data class FailedSource(val document: SourceDocument, val diagnostics: List<Diagnostic>)
data class WorkspaceSnapshot(
    val loadedPath: Path? = null,
    val loadedRevision: SourceRevision? = null,
    val failedSource: FailedSource? = null,
    val busy: Boolean = false,
    val message: String = "",
)
data class SourceActionResult(val accepted: Boolean, val message: String)

/** Files belong to the desktop host; committing a compiled source belongs to the session actor. */
class SourceWorkspace(private val session: ExecutionSession, private val files: SourceFiles = SourceFiles()) {
    private val mutableState = MutableStateFlow(WorkspaceSnapshot())
    val state: StateFlow<WorkspaceSnapshot> = mutableState.asStateFlow()
    private val operation = Mutex()
    private var revision = 0L
    private var opened: SourceFileRead? = null

    suspend fun open(path: Path): SourceActionResult = operation.withLock {
        val before = session.state.value
        if (before.status == SessionStatus.RUNNING || before.status == SessionStatus.CLOSED) return@withLock result(false, "実行中は読込できません。実行を終えてから読み直してください。")
        mutableState.value = state.value.copy(busy = true, message = "読込中…")
        try {
            val read = withContext(Dispatchers.IO) { files.read(path) }
            val document = SourceDocument(SourceId(read.path.toUri().toString()), SourceRevision(++revision), read.text)
            val compiled = withContext(Dispatchers.Default) { BasicCompiler.compile(document) }
            val program = compiled.program
            if (program == null) {
                mutableState.value = state.value.copy(failedSource = FailedSource(document, compiled.diagnostics), message = "読込に失敗しました。直前のプログラムを保持しています。")
                return@withLock SourceActionResult(false, state.value.message)
            }
            val applied = session.submit(SessionCommand.Load(program), expectedRunId = before.runId, expectedRevision = before.revision)
            if (!applied.accepted) return@withLock result(false, "読込中に実行状態が変わったため適用しませんでした。もう一度読み込んでください。")
            opened = read
            mutableState.value = WorkspaceSnapshot(read.path, document.revision, message = "読み込みました。")
            SourceActionResult(true, state.value.message)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { result(false, "読込できませんでした: ${failure.message}") }
        finally { mutableState.value = state.value.copy(busy = false) }
    }
    suspend fun loadSample(): SourceActionResult = operation.withLock {
        val before = session.state.value
        if (before.status == SessionStatus.RUNNING || before.status == SessionStatus.CLOSED) return@withLock result(false, "実行中はソースを切り替えられません。")
        val sample = FoundationSample.program()
        val applied = session.submit(SessionCommand.Load(sample), expectedRunId = before.runId, expectedRevision = before.revision)
        if (!applied.accepted) return@withLock result(false, "実行状態が変わったため適用しませんでした。")
        opened = null
        mutableState.value = WorkspaceSnapshot(loadedRevision = sample.source.revision, message = "内蔵サンプルを読み込みました。")
        SourceActionResult(true, state.value.message)
    }
    suspend fun reload(): SourceActionResult {
        val path = state.value.loadedPath ?: return result(false, "再読込するファイルがありません。")
        return open(path)
    }
    suspend fun saveCopy(path: Path, overwriteConfirmed: Boolean = false): SourceActionResult = operation.withLock {
        val document = session.state.value.source ?: return@withLock result(false, "保存するソースがありません。")
        mutableState.value = state.value.copy(busy = true)
        try {
            withContext(Dispatchers.IO) { files.saveCopy(document, path, opened, overwriteConfirmed) }
            result(true, "実行対象のソースを保存しました。")
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { result(false, "保存できませんでした: ${failure.message}") }
        finally { mutableState.value = state.value.copy(busy = false) }
    }
    private fun result(accepted: Boolean, message: String): SourceActionResult {
        mutableState.value = state.value.copy(message = message)
        return SourceActionResult(accepted, message)
    }
}
