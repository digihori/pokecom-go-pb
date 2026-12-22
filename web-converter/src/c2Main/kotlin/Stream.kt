@file:OptIn(ExperimentalJsExport::class)

import kotlin.math.*
import org.digihori.pb.core.PbCassetteModel
import org.digihori.pb.session.*

private data class Frame(val value: Int, val start: Double, val end: Double, val valid: Boolean)

// Same timing rules as PbWav.demodulate. Only the lead history and the pending
// 12-bit word survive a window shift. Positions in the recording are JS Numbers.
private class Receiver(private val cell: Double) {
    val blocks = mutableListOf<MutableList<Frame>>()
    private val lead = (cell * 12).roundToInt()
    private val tones = ByteArray(32768)
    private var size = 0
    private var base = 0.0
    private var cursor = 1
    private var count = 0

    fun append(tone: Int, length: Int) {
        var remaining = length
        while (remaining > 0) {
            val n = min(remaining, tones.size - size)
            tones.fill(tone.toByte(), size, size + n)
            size += n
            remaining -= n
            if (size == tones.size) {
                drain(false)
                val shift = cursor - lead
                tones.copyInto(tones, 0, shift, size)
                size -= shift
                cursor -= shift
                base += shift
            }
        }
    }

    fun drain(eof: Boolean) {
        while (cursor < size) {
            val start = cursor
            if (tones[start].toInt() != 2 || tones[start - 1].toInt() != 1) {
                cursor++
                continue
            }
            val end = (start + cell * 12).roundToInt()
            if (end > size && (!eof || end > size + cell * 0.15)) return
            cursor++
            val previous = blocks.lastOrNull()?.lastOrNull()
            if (previous == null || base + start - previous.end > cell * 20) {
                if (start < lead) continue
                var marks = 0
                for (i in start - lead until start) if (tones[i].toInt() == 1) marks++
                if (marks < lead * 0.85) continue
                blocks.add(mutableListOf())
            }
            var word = 0
            var known = true
            repeat(12) { bit ->
                when (tones[(start + cell * (bit + 0.5)).roundToInt()].toInt()) {
                    1 -> word = word or (1 shl bit)
                    2 -> Unit
                    else -> known = false
                }
            }
            require(++count <= PbCassette.MAX_PAYLOAD + 1024) { "LIMIT_EXCEEDED" }
            blocks.last().add(Frame((word shr 1) and 255, base + start, base + min(end, size),
                known && PbCassette.validWord(word)))
            cursor = (start + cell * 11.7).roundToInt()
        }
    }
}

// One channel per instance. The caller replays the same immutable PCM for each
// pass. The initial extrema pass preserves PbWav's recording-wide hysteresis.
@JsExport
class CasioStream(rate: Int, private val bits: Int, private val floating: Boolean,
                  channels: Int, private val channel: Int, private val total: Double, v2: Boolean) {
    private val model = if (v2) PbCassetteModel.PB110 else PbCassetteModel.PB100
    private val width = bits / 8
    private val stride = channels * width
    private val nominal = rate * 72.0 / 22050
    private val half = nominal / 16
    private var low = 1f
    private var high = -1f
    private var center = 0f
    private var threshold = 0f
    private var rising = false
    private var edge = -1.0
    // Pending samples belong to the next edge. A gap of 32768 samples is
    // longer than any valid half-period, so it can be emitted as silence.
    private var flushed = 0.0
    private var position = 0.0
    private var receiver: Receiver? = null
    private var original: dynamic = null
    private var closed = false

    init {
        require(rate in 8000..192000 && channels in 1..2 && channel in 0 until channels &&
            bits in setOf(8, 16, 24, 32) && (!floating || bits == 32)) { "UNSUPPORTED_FORMAT" }
        require(total > 0 && total <= 4294967295.0 && total == floor(total)) { "INVALID_LENGTH" }
    }

    fun feed(bytes: ByteArray, firstFrame: Double) {
        check(!closed) { "CLOSED" }
        require(bytes.isNotEmpty() && bytes.size % stride == 0 && firstFrame == position &&
            position + bytes.size / stride <= total) { "INVALID_CHUNK" }
        val target = receiver
        var i = channel * width
        while (i < bytes.size) {
            var raw = bytes[i].toInt() and 255
            for (j in 1 until width) raw = raw or ((bytes[i + j].toInt() and 255) shl (8 * j))
            val sample = when (bits) {
                8 -> (raw - 128) / 128f
                16 -> raw.toShort() / 32768f
                24 -> (raw shl 8 shr 8) / 8388608f
                else -> if (floating) Float.fromBits(raw) else raw / 2147483648f
            }
            val level = if (sample.isFinite()) sample.coerceIn(-1f, 1f) else 0f
            if (target == null) {
                low = min(low, level)
                high = max(high, level)
            } else {
                if (position == 0.0) rising = level < center
                val crossed = if (rising) level >= center + threshold else level <= center - threshold
                if (crossed) {
                    val period = if (edge < 0) position else position - edge
                    val tone = when {
                        edge < 0 || period < half * 0.5 || period > half * 2.75 -> 0
                        period < half * 1.5 -> 1
                        else -> 2
                    }
                    target.append(tone, (position - flushed).toInt())
                    flushed = position
                    edge = position
                    rising = !rising
                }
            }
            position++
            if (target != null && position - flushed >= 32768) {
                target.append(0, 32768)
                flushed = position
            }
            i += stride
        }
    }

    private fun replay(cell: Double): dynamic {
        flushed = 0.0
        position = 0.0
        edge = -1.0
        receiver = Receiver(cell)
        return null
    }

    fun finishPass(): dynamic {
        check(!closed) { "CLOSED" }
        require(position == total) { "TRUNCATED_INPUT" }
        val target = receiver
        if (target == null) {
            center = (high + low) / 2f
            threshold = (high - low) * 0.04f
            if (high - low >= 0.002f) return replay(nominal)
            closed = true
            return result(emptyList(), model, channel)
        }
        val tail = if (edge < 0) total else total - edge
        target.append(if (edge >= 0 && tail <= half * 1.4) 1 else 0, (total - flushed).toInt())
        target.drain(true)
        val answer = result(target.blocks, model, channel)
        if (original == null && answer.event == "error" && answer.format != "PUT") {
            val frame = nominal * 12
            val intervals = target.blocks.flatMap { block ->
                block.zipWithNext { a, b -> b.start - a.start }.filter { it in frame * 0.95..frame * 1.10 }
            }.sorted()
            if (intervals.size >= 3) {
                val median = intervals[intervals.size / 2]
                if (intervals.count { abs(it - median) <= frame * 0.01 } * 2 >= intervals.size &&
                    abs(median - frame) > frame * 0.005) {
                    original = answer
                    return replay(median / 12)
                }
            }
        }
        closed = true
        receiver = null
        return if (original != null && answer.event == "error" && answer.format != "PUT") original else answer
    }

    fun cancel() {
        receiver = null
        original = null
        closed = true
    }
}

