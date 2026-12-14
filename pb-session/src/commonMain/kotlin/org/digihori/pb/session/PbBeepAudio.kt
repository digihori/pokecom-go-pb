package org.digihori.pb.session

import kotlin.math.PI
import kotlin.math.sin
import org.digihori.pb.core.PbBeep

/** A shared mono PCM representation for the native audio players. */
object PbBeepAudio {
    private const val SAMPLE_RATE = 24_000

    fun wave(tone: PbBeep): ByteArray {
        val sampleCount = (SAMPLE_RATE * PbBeep.DURATION_MILLIS / 1_000).toInt()
        val samples = FloatArray(sampleCount) { index ->
            (0.25 * sin(2 * PI * tone.frequencyHz * index / SAMPLE_RATE)).toFloat()
        }
        return PbWav.encodeMonoPcm16(WavAudio(SAMPLE_RATE, 16, listOf(samples)))
    }
}
