package org.digihori.pb.session

import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.digihori.pb.core.*

enum class PbMode { RUN, WRT }

data class PbProgramCompileFailure(val bank: Int, val source: SourceDocument, val diagnostics: List<Diagnostic>)

data class PbWrtSource(
    val bank: Int,
    val lines: Map<Int, String>,
    val activeLine: Int?,
)

data class PbConsoleState(
    val mode: PbMode = PbMode.RUN,
    val area: Int = 0,
    val shifted: Boolean = false,
    val extended: Boolean = false,
    val cursorColumn: Int? = null,
    val blinkDigitColumn: Int? = null,
    val draft: String = "",
    val cursor: Int = 0,
    val lcd: LcdFrame = LcdText.plain("READY P0").window(),
    val message: String? = null,
    val angle: AngleUnit = AngleUnit.DEG,
    val stopped: Boolean = false,
    val localRunId: Long = 0,
    val compileFailure: PbProgramCompileFailure? = null,
    val trace: Boolean = false,
    val blockCursor: Boolean = false,
    val memorySize: PbMemorySize = PbMemorySize.Standard,
    val usedSteps: Int = 0,
    val wrtSource: PbWrtSource? = null,
    val clearAllCount: Long = 0,
    val basicMode: BasicMode = BasicMode.Extended,
) {
    val remainingSteps: Int get() = (memorySize.steps - usedSteps).coerceAtLeast(0)

    fun frameFor(session: SessionSnapshot): LcdFrame =
        if (session.status == SessionStatus.RUNNING || session.runId > localRunId) session.lcd else lcd

    fun displayFor(session: SessionSnapshot, input: String, inputCursor: Int): PbLcdInput {
        if (session.status != SessionStatus.RUNNING) {
            val frame = frameFor(session)
            if (session.runId > localRunId) {
                val blank = (0 until LcdFrame.WIDTH).all { frame[it] == PbCharacter.Text(' ') }
                return PbLcdInput(frame, 0.takeIf { blank })
            }
            return PbLcdInput(frame, cursorColumn, blinkDigitColumn, blockCursor)
        }
        val request = session.input
        if (request == null || session.paused) return PbLcdInput(session.lcd, null)
        if (input.isNotEmpty()) return pbLcdInput(input, inputCursor)
        return PbLcdInput(session.lcd, null)
    }
}

