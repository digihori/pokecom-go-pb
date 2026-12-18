package org.digihori.pb.desktop

import org.digihori.pb.core.PbCassetteModel
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import kotlin.test.*
import org.digihori.pb.session.prepareOpenedCassetteWave
import org.digihori.pb.session.cassettePlaybackPcm16

class PbWavTest {
    @Test fun programLeadersMatchDeviceRecordings() {
        val source = (1..17).joinToString("\n") { "${it * 10} END" }
        for (all in listOf(false, true)) {
            val blocks = PbCassette.encode(source, null, wav = true, allBanks = all)
            val audio = PbWav.read(org.digihori.pb.session.PbWav.encodeSegments(blocks))
            val result = PbWav.analyze(audio, 0)
            assertEquals(source, assertNotNull(result.program).banks[0])
            assertEquals(blocks.size, result.segments.size)
            var end = 0
            result.segments.forEachIndexed { index, segment ->
                val seconds = (segment.first().start - end).toDouble() / audio.sampleRate
                assertEquals(if (index == 0) 7.20 else 5.87, seconds, 0.005)
                end = segment.last().end
            }
        }
    }

    @Test fun putTimingAndTerminatorFollowModelForSameVariableRange() {
        val header = byteArrayOf(0xE5.toByte(), 0x33, 0x24, 0x32, 0x33, 0x13, 7, 0x20, 0x5D, 0, 8)
        val body = byteArrayOf(2) + ByteArray(26 * 8) + byteArrayOf(0xF0.toByte(), 0)
        body[1 + 15 * 8 + 1] = 1 // P in PB-110 TEST3
        for (model in PbCassetteModel.entries) {
            val pb100 = model == PbCassetteModel.PB100
            val audio = PbWav.read(org.digihori.pb.session.PbWav.encodeSegments(listOf(header, body), model))
            val result = PbWav.analyze(audio, 0, model)
            val slots = assertNotNull(result.variables).variables.slots
            assertEquals(26, slots.size)
            assertEquals(slots[0], slots[15])
            val (head, data) = result.segments
            assertEquals(if (pb100) 210 else 211, data.size)
            assertEquals(if (pb100) 7.01 else 7.15, head.first().start.toDouble() / audio.sampleRate, 0.01)
            assertEquals(if (pb100) 4.60 else 5.87, (data.first().start - head.last().end).toDouble() / audio.sampleRate, 0.01)
        }
    }

    @Test fun devicePutWithDedicatedStringHasOneBodyWithOptionalPadding() {
        val header = intArrayOf(0xE4, 0x33, 0x24, 0x32, 0x33, 7, 9, 0x5D, 0x20, 0, 0xF8)
        for (count in listOf(26, 94)) {
            val body = intArrayOf(2) + IntArray(32 + count * 8) + 0xF0
            val blocks = listOf(header, if (count == 94) body + 0 else body)
            val result = PbWav.analyze(makeRecording(blocks, badFinalParity = count == 94), 0)
            assertEquals(count, assertNotNull(result.variables, result.issues.toString()).variables.slots.size)
            assertEquals(listOf(11, body.size), result.segments.map { it.size })
            assertTrue(result.frames.all(WavFrame::valid))
            val wave = org.digihori.pb.session.PbWav.encodeSegments(blocks.map { block ->
                ByteArray(block.size) { block[it].toByte() }
            })
            val audio = PbWav.read(wave)
            val decoded = PbWav.analyze(audio, 0)
            assertEquals(count, assertNotNull(decoded.variables).variables.slots.size)
            val (head, data) = decoded.segments
            assertEquals(6.57, head.first().start.toDouble() / audio.sampleRate, 0.01)
            assertEquals(4.60, (data.first().start - head.last().end).toDouble() / audio.sampleRate, 0.01)
            assertNull(PbWav.analyze(makeRecording(listOf(header, body), badFinalParity = true), 0).variables)
        }
    }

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
        assertTrue(valid.frames.all(WavFrame::valid))
        assertTrue(valid.issues.isEmpty())

        val invalid = PbWav.analyze(makeRecording(listOf(header, body.dropLast(1).toIntArray()), badFinalParity = true), 0)
        assertNull(invalid.program)
        assertTrue(invalid.issues.any { "terminator" in it.message })
    }

    @Test fun deviceSuffixAtEachBlockIsExcludedFromRawFrames() {
        val source = (1..17).joinToString("\n") { "${it * 10} END" }
        for (all in listOf(false, true)) {
            val blocks = PbCassette.encode(source, null, wav = true, allBanks = all)
            assertEquals(if (all) 2 else 3, blocks.size)
            val recording = makeRecording(blocks.map { bytes -> bytes.map { it.toInt() and 255 }.toIntArray() + 6 },
                badSuffix = true)
            val result = PbWav.analyze(recording, 0)
            assertEquals(source, assertNotNull(result.program, result.issues.toString()).banks[0])
            assertEquals(blocks.map { it.size }, result.segments.map { it.size })
            assertTrue(result.frames.all(WavFrame::valid))
        }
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
        badSuffix: Boolean = false,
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
                val corrupt = (badSuffix && byteIndex == segment.lastIndex) ||
                    (badParity && segmentIndex == 1 && byteIndex == 0) ||
                    (badFinalParity && segmentIndex == segments.lastIndex && byteIndex == segment.lastIndex)
                tone(parity != corrupt)
                tone(true)
                tone(true)
            }
        }
        return WavAudio(48000, 16, listOf(samples.toFloatArray()))
    }
}
