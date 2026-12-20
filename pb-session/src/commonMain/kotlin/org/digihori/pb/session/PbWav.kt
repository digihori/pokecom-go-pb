package org.digihori.pb.session

import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import org.digihori.pb.core.PbCassetteModel

data class WavAudio(val sampleRate: Int, val bitDepth: Int, val channels: List<FloatArray>)
data class WavFrame(val value: Int, val start: Int, val end: Int, val valid: Boolean)
data class WavIssue(val message: String, val sample: Int? = null)
data class WavAnalysis(
    val audio: WavAudio,
    val channel: Int,
    val segments: List<List<WavFrame>>,
    val program: CassetteProgram?,
    val issues: List<WavIssue>,
    val variables: CassetteVariableFile? = null,
) {
    val frames = segments.flatten()
    fun raw(): ByteArray = ByteArray(frames.size) { frames[it].value.toByte() }
}

object PbWav {
    private const val RATE = 22050
    private const val BAUD = 300
    private const val SAMPLES_PER_PAIR = RATE * 2 / BAUD // 147 samples for two bits
    private const val HEADER_LEADER = 2160 // 7.20 s
    private const val DATA_LEADER = 1761 // 5.87 s
    private const val PUT_HEADER_LEADER = 1971 // 6.57 s
    private const val PUT_DATA_LEADER = 1380 // 4.60 s
    const val MAX_FILE = 64 * 1024 * 1024
    private const val MAX_FRAMES = 8_000_000
    // Each bit spans 73.5 samples. Odd bits start half a sample before their first sample.
    // Cache both phases for each tone so bit boundaries never accumulate rounding error.
    private fun sineCells(cycles: Int) = Array(2) { phase ->
        ByteArray((SAMPLES_PER_PAIR + 1 - phase) / 2) { index ->
            val angle = 2 * PI * cycles * (2 * index + phase) / SAMPLES_PER_PAIR
            (127.5 + 127.5 * sin(angle)).roundToInt().toByte()
        }
    }
    private val marks = sineCells(8) // 2400 Hz
    private val spaces = sineCells(4) // 1200 Hz

    fun encode(source: String, filename: String, model: PbCassetteModel = PbCassetteModel.PB100): ByteArray {
        val segments = PbCassette.encode(source, filename, wav = true, model = model)
        return encodeSegments(segments, model)
    }

    fun encodeSegments(segments: List<ByteArray>, model: PbCassetteModel = PbCassetteModel.PB100): ByteArray {
        val header = segments.firstOrNull()
        val put = header?.firstOrNull()?.u8()?.shr(4) == 0xE
        val pb100Put = put && model == PbCassetteModel.PB100
        // PB-100 PUT ends at F0. Keep the serial transfer's original F0 00 intact.
        val blocks = if (pb100Put && segments.size == 2 && segments.last().takeLast(2) == listOf(0xF0.toByte(), 0.toByte())) {
            listOf(segments.first(), segments.last().copyOf(segments.last().size - 1))
        } else segments
        fun leader(index: Int) = when {
            pb100Put && index > 0 -> PUT_DATA_LEADER
            pb100Put && header?.last()?.u8() == 0xF8 -> PUT_HEADER_LEADER
            pb100Put -> 2103 // 7.01 s for PB-100 PUT A,Z
            put && index == 0 -> 2145 // 7.15 s
            index == 0 -> HEADER_LEADER
            else -> DATA_LEADER
        }
        val bits = blocks.indices.sumOf { leader(it) + 12 * blocks[it].size }
        val pcmLength = (bits * SAMPLES_PER_PAIR + 1) / 2
        val wave = monoPcmBuffer(pcmLength, RATE, bits = 8)
        var offset = 44
        var phase = 0
        fun append(cells: Array<ByteArray>) {
            val cell = cells[phase]
            phase = 1 - phase
            cell.copyInto(wave, offset)
            offset += cell.size
        }
        for ((index, segment) in blocks.withIndex()) {
            repeat(leader(index)) { append(marks) }
            for (byte in segment) {
                val word = PbCassette.word(byte.u8())
                repeat(12) { append(if (word and (1 shl it) == 0) spaces else marks) }
            }
        }
        return wave
    }

