package org.digihori.pb.player

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import org.digihori.pb.core.*
import org.digihori.pb.session.*
import kotlin.math.roundToInt

private const val ASSET_DIRECTORY = "skins/pb100"

internal class PlayerSkin(
    context: Context,
    private val onHold: (String, Boolean) -> Unit,
    private val onKey: (String) -> Unit,
) : ViewGroup(context) {
    private fun loadBitmap(file: String) = context.assets.open("$ASSET_DIRECTORY/$file").use {
        checkNotNull(BitmapFactory.decodeStream(it)) { "Cannot decode the skin $file" }
    }

    private val pbBitmap = loadBitmap("pb100-skin.png")
    private val fxBitmap by lazy { loadBitmap("fx700p-skin.png") }
    private val fxFunctionBitmap by lazy { loadBitmap("fx700p-f-skin.png") }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val lcd = SkinLcd(context)
    private val lcdArea = pbPanelLcd
    private val keyViews = fxPanelKeys.associateWith { key ->
        Button(context).apply {
            contentDescription = key.label
            background = RippleDrawable(
                ColorStateList.valueOf(Color.argb(88, 0, 0, 0)),
                null,
                ColorDrawable(Color.WHITE),
            )
            stateListAnimator = null
            var repeated = false
            val repeatKey = object : Runnable {
                override fun run() {
                    if (!isAttachedToWindow || !isPressed || !isShown) return
                    repeated = true
                    onKey(key.id)
                    postDelayed(this, PB_KEY_REPEAT_INTERVAL_MS)
                }
            }
            setOnClickListener {
                if (!repeated) onKey(key.id)
                repeated = false
            }
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        repeated = false
                        onHold(key.id, true)
                        if (isPbRepeatableKey(key.id)) postDelayed(repeatKey, PB_KEY_REPEAT_DELAY_MS)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        removeCallbacks(repeatKey)
                        onHold(key.id, false)
                    }
                }
                false
            }
        }
    }

    var fxSkin: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (!value && fxFunction) toggleFunction()
            updateKeyVisibility()
            invalidate()
        }

    private fun updateKeyVisibility() {
        keyViews.forEach { (key, view) ->
            if (key.id == "UA" || key.id == "DA" || key.id == "FUNCTION") view.visibility = if (fxSkin) VISIBLE else GONE
        }
    }

    var fxFunction = false
        private set

    fun toggleFunction() {
        fxFunction = fxSkin && !fxFunction
        lcd.showFunction(fxFunction)
        invalidate()
    }

    fun updateLcd(display: PbLcdInput, angle: AngleUnit, panel: PbConsoleState, stopped: Boolean) {
        lcd.update(display, angle, panel, stopped)
    }

    init {
        setWillNotDraw(false)
        addView(lcd)
        keyViews.values.forEach(::addView)
        updateKeyVisibility()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(width, height)
        fun measure(view: View, area: PbPanelRegion) {
            view.measure(
                MeasureSpec.makeMeasureSpec((area.right * width / PB_PANEL_WIDTH).roundToInt() -
                    (area.left * width / PB_PANEL_WIDTH).roundToInt(), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec((area.bottom * height / PB_PANEL_HEIGHT).roundToInt() -
                    (area.top * height / PB_PANEL_HEIGHT).roundToInt(), MeasureSpec.EXACTLY),
            )
        }
        measure(lcd, lcdArea)
        keyViews.forEach { (key, view) -> if (view.visibility != GONE) measure(view, key.area) }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        fun position(view: View, area: PbPanelRegion) {
            val x = (area.left * width / PB_PANEL_WIDTH).roundToInt()
            val y = (area.top * height / PB_PANEL_HEIGHT).roundToInt()
            view.layout(x, y, x + view.measuredWidth, y + view.measuredHeight)
        }
        position(lcd, lcdArea)
        keyViews.forEach { (key, view) -> if (view.visibility != GONE) position(view, key.area) }
    }

    override fun onDraw(canvas: Canvas) {
        val artwork = when {
            fxSkin && fxFunction -> fxFunctionBitmap
            fxSkin -> fxBitmap
            else -> pbBitmap
        }
        canvas.drawBitmap(artwork, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), bitmapPaint)
    }
}

