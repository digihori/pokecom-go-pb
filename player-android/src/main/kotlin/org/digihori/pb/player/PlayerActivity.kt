package org.digihori.pb.player

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.widget.*
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.journeyapps.barcodescanner.ScanIntentResult
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.*
import kotlin.coroutines.CoroutineContext
import java.util.Locale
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
        initialPbSpeedPercent = PbExecutionTiming.NORMAL_PERCENT,
        onBeep = { tone -> scope.launch { if (sessionIsForeground()) playBasicBeep(tone) } })
    private lateinit var console: PbConsole
    private lateinit var skin: PlayerSkin
    private lateinit var input: EditText
    private var sourceInfo = ""
    private data class OpenProgram(val uri: android.net.Uri, val name: String, val bank: Int?, val text: String)
    private var openProgram: OpenProgram? = null
    private var exportBank: Int? = null
    private var request: InputRequest? = null
    private var cassettePicker: CompletableDeferred<android.net.Uri?>? = null
    private var wavePlayer: MediaPlayer? = null
    private val beepPlayers = mutableSetOf<MediaPlayer>()
    private var waveDialog: AlertDialog? = null
    private var waveWork: Job? = null
    private var waveProgress: ProgressBar? = null
    private var waveTime: TextView? = null
    private var audioFocus: AudioFocusRequest? = null
    private var loading = false
    private var showButtonNavigation = true
    private val heldKeys = mutableMapOf<String, Long>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val memory = getSharedPreferences("pb-programs", MODE_PRIVATE)
        val savedSpeed = memory.getInt("pbSpeedPercent", PbExecutionTiming.NORMAL_PERCENT)
        scope.launch { session.submit(SessionCommand.SetPbSpeed(savedSpeed)) }
        val memorySize = if (memory.getBoolean("expandedMemory", false)) PbMemorySize.Expanded else PbMemorySize.Standard
        console = PbConsole(session, scope, memorySize,
            initialBasicMode = BasicMode.fromPreference(memory.getString(BasicMode.PREFERENCE_KEY, null)),
        ) { areas ->
            withContext(Dispatchers.IO) {
                val edit = memory.edit()
                areas.forEachIndexed { index, source -> edit.putString("P$index", source) }
                edit.commit()
            }
        }
        console.cassetteModel = PbCassetteModel.fromPreference(memory.getString(PbCassetteModel.PREFERENCE_KEY, null))
        console.cassetteFile = ::transferCassette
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
            contentDescription = tr("メニュー", "Menu")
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
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.setOnApplyWindowInsetsListener(panelContainer) { view, insets ->
            val navigation = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.navigationBars())
            val tappable = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.tappableElement())
            // In landscape the button bar can occupy a side edge.
            val buttonNavigation = Build.VERSION.SDK_INT < 29 || Insets.min(navigation, tappable) != Insets.NONE
            if (showButtonNavigation != buttonNavigation) {
                showButtonNavigation = buttonNavigation
                applySystemBars()
            }
            val cutout = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.displayCutout())
            val safe = if (buttonNavigation) Insets.max(cutout, navigation) else cutout
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
        setContentView(panelContainer)
        applySystemBars()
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
        if (hasFocus) applySystemBars()
    }

    private fun applySystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.statusBars())
            if (showButtonNavigation) show(WindowInsetsCompat.Type.navigationBars())
            else hide(WindowInsetsCompat.Type.navigationBars())
        }
    }

    private fun tr(japanese: String, english: String): String =
        if (resources.configuration.locales[0].language == "ja") japanese else english

    private fun showMenu(anchor: View) {
        val snapshot = session.state.value
        val ready = !loading && snapshot.status != SessionStatus.RUNNING
        fun android.view.Menu.action(title: String, enabled: Boolean = true, perform: () -> Unit) {
            add(title).apply {
                isEnabled = enabled
                setOnMenuItemClickListener { perform(); true }
            }
        }
        PopupMenu(this, anchor).apply {
            val programs = menu.addSubMenu(tr("ソースファイル", "Source Files"))
            programs.action(tr("開く（.bas）…", "Open (.bas)…"), ready) {
                pickProgramFile(Intent.ACTION_OPEN_DOCUMENT, OPEN_SOURCE)
            }
            programs.action(tr("上書き保存", "Save"), ready && openProgram != null, ::overwriteProgram)
            programs.action(tr("名前をつけて保存（.bas）", "Save As (.bas)"), ready, ::chooseSaveAs)
            programs.action(tr("QR読込", "Scan QR"), ready) {
                val options = ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    .setPrompt(tr("AtelierのプログラムQRを読み取ってください。", "Scan the program QR code shown in Atelier."))
                    .setBeepEnabled(false)
                @Suppress("DEPRECATION")
                startActivityForResult(options.createScanIntent(this@PlayerActivity), OPEN_QR)
            }
            programs.action(tr("WAV再生", "Play WAV"), ready, ::pickWaveForPlayback)
            val settings = menu.addSubMenu(tr("設定", "Settings"))
            settings.action(tr("CPU速度（${snapshot.pbSpeedPercent ?: 100}%）", "CPU speed (${snapshot.pbSpeedPercent ?: 100}%)")) {
                val speeds = PbExecutionTiming.speedOptions
                chooseSetting(tr("CPU速度", "CPU speed"), speeds.map { "$it%" }, speeds.indexOf(snapshot.pbSpeedPercent)) { index ->
                    scope.launch {
                        val speed = speeds[index]
                        if (session.submit(SessionCommand.SetPbSpeed(speed)).accepted) {
                            getSharedPreferences("pb-programs", MODE_PRIVATE).edit().putInt("pbSpeedPercent", speed).apply()
                        }
                    }
                }
            }
            settings.action(tr("スキン切替", "Skin")) {
                chooseSetting(tr("スキン切替", "Skin"), listOf("PB-100", "FX-700P"), if (skin.fxSkin) 1 else 0) { index ->
                    skin.fxSkin = index == 1
                    getSharedPreferences("pb-programs", MODE_PRIVATE).edit().putBoolean("fx700pSkin", skin.fxSkin).apply()
                }
            }
            settings.action(tr("BASIC動作モード", "BASIC Mode"), !loading) {
                val modes = BasicMode.entries
                val labels = modes.map { tr(it.japaneseLabel, it.englishLabel) }
                chooseSetting(tr("BASIC動作モード", "BASIC Mode"), labels, modes.indexOf(console.state.value.basicMode)) { index ->
                    scope.launch {
                        val mode = modes[index]
                        if (console.changeBasicMode(mode)) {
                            getSharedPreferences("pb-programs", MODE_PRIVATE).edit()
                                .putString(BasicMode.PREFERENCE_KEY, mode.preferenceValue).apply()
                        } else notifyPlayer(tr("BASIC動作モードを変更できませんでした。", "Could not change the BASIC mode."))
                    }
                }
            }
            settings.action(tr("カセット変換の機種", "Cassette Model"), !loading) {
                val models = PbCassetteModel.entries
                chooseSetting(tr("カセット変換の機種", "Cassette Model"), models.map { it.label },
                    models.indexOf(console.cassetteModel)) { index ->
                    val model = models[index]
                    console.cassetteModel = model
                    getSharedPreferences("pb-programs", MODE_PRIVATE).edit()
                        .putString(PbCassetteModel.PREFERENCE_KEY, model.name).apply()
                }
            }
            settings.action(tr("メモリ設定", "Memory"), ready) {
                val sizes = PbMemorySize.entries
                val labels = listOf(tr("標準（544ステップ）", "Standard (544 steps)"), tr("拡張（1568ステップ）", "Expanded (1568 steps)"))
                chooseSetting(tr("メモリ設定", "Memory"), labels, sizes.indexOf(console.state.value.memorySize)) { index ->
                    scope.launch {
                        val size = sizes[index]
                        if (console.changeMemorySize(size)) {
                            getSharedPreferences("pb-programs", MODE_PRIVATE).edit()
                                .putBoolean("expandedMemory", size == PbMemorySize.Expanded).apply()
                        } else notifyPlayer(tr("使用中のプログラムが収まりません。", "The stored programs do not fit."))
                    }
                }
            }
            val help = menu.addSubMenu(tr("ヘルプ", "Help"))
            help.action(tr("Playerとは", "What is Player?")) {
                showDocument(tr("Playerとは", "What is Player?"), "player")
            }
            help.action(tr("Atelierについて", "About Atelier")) {
                showDocument(tr("Atelierについて", "About Atelier"), "atelier")
            }
            menu.action(tr("バージョン情報", "About")) { showAbout() }
            if (sourceInfo.isNotEmpty()) menu.add(sourceInfo).isEnabled = false
            show()
        }
    }

    private fun chooseSetting(title: String, choices: List<String>, selected: Int, apply: (Int) -> Unit) {
        AlertDialog.Builder(this).setTitle(title)
            .setSingleChoiceItems(choices.toTypedArray(), selected) { _, index -> apply(index) }
            .setNegativeButton(tr("閉じる", "Close"), null).show()
    }

    private fun showAbout() {
        val version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        val topics = arrayOf(tr("ライセンス情報", "Licenses"), tr("プライバシーポリシー", "Privacy Policy"))
        AlertDialog.Builder(this)
            .setTitle("Pokecom PB Player\n" + tr("バージョン $version", "Version $version"))
            .setItems(topics) { _, selected ->
                showDocument(topics[selected], if (selected == 0) "licenses" else "privacy")
            }
            .setNegativeButton(tr("閉じる", "Close"), null).show()
    }

    private fun showDocument(title: String, document: String) {
        val language = tr("ja", "en")
        val body: CharSequence = try {
            val localized = assets.open("$language/$document.md").bufferedReader().use { it.readText() }
            val markdown = if (document == "licenses") {
                val mit = assets.open("LICENSE").bufferedReader().use { it.readText() }
                val apache = assets.open("apache-2.0.txt").bufferedReader().use { it.readText() }
                PlayerDocument.licenseMarkdown(localized, mit, apache)
            } else localized
            android.text.Html.fromHtml(PlayerDocument.markdownToHtml(markdown), android.text.Html.FROM_HTML_MODE_LEGACY)
        } catch (_: java.io.IOException) {
            tr("文書を表示できませんでした。", "Could not open the document.")
        }
        val dialog = AlertDialog.Builder(this).setTitle(title).setMessage(body)
            .setPositiveButton(tr("閉じる", "Close"), null).show()
        dialog.findViewById<TextView>(android.R.id.message)?.let { message ->
            message.movementMethod = android.text.method.LinkMovementMethod.getInstance()
        }
    }

    @Suppress("DEPRECATION")
    private fun pickProgramFile(action: String, requestCode: Int) {
        startActivityForResult(Intent(action).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = if (action == Intent.ACTION_CREATE_DOCUMENT) "text/plain" else "*/*"
            if (action == Intent.ACTION_CREATE_DOCUMENT) {
                putExtra(Intent.EXTRA_TITLE, exportBank?.let { "P$it.bas" } ?: "programs.bas")
            } else addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }, requestCode)
    }

    @Suppress("DEPRECATION")
    private suspend fun transferCassette(name: String, data: ByteArray?): ByteArray? {
        val picker = CompletableDeferred<android.net.Uri?>()
        check(cassettePicker == null)
        cassettePicker = picker
        try {
            val saving = data != null
            startActivityForResult(Intent(if (saving) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                if (saving) {
                    type = "audio/wav"
                    putExtra(Intent.EXTRA_TITLE, "$name.wav")
                } else useWaveTypes()
            }, CASSETTE_FILE)
            val uri = picker.await() ?: return null
            return withContext(Dispatchers.IO) {
                if (data == null) readWaveFile(uri) else {
                    checkNotNull(contentResolver.openOutputStream(uri, "wt")).use { it.write(data) }
                    byteArrayOf()
                }
            }
        } finally {
            cassettePicker = null
        }
    }

    @Suppress("DEPRECATION")
    private fun pickWaveForPlayback() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            useWaveTypes()
        }, OPEN_WAVE_PLAYBACK)
    }

    private fun Intent.useWaveTypes() {
        type = "audio/*"
        putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("audio/wav", "audio/x-wav", "audio/wave", "audio/vnd.wave"))
    }

    private fun readWaveFile(uri: Uri): ByteArray = checkNotNull(contentResolver.openInputStream(uri)).use {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = it.read(buffer)
            if (count < 0) break
            require(output.size() + count <= PbWav.MAX_FILE) { "WAV exceeds the input size limit" }
            output.write(buffer, 0, count)
        }
        output.toByteArray()
    }

    private fun showWavePlayback(uri: Uri) {
        stopWave()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(10), dp(24), 0)
            addView(TextView(this@PlayerActivity).apply {
                text = tr("大音量にご注意ください。", "Caution: playback may be loud.")
            })
            val progress = ProgressBar(this@PlayerActivity, null, android.R.attr.progressBarStyleHorizontal)
            progress.max = 100
            addView(progress, LinearLayout.LayoutParams(-1, -2))
            waveProgress = progress
            val time = TextView(this@PlayerActivity)
            addView(time)
            waveTime = time
        }
        updateWaveProgress(0, 0)
        val dialog = AlertDialog.Builder(this).setTitle(tr("WAV再生", "WAV Playback"))
            .setView(content)
            .setPositiveButton(tr("再生", "Play"), null)
            .setNegativeButton(tr("停止", "Stop")) { _, _ -> stopWave() }
            .setOnCancelListener { stopWave() }
            .show()
        waveDialog = dialog
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { button ->
            button.isEnabled = false
            waveWork = scope.launch {
                try {
                    val conditioned = try {
                        val bytes = withContext(Dispatchers.IO) { readWaveFile(uri) }
                        withContext(Dispatchers.Default) { cassettePlaybackPcm16(bytes, sampleRate = 48000) }
                    } catch (_: IllegalArgumentException) {
                        // The platform player can handle WAV formats outside cassette analysis limits.
                        null
                    }
                    if (waveDialog === dialog) playWave(uri, conditioned)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (waveDialog === dialog) reportWavePlaybackError()
                }
            }
        }
    }

    private fun sessionIsForeground(): Boolean = session.state.value.foreground

    private fun playBasicBeep(tone: PbBeep) {
        val player = MediaPlayer()
        beepPlayers += player
        fun release() {
            if (beepPlayers.remove(player)) player.release()
        }
        try {
            player.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            player.setDataSource(WaveMemorySource(PbBeepAudio.wave(tone)))
            player.setOnPreparedListener {
                if (player in beepPlayers && runCatching { player.start() }.isFailure) release()
            }
            player.setOnCompletionListener { release() }
            player.setOnErrorListener { _, _, _ -> release(); true }
            player.prepareAsync()
        } catch (_: Exception) {
            release()
        }
    }

    private fun playWave(uri: Uri, conditioned: ByteArray?) {
        val device = getSystemService(AudioManager::class.java)
        val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        val player = MediaPlayer()
        wavePlayer = player
        try {
            player.setAudioAttributes(attributes)
            if (conditioned == null) player.setDataSource(this, uri)
            else player.setDataSource(WaveMemorySource(conditioned))
            player.setOnPreparedListener {
                if (wavePlayer !== player) return@setOnPreparedListener
                val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(attributes)
                    .setWillPauseWhenDucked(true)
                    .setOnAudioFocusChangeListener { change ->
                        if (change < 0 && wavePlayer === player) stopWave()
                    }
                    .build()
                if (device.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                    audioFocus = focus
                    try {
                        player.start()
                        val duration = player.duration
                        waveWork = scope.launch {
                            while (wavePlayer === player) {
                                updateWaveProgress(player.currentPosition, duration)
                                delay(200)
                            }
                        }
                    } catch (_: IllegalStateException) {
                        reportWavePlaybackError()
                    }
                } else {
                    stopWave()
                    notifyPlayer(tr("音声出力を開始できませんでした。", "Could not start audio playback."))
                }
            }
            player.setOnCompletionListener {
                if (wavePlayer === player) {
                    updateWaveProgress(it.duration, it.duration)
                    releaseWaveAudio()
                    waveDialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = true
                }
            }
            player.setOnErrorListener { _, _, _ ->
                if (wavePlayer === player) reportWavePlaybackError()
                true
            }
            player.prepareAsync()
        } catch (_: Exception) {
            reportWavePlaybackError()
        }
    }

    private fun updateWaveProgress(elapsed: Int, total: Int) {
        fun time(milliseconds: Int): String {
            val seconds = milliseconds.coerceAtLeast(0) / 1000
            return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
        }
        val percent = if (total > 0) (elapsed.toLong() * 100 / total).toInt().coerceIn(0, 100) else 0
        val duration = if (total > 0) time(total) else "--:--"
        waveProgress?.progress = percent
        waveTime?.text = "${time(elapsed)} / $duration ($percent%)"
    }

    private class WaveMemorySource(private val bytes: ByteArray) : MediaDataSource() {
        override fun getSize(): Long = bytes.size.toLong()

        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (size == 0) return 0
            if (position >= bytes.size) return -1
            val start = position.toInt()
            val count = minOf(size, bytes.size - start)
            bytes.copyInto(buffer, offset, start, start + count)
            return count
        }

        override fun close() = Unit
    }

    private fun reportWavePlaybackError() {
        stopWave()
        notifyPlayer(tr("WAVを再生できませんでした。", "Could not play the WAV file."))
    }

    private fun releaseWaveAudio() {
        waveWork?.cancel()
        waveWork = null
        val player = wavePlayer
        wavePlayer = null
        player?.release()
        audioFocus?.let { getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) }
        audioFocus = null
    }

    private fun stopWave() {
        releaseWaveAudio()
        waveProgress = null
        waveTime = null
        waveDialog?.dismiss()
        waveDialog = null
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

    override fun onStop() {
        beepPlayers.forEach { it.release() }
        beepPlayers.clear()
        stopWave()
        super.onStop()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    @Deprecated("Activity callback for the system file picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == CASSETTE_FILE) {
            cassettePicker?.complete(if (resultCode == RESULT_OK) data?.data else null)
            return
        }
        if (requestCode == OPEN_QR) {
            ScanIntentResult.parseActivityResult(resultCode, data).contents?.let(::confirmQrProgram)
            return
        }
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            OPEN_SOURCE -> openProgram(uri)
            SAVE_SOURCE -> saveProgram(uri, exportBank)
            OPEN_WAVE_PLAYBACK -> showWavePlayback(uri)
        }
    }

    private fun confirmQrProgram(payload: String) {
        val banks = try {
            ProgramBankFile.decode(ProgramQrTransfer.decode(payload, ProgramQrCompression::decompress))
        } catch (failure: Exception) {
            notifyPlayer(tr("QRを読み込めませんでした。", "Could not read the program QR code."))
            return
        }
        AlertDialog.Builder(this)
            .setTitle(tr("QRからプログラムを読み込む", "Load from QR"))
            .setMessage(tr("現在の全バンクをQRの内容で置き換えますか？", "Replace all program banks with the QR contents?"))
            .setNegativeButton(tr("キャンセル", "Cancel"), null)
            .setPositiveButton(tr("読み込む", "Load")) { _, _ ->
                scope.launch {
                    if (console.loadProgramBanks(banks, console.programBanks())) {
                        openProgram = null
                        sourceInfo = tr("QRから読み込み", "Loaded from QR")
                        render(session.state.value)
                    } else notifyPlayer(tr("プログラムを読み込めませんでした。", "Could not load the program."))
                }
            }.show()
    }

    private fun readProgramText(uri: android.net.Uri): String =
        checkNotNull(contentResolver.openInputStream(uri)).bufferedReader(Charsets.UTF_8).use { reader ->
            val buffer = CharArray(4096)
            buildString {
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    require(length + count <= BasicCompiler.MAX_SOURCE_CHARACTERS)
                    append(buffer, 0, count)
                }
            }
        }

    private fun openProgram(uri: android.net.Uri) {
        if (loading || session.state.value.status == SessionStatus.RUNNING) return
        loading = true
        val bank = console.state.value.area
        scope.launch {
            try {
                val before = console.programBanks()
                val (name, text) = withContext(Dispatchers.IO) {
                    val name = contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                        null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
                    (name ?: "program.bas") to readProgramText(uri)
                }
                val replacements = ProgramBankFile.replacementsForOpen(text, bank)
                val target = OpenProgram(uri, name, bank.takeIf { replacements.size == 1 }, text)
                val message = if (target.bank == null)
                    tr("全バンクを置き換えます。ファイルにないバンクは空になります。", "Replace all banks? Banks missing from the file will be cleared.")
                else tr("P$bank の内容を置き換えますか？", "Replace the contents of P$bank?")
                AlertDialog.Builder(this@PlayerActivity).setTitle(tr("読み込み範囲の確認", "Confirm Load Scope"))
                    .setMessage(message).setNegativeButton(tr("キャンセル", "Cancel"), null)
                    .setPositiveButton(tr("開く", "Open")) { _, _ ->
                        scope.launch {
                            if (console.replaceProgramBanks(replacements, before) != null) {
                                openProgram = target
                                sourceInfo = name
                                render(session.state.value)
                            } else notifyPlayer(tr("読み込めませんでした。", "Could not load the program."))
                        }
                    }.show()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notifyPlayer(tr("ファイルを読み込めませんでした。", "Could not read the program file."))
            } finally {
                loading = false
            }
        }
    }

    private fun chooseSaveAs() {
        val bank = console.state.value.area
        AlertDialog.Builder(this)
            .setTitle(tr("名前をつけて保存（.bas）", "Save As (.bas)"))
            .setItems(arrayOf(tr("全バンク", "All Banks"), "P$bank")) { _, selected ->
                exportBank = bank.takeIf { selected == 1 }
                pickProgramFile(Intent.ACTION_CREATE_DOCUMENT, SAVE_SOURCE)
            }
            .setNegativeButton(tr("キャンセル", "Cancel"), null)
            .show()
    }

    private fun overwriteProgram() {
        val target = openProgram ?: return
        val bank = console.state.value.area.takeIf { target.bank != null }
        scope.launch {
            val text = ProgramBankFile.encodeSelection(console.programBanks(), bank)
            if (bank == target.bank && text.isNotEmpty()) {
                saveProgram(target.uri, bank, target, text)
                return@launch
            }
            val message = tr("P$bank の内容で「${target.name}」を上書きしますか？",
                "Replace ${target.name} with the contents of P$bank?") +
                if (text.isEmpty()) "\n" + tr("上書きするとファイルは空になります。", "Saving will make the file empty.") else ""
            AlertDialog.Builder(this@PlayerActivity).setTitle(tr("上書き保存の確認", "Confirm Save"))
                .setMessage(message).setNegativeButton(tr("キャンセル", "Cancel"), null)
                .setPositiveButton(tr("上書き保存", "Save")) { _, _ -> saveProgram(target.uri, bank, target, text) }
                .show()
        }
    }

    private fun saveProgram(uri: android.net.Uri, bank: Int?, target: OpenProgram? = null, confirmedText: String? = null) {
        if (loading) return
        loading = true
        scope.launch {
            try {
                val banks = console.programBanks()
                val selection = bank?.let(::setOf) ?: banks.indices.toSet()
                if (console.hasProgramDraft(selection)) {
                    notifyPlayer(tr("EXEで編集中の行を確定してから保存してください。", "Confirm the edited line with EXE before saving."))
                    return@launch
                }
                val text = ProgramBankFile.encodeSelection(banks, bank)
                if (target != null && (openProgram != target || confirmedText != text)) {
                    notifyPlayer(tr("保存対象が変わりました。もう一度保存してください。", "The save contents changed. Try saving again."))
                    return@launch
                }
                withContext(Dispatchers.IO) {
                    if (target != null && readProgramText(uri) != target.text) {
                        throw java.io.IOException(tr("ファイルが外部で変更されました。", "The file was changed externally."))
                    }
                    checkNotNull(contentResolver.openOutputStream(uri, "wt")).bufferedWriter(Charsets.UTF_8)
                        .use { it.write(text) }
                }
                if (target != null) openProgram = target.copy(text = text)
                notifyPlayer(tr("プログラムを保存しました。", "Saved the program."))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                notifyPlayer(failure.message ?: tr("ファイルを保存できませんでした。", "Could not save the program file."))
            } finally {
                loading = false
            }
        }
    }

    private fun render(snapshot: SessionSnapshot) {
        if (request != snapshot.input) {
            request = snapshot.input
            input.text.clear()
        }
        updateLcd(snapshot)
    }

    private fun updateLcd(snapshot: SessionSnapshot) {
        val panel = console.state.value
        val lcd = panel.displayFor(snapshot, input.text.toString(), input.selectionEnd)
        skin.updateLcd(lcd, snapshot.angleUnit, panel, panel.stopped || snapshot.programStopped)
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
        if (command == null) notifyPlayer(tr("入力内容を確認してください。", "Check the input value."))
        else execute(command, current.runId)
    }

    private fun execute(command: SessionCommand, runId: Long = session.state.value.runId) {
        scope.launch {
            val result = session.submit(command, expectedRunId = runId)
            if (!result.accepted) notifyPlayer(tr("操作を受け付けられませんでした。", "This operation is unavailable."))
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val CASSETTE_FILE = 10
        const val OPEN_SOURCE = 1
        const val OPEN_QR = 2
        const val SAVE_SOURCE = 3
        const val OPEN_WAVE_PLAYBACK = 11
    }
}
