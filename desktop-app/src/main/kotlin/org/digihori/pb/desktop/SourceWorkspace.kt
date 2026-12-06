package org.digihori.pb.desktop

import java.nio.file.Path
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.digihori.pb.core.*
import org.digihori.pb.session.*

data class FailedSource(val path: Path, val encoding: SourceEncoding, val document: SourceDocument, val diagnostics: List<Diagnostic>)
data class WorkspaceSnapshot(
    val loadedPath: Path? = null,
    val loadedRevision: SourceRevision? = null,
    val failedSource: FailedSource? = null,
    val busy: Boolean = false,
    val message: String = "",
    val loadedEncoding: SourceEncoding? = null,
    val estimatedProgramSteps: Int? = null,
)
data class SourceActionResult(val accepted: Boolean, val message: String, val overwrite: SourceOverwrite? = null)

/** Files belong to the desktop host; committing a compiled source belongs to the session actor. */
class SourceWorkspace(private val session: ExecutionSession, private val files: SourceFiles = SourceFiles(),
    private val console: PbConsole? = null,
) {
    private val mutableState = MutableStateFlow(WorkspaceSnapshot())
    val state: StateFlow<WorkspaceSnapshot> = mutableState.asStateFlow()
    private val operation = Mutex()
    private var revision = 0L
    private var opened: SourceFileRead? = null

    suspend fun open(path: Path, encoding: SourceEncoding = SourceEncoding.Utf8): SourceActionResult = operation.withLock {
        openLocked(path, encoding)
    }

    private suspend fun openLocked(path: Path, encoding: SourceEncoding): SourceActionResult {
        val before = session.state.value
        if (before.status == SessionStatus.RUNNING || before.status == SessionStatus.CLOSED) return result(false, "実行中は読込できません。実行を終えてから読み直してください。")
        mutableState.value = state.value.copy(busy = true, message = "読込中…")
        return try {
            val read = withContext(Dispatchers.IO) { files.read(path, encoding) }
            val document = SourceDocument(SourceId(read.path.toUri().toString()), SourceRevision(++revision), read.text)
            val (compiled, estimatedSteps) = withContext(Dispatchers.Default) {
                val compilation = BasicCompiler.compile(document)
                compilation to compilation.program?.let(ProgramCapacity::estimate)
            }
            val program = compiled.program
            if (program == null) {
                mutableState.value = state.value.copy(failedSource = FailedSource(read.path, read.encoding, document, compiled.diagnostics), message = "読込に失敗しました。直前のプログラムを保持しています。")
                return SourceActionResult(false, state.value.message)
            }
            val applied = session.submit(SessionCommand.Load(program, SourceLoadGuard(before.source)), expectedRunId = before.runId)
            if (!applied.accepted) return result(false, "読込中に実行が開始されたか、ソースが変わったため適用しませんでした。もう一度読み込んでください。")
            console?.importSource(program.source.text)
            opened = read
            mutableState.value = WorkspaceSnapshot(read.path, document.revision, message = "読み込みました。", loadedEncoding = read.encoding, estimatedProgramSteps = estimatedSteps)
            SourceActionResult(true, state.value.message)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { result(false, "読込できませんでした: ${failure.message}") }
        finally { mutableState.value = state.value.copy(busy = false) }
    }
    suspend fun loadSample(): SourceActionResult = operation.withLock {
        val before = session.state.value
        if (before.status == SessionStatus.RUNNING || before.status == SessionStatus.CLOSED) return@withLock result(false, "実行中はソースを切り替えられません。")
        val sample = FoundationSample.program()
        val applied = session.submit(SessionCommand.Load(sample, SourceLoadGuard(before.source)), expectedRunId = before.runId)
        if (!applied.accepted) return@withLock result(false, "実行状態が変わったため適用しませんでした。")
        console?.importSource(sample.source.text)
        opened = null
        mutableState.value = WorkspaceSnapshot(loadedRevision = sample.source.revision, message = "内蔵サンプルを読み込みました。", estimatedProgramSteps = ProgramCapacity.estimate(sample))
        SourceActionResult(true, state.value.message)
    }
    suspend fun reload(): SourceActionResult = operation.withLock {
        val source = opened ?: return@withLock result(false, "再読込するファイルがありません。")
        openLocked(source.path, source.encoding)
    }
    internal suspend fun loadPrograms(path: Path): SourceActionResult = operation.withLock {
        val panel = console ?: return@withLock result(false, "プログラムメモリを利用できません。")
        val status = session.state.value.status
        if (status == SessionStatus.RUNNING || status == SessionStatus.CLOSED) {
            return@withLock result(false, "実行を終えてからLOADしてください。")
        }
        mutableState.value = state.value.copy(busy = true, message = "プログラムを読み込み中…")
        try {
            val expected = panel.programBanks()
            val replacements = withContext(Dispatchers.IO) {
                ProgramBankFile.decode(files.read(path).text)
            }
            if (!panel.loadProgramBanks(replacements, expected)) {
                return@withLock result(false, "実行状態やバンクが変わったか、プログラムメモリを保存できませんでした。")
            }
            result(true, "プログラムを読み込みました。")
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { result(false, "LOADできませんでした: ${failure.message}") }
        finally { mutableState.value = state.value.copy(busy = false) }
    }

    internal suspend fun savePrograms(path: Path, overwrite: SourceOverwrite? = null): SourceActionResult =
        operation.withLock {
            val panel = console ?: return@withLock result(false, "プログラムメモリを利用できません。")
            val snapshot = panel.programBanks()
            val banks = snapshot.withIndex().associate { it.index to it.value }
            val document = SourceDocument(SourceId("pb:save-all"), SourceRevision(0), ProgramBankFile.encode(banks))
            saveDocument(document, path, null, overwrite, "プログラムを保存しました。")
        }

    suspend fun saveCopy(path: Path, overwrite: SourceOverwrite? = null): SourceActionResult = operation.withLock {
        val document = session.state.value.source ?: return@withLock result(false, "保存するソースがありません。")
        saveDocument(document, path, opened, overwrite, "実行対象のソースを保存しました。")
    }

    private suspend fun saveDocument(
        document: SourceDocument, path: Path, opened: SourceFileRead?, overwrite: SourceOverwrite?, message: String,
    ): SourceActionResult {
        mutableState.value = state.value.copy(busy = true)
        return try {
            withContext(Dispatchers.IO) { files.saveCopy(document, path, opened, overwrite) }
            result(true, message)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (required: SourceOverwriteRequired) {
            result(false, required.message.orEmpty()).copy(overwrite = required.confirmation)
        }
        catch (failure: Exception) { result(false, "保存できませんでした: ${failure.message}") }
        finally { mutableState.value = state.value.copy(busy = false) }
    }
    private fun result(accepted: Boolean, message: String): SourceActionResult {
        mutableState.value = state.value.copy(message = message)
        return SourceActionResult(accepted, message)
    }
}