private class SkinLcd(context: Context) : View(context) {
    private val backdrop = Color.rgb(235, 253, 254)
    private val active = Color.rgb(56, 66, 64)
    private val inactive = Color.rgb(216, 222, 222)
    private val paint = Paint()
    private val legendPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textSize = 20f
    }
    private var frame = LcdFrame.blank()
    private var angle = AngleUnit.DEG
    private var shifted = false
    private var mode = PbMode.RUN
    private var extended = false
    private var fxFunction = false

    fun showFunction(enabled: Boolean) {
        fxFunction = enabled
        invalidate()
    }
    private var blockCursor = false
    private var trace = false
    private var memorySegments = emptyList<PbPanelRegion>()
    private var cursorColumn: Int? = null
    private var blinkDigitColumn: Int? = null
    private var blinkStart = 0L
    private var stopped = false

    fun update(display: PbLcdInput, unit: AngleUnit, panel: PbConsoleState, isStopped: Boolean) {
        frame = display.frame
        angle = unit
        shifted = panel.shifted
        mode = panel.mode
        extended = panel.extended
        if (cursorColumn != display.cursorColumn || blinkDigitColumn != display.blinkDigitColumn) {
            blinkStart = SystemClock.uptimeMillis()
        }
        trace = panel.trace
        blockCursor = display.blockCursor
        cursorColumn = display.cursorColumn
        blinkDigitColumn = display.blinkDigitColumn
        stopped = isStopped
        val text = buildString {
            for (index in 0 until LcdFrame.WIDTH) {
                when (val character = frame[index]) {
                    is PbCharacter.Text -> append(character.value)
                    is PbCharacter.Special -> append(character.symbol.escape)
                }
            }
        }.trim()
        val remaining = panel.remainingSteps.takeIf { panel.mode == PbMode.WRT }
        memorySegments = remaining?.let(::pbMemorySegments).orEmpty()
        val description = if (text.isEmpty()) "LCD" else "LCD $text"
        contentDescription = description + (remaining?.let {
            if (resources.configuration.locales[0].language == "ja") " 残り$it ステップ" else " $it steps remaining"
        } ?: "")
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(backdrop)
        canvas.save()
        canvas.scale(width / 589f, height / 141f)
        legend(canvas, "EXT", 28f, 32f, extended)
        legend(canvas, "S", 77f, 20f, shifted)
        legend(canvas, "F", 78f, 41f, fxFunction)
        legend(canvas, "RUN", 98f, 22f, mode == PbMode.RUN)
        legend(canvas, "WRT", 98f, 41f, mode == PbMode.WRT)
        legend(canvas, "DEG", 153f, 32f, angle == AngleUnit.DEG)
        legend(canvas, "RAD", 198f, 32f, angle == AngleUnit.RAD)
        legend(canvas, "GRA", 244f, 32f, angle == AngleUnit.GRAD)
        legend(canvas, "TR", 309f, 32f, trace)
        legend(canvas, "PRT", 465f, 32f)
        legend(canvas, "STOP", 519f, 32f, stopped)
        paint.color = active
        for (segment in memorySegments) canvas.drawRect(segment.left, segment.top, segment.right, segment.bottom, paint)
        val cursorElapsed = SystemClock.uptimeMillis() - blinkStart
        val blinkOn = cursorElapsed / 500L % 2L == 0L
        for (index in 0 until LcdFrame.WIDTH) {
            val glyph = FixedGlyphs.glyph(frame[index])
            for (column in 0 until 5) {
                for (row in 0 until 7) {
                    val lit = when {
                        blinkOn && cursorColumn == index -> blockCursor || row == 6
                        !blinkOn && blinkDigitColumn == index -> false
                        else -> (glyph[column] and (1 shl row)) != 0
                    }
                    paint.color = if (lit) active else inactive
                    val x = 17f + index * 47f + column * 8f
                    val y = 64f + row * 9.4f
                    canvas.drawRect(x, y, x + 6.5f, y + 7.7f, paint)
                }
            }
        }
        if (cursorColumn != null || blinkDigitColumn != null) postInvalidateDelayed(500L - cursorElapsed % 500L)
        canvas.restore()
    }

    private fun legend(canvas: Canvas, text: String, x: Float, y: Float, lit: Boolean = false) {
        legendPaint.color = if (lit) active else inactive
        canvas.drawText(text, x, y, legendPaint)
    }
}
