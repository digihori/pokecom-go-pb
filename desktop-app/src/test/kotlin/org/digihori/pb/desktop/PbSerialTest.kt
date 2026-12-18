package org.digihori.pb.desktop

import kotlinx.coroutines.runBlocking
import org.digihori.pb.core.PbCassetteModel
import kotlin.test.*

class PbSerialTest {
    @Test fun serialProgramUsesTheSelectedTokenModel() {
        val pb110 = PbCassetteModel.PB110
        val source = "10 NEW\n20 REM  X:\"  "
        val stream = PbSerial.prepare(source, pb110)
        assertEquals(source, PbSerial.decode(stream.bytes, pb110).banks[0])
        assertFailsWith<IllegalArgumentException> { PbSerial.decode(stream.bytes, PbCassetteModel.PB100) }

        val clear = PbSerial.encode("10 CLEAR", PbCassetteModel.PB100)
        assertEquals("10 NEW", PbSerial.decode(clear, pb110).banks[0])
    }

    @Test fun moduleStreamUsesLeadersAndNoWavEndByte() {
        val source = "[P0]\n10 PRINT \"OK\"\n[P3]\n20 END"
        val bytes = PbSerial.encode(source)
        assertEquals("o".repeat(320), bytes.copyOfRange(0, 320).decodeToString())
        assertEquals("ng", bytes.copyOfRange(320, 322).decodeToString())
        assertEquals("o".repeat(224), bytes.copyOfRange(342, 566).decodeToString())
        // 0xF0 at the end of the stream, with no trailing WAV 0x00 frame.
        assertEquals("Pg", bytes.takeLast(2).toByteArray().decodeToString())
        val captured = bytes.decodeToString().chunked(64).joinToString("\r\n").encodeToByteArray()
        val program = PbSerial.decode(captured)
        assertEquals("10 PRINT \"OK\"", program.banks[0])
        assertEquals("20 END", program.banks[3])
        assertFailsWith<IllegalArgumentException> { PbSerial.decode(bytes.copyOf(bytes.size - 1)) }
        bytes[320] = (bytes[320] + 1).toByte()
        assertFailsWith<IllegalArgumentException> { PbSerial.decode(bytes) }
    }

    @Test fun plainSourceUsesLoadAndSplitsSaveSegments() {
        val source = (1..25).joinToString("\n") { "${it * 10} PRINT \"OK\"" }
        val prepared = PbSerial.prepare(source)
        assertEquals("LOAD", prepared.loadCommand)
        assertEquals(source, prepared.source)
        assertEquals("SAVE", PbSerial.decode(prepared.bytes).format)
        assertEquals(source, PbSerial.decode(prepared.bytes).banks[0])
        val segments = PbCassette.encode(source, null, wav = false, allBanks = false)
        assertEquals(0xD0, segments.first()[0].toInt() and 0xFF)
        assertEquals(listOf(66, 66, 66, 10), segments.drop(1).map { it.size })
        assertTrue(segments.drop(1).dropLast(1).all { (it[it.lastIndex - 1].toInt() and 0xFF) == 0xFF && (it.last().toInt() and 0xFF) == 0xF1 })
        assertEquals(0xF0, segments.last().last().toInt() and 0xFF)
        assertEquals("LOAD A", PbSerial.prepare("\uFEFF[P0]\n$source").loadCommand)
    }

    @Test fun unnamedSaveHeaderFromDeviceDoesNotRejectProgramData() {
        val source = "10 END"
        val bytes = PbSerial.prepare(source).bytes.copyOf()
        val word = PbCassette.word(0xDF)
        bytes[320] = (0x30 + (word and 0x3F)).toByte()
        bytes[321] = (0x30 + (word shr 6)).toByte()
        val received = PbSerial.decode(bytes)
        assertEquals("SAVE", received.format)
        assertEquals("", received.name)
        assertEquals(source, received.banks[0])
    }

    @Test fun pacingWritesIndividualBytesAndWaitsForFramePlusIdleGap() = runBlocking {
        val writes = mutableListOf<Pair<Long, Byte>>()
        var now = 0L
        var sent = 0
        val bytes = byteArrayOf(0x00, 0x55, 0xFF.toByte())
        PbSerial.send(bytes, { writes += now to it }, { sent = it }, { now }, { now += it })
        assertEquals(bytes.toList(), writes.map { it.second })
        assertEquals(listOf(0L, 2_041_667L, 4_083_334L), writes.map { it.first })
        assertEquals(3, sent)
    }
}