/** PB front panel. Its ten program areas are independent of the host file picker and debugger. */
class PbConsole(
    private val session: ExecutionSession,
    private val scope: CoroutineScope? = null,
    initialMemorySize: PbMemorySize = PbMemorySize.Standard,
    initialBasicMode: BasicMode = BasicMode.Extended,
    private val saveAreas: suspend (List<String>) -> Boolean = { true },
) {
    var cassetteFile: (suspend (suggestedName: String, data: ByteArray?) -> ByteArray?)? = null

    var cassetteDirect: (suspend (CassetteTransfer) -> List<List<Int>>?)? = null

    private suspend fun transferVariables(request: VariableTransferRequest): CassetteVariables? {
        val direct = cassetteDirect
        if (direct != null) {
            fun matches(segments: List<List<Int>>) =
                runCatching { PbVariableCassette.decode(segments) }.getOrNull()
                    ?.let { request.name.isEmpty() || request.name == it.name } == true
            val outgoing = request.outgoing?.let { PbVariableCassette.encode(request) }
            val result = direct(CassetteTransfer(if (outgoing == null) "GET" else "PUT", outgoing, ::matches))
                ?: throw IllegalStateException("Cassette transfer cancelled")
            return if (outgoing != null) null else PbVariableCassette.decode(result).variables
        }
        val transfer = checkNotNull(cassetteFile) { "Cassette file I/O is unavailable" }
        val bytes = if (request.outgoing == null) null else withContext(Dispatchers.Default) {
            PbWav.encodeSegments(PbVariableCassette.encode(request), state.value.basicMode.cassetteModel)
        }
        val suggestedName = request.name.ifEmpty { "variables" }
        while (true) {
            val result = transfer(suggestedName, bytes) ?: throw CassetteFileCancelled()
            if (bytes != null) return null
            val file = withContext(Dispatchers.Default) {
                PbWav.decodeVariables(result)
            }
            if (request.name.isEmpty() || file.name == request.name) return file.variables
        }
    }

    private val mutableState = MutableStateFlow(PbConsoleState(memorySize = initialMemorySize, basicMode = initialBasicMode))
    val state = mutableState.asStateFlow()
    private val areas = List(10) { mutableMapOf<Int, String>() }
    private val zero = checkNotNull(DecimalValue.parse("0"))
    private val variables = ('A'..'Z').associate { VariableId(it.toString()) to zero }.toMutableMap()
    private var strings = StringVariableSnapshot()
    private var numberFormat: PbNumberFormat = PbNumberFormat.Normal
    private val lock = Mutex()
    private var revision = 0L
    private var modePending = false
    private var listing: List<String> = emptyList()
    private var listingJob: Job? = null
    private data class BankLine(val bank: Int, val number: Int)
    private var wrtListing: List<BankLine> = emptyList()
    private var wrtIndex = 0
    private var showingAreaOverview = false
    private var answer: DecimalValue? = null
    private var observedRun = 0L

    fun replaceDraft(text: String, cursor: Int = text.length) {
        if (session.state.value.status == SessionStatus.RUNNING) return
        if (listingJob != null || (state.value.mode == PbMode.RUN && state.value.stopped)) {
            listingJob?.cancel()
            listingJob = null
            listing = emptyList()
        }
        val candidate = text.take(PbTextCodec.MAX_SOURCE_CHARACTERS)
        val fitted = fitDraftLength(candidate, cursor.coerceIn(0, candidate.length))
        val draft = fitted.text
        val next = fitted.cursor
        val display = pbLcdInput(draft, next)
        showingAreaOverview = false
        mutableState.value = state.value.copy(draft = draft, cursor = next, lcd = display.frame,
            cursorColumn = display.cursorColumn, blinkDigitColumn = null, blockCursor = display.blockCursor, message = null, stopped = false,
            localRunId = session.state.value.runId, wrtSource = wrtSource(draft))
    }

    fun restoreAreas(sources: List<String>) {
        areas.zip(sources).forEach { (area, text) -> area.putAll(parseArea(text)) }
        refreshMemory()
    }

    suspend fun changeBasicMode(mode: BasicMode): Boolean = lock.withLock {
        val snapshot = session.state.value
        if (snapshot.status == SessionStatus.CLOSED) return@withLock false
        if (mode == state.value.basicMode) return@withLock true
        if (snapshot.status == SessionStatus.RUNNING) {
            val ended = session.submit(SessionCommand.EndRun, expectedRunId = snapshot.runId)
            if (!ended.accepted && session.state.value.status in setOf(SessionStatus.RUNNING, SessionStatus.CLOSED)) {
                return@withLock false
            }
            rememberProgramValues(session.state.value)
            displayReady()
        }
        val bank = state.value.area
        val failure = checkBankSyntax(bank, mode)
        mutableState.value = state.value.copy(basicMode = mode, compileFailure = failure,
            message = if (state.value.compileFailure == null) state.value.message else null,
            usedSteps = usedMemorySteps(mode))
        true
    }

    private fun checkBankSyntax(bank: Int, mode: BasicMode): PbProgramCompileFailure? {
        val lines = areas[bank]
        if (lines.isEmpty()) return null
        val source = bankDocument(bank, lines)
        val diagnostics = BasicCompiler.compile(source, page = bank, mode = mode).diagnostics
        return diagnostics.takeIf { it.isNotEmpty() }?.let { PbProgramCompileFailure(bank, source, it) }
    }

    private fun bankDocument(bank: Int, lines: Map<Int, String>) =
        SourceDocument(SourceId("pb:P$bank"), SourceRevision(++revision), sourceFor(lines))

    suspend fun changeMemorySize(size: PbMemorySize): Boolean = lock.withLock {
        val snapshot = session.state.value
        if (snapshot.status == SessionStatus.RUNNING || snapshot.status == SessionStatus.CLOSED) return@withLock false
        rememberProgramValues(snapshot)
        if (size == state.value.memorySize) return@withLock true
        val used = usedMemorySteps()
        if (used > size.steps) return@withLock false
        mutableState.value = state.value.copy(memorySize = size, usedSteps = used)
        true
    }

    suspend fun importSource(text: String) = lock.withLock {
        areas[state.value.area].apply { clear(); putAll(parseArea(text)) }
        mutableState.value = state.value.copy(compileFailure = null)
        if (state.value.mode == PbMode.WRT) areaOverview()
        persistAreas()
    }

    suspend fun programBanks(): List<String> = lock.withLock { areas.map(::sourceFor) }

    suspend fun loadProgramBanks(replacements: Map<Int, String>, expected: List<String>): Boolean {
        if (replacements.keys.any { it !in 0..9 }) return false
        return replaceProgramBanks((0..9).associateWith { replacements[it].orEmpty() }, expected) != null
    }

    suspend fun hasProgramDraft(banks: Set<Int>): Boolean = lock.withLock { hasProgramDraftLocked(banks) }

    private fun hasProgramDraftLocked(banks: Set<Int>): Boolean {
        val current = state.value
        if (current.mode != PbMode.WRT) return false
        val listed = wrtListing.getOrNull(wrtIndex)
        if ((listed?.bank ?: current.area) !in banks) return false
        return if (listed == null) current.draft.isNotBlank() else !sameWrtText(current.draft, wrtLine(listed).text)
    }

    suspend fun replaceProgramBanks(
        replacements: Map<Int, String>,
        expected: List<String>,
        protectDraft: Boolean = false,
    ): List<String>? = lock.withLock { replaceProgramBanksLocked(replacements, expected, protectDraft) }

    private suspend fun replaceProgramBanksLocked(
        replacements: Map<Int, String>, expected: List<String>, protectDraft: Boolean,
    ): List<String>? {
        val status = session.state.value.status
        val refreshDisplay = state.value.area in replacements || wrtListing.any { it.bank in replacements }
        if (status == SessionStatus.RUNNING || status == SessionStatus.CLOSED ||
            replacements.keys.any { it !in areas.indices } || areas.map(::sourceFor) != expected ||
            (protectDraft && refreshDisplay && hasProgramDraftLocked(areas.indices.toSet()))
        ) return null
        val updates = replacements.mapValues { (_, text) -> parseArea(text) }
        val loaded = areas.mapIndexed { bank, lines -> sourceFor(updates[bank] ?: lines) }
        if (!saveAreas(loaded)) return null
        mutableState.value = state.value.copy(compileFailure = null)
        updates.forEach { (bank, lines) ->
            areas[bank].clear()
            areas[bank].putAll(lines)
        }
        refreshMemory()
        if (refreshDisplay) {
            if (state.value.mode == PbMode.WRT) areaOverview() else displayReady()
        }
        return loaded
    }

    private fun parseArea(text: String): Map<Int, String> =
        text.removePrefix("\uFEFF").lineSequence().filter(String::isNotBlank).mapNotNull { raw ->
            numbered.matchEntire(raw.trimStart())?.let(::numberedLine)
        }.toMap().filterValues(String::isNotBlank)

    private fun sourceFor(area: Map<Int, String>) =
        area.entries.sortedBy { it.key }.joinToString("\n") { "${it.key} ${it.value}" }

    private suspend fun persistAreas() {
        refreshMemory()
        if (!saveAreas(areas.map(::sourceFor))) {
            mutableState.value = state.value.copy(message = "プログラムメモリを保存できません。")
        }
    }

    /** Numeric INPUT accepts the same expression syntax as a direct calculation. */
    fun evaluateInput(text: String, snapshot: SessionSnapshot): DecimalValue? {
        DecimalValue.parse(text)?.let { return it }
        val document = SourceDocument(SourceId("pb:input"), SourceRevision(snapshot.revision), text)
        val expression = BasicExpressions.compile(document, mode = state.value.basicMode).expression ?: return null
        return try {
            ExpressionEvaluator().evaluate(expression, snapshot.variables, snapshot.angleUnit, snapshot.strings)
        } catch (_: EvaluationFailure) {
            null
        }
    }

    /** Host keys are resolved to PB key IDs before they reach this state machine. */
    suspend fun press(id: String, functionSkin: Boolean = false): Unit = lock.withLock {
        val snapshot = session.state.value
        if (snapshot.status != SessionStatus.RUNNING) rememberProgramValues(snapshot)
        val currentMode = state.value
        val acceptsKeys = snapshot.status != SessionStatus.RUNNING || (snapshot.input != null && !snapshot.paused)
        if ((acceptsKeys || snapshot.paused) && id == "MODE") {
            modePending = !modePending
            mutableState.value = currentMode.copy(shifted = false)
            return@withLock
        }
        if (acceptsKeys && id == "SHIFT") {
            modePending = false
            mutableState.value = currentMode.copy(shifted = !currentMode.shifted)
            return@withLock
        }
        if ((acceptsKeys || snapshot.paused) && modePending) {
            modePending = false
            if (snapshot.status == SessionStatus.RUNNING && snapshot.paused) {
                if (id == "0" || id == "1") {
                    if (session.submit(SessionCommand.EndRun, snapshot.runId).accepted) {
                        rememberProgramValues(snapshot)
                        selectMode(id)
                    }
                    return@withLock
                }
            } else if (id == "DOT") {
                mutableState.value = currentMode.copy(extended = !currentMode.extended, shifted = false)
                return@withLock
            } else if (id.singleOrNull()?.isDigit() == true) {
                if (snapshot.status != SessionStatus.RUNNING) selectMode(id)
                return@withLock
            }
        }
        if (snapshot.status == SessionStatus.RUNNING) {
            when {
                id == "AC" && snapshot.waitingForTransfer -> session.submit(SessionCommand.EndRun, snapshot.runId)
                id == "STOP" && !snapshot.paused -> {
                    if (session.submit(SessionCommand.Pause, snapshot.runId).accepted) {
                        mutableState.value = state.value.copy(stopped = true)
                    }
                }
                id == "EXE" && snapshot.paused && (state.value.stopped || snapshot.programStopped) -> {
                    if (session.submit(SessionCommand.Resume, snapshot.runId).accepted) {
                        mutableState.value = state.value.copy(stopped = false)
                    }
                }
            }
            return@withLock
        }
        val current = state.value
        if (current.mode == PbMode.RUN && listingJob != null && id == "STOP") {
            listingJob?.cancel()
            listingJob = null
            mutableState.value = current.copy(stopped = true)
            return@withLock
        }
        if (current.mode == PbMode.RUN && current.stopped && id == "EXE") {
            mutableState.value = current.copy(stopped = false)
            scheduleListing()
            return@withLock
        }
        val digit = id.singleOrNull()?.digitToIntOrNull()
        if (current.shifted) {
            mutableState.value = current.copy(shifted = false)
            if (digit != null) {
                if (current.extended) selectMode(id) else {
                    mutableState.value = state.value.copy(area = digit)
                    if (current.mode == PbMode.RUN) runArea() else areaOverview()
                }
                return@withLock
            }
        }
        when (id) {
            "EXE" -> execute()
            "AC" -> if (current.mode == PbMode.WRT && !showingAreaOverview) areaOverview() else display("")
            "UA" -> if (current.mode == PbMode.WRT) moveListing(-1)
            "DA" -> if (current.mode == PbMode.WRT) moveListing(1)
            "LA" -> moveCursor(-1)
            "RA" -> moveCursor(1)
            "DEL" -> if (current.shifted) insert(" ", insertBlank = true) else delete(forward = true)
            "BS" -> delete(forward = false)
            "ANS" -> answer?.let { insert(it.text) }
            "STOP" -> Unit
            else -> pbKeyText(id, current.shifted, current.extended, functionSkin = functionSkin)?.let(::insert)
        }
    }

    private suspend fun selectMode(id: String) {
        when (id) {
            "2", "3" -> {
                mutableState.value = state.value.copy(trace = id == "2", shifted = false)
                return
            }
            "4", "5", "6" -> {
                val unit = AngleUnit.entries[id.toInt() - 4]
                if (session.submit(SessionCommand.SetAngle(unit)).accepted) {
                    mutableState.value = state.value.copy(angle = unit, shifted = false)
                }
                return
            }
            "7" -> {
                error("プリンタが接続されていません。", lcd = "ERR9")
                return
            }
        }
        val mode = when (id) {
            "0" -> PbMode.RUN
            "1" -> PbMode.WRT
            else -> return
        }
        val current = state.value
        mutableState.value = current.copy(mode = mode, shifted = false,
            area = if (mode == PbMode.WRT && current.mode != PbMode.WRT) 0 else current.area)
        if (mode == PbMode.RUN) displayReady() else areaOverview()
    }

    fun inputKeyText(id: String, textInput: Boolean, functionSkin: Boolean = false): String? {
        val current = state.value
        val modeDigit = (modePending || (current.extended && current.shifted)) && id.singleOrNull()?.isDigit() == true
        modePending = false
        if (current.shifted) mutableState.value = current.copy(shifted = false)
        if (modeDigit) return null
        if (id == "ANS" && !textInput) return session.state.value.lastAssignedNumber?.text ?: answer?.text
        return pbKeyText(id, current.shifted, current.extended, textInput, functionSkin)
    }

    fun typeText(text: String) {
        if (session.state.value.status != SessionStatus.RUNNING) {
            modePending = false
            if (state.value.shifted) mutableState.value = state.value.copy(shifted = false)
            insert(text)
        }
    }

    private fun insert(text: String, insertBlank: Boolean = false) {
        val current = state.value
        val wrt = current.mode == PbMode.WRT
        // Allow longer pasted lines to be compacted without rewriting an existing line on a key press.
        val bulkInput = takePbCells(text, 1) != text
        val limit = if (wrt && bulkInput && !insertBlank) PbTextCodec.MAX_SOURCE_CHARACTERS else PB_INPUT_LIMIT
        val edit = replacePbInput(current.draft, current.cursor, current.cursor, text, overwrite = !insertBlank, limit = limit)
        val fitted = fitDraftLength(edit.text, if (insertBlank) current.cursor else edit.cursor)
        val accepted = if (wrt) fitProgramDraft(fitted.text, current.draft) else fitted.text
        replaceDraft(accepted, fitted.cursor)
    }

    private fun fitDraftLength(text: String, cursor: Int): PbInputEdit {
        val limited = takePbCells(text, PB_INPUT_LIMIT)
        if (limited == text || state.value.mode != PbMode.WRT) {
            return PbInputEdit(limited, cursor.coerceAtMost(limited.length))
        }
        val line = numbered.matchEntire(text)
        if (line == null || ProgramRemark.startsLine(line.groupValues[2])) {
            return PbInputEdit(limited, cursor.coerceAtMost(limited.length))
        }
        val compact = compactProgramLine(text, cursor, bodyStart = line.value.length - line.groupValues[2].length)
        val fitted = takePbCells(compact.text, PB_INPUT_LIMIT)
        return PbInputEdit(fitted, compact.cursor.coerceAtMost(fitted.length))
    }

    private fun compactProgramLine(text: String, cursor: Int, bodyStart: Int = 0): PbInputEdit {
        var quoted = false
        var data = false
        var statementStart = true
        val preserveData = state.value.basicMode == BasicMode.V2
        var removedBeforeCursor = 0
        val compact = buildString {
            text.forEachIndexed { index, char ->
                if (!quoted && char == ':') {
                    data = false
                    statementStart = true
                } else if (index >= bodyStart && statementStart && char != ' ' && char != '\t') {
                    data = preserveData && text.startsWith("DATA", index, ignoreCase = true)
                    statementStart = false
                }
                if (char == '"') quoted = !quoted
                if (!quoted && !data && (char == ' ' || char == '\t')) {
                    if (index < cursor) removedBeforeCursor++
                } else append(char)
            }
        }
        return PbInputEdit(compact, cursor - removedBeforeCursor)
    }

    private fun fitProgramDraft(candidate: String, previousDraft: String): String {
        val match = numbered.matchEntire(candidate) ?: return candidate
        val body = match.groups[2] ?: return candidate
        if (body.value.isEmpty()) return candidate
        val number = match.groupValues[1].toInt()
        val credit = areas[state.value.area][number]?.let { ProgramCapacity.lineSteps(number, it, state.value.basicMode) } ?: 0
        val free = state.value.memorySize.steps - usedMemorySteps() + credit - 3
        val previousBody = numbered.matchEntire(previousDraft)?.groupValues?.get(2).orEmpty()
        val available = maxOf(free, PbTextCodec.preview(previousBody).length)
        return candidate.dropLast(body.value.length) + takePbCells(body.value, available)
    }

    private fun moveCursor(direction: Int) {
        val current = state.value
        if (current.mode == PbMode.WRT && showingAreaOverview) {
            mutableState.value = current.copy(area = (current.area + direction).mod(areas.size))
            areaOverview()
            return
        }
        val cursor = if (direction < 0) previousPbCell(current.draft, current.cursor)
            else nextPbCell(current.draft, current.cursor)
        if (current.draft.isNotEmpty()) replaceDraft(current.draft, cursor)
    }

    private fun delete(forward: Boolean) {
        val current = state.value
        val from = if (forward) current.cursor else previousPbCell(current.draft, current.cursor)
        val to = if (forward) nextPbCell(current.draft, current.cursor) else current.cursor
        if (from == to) return
        val edit = replacePbInput(current.draft, from, to, "", overwrite = false)
        replaceDraft(edit.text, edit.cursor)
    }

    private fun rememberProgramValues(snapshot: SessionSnapshot) {
        if (snapshot.runId == observedRun) return
        observedRun = snapshot.runId
        rememberVariables(snapshot.variables, snapshot.strings)
        numberFormat = snapshot.numberFormat
        snapshot.lastAssignedNumber?.let { answer = it }
        mutableState.value = state.value.copy(angle = snapshot.angleUnit)
    }

    private fun rememberVariables(numeric: VariableSnapshot, text: StringVariableSnapshot) {
        variables.clear()
        numeric.entries().forEach { variables[it.variable] = it.value }
        strings = text
        refreshMemory()
    }

    private fun usedMemorySteps(mode: BasicMode = state.value.basicMode): Int = programSteps(mode) + strings.extraVariables * 8

    private fun refreshMemory() {
        val current = state.value
        val source = current.wrtSource
        mutableState.value = current.copy(usedSteps = usedMemorySteps(),
            wrtSource = source?.copy(lines = areas[source.bank].toMap()))
    }

    private fun wrtSource(draft: String, confirmedLine: Int? = null): PbWrtSource? {
        val current = state.value
        if (current.mode != PbMode.WRT) return null
        val listed = wrtListing.getOrNull(wrtIndex)
        val bank = listed?.bank ?: current.area
        val line = confirmedLine ?: numbered.matchEntire(draft)?.let(::numberedLine)?.first ?: listed?.number
        val lines = current.wrtSource?.takeIf { it.bank == bank }?.lines ?: areas[bank].toMap()
        return PbWrtSource(bank, lines, line)
    }

    private fun programSteps(mode: BasicMode = state.value.basicMode): Int = areas.sumOf { area ->
        area.entries.sumOf { (line, body) -> ProgramCapacity.lineSteps(line, body, mode) }
    }

    private suspend fun execute() {
        val current = state.value
        val text = current.draft.trim()
        if (programTransfer.matches(text)) {
            executeProgramTransfer(text)
            return
        }
        if (current.mode == PbMode.WRT && clearBankCommand.matches(text)) {
            if (text.equals("CLEAR", ignoreCase = true) || text.equals("NEW", ignoreCase = true)) {
                areas[current.area].clear()
            }
            else {
                areas.forEach { it.clear() }
                mutableState.value = current.copy(clearAllCount = current.clearAllCount + 1)
            }
            areaOverview()
            persistAreas()
            return
        }
        if (current.mode == PbMode.WRT && text.isNotEmpty() && text.all { it in '0'..'9' }) {
            val bank = wrtListing.getOrNull(wrtIndex)?.bank ?: current.area
            if (storeLine(bank, text) != null) {
                display("")
                persistAreas()
            }
            return
        }
        if (current.mode == PbMode.WRT && wrtListing.isNotEmpty()) {
            val line = wrtListing[wrtIndex]
            val displayed = wrtLine(line)
            val remark = ProgramRemark.startsLine(areas[line.bank].getValue(line.number))
            val modified = (!remark && displayed.truncated) || !sameWrtText(current.draft, displayed.text)
            if (modified && storeLine(line.bank, current.draft.trimStart()) == null) return
            moveListing(1)
            if (modified) persistAreas()
            return
        }
        if (text.isEmpty()) {
            if (listing.isNotEmpty()) showNextLine()
            return
        }
        when {
            runCommand.matches(text) && current.mode == PbMode.RUN ->
                runArea(runCommand.matchEntire(text)?.groupValues?.get(1)?.toIntOrNull())
            listCommand.matches(text) -> {
                val argument = listCommand.matchEntire(text)?.groupValues?.get(1).orEmpty()
                val start = argument.toIntOrNull() ?: 1
                val banks = if (argument.equals("A", ignoreCase = true)) areas.indices else current.area..current.area
                val lines = banks.flatMap { bank ->
                    areas[bank].keys.sorted().filter { it >= start }.map { BankLine(bank, it) }
                }
                if (current.mode == PbMode.WRT) {
                    if (lines.isEmpty()) areaOverview() else {
                        wrtListing = lines
                        showWrtLine(0)
                    }
                } else {
                    listing = lines.map(::lineText)
                    if (listing.isEmpty()) displayReady() else {
                        showNextLine()
                        scheduleListing()
                    }
                }
            }
            current.mode == PbMode.WRT -> {
                val (number, body) = storeLine(current.area, current.draft.trimStart()) ?: return
                show(PbTextCodec.preview(wrtLine(number, body).text), showCursor = false, confirmedLine = number)
                persistAreas()
            }
            else -> calculate(text)
        }
    }

    private suspend fun executeProgramTransfer(command: String) {
        val match = programTransfer.matchEntire(command) ?: return error("Invalid cassette command")
        val saving = match.groupValues[1].equals("SAVE", ignoreCase = true)
        val allBanks = match.groupValues[2].isNotEmpty()
        val name = match.groupValues[3]
        val model = state.value.basicMode.cassetteModel
        val currentBank = state.value.area
        val before = areas.map(::sourceFor)
        try {
            val direct = cassetteDirect
            fun matches(program: CassetteProgram): Boolean =
                (program.format == "SAVE A") == allBanks && (name.isEmpty() || name == program.name)
            val segments = if (saving) {
                val source = if (allBanks) ProgramBankFile.encode(before.withIndex().associate { it.index to it.value })
                    else before[currentBank]
                PbCassette.encode(source, "$name.wav", wav = true, allBanks = allBanks, model = model)
            } else null
            val program = if (direct != null) {
                val incoming = direct(CassetteTransfer(if (saving) "SAVE" else "LOAD", segments) { received ->
                    runCatching { PbCassette.decode(received, model) }.getOrNull()?.let(::matches) == true
                })
                if (incoming == null || saving) null else PbCassette.decode(incoming, model)
            } else {
                val transfer = checkNotNull(cassetteFile) { "Cassette file I/O is unavailable" }
                val bytes = segments?.let { PbWav.encodeSegments(it, model) }
                val result = transfer(name.ifEmpty { if (allBanks) "programs" else "P$currentBank" }, bytes)
                if (saving || result == null) null else PbWav.decodeProgram(result, name, model)
            }
            if (program != null) {
                require(matches(program)) { "Cassette program type or name does not match LOAD" }
                val updates = if (allBanks) program.banks else mapOf(currentBank to program.banks[0].orEmpty())
                check(replaceProgramBanksLocked(updates, before, protectDraft = false) != null) { "Could not load the program" }
            }
            displayReady()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error(failure.message ?: "Cassette file transfer failed")
        }
    }

    private fun showNextLine() {
        val line = listing.first()
        listing = listing.drop(1)
        display(line, keepList = true)
    }

    private fun storeLine(bank: Int, text: String): Pair<Int, String>? {
        val line = numbered.matchEntire(text)?.let(::numberedLine)
        if (line == null) {
            error("行番号は1〜9999です。")
            return null
        }
        val (number, draftBody) = line
        val compact = if (ProgramRemark.startsLine(draftBody)) draftBody
        else compactProgramLine(draftBody, draftBody.length).text
        val formatted = formatProgramBody(compact)
        val spaced = "$number $formatted"
        val body = if (takePbCells(spaced, PB_INPUT_LIMIT) == spaced) formatted else compact
        if (body.isEmpty()) areas[bank].remove(number) else {
            val previous = areas[bank][number]?.let { ProgramCapacity.lineSteps(number, it, state.value.basicMode) } ?: 0
            val steps = ProgramCapacity.lineSteps(number, body, state.value.basicMode)
            if (steps > previous && usedMemorySteps() - previous + steps > state.value.memorySize.steps) {
                error("プログラムメモリに空きがありません。", lcd = "ERR1 P$bank-$number")
                return null
            }
            areas[bank][number] = body
        }
        val mode = state.value.basicMode
        if (mode != BasicMode.Extended || state.value.compileFailure != null ||
            body.contains(ProgramRemark.KEYWORD, ignoreCase = true)) {
            mutableState.value = state.value.copy(compileFailure = checkBankSyntax(bank, mode))
        }
        return number to body
    }

    private fun formatProgramBody(compact: String): String =
        if (state.value.basicMode == BasicMode.V2) ProgramCapacity.formatV2ListBody(compact)
        else ProgramCapacity.formatSourceBody(compact)

    private fun lineText(line: BankLine): String {
        val body = areas[line.bank].getValue(line.number)
        val shown = if (state.value.basicMode == BasicMode.V2 && !ProgramRemark.startsLine(body)) {
            formatProgramBody(compactProgramLine(body, body.length).text)
        } else body
        return "${line.number} $shown"
    }

    private data class WrtLine(val text: String, val truncated: Boolean)

    private fun wrtLine(line: BankLine): WrtLine = wrtLine(line.number, areas[line.bank].getValue(line.number))

    private fun sameWrtText(draft: String, displayed: String): Boolean {
        val body = numbered.matchEntire(displayed)?.groupValues?.get(2).orEmpty()
        return if (ProgramRemark.startsLine(body)) draft.trimStart() == displayed else draft.trim() == displayed.trim()
    }

    private fun wrtLine(number: Int, body: String): WrtLine {
        if (ProgramRemark.startsLine(body)) {
            val text = "$number $body"
            val shown = takePbCells(text, PB_INPUT_LIMIT)
            return WrtLine(shown, truncated = shown != text)
        }
        val compact = compactProgramLine(body, body.length).text
        val expanded = "$number ${formatProgramBody(compact)}"
        var excess = pbCellPosition(expanded, expanded.length) - 1 - PB_INPUT_LIMIT
        if (excess <= 0) return WrtLine(expanded, truncated = false)
        var quoted = false
        val fitted = buildString {
            for (char in expanded) {
                if (char == ' ' && !quoted && excess > 0) {
                    excess--
                } else {
                    append(char)
                    if (char == '"') quoted = !quoted
                }
            }
        }
        return WrtLine(takePbCells(fitted, PB_INPUT_LIMIT), truncated = excess > 0)
    }

    private fun showWrtLine(index: Int) {
        wrtIndex = index
        val text = wrtLine(wrtListing[index]).text
        val cells = PbTextCodec.preview(text)
        var cursor = 0
        repeat(minOf(cells.length, LcdFrame.WIDTH - 1)) { cursor = nextPbCell(text, cursor) }
        replaceDraft(text, cursor)
    }

    private fun moveListing(direction: Int) {
        if (wrtListing.isEmpty()) {
            val bank = state.value.area
            val lines = areas[bank].keys.sorted().map { BankLine(bank, it) }
            if (lines.isNotEmpty()) {
                wrtListing = lines
                showWrtLine(if (direction > 0) 0 else lines.lastIndex)
            }
            return
        }
        val next = if (direction > 0) {
            ((wrtIndex + 1) until wrtListing.size).firstOrNull { index ->
                val target = wrtListing[index]
                target.number in areas[target.bank]
            }
        } else {
            (wrtIndex - 1 downTo 0).firstOrNull { index ->
                val target = wrtListing[index]
                target.number in areas[target.bank]
            }
        }
        if (next != null) showWrtLine(next) else areaOverview()
    }

    private fun scheduleListing() {
        listingJob?.cancel()
        listingJob = scope?.launch {
            while (true) {
                delay(2_000)
                val more = lock.withLock {
                    if (listing.isEmpty()) {
                        listingJob = null
                        displayReady()
                        false
                    } else {
                        showNextLine()
                        true
                    }
                }
                if (!more) break
            }
        }
    }

    private suspend fun calculate(command: String) {
        if (command.startsWith("LET") || command.startsWith("BEEP") || directStatement.matches(command)) {
            executeDirectStatement(command)
            return
        }
        val document = SourceDocument(SourceId("pb:direct"), SourceRevision(++revision), command)
        val compiled = BasicExpressions.compile(document, mode = state.value.basicMode)
        val expression = compiled.expression
        if (expression == null) { error(compiled.diagnostics.first().message); return }
        try {
            val value = ExpressionEvaluator().evaluate(expression, VariableSnapshot(variables.map { VariableValue(it.key, it.value) }, strings),
                state.value.angle, strings)
            answer = value
            show(DevelopmentNumberFormatter().format(value, numberFormat).text)
        } catch (failure: EvaluationFailure) {
            error(failure.diagnostic.message, lcd = failure.diagnostic.pbErrorText())
        }
    }

    private suspend fun executeDirectStatement(command: String) {
        val document = SourceDocument(SourceId("pb:direct"), SourceRevision(++revision), "1 " + command)
        val result = BasicCompiler.compile(document, mode = state.value.basicMode)
        val program = result.program
        if (program == null) { error(result.diagnostics.first().message); return }
        val machine = ExecutionMachine(program.withInitialVariables(variables.map { VariableValue(it.key, it.value) }),
            initialAngle = state.value.angle, initialKeys = session.state.value.keys, initialStrings = strings,
            initialFormat = numberFormat, programSteps = programSteps(), memorySize = state.value.memorySize)
        val first = machine.step()
        val effect = if (first !is ExecutionEffect.TransferRequired) first else {
            try {
                machine.completeTransfer(transferVariables(first.request))
            } catch (_: CassetteFileCancelled) {
                displayReady()
                return
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                machine.completeTransfer(null, failure.message ?: "Cassette transfer failed")
            }
        }
        if (effect is ExecutionEffect.Failed) {
            error(effect.diagnostic.message, lcd = effect.diagnostic.pbErrorText())
            return
        }
        if (effect is ExecutionEffect.Beep) session.playBeep(effect.tone)
        val view = machine.snapshot()
        rememberVariables(view.variables, view.strings)
        numberFormat = view.numberFormat
        val numericResult = view.lastAssignedNumber
        numericResult?.let { answer = it }
        when {
            effect is ExecutionEffect.Beep -> display("")
            effect is ExecutionEffect.Output -> show(effect.text)
            effect is ExecutionEffect.TransferCompleted -> display("VF:${effect.name}")
            numericResult != null && !command.equals("VAC", true) ->
                show(DevelopmentNumberFormatter().format(numericResult, numberFormat).text)
            else -> display("")
        }
    }

    private suspend fun runArea(startLine: Int? = null) {
        val index = state.value.area
        val area = areas[index]
        if (area.isEmpty()) { display("P$index"); return }
        mutableState.value = state.value.copy(compileFailure = null)
        val sources = areas.withIndex().filter { it.value.isNotEmpty() }.associate { (bank, lines) ->
            bank to bankDocument(bank, lines)
        }
        val banks = sources.mapValues { (bank, source) -> BasicCompiler.compile(source, page = bank, mode = state.value.basicMode) }
        val result = banks.getValue(index)
        val program = result.program
        if (program == null) {
            val source = sources.getValue(index)
            val diagnostic = result.diagnostics.first()
            val line = diagnostic.span?.let(source::pbLineAt)
            error(diagnostic.message, lcd = diagnostic.pbErrorText(index, line))
            mutableState.value = state.value.copy(compileFailure = PbProgramCompileFailure(index, source, result.diagnostics))
            return
        }
        val snapshot = session.state.value
        val initialized = program.withInitialVariables(variables.map { VariableValue(it.key, it.value) })
        if (startLine != null && (startLine !in 1..9999 || area.keys.none { it >= startLine })) {
            error("実行開始行が見つかりません。", lcd = "ERR4 P$index-$startLine")
            return
        }
        display("")
        val options = SessionCommand.StartProgram(initialized, startLine, pauseAtPrint = true, banks = banks,
            trace = state.value.trace, initialStrings = strings, numberFormat = numberFormat, programSteps = programSteps(),
            memorySize = state.value.memorySize, variableTransfer = { request ->
                val dispatcher = scope?.coroutineContext ?: EmptyCoroutineContext
                withContext(dispatcher.minusKey(Job)) { transferVariables(request) }
            })
        if (!session.submit(options, snapshot.runId, snapshot.revision).accepted) {
            error("プログラムを開始できません。")
        }
    }

    private fun areaOverview() {
        val bank = state.value.area
        val bankColumn = bank + 2
        val occupied = areas[bank].isNotEmpty()
        show(LcdText.plain("P " + areas.mapIndexed { index, area ->
            if (area.isEmpty()) index.digitToChar() else ' '
        }.joinToString("")), showCursor = false)
        showingAreaOverview = true
        mutableState.value = state.value.copy(
            cursorColumn = bankColumn.takeIf { occupied },
            blinkDigitColumn = bankColumn.takeUnless { occupied },
        )
    }

    private fun display(text: String, keepList: Boolean = false) = show(PbTextCodec.preview(text), keepList)

    private fun displayReady() {
        val area = state.value.area
        show(LcdText.plain("READY P$area"), showCursor = false)
    }

    private fun show(text: LcdText, keepList: Boolean = false, showCursor: Boolean = true, confirmedLine: Int? = null) {
        showingAreaOverview = false
        if (!keepList) {
            listingJob?.cancel()
            listingJob = null
            listing = emptyList()
            wrtListing = emptyList()
            wrtIndex = 0
        }
        mutableState.value = state.value.copy(draft = "", cursor = 0, lcd = text.window(), message = null, stopped = false,
            cursorColumn = if (showCursor) text.length.coerceAtMost(LcdFrame.WIDTH - 1) else null,
            blinkDigitColumn = null, blockCursor = false, localRunId = session.state.value.runId, wrtSource = wrtSource("", confirmedLine))
    }

    private fun error(message: String, lcd: String = "ERR2") {
        showingAreaOverview = false
        mutableState.value = state.value.copy(lcd = LcdText.plain(lcd).window(), message = message, cursorColumn = null, blinkDigitColumn = null, blockCursor = false, localRunId = session.state.value.runId)
    }

    private companion object {
        val programTransfer = Regex("""(SAVE|LOAD)\s*(A)?\s*(?:"([^"]{0,8})"\s*)?""", RegexOption.IGNORE_CASE)
        val numbered = Regex("([0-9]{1,4})\\s*(.*)")
        val directStatement = Regex("(?:PUT.*|GET.*|VAC|SET[ \t]*.*|DEFM[ \t]*.*|[A-Z](?:\\$)?(?:\\(.*\\))?[ \t]*=.*|\\$[ \t]*=.*)")
        val clearBankCommand = Regex("CLEAR(?:[ \t]*A)?|NEW(?:[ \t]*(?:ALL|A))?", RegexOption.IGNORE_CASE)
        val runCommand = Regex("RUN\\s*([0-9]{0,4})", RegexOption.IGNORE_CASE)
        val listCommand = Regex("LIST\\s*([0-9]{0,4}|A)", RegexOption.IGNORE_CASE)
        fun numberedLine(match: MatchResult): Pair<Int, String>? {
            val number = match.groupValues[1].toInt()
            if (number !in 1..9999) return null
            val body = match.groupValues[2]
            return number to if (ProgramRemark.startsLine(body)) body else body.trimEnd()
        }
    }
}

