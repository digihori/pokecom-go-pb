package org.digihori.pb.session

import org.digihori.pb.core.PbCassetteModel
import kotlin.math.abs
import kotlin.math.sqrt

data class OpenedCassetteWave(
    val audio: WavAudio,
    val analysis: WavAnalysis? = null,
    val levelRaised: Boolean = false,
)

fun prepareOpenedCassetteWave(
    audio: WavAudio,
    model: PbCassetteModel = PbCassetteModel.PB100,
): OpenedCassetteWave {
    val decoded = audio.channels.indices.firstNotNullOfOrNull { channel ->
        try {
            PbWav.analyze(audio, channel, model).takeIf { it.program != null || it.variables != null }
        } catch (_: IllegalArgumentException) {
            // A WAV can be playable even if it contains too many cassette-like frames to analyze.
            null
        }
    } ?: return OpenedCassetteWave(audio)

    val track = audio.channels[decoded.channel]
    val leaderEnd = decoded.segments.first().first().start
    val leaderStart = (leaderEnd - audio.sampleRate / 25).coerceAtLeast(0)
    val mono = audio.copy(channels = listOf(track))
    if (leaderEnd <= leaderStart) return OpenedCassetteWave(mono, decoded)
    val meanSquare = (leaderStart until leaderEnd).sumOf { index ->
        val sample = track[index].toDouble()
        sample * sample
    } / (leaderEnd - leaderStart)
    val rms = sqrt(meanSquare)
    // Allow for the small RMS loss when Android resamples a full-scale sine to 48 kHz.
    // Reapplying the soft limiter would reshape peaks on every playback conversion.
    if (rms <= 0.001 || rms >= 0.67) return OpenedCassetteWave(mono, decoded)
    val gain = (0.70 / rms).coerceAtMost(8.0)
    val adjusted = FloatArray(track.size) { index ->
        val sample = track[index] * gain
        val magnitude = abs(sample)
        if (magnitude <= 0.90) sample.toFloat() else {
            // The soft knee bounds peaks without introducing a hard clip at full scale.
            val excess = magnitude - 0.90
            val limited = 0.90 + 0.09 * excess / (0.09 + excess)
            if (sample < 0) -limited.toFloat() else limited.toFloat()
        }
    }
    return OpenedCassetteWave(mono.copy(channels = listOf(adjusted)), decoded, levelRaised = true)
}

/** Return replacement bytes for a recognized cassette when its playback format or level needs adjustment. */
fun cassettePlaybackPcm16(
    bytes: ByteArray,
    sampleRate: Int? = null,
    model: PbCassetteModel = PbCassetteModel.PB100,
): ByteArray? {
    val audio = PbWav.read(bytes)
    val prepared = prepareOpenedCassetteWave(audio, model)
    if (prepared.analysis == null) return null
    val formatChange = sampleRate != null && (audio.sampleRate != sampleRate || audio.bitDepth != 16)
    if (!formatChange && !prepared.levelRaised && audio.channels.size == 1) return null
    return PbWav.encodeMonoPcm16(prepared.audio, sampleRate ?: audio.sampleRate)
}
