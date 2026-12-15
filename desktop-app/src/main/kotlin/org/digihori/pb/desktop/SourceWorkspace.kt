package org.digihori.pb.desktop

import java.nio.file.Path
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.digihori.pb.core.*
import org.digihori.pb.session.*

data class FailedSource(val path: Path, val encoding: SourceEncoding, val document: SourceDocument, val diagnostics: List<Diagnostic>)
enum class SourceSync { Current, LocalChanges, Pending, Conflict, Error }

data class WorkspaceSnapshot(
    val loadedPath: Path? = null,
    val loadedRevision: SourceRevision? = null,
    val failedSource: FailedSource? = null,
    val busy: Boolean = false,
    val message: String = "",
    val loadedEncoding: SourceEncoding? = null,
    val estimatedProgramSteps: Int? = null,
    val bankLoadRunId: Long? = null,
    val sync: SourceSync? = null,
    val syncDetail: String? = null,
    val programSavePath: Path? = null,
)
data class SourceActionResult(
    val accepted: Boolean, val message: String, val overwrite: SourceOverwrite? = null,
    val requiresDiscardConfirmation: Boolean = false,
)

internal data class PreparedProgramLoad(
    val path: Path?,
    val targetBank: Int?,
    val replacements: Map<Int, String>,
    val expected: List<String>,
    val source: SourceFileRead? = null,
)

internal data class ProgramSaveTarget(val source: SourceFileRead, val originalBank: Int?)

internal data class PreparedProgramSave(
    val target: ProgramSaveTarget,
    val bank: Int?,
    val text: String,
) {
    val needsConfirmation: Boolean get() = bank != target.originalBank || text.isEmpty()
}

