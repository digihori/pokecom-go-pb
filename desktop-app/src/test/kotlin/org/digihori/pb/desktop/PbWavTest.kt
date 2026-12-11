package org.digihori.pb.desktop

import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import kotlin.test.*

class PbWavTest {
    @Test fun referenceSaveABytesAndRoundTrip() {
        val audio = PbWav.read(PbWav.encode("[P0]\n10 PRINT \"OK\"\n20 END\n[P3]\n100 A=1\n", "HELLO.bas"))
        assertEquals(22050, audio.sampleRate)
        assertEquals(8, audio.bitDepth)
        val analysis = PbWav.analyze(audio, 0)
        val program = assertNotNull(analysis.program, analysis.issues.toString())
        assertEquals("SAVE A", program.format)
        assertEquals("HELLO", program.name)
        assertEquals("10 PRINT \"OK\"\n20 END", program.banks[0])
        assertEquals("100 A=1", program.banks[3])
        assertEquals(listOf(0xF5, 0x27, 0x24, 0x2B, 0x2B, 0x2E, 0, 0, 0, 0x10, 0),
            analysis.segments[0].map(WavFrame::value))
        assertEquals(listOf(0x02, 0x10, 0, 0xA6, 7, 0x2E, 0x2A, 7, 0xFF, 0x20, 0, 0xAA, 0xFF, 0xE0),
            analysis.segments[1].take(14).map(WavFrame::value))
    }

    @Test fun acceptsPerlRiffSizeQuirkButStillRejectsTruncatedData() {
        val wav = PbWav.encode("10 END", "test.bas")
        val buffer = ByteBuffer.wrap(wav).order(LITTLE_ENDIAN)
        buffer.putInt(4, buffer.getInt(4) + 4)
        assertEquals("10 END", assertNotNull(PbWav.analyze(PbWav.read(wav), 0).program).banks[0])
        assertFailsWith<IllegalArgumentException> { PbWav.read(wav.copyOf(wav.size - 4)) }
    }

    @Test fun splitSaveConcatenatesLineAndChecksParity() {
        val header = intArrayOf(0xD0, 0, 0, 0, 0, 0, 0, 0, 0, 0x10, 0)
        val first = intArrayOf(2, 0x10, 0, 0xA6, 0x07, 0x20, 0xF1)
        val last = intArrayOf(2, 0x21, 0x07, 0xFF, 0xF0)
        val valid = makeRecording(listOf(header, first, last))
        assertEquals("10 PRINT \"AB\"", assertNotNull(PbWav.analyze(valid, 0).program).banks[0])
        val invalid = PbWav.analyze(makeRecording(listOf(header, first, last), badParity = true), 0)
        assertNull(invalid.program)
        assertTrue(invalid.frames.isNotEmpty())
        assertTrue(invalid.issues.any { it.sample != null && "parity" in it.message })
    }

    @Test fun silenceAndTruncatedRiffAreRejected() {
        assertNull(PbWav.analyze(WavAudio(44100, 16, listOf(FloatArray(44100))), 0).program)
        val wav = PbWav.encode("10 END", "test.bas")
        assertFailsWith<IllegalArgumentException> { PbWav.read(wav.copyOf(wav.size - 1)) }
    }

    @Test fun recordingAtNominalBaudCanBeReadFromStereoPcm16() {
        val original = makeRecording(listOf(
            intArrayOf(0xD0, 0, 0, 0, 0, 0, 0, 0, 0, 0x10, 0),
            intArrayOf(2, 0x10, 0, 0xAA, 0xFF, 0xF0),
        ))
        val samples = original.channels.single()
        val wave = ByteBuffer.allocate(44 + samples.size * 4).order(LITTLE_ENDIAN)
        wave.put("RIFF".encodeToByteArray()).putInt(wave.capacity() - 8)
        wave.put("WAVEfmt ".encodeToByteArray()).putInt(16)
        wave.putShort(1).putShort(2).putInt(48000).putInt(192000).putShort(4).putShort(16)
        wave.put("data".encodeToByteArray()).putInt(samples.size * 4)
        for (sample in samples) wave.putShort(0).putShort((sample * 9000).toInt().toShort())
        val audio = PbWav.read(wave.array())
        assertNull(PbWav.analyze(audio, 0).program)
        assertEquals("10 END", assertNotNull(PbWav.analyze(audio, 1).program).banks[0])
    }

    private fun makeRecording(segments: List<IntArray>, badParity: Boolean = false): WavAudio {
        val samples = ArrayList<Float>()
        fun tone(one: Boolean) {
            val cycles = if (one) 8 else 4
            repeat(160) { index ->
                val angle = 2.0 * kotlin.math.PI * index * cycles / 160
                samples += (0.08 + 0.65 * kotlin.math.sin(angle)).toFloat()
            }
        }
        for ((segmentIndex, segment) in segments.withIndex()) {
            repeat(80) { tone(true) }
            for ((byteIndex, byte) in segment.withIndex()) {
                tone(false)
                repeat(8) { tone(byte and (1 shl it) != 0) }
                val parity = byte.countOneBits() % 2 == 1
                tone(if (badParity && segmentIndex == 1 && byteIndex == 0) !parity else parity)
                tone(true)
                tone(true)
            }
        }
        return WavAudio(48000, 16, listOf(samples.toFloatArray()))
    }
}
