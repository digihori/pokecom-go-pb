package org.digihori.pb.desktop

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.roundToInt

internal data class WavAudio(val sampleRate: Int, val bitDepth: Int, val channels: List<FloatArray>)
internal data class WavFrame(val value: Int, val start: Int, val end: Int, val valid: Boolean)
internal data class WavIssue(val message: String, val sample: Int? = null)
internal data class WavAnalysis(
    val audio: WavAudio,
    val channel: Int,
    val segments: List<List<WavFrame>>,
    val program: CassetteProgram?,
    val issues: List<WavIssue>,
) {
    val frames = segments.flatten()
    fun raw(): ByteArray = ByteArray(frames.size) { frames[it].value.toByte() }
}

internal object PbWav {
    private const val RATE = 22050
    private const val CELL = 72
    private const val LEADER = 1024
    private const val MAX_FILE = 64 * 1024 * 1024
    private const val MAX_FRAMES = 8_000_000
    private val marks = ByteArray(CELL) { if (it % 9 < 5) 0xFF.toByte() else 0 }
    private val spaces = ByteArray(CELL) { if (it % 18 < 9) 0xFF.toByte() else 0 }

    fun encode(source: String, filename: String): ByteArray {
        val segments = PbCassette.encode(source, filename, wav = true)
        val pcmLength = (2 * LEADER + 12 * segments.sumOf { it.size }) * CELL
        val wave = ByteBuffer.allocate(44 + pcmLength).order(LITTLE_ENDIAN)
        wave.put("RIFF".encodeToByteArray()).putInt(36 + pcmLength)
        wave.put("WAVEfmt ".encodeToByteArray()).putInt(16)
        wave.putShort(1).putShort(1).putInt(RATE).putInt(RATE).putShort(1).putShort(8)
        wave.put("data".encodeToByteArray()).putInt(pcmLength)
        for (segment in segments) {
            repeat(LEADER) { wave.put(marks) }
            for (byte in segment) {
                val value = byte.u8()
                val word = PbCassette.word(value)
                repeat(12) { wave.put(if (word and (1 shl it) == 0) spaces else marks) }
            }
        }
        return wave.array()
    }

    fun read(path: Path): WavAudio = Files.newInputStream(path).use {
        val bytes = it.readNBytes(MAX_FILE + 1)
        require(bytes.size <= MAX_FILE) { "WAV exceeds the input size limit" }
        read(bytes)
    }

    fun read(bytes: ByteArray): WavAudio {
        val input = ByteBuffer.wrap(bytes).order(LITTLE_ENDIAN)
        fun tag(at: Int) = String(bytes, at, 4, Charsets.US_ASCII)
        require(bytes.size >= 12 && tag(0) == "RIFF" && tag(8) == "WAVE") { "Expected a RIFF/WAVE file" }
        val declaredEnd = input.getInt(4).toLong() + 8
        // pbsavea.pl counts four extra bytes in the RIFF container size.
        val perlSize = declaredEnd == bytes.size.toLong() + 4 && bytes.size >= 44 &&
            tag(12) == "fmt " && input.getInt(16) == 16 && input.getShort(20).toInt() == 1 &&
            input.getShort(22).toInt() == 1 && input.getInt(24) == RATE && input.getShort(34).toInt() == 8 &&
            tag(36) == "data" && input.getInt(40) == bytes.size - 44
        val limit = if (perlSize) bytes.size.toLong() else declaredEnd
        require(limit in 12..bytes.size.toLong()) { "Truncated RIFF/WAVE data" }
        var format = -1
        var data = -1
        var length = 0
        var chunk = 12
        while (chunk + 8 <= limit) {
            val size = input.getInt(chunk + 4)
            val start = chunk + 8
            require(size >= 0 && start.toLong() + size <= limit) { "Truncated WAV chunk" }
            when (tag(chunk)) {
                "fmt " -> if (size >= 16 && format < 0) format = start
                "data" -> if (data < 0) { data = start; length = size }
            }
            chunk = start + size + (size and 1)
        }
        require(format >= 0 && data >= 0) { "Missing fmt or data chunk" }
        val encoding = input.getShort(format).toInt()
        val channelCount = input.getShort(format + 2).toInt()
        val rate = input.getInt(format + 4)
        val stride = input.getShort(format + 12).toInt()
        val bits = input.getShort(format + 14).toInt()
        require(channelCount in 1..2 && rate in 8000..192000 &&
            ((encoding == 1 && bits in setOf(8, 16, 24, 32)) || (encoding == 3 && bits == 32))) {
            "Unsupported WAV format. Use mono or stereo PCM, 8–192 kHz."
        }
        require(stride == channelCount * (bits / 8) && length % stride == 0) { "Invalid PCM alignment" }
        val count = length / stride
        require(count in 1..MAX_FRAMES) { "WAV sample count is outside the supported range" }
        input.position(data)
        val tracks = List(channelCount) { FloatArray(count) }
        repeat(count) { sample ->
            for (track in tracks) {
                val value = when (bits) {
                    8 -> (input.get().u8() - 128) / 128f
                    16 -> input.short / 32768f
                    24 -> (input.get().u8() or (input.get().u8() shl 8) or (input.get().toInt() shl 16)) / 8388608f
                    else -> if (encoding == 3) input.float else input.int / 2147483648f
                }
                track[sample] = if (value.isFinite()) value.coerceIn(-1f, 1f) else 0f
            }
        }
        return WavAudio(rate, bits, tracks)
    }

    fun analyze(audio: WavAudio, channel: Int): WavAnalysis {
        val segments = demodulate(audio.channels[channel], audio.sampleRate)
        val issues = mutableListOf<WavIssue>()
        for (segment in segments) {
            segment.filterNot(WavFrame::valid).take(50).forEach {
                issues += WavIssue("Invalid start/stop bit, parity or tone", it.start)
            }
        }
        val program = try {
            PbCassette.decode(segments.map { segment -> segment.map(WavFrame::value) })
        } catch (failure: IllegalArgumentException) {
            issues += WavIssue(failure.message.orEmpty(), segments.firstOrNull()?.firstOrNull()?.start)
            null
        }
        return WavAnalysis(audio, channel, segments, program.takeIf { issues.isEmpty() }, issues)
    }

    private fun demodulate(samples: FloatArray, rate: Int): List<List<WavFrame>> {
        val half = rate * 4.5 / RATE
        val cell = rate * CELL.toDouble() / RATE
        val tones = ByteArray(samples.size)
        val low = samples.minOrNull() ?: return emptyList()
        val high = samples.maxOrNull() ?: return emptyList()
        if (high - low < 0.002f) return emptyList()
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
        val segments = mutableListOf<MutableList<WavFrame>>()
        var next = 0
        var previousEnd = 0
        var frameCount = 0
        for (start in 1 until samples.size) {
            if (start < next || tones[start] != 2.toByte() || tones[start - 1] != 1.toByte()) continue
            val newSegment = segments.isEmpty() || start - previousEnd > cell * 20
            if (newSegment) {
                val lead = (cell * 12).roundToInt()
                if (start < lead || (start - lead until start).count { tones[it] == 1.toByte() } < lead * 0.85) continue
            }
            val end = (start + cell * 12).roundToInt()
            if (end > samples.size + cell * 0.15) break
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
            segments.last().add(WavFrame(value, start, end.coerceAtMost(samples.size), valid))
            if (++frameCount > PbCassette.MAX_PAYLOAD + 1024) throw IOException("Too many cassette frames")
            previousEnd = end
            next = (start + cell * 11.7).roundToInt()
        }
        return segments
    }

    private fun Byte.u8() = toInt() and 0xFF
}