/** Files belong to the desktop host; committing a compiled source belongs to the session actor. */
class SourceWorkspace(private val session: ExecutionSession, private val files: SourceFiles = SourceFiles(),
    private val console: PbConsole? = null,
) {
    private val mutableState = MutableStateFlow(WorkspaceSnapshot())
    val state: StateFlow<WorkspaceSnapshot> = mutableState.asStateFlow()
    private val operation = Mutex()
    private var revision = 0L
    private var singleProgramLoaded = false
    private var opened: SourceFileRead? = null
    private var programSaveTarget: ProgramSaveTarget? = null
    private data class LinkedFile(
        val source: SourceFileRead,
        val banks: Map<Int, String>,
        val bankFile: Boolean,
        val originalBank: Int? = if (bankFile) null else banks.keys.single(),
    )
    private var linked: LinkedFile? = null
    private var failedFingerprint: String? = null
    private var observedFingerprint: String? = null
    private var loadedBanks: List<String>? = null
    private var observedClearCount = console?.state?.value?.clearAllCount

    internal suspend fun changeBasicMode(mode: BasicMode): Boolean = operation.withLock {
        val panel = console ?: return@withLock false
        if (!panel.changeBasicMode(mode)) return@withLock false
        val failed = state.value.failedSource
        if (failed != null) {
            val checked = BasicCompiler.compile(failed.document, mode = mode)
            mutableState.value = state.value.copy(
                failedSource = failed.copy(diagnostics = checked.diagnostics).takeIf { checked.diagnostics.isNotEmpty() },
            )
            failedFingerprint = null
            observedFingerprint = null
        }
        true
    }

    internal suspend fun reconcileProgramClear() = operation.withLock { detachAfterClear() }

    private fun detachAfterClear() {
        val count = console?.state?.value?.clearAllCount
        if (count == observedClearCount) return
        observedClearCount = count
        linked = null
        opened = null
        if (programSaveTarget == null) loadedBanks = null
        singleProgramLoaded = false
        observedFingerprint = null
        failedFingerprint = null
        mutableState.value = WorkspaceSnapshot(programSavePath = programSaveTarget?.source?.path)
    }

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
                val compilation = BasicCompiler.compile(document, mode = console?.state?.value?.basicMode ?: BasicMode.Extended)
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
            linked = null
            programSaveTarget = null
            opened = read
            mutableState.value = WorkspaceSnapshot(read.path, document.revision, message = "読み込みました。", loadedEncoding = read.encoding, estimatedProgramSteps = estimatedSteps)
            SourceActionResult(true, state.value.message)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { result(false, "読込できませんでした: ${failure.message}") }
        finally { mutableState.value = state.value.copy(busy = false) }
    }
    suspend fun reload(): SourceActionResult = operation.withLock {
        val source = opened ?: return@withLock result(false, "再読込するファイルがありません。")
        openLocked(source.path, source.encoding)
    }
    internal suspend fun loadPrograms(path: Path, discardLocal: Boolean = false): SourceActionResult = loadBanks(path, discardLocal) {
        withContext(Dispatchers.IO) {
            val text = files.read(path).text
            ProgramBankFile.decode(text) to !ProgramBankFile.hasBankHeadings(text)
        }
    }

    internal suspend fun loadCassettePrograms(path: Path?, program: CassetteProgram): SourceActionResult =
        loadBanks(path) { program.banks to (program.format == "SAVE") }

    internal suspend fun prepareProgramLoad(path: Path, bank: Int): PreparedProgramLoad = operation.withLock {
        val panel = checkNotNull(console)
        val expected = panel.programBanks()
        val source = withContext(Dispatchers.IO) { files.read(path) }
        val replacements = ProgramBankFile.replacementsForOpen(source.text, bank)
        PreparedProgramLoad(source.path, bank.takeIf { replacements.size == 1 }, replacements, expected, source)
    }

    internal suspend fun needsProgramLoadConfirmation(load: PreparedProgramLoad): Boolean = operation.withLock {
        val panel = checkNotNull(console)
        val banks = panel.programBanks()
        val baseline = linked?.banks ?: loadedBanks?.withIndex()?.associate { it.index to it.value }.orEmpty()
        currentProgramSaveTarget() != null && (
            load.replacements.keys.any { bank -> baseline[bank]?.let { it != banks[bank] } == true } ||
                panel.hasProgramDraft(load.replacements.keys)
            )
    }

    internal suspend fun closeProgramFile(discardLocal: Boolean = false): SourceActionResult = operation.withLock {
        detachAfterClear()
        if (currentProgramSaveTarget() == null) return@withLock result(false, "開いているファイルがありません。")
        val panel = checkNotNull(console)
        val banks = panel.programBanks()
        if (!discardLocal && (hasLocalChanges(panel, banks) || panel.hasProgramDraft(banks.indices.toSet()))) {
            return@withLock confirmDiscard()
        }
        linked = null
        programSaveTarget = null
        loadedBanks = null
        failedFingerprint = null
        observedFingerprint = null
        mutableState.value = WorkspaceSnapshot()
        result(true, "ファイルを閉じました。")
    }

    internal suspend fun prepareCassetteLoad(path: Path?, program: CassetteProgram, bank: Int): PreparedProgramLoad =
        operation.withLock {
            prepareLoad(path, bank.takeIf { program.format == "SAVE" }, program.banks, checkNotNull(console).programBanks())
        }

    private fun prepareLoad(path: Path?, bank: Int?, banks: Map<Int, String>, expected: List<String>): PreparedProgramLoad {
        val replacements = if (bank == null) expected.indices.associateWith { banks[it].orEmpty() }
        else mapOf(bank to banks[0].orEmpty())
        return PreparedProgramLoad(path, bank, replacements, expected)
    }

    internal suspend fun loadPreparedPrograms(load: PreparedProgramLoad): SourceActionResult =
        applyPreparedProgramLoad(load, protectDraft = false)

    internal suspend fun applyPreparedProgramLoad(load: PreparedProgramLoad, protectDraft: Boolean): SourceActionResult = operation.withLock {
        detachAfterClear()
        val panel = checkNotNull(console)
        val installed = panel.replaceProgramBanks(load.replacements, load.expected, protectDraft = protectDraft)
            ?: return@withLock result(false, "実行状態やバンクが変わったか、プログラムメモリを保存できませんでした。")
        recordLoadedBanks(load.path, installed, load.targetBank != null)
        load.source?.let { setProgramSaveTarget(ProgramSaveTarget(it, load.targetBank)) }
        SourceActionResult(true, state.value.message)
    }

    internal suspend fun cassetteSource(bank: Int?): String? = operation.withLock {
        val panel = checkNotNull(console)
        val banks = panel.programBanks()
        val selection = if (bank == null) banks.indices.toSet() else setOf(bank)
        require(!panel.hasProgramDraft(selection)) { "Confirm the edited line with EXE before exporting." }
        if (selection.all { banks[it].isBlank() }) null
        else if (bank != null) banks[bank]
        else ProgramBankFile.encode(banks.withIndex().associate { it.index to it.value })
    }

    internal suspend fun sourceForTransfer(): String? = operation.withLock {
        detachAfterClear()
        val panel = console ?: return@withLock null
        val current = linked
        val banks = panel.programBanks()
        if (current != null) {
            require(!panel.hasProgramDraft(current.banks.keys)) { "Confirm the edited line with EXE before exporting." }
            if (!current.bankFile) return@withLock banks[current.banks.keys.single()]
            return@withLock ProgramBankFile.encode(current.banks.keys.associateWith { banks[it] })
        }
        require(!panel.hasProgramDraft(banks.indices.toSet())) { "Confirm the edited line with EXE before exporting." }
        if (banks.all(String::isBlank)) null
        else if (singleProgramLoaded && banks.drop(1).all(String::isBlank)) banks[0]
        else ProgramBankFile.encode(banks.withIndex().associate { it.index to it.value })
    }

    private suspend fun loadBanks(
        path: Path?,
        discardLocal: Boolean = false,
        read: suspend () -> Pair<Map<Int, String>, Boolean>,
    ): SourceActionResult = operation.withLock {
        detachAfterClear()
        val panel = console ?: return@withLock result(false, "プログラムメモリを利用できません。")
        val expected = panel.programBanks()
        if (!discardLocal && (hasLocalChanges(panel, expected) || panel.hasProgramDraft(expected.indices.toSet()))) {
            return@withLock confirmDiscard()
        }
        val status = session.state.value.status
        if (status == SessionStatus.RUNNING || status == SessionStatus.CLOSED) {
            return@withLock result(false, "実行を終えてからLOADしてください。")
        }
        mutableState.value = state.value.copy(busy = true, message = "プログラムを読み込み中…")
        try {
            val (replacements, singleProgram) = read()
            val installed = panel.replaceProgramBanks(expected.indices.associateWith { replacements[it].orEmpty() },
                expected, protectDraft = !discardLocal)
                ?: return@withLock result(false, "実行状態やバンクが変わったか、プログラムメモリを保存できませんでした。")
            recordLoadedBanks(path, installed, singleProgram)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { result(false, "LOADできませんでした: ${failure.message}") }
        finally { mutableState.value = state.value.copy(busy = false) }
    }

    private fun recordLoadedBanks(path: Path?, installed: List<String>, singleProgram: Boolean): SourceActionResult {
        opened = null
        linked = null
        programSaveTarget = null
        loadedBanks = installed
        singleProgramLoaded = singleProgram
        mutableState.value = WorkspaceSnapshot(loadedPath = path, loadedRevision = SourceRevision(++revision),
            bankLoadRunId = session.state.value.runId)
        return result(true, "プログラムを読み込みました。")
    }

    internal suspend fun openLinked(path: Path, discardLocal: Boolean = false): SourceActionResult = operation.withLock {
        detachAfterClear()
        val panel = checkNotNull(console)
        val expected = panel.programBanks()
        if (!discardLocal && (hasLocalChanges(panel, expected) || panel.hasProgramDraft(expected.indices.toSet()))) {
            return@withLock confirmDiscard()
        }
        try {
            val read = withContext(Dispatchers.IO) { files.read(path) }
            applyLinked(panel, read, expected, protectDraft = !discardLocal)
        } catch (failure: IOException) {
            result(false, failure.message.orEmpty())
        }
    }

    internal suspend fun syncLinked(discardLocal: Boolean = false, endRun: Boolean = false): SourceActionResult? = operation.withLock {
        detachAfterClear()
        val current = linked ?: return@withLock null
        val panel = checkNotNull(console)
        val banks = panel.programBanks()
        val dirty = locallyChanged(panel, current, banks)
        val read = try {
            withContext(Dispatchers.IO) { files.read(current.source.path, current.source.encoding) }
        } catch (failure: IOException) {
            observedFingerprint = null
            setSync(if (dirty) SourceSync.Conflict else SourceSync.Error, failure.message)
            return@withLock null
        }
        if (read.fingerprint == current.source.fingerprint && !discardLocal) {
            observedFingerprint = null
            setSync(if (dirty) SourceSync.LocalChanges else SourceSync.Current)
            return@withLock null
        }
        if (dirty && !discardLocal) {
            setSync(SourceSync.Conflict)
            return@withLock null
        }
        val stable = observedFingerprint == read.fingerprint
        observedFingerprint = read.fingerprint
        if (!stable && !discardLocal && !endRun) {
            setSync(SourceSync.Pending)
            return@withLock null
        }
        val run = session.state.value
        if (run.status == SessionStatus.RUNNING) {
            if (!endRun || !session.submit(SessionCommand.EndRun, run.runId).accepted) {
                setSync(SourceSync.Pending)
                return@withLock null
            }
        }
        if (failedFingerprint == read.fingerprint && state.value.sync == SourceSync.Error && !discardLocal && !endRun)
            return@withLock null
        val outcome = applyLinked(panel, read, banks, current, protectDraft = !discardLocal)
        if (!outcome.accepted && session.state.value.status == SessionStatus.RUNNING) setSync(SourceSync.Pending)
        return@withLock outcome
    }

    private suspend fun applyLinked(
        panel: PbConsole,
        read: SourceFileRead,
        expected: List<String>,
        previous: LinkedFile? = null,
        protectDraft: Boolean = true,
    ): SourceActionResult {
        val bankFile = read.text.lineSequence().any { bankHeading.matches(it.trim().removePrefix("\uFEFF")) }
        val plainBank = previous?.takeUnless { it.bankFile }?.banks?.keys?.single() ?: panel.state.value.area
        val replacements = try {
            if (previous != null && bankFile != previous.bankFile) {
                return rejectLinked(read, "バンク見出しの形式が変わりました。ファイルを開き直してください。", true)
            }
            if (!bankFile && read.text.removePrefix("\uFEFF").isBlank()) mapOf(plainBank to "")
            else {
                val decoded = ProgramBankFile.decode(read.text)
                if (bankFile) expected.indices.associateWith { decoded[it].orEmpty() }
                else mapOf(plainBank to decoded.getValue(0))
            }
        } catch (failure: IllegalArgumentException) {
            return rejectLinked(read, failure.message.orEmpty(), previous != null)
        }
        for ((bank, source) in replacements) {
            if (source.isBlank()) continue
            val document = SourceDocument(SourceId(read.path.toUri().toString()), SourceRevision(++revision), source)
            val compilation = withContext(Dispatchers.Default) { BasicCompiler.compile(document, page = bank, mode = panel.state.value.basicMode) }
            if (compilation.program == null) {
                mutableState.value = state.value.copy(failedSource = FailedSource(read.path, read.encoding, document, compilation.diagnostics))
                return rejectLinked(read, compilation.diagnostics.first().message, previous != null)
            }
        }
        val installed = panel.replaceProgramBanks(replacements, expected, protectDraft)
            ?: return rejectLinked(read, "実行状態やソースが変わったか、プログラムメモリを保存できませんでした。", previous != null, rememberFailure = false)
        linked = LinkedFile(read, replacements.keys.associateWith { installed[it] }, bankFile,
            if (previous != null) previous.originalBank else plainBank.takeUnless { bankFile })
        programSaveTarget = null
        loadedBanks = null
        opened = null
        failedFingerprint = null
        observedFingerprint = null
        mutableState.value = WorkspaceSnapshot(loadedPath = read.path, loadedRevision = SourceRevision(++revision),
            loadedEncoding = read.encoding, bankLoadRunId = session.state.value.runId, sync = SourceSync.Current, programSavePath = read.path)
        return result(true, "読み込みました。")
    }

    private fun rejectLinked(read: SourceFileRead, message: String, refresh: Boolean, rememberFailure: Boolean = true): SourceActionResult {
        if (refresh) {
            failedFingerprint = read.fingerprint.takeIf { rememberFailure }
            setSync(SourceSync.Error, message)
        }
        return result(false, message)
    }

    private fun setSync(sync: SourceSync, detail: String? = null) {
        mutableState.value = state.value.copy(sync = sync, syncDetail = detail,
            failedSource = state.value.failedSource.takeIf { sync == SourceSync.Error })
    }

    private suspend fun locallyChanged(panel: PbConsole, current: LinkedFile, banks: List<String>): Boolean =
        current.banks.any { (bank, source) -> banks[bank] != source } || panel.hasProgramDraft(current.banks.keys)

    private suspend fun hasLocalChanges(panel: PbConsole, banks: List<String>): Boolean =
        linked?.let { locallyChanged(panel, it, banks) } ?: (loadedBanks?.let { it != banks } == true)

    private fun confirmDiscard(): SourceActionResult =
        result(false, "開いているファイルに未保存の変更があります。").copy(requiresDiscardConfirmation = true)

    private fun currentProgramSaveTarget(): ProgramSaveTarget? =
        programSaveTarget ?: linked?.let { ProgramSaveTarget(it.source, it.originalBank) }

    private fun setProgramSaveTarget(target: ProgramSaveTarget) {
        programSaveTarget = target
        mutableState.value = state.value.copy(programSavePath = target.source.path)
    }

    internal suspend fun prepareProgramSave(bank: Int): PreparedProgramSave = operation.withLock {
        detachAfterClear()
        val target = checkNotNull(currentProgramSaveTarget()) { "上書き先のファイルがありません。" }
        val selectedBank = bank.takeIf { target.originalBank != null }
        PreparedProgramSave(target, selectedBank, programSaveText(selectedBank))
    }

    private suspend fun programSaveText(bank: Int?): String {
        val panel = checkNotNull(console)
        val snapshot = panel.programBanks()
        val selection = if (bank == null) snapshot.indices.toSet() else setOf(bank)
        require(!panel.hasProgramDraft(selection)) { "EXEで編集中の行を確定してから保存してください。" }
        return ProgramBankFile.encodeSelection(snapshot, bank)
    }

    internal suspend fun overwritePrograms(save: PreparedProgramSave): SourceActionResult = operation.withLock {
        detachAfterClear()
        if (currentProgramSaveTarget() != save.target) {
            return@withLock result(false, "上書き先が変わりました。もう一度保存してください。")
        }
        try {
            if (programSaveText(save.bank) != save.text) {
                return@withLock result(false, "保存対象のバンクが変更されました。もう一度保存してください。")
            }
            val source = save.target.source
            val document = SourceDocument(SourceId(source.path.toUri().toString()), SourceRevision(++revision), save.text)
            val current = linked
            val savedBanks = if (save.bank == null) ProgramBankFile.decode(save.text)
                else mapOf(save.bank to save.text.removeSuffix("\n"))
            val saved = withContext(Dispatchers.IO) { files.saveCopy(document, source.path, source) }
            if (current != null) {
                linked = current.copy(source = saved, banks = savedBanks)
                setSync(SourceSync.Current)
            } else {
                loadedBanks = loadedBanks?.mapIndexed { bank, previous ->
                    savedBanks[bank] ?: previous
                }
                setProgramSaveTarget(save.target.copy(source = saved))
            }
            result(true, "プログラムを保存しました。")
        } catch (failure: IOException) {
            result(false, failure.message.orEmpty())
        } catch (failure: IllegalArgumentException) {
            result(false, failure.message.orEmpty())
        }
    }

    internal suspend fun saveLinked(): SourceActionResult = operation.withLock {
        detachAfterClear()
        val current = linked ?: return@withLock result(false, "保存するソースがありません。")
        val panel = checkNotNull(console)
        val banks = panel.programBanks()
        if (panel.hasProgramDraft(current.banks.keys)) return@withLock result(false, "EXEで編集中の行を確定してから保存してください。")
        val selected = current.banks.keys.associateWith { banks[it] }
        val text = if (selected == current.banks) current.source.text
        else if (current.bankFile) ProgramBankFile.encode(selected)
        else selected.values.single().let { if (it.isEmpty()) "" else "$it\n" }
        val document = SourceDocument(SourceId(current.source.path.toUri().toString()), SourceRevision(++revision), text)
        try {
            val saved = withContext(Dispatchers.IO) { files.saveCopy(document, current.source.path, current.source) }
            linked = current.copy(source = saved, banks = selected)
            setSync(SourceSync.Current)
            result(true, "プログラムを保存しました。")
        } catch (failure: IOException) {
            result(false, failure.message.orEmpty())
        }
    }

    private companion object {
        val bankHeading = Regex("\\[P[0-9]]")
    }

    internal suspend fun savePrograms(path: Path, overwrite: SourceOverwrite? = null, bank: Int? = null): SourceActionResult =
        operation.withLock {
            val panel = console ?: return@withLock result(false, "プログラムメモリを利用できません。")
            val snapshot = panel.programBanks()
            val selection = if (bank == null) snapshot.indices.toSet() else setOf(bank)
            if (panel.hasProgramDraft(selection)) return@withLock result(false, "EXEで編集中の行を確定してから保存してください。")
            val text = ProgramBankFile.encodeSelection(snapshot, bank)
            val document = SourceDocument(SourceId("pb:save-programs"), SourceRevision(0), text)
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