    internal fun encodeMonoPcm16(audio: WavAudio, sampleRate: Int = audio.sampleRate): ByteArray {
        val samples = audio.channels.single()
        val frames = ((samples.size.toLong() * sampleRate + audio.sampleRate / 2) / audio.sampleRate)
            .coerceAtLeast(1)
        require(frames * 2 <= MAX_FILE - 44) { "Playback WAV exceeds the size limit" }
        val wave = monoPcmBuffer(frames.toInt() * 2, sampleRate, bits = 16)
        repeat(frames.toInt()) { index ->
            val position = index.toLong() * audio.sampleRate
            val first = (position / sampleRate).toInt().coerceAtMost(samples.lastIndex)
            val second = minOf(first + 1, samples.lastIndex)
            val fraction = (position % sampleRate) / sampleRate.toDouble()
            val sample = samples[first] + (samples[second] - samples[first]) * fraction
            val value = (sample * 32768).roundToInt().coerceIn(-32768, 32767)
            wave[44 + index * 2] = value.toByte()
            wave[45 + index * 2] = (value shr 8).toByte()
        }
        return wave
    }

    private fun monoPcmBuffer(pcmLength: Int, rate: Int, bits: Int): ByteArray {
        val wave = ByteArray(44 + pcmLength)
        val frameBytes = bits / 8
        fun putInt(at: Int, value: Int, size: Int = 4) {
            repeat(size) { wave[at + it] = (value shr (8 * it)).toByte() }
        }
        "RIFF".encodeToByteArray().copyInto(wave)
        putInt(4, 36 + pcmLength)
        "WAVEfmt ".encodeToByteArray().copyInto(wave, 8)
        putInt(16, 16)
        putInt(20, 1, 2)
        putInt(22, 1, 2)
        putInt(24, rate)
        putInt(28, rate * frameBytes)
        putInt(32, frameBytes, 2)
        putInt(34, bits, 2)
        "data".encodeToByteArray().copyInto(wave, 36)
        putInt(40, pcmLength)
        return wave
    }

    fun read(bytes: ByteArray): WavAudio {
        require(bytes.size <= MAX_FILE) { "WAV exceeds the input size limit" }
        fun readInt(at: Int, size: Int = 4): Int {
            var value = 0
            repeat(size) { value = value or (bytes[at + it].u8() shl (8 * it)) }
            return value
        }
        fun tag(at: Int) = bytes.decodeToString(at, at + 4)
        require(bytes.size >= 12 && tag(0) == "RIFF" && tag(8) == "WAVE") { "Expected a RIFF/WAVE file" }
        val declaredEnd = readInt(4).toLong() + 8
        // pbsavea.pl counts four extra bytes in the RIFF container size.
        val perlSize = declaredEnd == bytes.size.toLong() + 4 && bytes.size >= 44 &&
            tag(12) == "fmt " && readInt(16) == 16 && readInt(20, 2) == 1 &&
            readInt(22, 2) == 1 && readInt(24) == RATE && readInt(34, 2) == 8 &&
            tag(36) == "data" && readInt(40) == bytes.size - 44
        val limit = if (perlSize) bytes.size.toLong() else declaredEnd
        require(limit in 12..bytes.size.toLong()) { "Truncated RIFF/WAVE data" }
        var format = -1
        var data = -1
        var length = 0
        var chunk = 12
        while (chunk + 8 <= limit) {
            val size = readInt(chunk + 4)
            val start = chunk + 8
            require(size >= 0 && start.toLong() + size <= limit) { "Truncated WAV chunk" }
            when (tag(chunk)) {
                "fmt " -> if (size >= 16 && format < 0) format = start
                "data" -> if (data < 0) { data = start; length = size }
            }
            chunk = start + size + (size and 1)
        }
        require(format >= 0 && data >= 0) { "Missing fmt or data chunk" }
        val encoding = readInt(format, 2)
        val channelCount = readInt(format + 2, 2)
        val rate = readInt(format + 4)
        val stride = readInt(format + 12, 2)
        val bits = readInt(format + 14, 2)
        require(channelCount in 1..2 && rate in 8000..192000 &&
            ((encoding == 1 && bits in setOf(8, 16, 24, 32)) || (encoding == 3 && bits == 32))) {
            "Unsupported WAV format. Use mono or stereo PCM, 8–192 kHz."
        }
        require(stride == channelCount * (bits / 8) && length % stride == 0) { "Invalid PCM alignment" }
        val count = length / stride
        require(count in 1..MAX_FRAMES) { "WAV sample count is outside the supported range" }
        var offset = data
        val tracks = List(channelCount) { FloatArray(count) }
        repeat(count) { sample ->
            for (track in tracks) {
                val value = when (bits) {
                    8 -> (bytes[offset].u8() - 128) / 128f
                    16 -> readInt(offset, 2).toShort() / 32768f
                    24 -> (readInt(offset, 3) shl 8 shr 8) / 8388608f
                    else -> if (encoding == 3) Float.fromBits(readInt(offset)) else readInt(offset) / 2147483648f
                }
                offset += bits / 8
                track[sample] = if (value.isFinite()) value.coerceIn(-1f, 1f) else 0f
            }
        }
        return WavAudio(rate, bits, tracks)
    }

