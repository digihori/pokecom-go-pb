package org.digihori.pb.player

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.widget.*
import kotlinx.coroutines.*
import kotlin.coroutines.CoroutineContext
import kotlin.math.roundToInt
import org.digihori.pb.core.*
import org.digihori.pb.session.*

class PlayerActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + object : CoroutineDispatcher() {
        private val handler = Handler(Looper.getMainLooper())
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            handler.post(block)
        }
    })
    private val session = ExecutionSession(CoroutineScope(scope.coroutineContext + Dispatchers.Default),
        initialPbSpeedPercent = PbExecutionTiming.NORMAL_PERCENT)
    private lateinit var console: PbConsole
    private lateinit var skin: PlayerSkin
    private lateinit var input: EditText
    private var inputDialog: AlertDialog? = null
    private var sourceInfo = ""
    private var request: InputRequest? = null
    private var revision = 0L
    private var loading = false
    private val heldKeys = mutableMapOf<String, Long>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val memory = getSharedPreferences("pb-programs", MODE_PRIVATE)
        val savedSpeed = memory.getInt("pbSpeedPercent", PbExecutionTiming.NORMAL_PERCENT)
        scope.launch { session.submit(SessionCommand.SetPbSpeed(savedSpeed)) }
        val memorySize = if (memory.getBoolean("expandedMemory", false)) PbMemorySize.Expanded else PbMemorySize.Standard
        console = PbConsole(session, scope, memorySize) { areas ->
            withContext(Dispatchers.IO) {
                val edit = memory.edit()
                areas.forEachIndexed { index, source -> edit.putString("P$index", source) }
                edit.commit()
            }
        }
        console.restoreAreas(List(10) { memory.getString("P$it", "").orEmpty() })
        input = EditText(this).apply {
            isSingleLine = true
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    updateLcd(session.state.value)
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })
        }
        skin = PlayerSkin(this, ::holdSkinKey, ::pressSkinKey).apply {
            fxSkin = memory.getBoolean("fx700pSkin", false)
        }
        val menu = TextView(this).apply {
            text = "⋮"
            textSize = 26f
            gravity = Gravity.CENTER
            setTextColor(Color.BLACK)
            contentDescription = "メニュー"
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(170, 245, 245, 245))
            }
            setOnClickListener { showMenu(this) }
        }
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        val panelContainer = object : FrameLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val width = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
                val height = (MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom).coerceAtLeast(0)
                val size = fitPbPanel(width.toFloat(), height.toFloat())
                skin.layoutParams.width = size.width.roundToInt()
                skin.layoutParams.height = size.height.roundToInt()
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }.apply {
            addView(skin, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            addView(menu, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP or Gravity.RIGHT).apply {
                topMargin = dp(4)
                rightMargin = dp(4)
            })
        }
        if (Build.VERSION.SDK_INT >= 28) {
            panelContainer.setOnApplyWindowInsetsListener { view, insets ->
                val cutout = insets.displayCutout
                view.setPadding(cutout?.safeInsetLeft ?: 0, cutout?.safeInsetTop ?: 0,
                    cutout?.safeInsetRight ?: 0, cutout?.safeInsetBottom ?: 0)
                insets
            }
        }
        setContentView(panelContainer)
        hideSystemBars()
        panelContainer.requestApplyInsets()
        render(session.state.value)
        scope.launch {
            var lastDiagnostic: Diagnostic? = null
            session.state.collect { snapshot ->
                render(snapshot)
                if (snapshot.diagnostic != lastDiagnostic) {
                    snapshot.diagnostic?.let { notifyPlayer(it.message) }
                    lastDiagnostic = snapshot.diagnostic
                }
            }
        }
        scope.launch {
            var lastMessage: String? = null
            console.state.collect { panel ->
                updateLcd(session.state.value)
                if (panel.message != lastMessage) panel.message?.let(::notifyPlayer)
                lastMessage = panel.message
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.apply {
                systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsets.Type.systemBars())
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
    }

    private fun showMenu(anchor: View) {
        val snapshot = session.state.value
        PopupMenu(this, anchor).apply {
            menu.add("開く").apply {
                isEnabled = !loading && snapshot.status != SessionStatus.RUNNING
                setOnMenuItemClickListener {
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "text/*"
                    }, OPEN_SOURCE)
                    true
                }
            }
            menu.add("サンプル読込").apply {
                isEnabled = !loading && snapshot.status != SessionStatus.RUNNING
                setOnMenuItemClickListener {
                    load("first-edition.bas") { assets.open("first-edition.bas") }
                    true
                }
            }
            menu.add("RUN").apply {
                isEnabled = canRun()
                setOnMenuItemClickListener {
                    scope.launch {
                        console.replaceDraft("RUN")
                        console.press("EXE")
                    }
                    true
                }
            }
            menu.add("実行終了").apply {
                isEnabled = snapshot.status == SessionStatus.RUNNING
                setOnMenuItemClickListener { execute(SessionCommand.EndRun); true }
            }
            menu.add("入力欄…").apply {
                isEnabled = snapshot.input != null || snapshot.status != SessionStatus.RUNNING
                setOnMenuItemClickListener { showInputDialog(); true }
            }
            menu.add(if (skin.fxSkin) "PB-100 スキンに切替" else "FX-700P スキンに切替").apply {
                setOnMenuItemClickListener {
                    skin.fxSkin = !skin.fxSkin
                    getSharedPreferences("pb-programs", MODE_PRIVATE).edit()
                        .putBoolean("fx700pSkin", skin.fxSkin).apply()
                    true
                }
            }
            for (size in PbMemorySize.entries) {
                val label = if (size == PbMemorySize.Standard) "標準メモリ" else "拡張メモリ"
                menu.add("$label（${size.steps}ステップ）").apply {
                    isCheckable = true
                    isChecked = console.state.value.memorySize == size
                    isEnabled = !loading && snapshot.status != SessionStatus.RUNNING
                    setOnMenuItemClickListener {
                        scope.launch {
                            if (console.changeMemorySize(size)) {
                                getSharedPreferences("pb-programs", MODE_PRIVATE).edit()
                                    .putBoolean("expandedMemory", size == PbMemorySize.Expanded).apply()
                            } else notifyPlayer("使用中のメモリが${size.steps}ステップに収まりません。")
                        }
                        true
                    }
                }
            }
            val speeds = menu.addSubMenu("実行速度")
            for (speed in PbExecutionTiming.speedOptions) {
                speeds.add("PB-100相当 $speed%").apply {
                    isCheckable = true
                    isChecked = snapshot.pbSpeedPercent == speed
                    setOnMenuItemClickListener {
                        scope.launch {
                            if (session.submit(SessionCommand.SetPbSpeed(speed)).accepted) {
                                getSharedPreferences("pb-programs", MODE_PRIVATE).edit()
                                    .putInt("pbSpeedPercent", speed).apply()
                            }
                        }
                        true
                    }
                }
            }
            if (sourceInfo.isNotEmpty()) menu.add(sourceInfo).isEnabled = false
            show()
        }
    }

    private fun showInputDialog() {
        val current = request
        if (inputDialog != null) return
        if (current == null && session.state.value.status == SessionStatus.RUNNING) return
        if (current == null) {
            input.setText(console.state.value.draft)
            input.setSelection(input.length())
        }
        val field = FrameLayout(this).apply {
            setPadding(dp(20), 0, dp(20), 0)
            addView(input, FrameLayout.LayoutParams(-1, -2))
        }
        inputDialog = AlertDialog.Builder(this)
            .setTitle(current?.let { "INPUT ${it.target.name}" } ?: console.state.value.mode.name)
            .setView(field)
            .setNegativeButton("閉じる", null)
            .setPositiveButton("EXE", null)
            .create().apply {
                setOnDismissListener {
                    field.removeView(input)
                    inputDialog = null
                }
                show()
                getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    if (current != null) submitInput() else {
                        console.replaceDraft(input.text.toString())
                        scope.launch { console.press("EXE") }
                        dismiss()
                    }
                }
                input.requestFocus()
            }
    }

    private fun notifyPlayer(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    override fun onPause() {
        super.onPause()
        heldKeys.clear()
        scope.launch { session.submit(SessionCommand.SetForeground(false)) }
    }

    override fun onResume() {
        super.onResume()
        scope.launch { session.submit(SessionCommand.SetForeground(true)) }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    @Deprecated("Activity callback for the system file picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != OPEN_SOURCE || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        load(uri.toString()) { checkNotNull(contentResolver.openInputStream(uri)) }
    }

    private fun load(sourceId: String, openStream: () -> java.io.InputStream) {
        if (loading || session.state.value.status == SessionStatus.RUNNING) return
        loading = true
        render(session.state.value)
        val sourceRevision = SourceRevision(++revision)
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val text = openStream().bufferedReader(Charsets.UTF_8).use { it.readText() }
                    BasicCompiler.compile(SourceDocument(SourceId(sourceId), sourceRevision, text))
                }
                val program = result.program
                if (program == null) {
                    notifyPlayer(result.diagnostics.joinToString("\n") { it.message })
                } else if (session.submit(SessionCommand.Load(program)).accepted) {
                    console.importSource(program.source.text)
                    val estimate = ProgramCapacity.estimate(program)
                    sourceInfo = when {
                        estimate == null -> "容量未計測"
                        else -> "プログラム容量: $estimate ステップ"
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                notifyPlayer(failure.localizedMessage ?: "読込に失敗しました。")
            } finally {
                loading = false
                render(session.state.value)
            }
        }
    }

    private fun render(snapshot: SessionSnapshot) {
        if (request != snapshot.input) {
            request = snapshot.input
            input.text.clear()
            inputDialog?.dismiss()
        }
        updateLcd(snapshot)
    }

    private fun updateLcd(snapshot: SessionSnapshot) {
        val panel = console.state.value
        val lcd = panel.displayFor(snapshot, input.text.toString(), input.selectionEnd)
        skin.updateLcd(lcd, snapshot.angleUnit, panel, panel.stopped || snapshot.programStopped)
    }

    private fun canRun(): Boolean = session.state.value.let {
        !loading && console.state.value.mode == PbMode.RUN && it.status != SessionStatus.RUNNING && it.status != SessionStatus.CLOSED
    }

    private fun holdSkinKey(id: String, pressed: Boolean) {
        val key = PbKeyId(id)
        if (PbKeyDefinitions.find(key) == null) return
        val owner = "player:skin:$id"
        if (pressed) {
            if (id in heldKeys) return
            val runId = session.state.value.runId
            heldKeys[id] = runId
            scope.launch { session.submit(SessionCommand.KeyDown(owner, key), expectedRunId = runId) }
        } else {
            val runId = heldKeys.remove(id) ?: return
            scope.launch { session.submit(SessionCommand.KeyUp(owner), expectedRunId = runId) }
        }
    }

    private fun pressSkinKey(id: String) {
        if (id == "FUNCTION") {
            skin.toggleFunction()
            return
        }
        if (request == null || id in setOf("MODE", "SHIFT", "STOP") || session.state.value.paused) {
            val functionSkin = skin.fxFunction
            scope.launch { console.press(id, functionSkin) }
            return
        }
        val insertBlank = id == "DEL" && console.state.value.shifted
        val text = if (id == "EXE") null else console.inputKeyText(id, request?.target is InputTarget.Text, functionSkin = skin.fxFunction)
        when (id) {
            "EXE" -> submitInput()
            "AC" -> input.text.clear()
            "LA" -> input.setSelection(previousPbCell(input.text.toString(), input.selectionStart))
            "RA" -> input.setSelection(nextPbCell(input.text.toString(), input.selectionEnd))
            "DEL" -> if (insertBlank) editInput(" ", insertBlank = true) else editInput("", delete = true)
            else -> text?.let { editInput(it) }
        }
        updateLcd(session.state.value)
    }

    private fun editInput(text: String, delete: Boolean = false, insertBlank: Boolean = false) {
        val source = input.text.toString()
        val start = input.selectionStart.coerceAtLeast(0)
        val end = input.selectionEnd.coerceAtLeast(0)
        val to = if (delete && start == end) nextPbCell(source, end) else end
        val changed = replacePbInput(source, start, to, text, overwrite = !insertBlank && !delete)
        input.setText(changed.text)
        input.setSelection(if (insertBlank) minOf(start, end) else changed.cursor)
    }

    private fun submitInput() {
        val current = request ?: return
        val value = takePbCells(input.text.toString(), PB_INPUT_LIMIT)
        val command = when (current.target) {
            is InputTarget.Numeric -> console.evaluateInput(value, session.state.value)?.let { SessionCommand.SupplyInput(current.id, it) }
            is InputTarget.Text -> (PbTextCodec.decodeEscaped(value) as? PbTextDecoding.Value)
                ?.let { SessionCommand.SupplyStringInput(current.id, it.text) }
        }
        if (command == null) notifyPlayer("入力内容を確認してください。")
        else execute(command, current.runId)
    }

    private fun execute(command: SessionCommand, runId: Long = session.state.value.runId) {
        scope.launch {
            val result = session.submit(command, expectedRunId = runId)
            if (!result.accepted) notifyPlayer("操作を受け付けられませんでした。")
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val OPEN_SOURCE = 1
    }
}
