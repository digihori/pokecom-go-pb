package org.digihori.pb.ios

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.combine
import org.digihori.pb.core.*
import org.digihori.pb.session.*
import kotlin.io.encoding.Base64
import platform.Foundation.NSBundle
import platform.Foundation.NSUserDefaults

class PlayerRegion(val x: Float, val y: Float, val width: Float, val height: Float)
class PlayerKey(val id: String, val label: String, val bounds: PlayerRegion, val fxOnly: Boolean)
class PlayerDisplay(
    val cells: List<Int>,
    val text: String,
    val cursor: Int,
    val blinkDigit: Int,
    val mode: String,
    val angle: String,
    val shifted: Boolean,
    val extended: Boolean,
    val stopped: Boolean,
    val trace: Boolean,
    val blockCursor: Boolean,
    val running: Boolean,
    val sourceInfo: String,
    val bank: Int,
    val memorySize: Int,
    val remainingSteps: Int,
    val memorySegments: List<PlayerRegion>,
)

class PlayerProgramOpen internal constructor(
    val bank: Int,
    internal val replacements: Map<Int, String>,
    internal val expected: List<String>,
)

private fun PbPanelRegion.asPlayerRegion() = PlayerRegion(left, top, right - left, bottom - top)

/** Swift calls this controller on the main thread. The execution actor owns the BASIC machine. */
class PlayerController(preferencesSuite: String?) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val defaults = preferencesSuite?.let { NSUserDefaults(suiteName = it) } ?: NSUserDefaults.standardUserDefaults
    private var beepObserver: ((String) -> Unit)? = null
    private val session = ExecutionSession(CoroutineScope(scope.coroutineContext + Dispatchers.Default),
        initialPbSpeedPercent = defaults.integerForKey("pbSpeedPercent").toInt()
            .takeIf { it in PbExecutionTiming.speedOptions } ?: PbExecutionTiming.NORMAL_PERCENT,
        onBeep = { tone -> scope.launch { beepObserver?.invoke(Base64.encode(PbBeepAudio.wave(tone))) } })
    private val initialMemorySize = if (defaults.boolForKey("expandedMemory")) PbMemorySize.Expanded else PbMemorySize.Standard
    private val console = PbConsole(session, scope, initialMemorySize,
        initialBasicMode = BasicMode.fromPreference(defaults.stringForKey(BasicMode.PREFERENCE_KEY)),
    ) { banks ->
        defaults.setObject(banks, forKey = "programBanks")
        true
    }
    private var input: InputRequest? = null
    private var draft = PbInputEdit("", 0)
    private var sourceInfo = ""
    private val japanese = (NSBundle.mainBundle.preferredLocalizations.firstOrNull() as? String)?.startsWith("ja") == true
    private fun tr(ja: String, en: String) = if (japanese) ja else en
    private var observer: ((PlayerDisplay) -> Unit)? = null
    private var errorObserver: ((String) -> Unit)? = null

    fun isRepeatableKey(id: String) = isPbRepeatableKey(id)

    val panelWidth = PB_PANEL_WIDTH
    val panelHeight = PB_PANEL_HEIGHT
    val lcdBounds = pbPanelLcd.asPlayerRegion()
    val keys = fxPanelKeys.map { PlayerKey(it.id, it.label, it.area.asPlayerRegion(), it !in pbPanelKeys) }
    val fxSkin: Boolean get() = defaults.boolForKey("fx700pSkin")

    init {
        console.cassetteModel = PbCassetteModel.fromPreference(defaults.stringForKey(PbCassetteModel.PREFERENCE_KEY))
        @Suppress("UNCHECKED_CAST")
        console.restoreAreas((defaults.arrayForKey("programBanks") as? List<String>).orEmpty())
        scope.launch {
            var lastDiagnostic: Diagnostic? = null
            var lastMessage: String? = null
            combine(session.state, console.state) { snapshot, panel -> snapshot to panel }.collect { (snapshot, panel) ->
                if (snapshot.diagnostic != lastDiagnostic) snapshot.diagnostic?.let { errorObserver?.invoke(it.message) }
                if (panel.message != lastMessage) panel.message?.let { errorObserver?.invoke(it) }
                lastDiagnostic = snapshot.diagnostic
                lastMessage = panel.message
                publish()
            }
        }
    }

    fun observe(display: (PlayerDisplay) -> Unit, error: (String) -> Unit) {
        observer = display
        errorObserver = error
        publish()
    }

    fun observeBeep(observer: (String) -> Unit) {
        beepObserver = observer
    }

    fun close() {
        beepObserver = null
        observer = null
        errorObserver = null
        scope.cancel()
    }

    fun saveSkin(enabled: Boolean) = defaults.setBool(enabled, forKey = "fx700pSkin")

    val basicModeOptions: List<String> get() = BasicMode.entries.map { it.preferenceValue }
    val basicMode: String get() = console.state.value.basicMode.preferenceValue

    fun basicModeLabel(value: String): String {
        val mode = BasicMode.fromPreference(value)
        return tr(mode.japaneseLabel, mode.englishLabel)
    }

    fun changeBasicMode(value: String) {
        val mode = BasicMode.entries.firstOrNull { it.preferenceValue == value } ?: return
        scope.launch {
            if (console.changeBasicMode(mode)) defaults.setObject(mode.preferenceValue, forKey = BasicMode.PREFERENCE_KEY)
            else errorObserver?.invoke(tr("BASIC動作モードを変更できませんでした。", "Could not change the BASIC mode."))
        }
    }

    val cassetteModelOptions: List<String> get() = PbCassetteModel.entries.map { it.label }
    val cassetteModel: String get() = console.cassetteModel.label

    fun changeCassetteModel(label: String) {
        val model = PbCassetteModel.entries.firstOrNull { it.label == label } ?: return
        console.cassetteModel = model
        defaults.setObject(model.name, forKey = PbCassetteModel.PREFERENCE_KEY)
    }

    fun changeMemory(expanded: Boolean) {
        scope.launch {
            val size = if (expanded) PbMemorySize.Expanded else PbMemorySize.Standard
            if (console.changeMemorySize(size)) defaults.setBool(expanded, forKey = "expandedMemory")
            else errorObserver?.invoke(tr("使用中のメモリが${size.steps}ステップに収まりません。", "The stored programs exceed ${size.steps} steps."))
        }
    }

    fun foreground(active: Boolean) {
        scope.launch { session.submit(SessionCommand.SetForeground(active)) }
    }

    fun keyHeld(id: String, held: Boolean) {
        val key = PbKeyId(id)
        if (PbKeyDefinitions.find(key) == null) return
        val owner = "ios:panel:$id"
        scope.launch { session.submit(if (held) SessionCommand.KeyDown(owner, key) else SessionCommand.KeyUp(owner)) }
    }

    fun press(id: String, functionSkin: Boolean) {
        scope.launch {
            val snapshot = session.state.value
            syncInput(snapshot.input)
            val request = input
            if (request == null || snapshot.paused || id in setOf("MODE", "SHIFT", "STOP")) {
                console.press(id, functionSkin)
            } else if (id == "EXE") {
                submitInput(request, draft.text)
            } else {
                val blank = id == "DEL" && console.state.value.shifted
                val text = console.inputKeyText(id, request.target is InputTarget.Text, functionSkin)
                draft = when (id) {
                    "AC" -> PbInputEdit("", 0)
                    "LA" -> draft.copy(cursor = previousPbCell(draft.text, draft.cursor))
                    "RA" -> draft.copy(cursor = nextPbCell(draft.text, draft.cursor))
                    "DEL" -> if (blank) replacePbInput(draft.text, draft.cursor, draft.cursor, " ", overwrite = false)
                        .copy(cursor = draft.cursor)
                        else replacePbInput(draft.text, draft.cursor, nextPbCell(draft.text, draft.cursor), "", overwrite = false)
                    else -> if (text == null) draft else replacePbInput(draft.text, draft.cursor, draft.cursor, text)
                }
            }
            publish()
        }
    }

    val speedOptions: List<Int> get() = PbExecutionTiming.speedOptions
    val speedPercent: Int get() = session.state.value.pbSpeedPercent ?: PbExecutionTiming.NORMAL_PERCENT

    fun changeSpeed(percent: Int) {
        scope.launch {
            if (session.submit(SessionCommand.SetPbSpeed(percent)).accepted) {
                defaults.setInteger(percent.toLong(), forKey = "pbSpeedPercent")
            }
        }
    }

    fun documentHtml(markdown: String, mit: String?, apache: String?): String {
        val document = if (mit != null && apache != null) PlayerDocument.licenseMarkdown(markdown, mit, apache) else markdown
        return PlayerDocument.markdownToHtml(document)
    }

    fun onCassetteFile(request: (String, String?) -> Unit) {
        console.cassetteFile = { name, data ->
            val result = CompletableDeferred<String?>()
            check(cassetteResult == null)
            cassetteResult = result
            try {
                request(name, data?.let(Base64::encode))
                result.await()?.let(Base64::decode)
            } finally {
                cassetteResult = null
            }
        }
    }

    private var cassetteResult: CompletableDeferred<String?>? = null

    fun completeCassetteFile(base64: String?) {
        cassetteResult?.complete(base64)
    }

    fun prepareWavePlayback(base64: String, onReady: (String?) -> Unit) {
        scope.launch {
            val conditioned = withContext(Dispatchers.Default) {
                runCatching { cassettePlaybackPcm16(Base64.decode(base64))?.let(Base64::encode) }.getOrNull()
            }
            onReady(conditioned)
        }
    }

    fun exportPrograms(bank: Int, onReady: (String?) -> Unit) {
        scope.launch {
            val banks = console.programBanks()
            val selection = bank.takeIf { it >= 0 }
            if (console.hasProgramDraft(selection?.let(::setOf) ?: banks.indices.toSet())) {
                onReady(null)
                return@launch
            }
            onReady(ProgramBankFile.encodeSelection(banks, selection))
        }
    }

    fun prepareProgramOpen(text: String, bank: Int, onReady: (PlayerProgramOpen?) -> Unit) {
        scope.launch {
            val expected = console.programBanks()
            val replacements = withContext(Dispatchers.Default) {
                runCatching { ProgramBankFile.replacementsForOpen(text, bank) }.getOrNull()
            }
            onReady(replacements?.let { PlayerProgramOpen(if (it.size == 1) bank else -1, it, expected) })
        }
    }

    fun openProgram(prepared: PlayerProgramOpen, name: String, onComplete: (Boolean) -> Unit) {
        scope.launch {
            val accepted = console.replaceProgramBanks(prepared.replacements, prepared.expected) != null
            if (accepted) {
                sourceInfo = name
                publish()
            }
            onComplete(accepted)
        }
    }

    fun load(text: String, name: String, onComplete: (Boolean) -> Unit) {
        scope.launch {
            try {
                require(text.length <= BasicCompiler.MAX_SOURCE_CHARACTERS) { tr("ファイルが読込上限を超えています。", "The program file is too large.") }
                val previous = console.programBanks()
                val banks = withContext(Dispatchers.Default) { ProgramBankFile.decode(text) }
                if (!console.loadProgramBanks(banks, previous)) {
                    errorObserver?.invoke(tr("実行を終えてから読み込んでください。", "End the running program before loading."))
                    onComplete(false)
                    return@launch
                }
                sourceInfo = name
                publish()
                onComplete(true)
            } catch (failure: IllegalArgumentException) {
                onComplete(false)
                errorObserver?.invoke(failure.message.takeIf { japanese } ?: tr("読込に失敗しました。", "Could not read the program file."))
            }
        }
    }

    private suspend fun submitInput(request: InputRequest, text: String) {
        val command = when (request.target) {
            is InputTarget.Numeric -> console.evaluateInput(text, session.state.value)?.let { SessionCommand.SupplyInput(request.id, it) }
            is InputTarget.Text -> (PbTextCodec.decodeEscaped(text) as? PbTextDecoding.Value)
                ?.let { SessionCommand.SupplyStringInput(request.id, it.text) }
        }
        if (command == null || !session.submit(command, request.runId).accepted) {
            errorObserver?.invoke(tr("入力内容を確認してください。", "Check the input value."))
        }
    }

    private fun syncInput(request: InputRequest?) {
        if (input != request) {
            input = request
            draft = PbInputEdit("", 0)
        }
    }

    private fun publish() {
        val snapshot = session.state.value
        val panel = console.state.value
        syncInput(snapshot.input)
        val lcd = panel.displayFor(snapshot, draft.text, draft.cursor)
        val glyphs = mutableListOf<Int>()
        val readable = buildString {
            for (column in 0 until LcdFrame.WIDTH) {
                val cell = lcd.frame[column]
                val glyph = FixedGlyphs.glyph(cell)
                repeat(5) { glyphs += glyph[it] }
                when (cell) {
                    is PbCharacter.Text -> append(cell.value)
                    is PbCharacter.Special -> append(cell.symbol.escape)
                }
            }
        }.trimEnd()
        val remaining = panel.remainingSteps.takeIf { panel.mode == PbMode.WRT }
        observer?.invoke(PlayerDisplay(glyphs, readable, lcd.cursorColumn ?: -1, lcd.blinkDigitColumn ?: -1,
            panel.mode.name, snapshot.angleUnit.name, panel.shifted, panel.extended, panel.stopped || snapshot.programStopped,
            panel.trace, lcd.blockCursor,
            snapshot.status == SessionStatus.RUNNING,
            sourceInfo, panel.area, panel.memorySize.steps, panel.remainingSteps,
            remaining?.let(::pbMemorySegments).orEmpty().map { it.asPlayerRegion() }))
    }
}