    fun decodeProgram(bytes: ByteArray, name: String = "", model: PbCassetteModel = PbCassetteModel.PB100): CassetteProgram {
        val audio = read(bytes)
        for (channel in audio.channels.indices) {
            val program = analyze(audio, channel, model).program ?: continue
            if (name.isEmpty() || program.name == name) return program
        }
        throw IllegalArgumentException("No matching BASIC cassette program found")
    }

    fun decodeVariables(bytes: ByteArray, name: String = ""): CassetteVariableFile {
        val audio = read(bytes)
        for (channel in audio.channels.indices) {
            val file = analyze(audio, channel).variables
            if (file != null && (name.isEmpty() || file.name == name)) return file
        }
        throw IllegalArgumentException("No matching PB variable cassette data found")
    }

    fun decodedSegments(segments: List<List<WavFrame>>): List<List<Int>>? {
        if (segments.isEmpty()) return null
        // A real recording can add a partial frame after the final cassette terminator.
        val last = segments.last().dropLastWhile { !it.valid }
        val trimmed = segments.dropLast(1) + listOf(last)
        if (trimmed.any { segment -> segment.isEmpty() || segment.any { !it.valid } }) return null
        return trimmed.map { segment -> segment.map(WavFrame::value) }
    }

    fun analyze(audio: WavAudio, channel: Int, model: PbCassetteModel = PbCassetteModel.PB100): WavAnalysis {
        val samples = audio.channels[channel]
        // Keep the original 72-sample timing as the receiver baseline for legacy square waves.
        val nominalCell = audio.sampleRate * 72.0 / RATE
        val tones = detectTones(samples, nominalCell)
        val nominal = demodulate(tones, nominalCell)
        val result = analyzeSegments(audio, channel, nominal, model)
        if (result.program != null || result.variables != null) return result

        // Some real units transmit a slightly different bit period. Estimate it from
        // consecutive frame starts and require the entire cassette to validate on retry.
        val nominalFrame = nominalCell * 12
        val intervals = nominal.flatMap { segment ->
            segment.zipWithNext { first, second -> second.start - first.start }
                .filter { it.toDouble() in nominalFrame * 0.95..nominalFrame * 1.10 }
        }.sorted()
        if (intervals.size >= 3) {
            val frame = intervals[intervals.size / 2]
            if (intervals.count { kotlin.math.abs(it - frame) <= nominalFrame * 0.01 } * 2 >= intervals.size &&
                kotlin.math.abs(frame - nominalFrame) > nominalFrame * 0.005) {
                val retried = analyzeSegments(audio, channel, demodulate(tones, frame / 12.0), model)
                if (retried.program != null || retried.variables != null) return retried
            }
        }
        return result
    }