data class PbLcdInput(val frame: LcdFrame, val cursorColumn: Int?, val blinkDigitColumn: Int? = null, val blockCursor: Boolean = false)

private fun pbLcdInput(text: String, cursor: Int = text.length): PbLcdInput {
    val cells = PbTextCodec.preview(text)
    val cursorCell = PbTextCodec.preview(text.substring(0, cursor.coerceIn(0, text.length))).length
    val offset = (cursorCell - LcdFrame.WIDTH + 1).coerceAtLeast(0)
    val frame = if (offset <= (cells.length - LcdFrame.WIDTH).coerceAtLeast(0)) {
        cells.window(offset)
    } else {
        LcdFrame(List(LcdFrame.WIDTH) { index ->
            val position = offset + index
            if (position < cells.length) cells[position] else PbCharacter.Text(' ')
        })
    }
    return PbLcdInput(frame, cursorCell - offset, blockCursor = cells.length >= PB_BLOCK_CURSOR_AT)
}

private fun pbKeyText(
    id: String, shifted: Boolean, extended: Boolean, textInput: Boolean = false, functionSkin: Boolean = false,
): String? {
    if (id == "EXP") return if (shifted) PbSymbol.PI.escape
        else if (textInput) PbSymbol.POSITIVE_EXPONENT.escape else "E"
    val normal = (PbKeyDefinitions.find(PbKeyId(id))?.textCell as? PbCharacter.Text)?.value
    return when {
        extended && shifted -> (if (functionSkin) pbFunctionLegend(id) else null)
            ?: extendedShiftInput[id] ?: shiftedKeys[id]
        shifted -> shiftedKeys[id] ?: normal?.takeIf(Char::isDigit)?.toString()
        extended -> normal?.lowercaseChar()?.toString()
        else -> normal?.toString()
    }
}

