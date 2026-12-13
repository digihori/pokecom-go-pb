package org.digihori.pb.desktop

import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import kotlin.test.*
import org.digihori.pb.session.prepareOpenedCassetteWave
import org.digihori.pb.session.cassettePlaybackPcm16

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

    @Test fun ignoresInvalidTrailingFrameOnlyAfterValidProgramTerminator() {
        val header = intArrayOf(0xD0, 0, 0, 0, 0, 0, 0, 0, 0, 0x10, 0)
        val body = intArrayOf(2, 0x10, 0, 0xAA, 0xFF, 0xF0, 0)
        val valid = PbWav.analyze(makeRecording(listOf(header, body + 0xFF), badFinalParity = true), 0)
        assertEquals("10 END", assertNotNull(valid.program, valid.issues.toString()).banks[0])
        assertFalse(valid.frames.last().valid)
        assertTrue(valid.issues.isEmpty())

        val invalid = PbWav.analyze(makeRecording(listOf(header, body.dropLast(1).toIntArray()), badFinalParity = true), 0)
        assertNull(invalid.program)
        assertTrue(invalid.issues.any { "terminator" in it.message })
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

    @Test fun decodesSlowerRecordedFramesWithValidParity() {
        val header = intArrayOf(0xD0, 0, 0, 0, 0, 0, 0, 0, 0, 0x10, 0)
        val body = intArrayOf(2, 0x10, 0, 0xAA, 0xFF, 0xF0, 0)
        val audio = makeRecording(listOf(header, body), samplesPerBit = 165)
        assertEquals("10 END", assertNotNull(PbWav.analyze(audio, 0).program).banks[0])
        val corrupt = makeRecording(listOf(header, body), badParity = true, samplesPerBit = 165)
        assertNull(PbWav.analyze(corrupt, 0).program)
    }

    @Test fun openedQuietCassetteRaisesTheDecodableChannelWithoutClipping() {
        val original = PbWav.read(PbWav.encode("10 END", "test.bas"))
        val quiet = original.channels.single().map { it * 0.15f }.toFloatArray()
        val stereo = original.copy(channels = listOf(FloatArray(quiet.size), quiet))
        val prepared = prepareOpenedCassetteWave(stereo)
        assertTrue(prepared.levelRaised)
        assertEquals(1, prepared.analysis?.channel)
        val adjusted = prepared.audio.channels.single()
        assertTrue(adjusted.maxOrNull()!! in 0.65f..0.99f)
        assertTrue(adjusted.minOrNull()!! >= -0.99f)
        assertEquals("10 END", assertNotNull(PbWav.analyze(prepared.audio, 0).program).banks[0])
        assertNotSame(quiet, adjusted)
        assertFalse(prepareOpenedCassetteWave(original).levelRaised)
    }

    @Test fun mobilePlaybackEncodesQuietCassetteAsLouderPcm16AtTheSameRate() {
        val bytes = PbWav.encode("10 END", "test.bas")
        for (index in 44 until bytes.size) {
            bytes[index] = (128 + ((bytes[index].toInt() and 255) - 128) / 8).toByte()
        }
        val original = PbWav.read(bytes)
        val playable = PbWav.read(assertNotNull(cassettePlaybackPcm16(bytes)))
        assertEquals(original.sampleRate, playable.sampleRate)
        assertEquals(16, playable.bitDepth)
        assertEquals(original.channels.single().size, playable.channels.single().size)
        assertTrue(playable.channels.single().max() > original.channels.single().max() * 4)
        assertEquals("10 END", assertNotNull(PbWav.analyze(playable, 0).program).banks[0])
    }

    @Test fun ordinaryWaveformKeepsItsChannelsAndLevel() {
        val audio = WavAudio(48000, 16, listOf(FloatArray(4800) { 0.05f }, FloatArray(4800) { -0.05f }))
        val prepared = prepareOpenedCassetteWave(audio)
        assertSame(audio, prepared.audio)
        assertFalse(prepared.levelRaised)
        assertNull(prepared.analysis)
    }

    private fun makeRecording(
        segments: List<IntArray>,
        badParity: Boolean = false,
        badFinalParity: Boolean = false,
        samplesPerBit: Int = 160,
    ): WavAudio {
        val samples = ArrayList<Float>()
        fun tone(one: Boolean) {
            val cycles = if (one) 8 else 4
            repeat(samplesPerBit) { index ->
                val angle = 2.0 * kotlin.math.PI * index * cycles / samplesPerBit
                samples += (0.08 + 0.65 * kotlin.math.sin(angle)).toFloat()
            }
        }
        for ((segmentIndex, segment) in segments.withIndex()) {
            repeat(80) { tone(true) }
            for ((byteIndex, byte) in segment.withIndex()) {
                tone(false)
                repeat(8) { tone(byte and (1 shl it) != 0) }
                val parity = byte.countOneBits() % 2 == 1
                val corrupt = (badParity && segmentIndex == 1 && byteIndex == 0) ||
                    (badFinalParity && segmentIndex == segments.lastIndex && byteIndex == segment.lastIndex)
                tone(parity != corrupt)
                tone(true)
                tone(true)
            }
        }
        return WavAudio(48000, 16, listOf(samples.toFloatArray()))
    }
}