    private fun analyzeSegments(
        audio: WavAudio,
        channel: Int,
        segments: List<List<WavFrame>>,
        model: PbCassetteModel,
    ): WavAnalysis {
        // A device can emit a partial frame before each leader, including after the header.
        // Only discard it if the remaining frames form a complete, valid program.
        val kind = segments.firstOrNull()?.firstOrNull()?.value?.shr(4)
        if ((kind == 0xD || kind == 0xF) && segments.any { !it.last().valid }) {
            val clean = segments.map { if (it.last().valid) it else it.dropLast(1) }
            if (clean.all { it.isNotEmpty() && it.all(WavFrame::valid) }) {
                val program = try {
                    PbCassette.decode(clean.map { it.map(WavFrame::value) }, model)
                } catch (_: IllegalArgumentException) {
                    null
                }
                if (program != null) return WavAnalysis(audio, channel, clean, program, emptyList())
            }
        }
        val decoded = decodedSegments(segments)
        val values = decoded ?: segments.map { segment -> segment.map(WavFrame::value) }
        val issues = mutableListOf<WavIssue>()
        if (decoded == null) {
            for (segment in segments) {
                segment.filterNot(WavFrame::valid).take(50).forEach {
                    issues += WavIssue("Invalid start/stop bit, parity or tone", it.start)
                }
            }
        }
        return try {
            if (values.firstOrNull()?.firstOrNull()?.shr(4) == 0xE) {
                val variables = PbVariableCassette.decode(values)
                val frames = if (decoded == null) segments else segments.mapIndexed { index, block ->
                    block.take(decoded[index].size)
                }
                WavAnalysis(audio, channel, frames, null, issues, variables.takeIf { issues.isEmpty() })
            } else {
                val program = PbCassette.decode(values, model)
                WavAnalysis(audio, channel, segments, program.takeIf { issues.isEmpty() }, issues)
            }
        } catch (failure: IllegalArgumentException) {
            // Keep the raw framing errors when a discarded suffix did not yield a valid cassette.
            if (decoded != null) {
                segments.last().takeLastWhile { !it.valid }.take(50).forEach {
                    issues += WavIssue("Invalid start/stop bit, parity or tone", it.start)
                }
            }
            val message = failure.message.orEmpty()
            val segmentIndex = message.removePrefix("Invalid data segment ").substringBefore(' ').toIntOrNull() ?: 0
            issues += WavIssue(message, segments.getOrNull(segmentIndex)?.firstOrNull()?.start)
            WavAnalysis(audio, channel, segments, null, issues)
        }
    }

    private fun detectTones(samples: FloatArray, cell: Double): ByteArray {
        val half = cell / 16
        val tones = ByteArray(samples.size)
        val low = samples.minOrNull() ?: return tones
        val high = samples.maxOrNull() ?: return tones
        if (high - low < 0.002f) return tones
        val center = (high + low) / 2f
        val hysteresis = (high - low) * 0.04f
        var rising = samples[0] < center
        var edge = -1
        for (index in samples.indices) {
            val level = samples[index]
            if (if (rising) level < center + hysteresis else level > center - hysteresis) continue
            if (edge >= 0) {
                val period = index - edge
                val tone: Byte = when {
                    period < half * 0.5 || period > half * 2.75 -> 0
                    period < half * 1.5 -> 1
                    else -> 2
                }
                if (tone != 0.toByte()) tones.fill(tone, edge, index)
            }
            edge = index
            rising = !rising
        }
        if (edge >= 0 && samples.size - edge <= half * 1.4) tones.fill(1, edge)
        return tones
    }

    private fun demodulate(tones: ByteArray, cell: Double): List<List<WavFrame>> {
        val segments = mutableListOf<MutableList<WavFrame>>()
        var next = 0
        var previousEnd = 0
        var frameCount = 0
        for (start in 1 until tones.size) {
            if (start < next || tones[start] != 2.toByte() || tones[start - 1] != 1.toByte()) continue
            val newSegment = segments.isEmpty() || start - previousEnd > cell * 20
            if (newSegment) {
                val lead = (cell * 12).roundToInt()
                if (start < lead || (start - lead until start).count { tones[it] == 1.toByte() } < lead * 0.85) continue
            }
            val end = (start + cell * 12).roundToInt()
            if (end > tones.size + cell * 0.15) break
            var word = 0
            var recognized = true
            repeat(12) { bit ->
                when (tones.getOrElse((start + cell * (bit + 0.5)).roundToInt()) { 0 }.toInt()) {
                    1 -> word = word or (1 shl bit)
                    2 -> Unit
                    else -> recognized = false
                }
            }
            val value = (word shr 1) and 0xFF
            val valid = recognized && PbCassette.validWord(word)
            if (newSegment) segments.add(mutableListOf())
            segments.last().add(WavFrame(value, start, end.coerceAtMost(tones.size), valid))
            if (++frameCount > PbCassette.MAX_PAYLOAD + 1024) throw IllegalArgumentException("Too many cassette frames")
            previousEnd = end
            next = (start + cell * 11.7).roundToInt()
        }
        return segments
    }

    private fun Byte.u8() = toInt() and 0xFF
}