private val shiftedKeys = mapOf(
    "Q" to "!", "W" to "\"", "E" to "#", "R" to "$", "T" to "(", "Y" to ")",
    "U" to "?", "I" to ":", "O" to ";", "P" to ",", "A" to "GOSUB", "S" to "FOR",
    "D" to "TO", "F" to "STEP", "G" to "NEXT", "H" to "GOTO", "J" to "IF",
    "K" to "THEN", "L" to "PRINT", "Z" to "RETURN", "X" to "STOP", "C" to "END",
    "V" to "DEFM", "B" to "RUN", "N" to "LIST", "M" to "INPUT", "SPC" to " ",
    "DOT" to "^", "EXP" to PbSymbol.PI.escape, "EQ" to PbSymbol.NOT_EQUAL.escape,
    "DIV" to "<", "MLT" to ">", "PLS" to PbSymbol.GREATER_EQUAL.escape,
    "MINUS" to PbSymbol.LESS_EQUAL.escape,
)

private val extendedShiftInput = mapOf(
    "Q" to "%", "W" to "'", "E" to "@", "R" to "\\\\",
    "T" to "[", "Y" to "]", "U" to "&",
    "I" to PbSymbol.LEFT_ARROW.escape, "O" to PbSymbol.DOWN_ARROW.escape, "P" to PbSymbol.RIGHT_ARROW.escape,
    "A" to PbSymbol.CIRCLE.escape, "S" to PbSymbol.SQUARE.escape, "D" to PbSymbol.TRIANGLE.escape,
    "F" to PbSymbol.MULTIPLY_SIGN.escape, "G" to PbSymbol.DIVIDE_SIGN.escape, "H" to PbSymbol.SPADE.escape,
    "J" to PbSymbol.HEART.escape, "K" to PbSymbol.DIAMOND.escape, "L" to PbSymbol.CLUB.escape,
    "Z" to PbSymbol.BOX.escape, "X" to PbSymbol.DOT.escape, "C" to PbSymbol.DEGREE.escape,
    "V" to "_", "B" to PbSymbol.SIGMA.escape, "N" to PbSymbol.OMEGA.escape, "M" to PbSymbol.MU.escape,
)

/** Function labels printed on the FX-700P F skin. */
fun pbFunctionLegend(id: String): String? = functionLegends[id]

private val functionLegends = mapOf(
    "A" to "SIN", "S" to "COS", "D" to "TAN",
    "F" to "ASN", "G" to "ACS", "H" to "ATN",
    "J" to "LOG", "K" to "LN", "L" to "EXP",
    "Z" to "SQR", "X" to "ABS", "C" to "SGN",
    "V" to "INT", "B" to "FRAC", "N" to "RAN#", "M" to "CSR",
)