private fun result(input: List<List<Frame>>, model: PbCassetteModel, channel: Int): dynamic {
    val out = js("({event:'error', diagnostics:[], omitted:0, meta:{}})")
    out.meta.channel = channel
    fun issue(code: String, index: Int, frame: Frame? = input.getOrNull(index)?.firstOrNull()) {
        if (out.diagnostics.length >= 50) {
            out.omitted = out.omitted + 1
            return
        }
        val d = js("({severity:'error', params:{}})")
        d.code = code
        if (frame != null) {
            d.frameOffset = frame.start
            d.blockIndex = index
        }
        out.diagnostics.push(d)
    }
    fun metadata(blocks: List<List<Frame>>) {
        out.meta.byteCount = blocks.sumOf { it.size }
        out.meta.segments = blocks.map { block ->
            val segment = js("({})")
            segment.firstFrame = block.first().start
            segment.endFrame = block.last().end
            segment.byteCount = block.size
            segment
        }.toTypedArray()
    }
    metadata(input)
    if (input.isEmpty()) {
        issue("NO_SIGNAL", 0)
        return out
    }
    val kind = input.first().first().value shr 4
    if (kind == 0xE && input.first().first().valid) {
        out.format = "PUT"
        issue("UNSUPPORTED_FORMAT", 0)
        return out
    }
    // A real tape may contain one incomplete frame before a leader. Accept
    // trimming only after the complete program passes cassette validation.
    val clean = input.mapIndexed { index, block ->
        when {
            index == input.lastIndex -> block.dropLastWhile { !it.valid }
            !block.last().valid -> block.dropLast(1)
            else -> block
        }
    }
    val valid = clean.all { block -> block.isNotEmpty() && block.all { it.valid } }
    var badBlock: Int? = null
    if (valid) {
        try {
            val program = PbCassette.decode(clean.map { block -> block.map { it.value } }, model)
            metadata(clean)
            out.event = "result"
            out.kind = "basic"
            out.format = program.format
            out.meta.name = program.name
            out.text = if (program.format == "SAVE") program.banks.getValue(0)
                else ProgramBankFile.encode(program.banks)
            return out
        } catch (e: IllegalArgumentException) {
            badBlock = e.message.orEmpty().removePrefix("Invalid data segment ")
                .substringBefore(' ').toIntOrNull()
        }
    }
    input.forEachIndexed { index, block ->
        for (frame in block) if (!frame.valid) issue("INVALID_FRAME", index, frame)
    }
    if (out.diagnostics.length == 0) {
        when {
            kind != 0xD && kind != 0xF -> issue("UNSUPPORTED_FORMAT", 0)
            input.size == 1 || input.first().size < 11 -> issue("TRUNCATED_INPUT", 0, input.first().last())
            badBlock == input.lastIndex && input.last().first().value == 2 ->
                issue("INVALID_TERMINATOR", input.lastIndex, input.last().last())
            badBlock != null -> issue("INVALID_CASSETTE", badBlock)
            else -> issue("INVALID_CASSETTE", -1)
        }
    }
    return out
}
