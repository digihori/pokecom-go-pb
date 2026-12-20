package org.digihori.pb.session

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.digihori.pb.core.*
import kotlin.test.*
import kotlin.math.PI
import kotlin.math.sin

@OptIn(ExperimentalCoroutinesApi::class)
class CassetteTransferTest {
    @Test fun saveSaveAAndPutUseFullScaleSineAt300Baud() {
        val put = listOf(
            byteArrayOf(0xEF.toByte()) + ByteArray(9) + 8.toByte(),
            byteArrayOf(2) + ByteArray(8) + byteArrayOf(0xF0.toByte(), 0),
        )
        val cases = listOf(
            PbCassette.encode("10 END", "TEST", wav = true, allBanks = false) to 2160,
            PbCassette.encode("[P0]\n10 X=1\n[P1]\n10 END", "TEST", wav = true) to 2160,
            put to 2145,
        )
        for ((blocks, headerBits) in cases) {
            val bytes = PbWav.encodeSegments(blocks, PbCassetteModel.PB110)
            val audio = PbWav.read(bytes)
            assertEquals(22050, audio.sampleRate)
            assertEquals(8, audio.bitDepth)
            val bits = headerBits + 1761 + blocks.sumOf { it.size * 12 }
            assertEquals((bits * 147 + 1) / 2, audio.channels.single().size)
            // Check both phases at the transition from leader to the first start bit.
            val boundary = headerBits * 73.5
            for (i in boundary.toInt() - 147 until boundary.toInt() + 73) {
                val hz = if (i < boundary) 2400 else 1200
                val expected = 127.5 + 127.5 * sin(2 * PI * hz * (i - boundary) / 22050)
                assertEquals(expected, (bytes[44 + i].toInt() and 255).toDouble(), 0.501)
            }
            val decoded = PbWav.analyze(audio, 0, PbCassetteModel.PB110)
            assertTrue(decoded.issues.isEmpty(), decoded.issues.toString())
            assertContentEquals(blocks.first() + blocks.last(), decoded.raw())
        }
    }

    @Test fun readsLegacySquareWaveAt306Baud() {
        val blocks = PbCassette.encode("10 END", "TEST", wav = true, allBanks = false)
        val samples = mutableListOf<Float>()
        fun bit(mark: Boolean) {
            repeat(72) { i ->
                val high = if (mark) i % 9 < 5 else i % 18 < 9
                samples.add(if (high) 1f else -1f)
            }
        }
        for (block in blocks) {
            repeat(80) { bit(true) }
            for (byte in block) {
                val word = PbCassette.word(byte.toInt() and 255)
                repeat(12) { bit(word and (1 shl it) != 0) }
            }
        }
        val analysis = PbWav.analyze(WavAudio(22050, 8, listOf(samples.toFloatArray())), 0)
        assertEquals("10 END", analysis.program?.banks?.get(0))
    }

    @Test fun pb110ProgramRunsAfterCassetteLoadOnlyInV2EnabledModes() = runTest {
        val source = ProgramBankFile.encode(mapOf(
            0 to """
                10 REM  V2: "TEST"
                20 READ A,$:LET B$=MID$(2,2):LET C$=STR$(A):LET D$=KEY$
                30 ON 1 GOSUB #1:ON 1 GOTO 50
                40 A=99:END
                50 RESTORE:READ E:END
                90 DATA 1,"ABCD"
            """.trimIndent(),
            1 to "10 BEEP 0:BEEP 1:RETURN",
        ))
        val model = PbCassetteModel.PB110
        val wave = PbWav.encode(source, "V2", model)
        assertFailsWith<IllegalArgumentException> { PbWav.decodeProgram(wave, model = PbCassetteModel.PB100) }

        val tones = mutableListOf<PbBeep>()
        val session = ExecutionSession(backgroundScope, SessionClock { testScheduler.currentTime }, onBeep = { tones += it })
        val console = PbConsole(session).apply {
            cassetteFile = { _, outgoing ->
                assertNull(outgoing)
                wave
            }
        }
        console.replaceDraft("""LOAD A "V2"""")
        console.press("EXE")
        assertTrue(console.programBanks().first().startsWith("""10 REM  V2: "TEST""""))

        for (mode in listOf(BasicMode.Extended, BasicMode.V2, BasicMode.V1)) {
            tones.clear()
            assertTrue(console.changeBasicMode(mode))
            console.replaceDraft("RUN")
            console.press("EXE")
            advanceTimeBy(5_000)
            runCurrent()
            if (mode == BasicMode.V1) {
                assertEquals("V2_REM_IN_V1", console.state.value.compileFailure?.diagnostics?.first()?.code)
                assertTrue(tones.isEmpty())
            } else {
                val result = session.state.value
                assertEquals(SessionStatus.COMPLETED, result.status, mode.name)
                assertEquals("1", result.variables[VariableId("A")]?.text)
                assertEquals("1", result.variables[VariableId("E")]?.text)
                assertEquals("BC", result.strings[StringVariableId("B\$")].escaped())
                assertEquals("1", result.strings[StringVariableId("C\$")].escaped())
                assertEquals("", result.strings[StringVariableId("D\$")].escaped())
                assertEquals(listOf(PbBeep.Low, PbBeep.High), tones)
            }
        }
        session.close()
    }

    @Test fun pb110DataTextSurvivesCassetteRoundTrip() {
        val source = """10 DATA PRINTCASE,REM,HELLO WORLD,"A,B:C":READ A$"""
        val model = PbCassetteModel.PB110
        val segments = programSegments(source, model)
        assertEquals(source, PbCassette.decode(segments, model).banks[0])
        assertFalse(0xAF in segments.last())
        assertFalse(0xA6 in segments.last())
    }

    @Test fun cassetteTokenC6DependsOnTheSelectedModel() {
        val pb100 = PbCassetteModel.PB100
        val pb110 = PbCassetteModel.PB110
        val clearV1 = programSegments("10 CLEAR", pb100)
        assertEquals(listOf(0x02, 0x10, 0x00, 0xC6, 0xFF, 0xF0), clearV1.last())
        assertEquals("10 CLEAR", PbCassette.decode(clearV1, pb100).banks[0])
        assertEquals("10 NEW", PbCassette.decode(clearV1, pb110).banks[0])
        assertEquals(clearV1, programSegments("10 NEW", pb110))
        assertEquals(listOf(0x02, 0x10, 0x00, 0xB4, 0xFF, 0xF0), programSegments("10 CLEAR", pb110).last())
        assertFailsWith<IllegalArgumentException> { PbCassette.decode(programSegments("10 CLEAR", pb110), pb100) }
        assertEquals(clearV1, programSegments("10 NEW", pb100))
    }

    @Test fun pb110KeepsMidVariantsAndEncodesKeyDollarAsTwoBytes() {
        val model = PbCassetteModel.PB110
        val source = "10 A\$=MID(1,2):B\$=MID\$(3):C\$=KEY\$"
        val segments = programSegments(source, model)
        assertEquals(listOf(
            0x02, 0x10, 0x00,
            0x20, 0x09, 0x0C, 0x92, 0x11, 0x5D, 0x12, 0x1C, 0xFE,
            0x21, 0x09, 0x0C, 0x9C, 0x13, 0x1C, 0xFE,
            0x22, 0x09, 0x0C, 0x93, 0x09,
            0xFF, 0xF0,
        ), segments.last())
        assertEquals(source, PbCassette.decode(segments, model).banks[0])
        assertEquals(segments, programSegments(source.replace("MID\$(", "MID\$ ("), model))
        assertEquals(segments, programSegments(source, PbCassetteModel.PB100))

        val mid = "10 A\$=MID(1,2):B\$=KEY"
        val pb100 = PbCassetteModel.PB100
        assertEquals(mid, PbCassette.decode(programSegments(mid, pb100), pb100).banks[0])
    }

    @Test fun pb110RemarkSurvivesCassetteAndWavRoundTripsLiterally() {
        val model = PbCassetteModel.PB110
        val source = "10 REM  A:\"  \n20 PRINT \"REM:  \""
        val segments = programSegments(source, model)
        assertEquals(listOf(0x02, 0x10, 0x00, 0xAF, 0, 0, 0x20, 0x5F, 0x07, 0, 0, 0xFF), segments.last().take(12))
        assertEquals(source, PbCassette.decode(segments, model).banks[0])
        assertEquals(segments, programSegments(checkNotNull(PbCassette.decode(segments, model).banks[0]), model))
        assertEquals(source, PbWav.decodeProgram(PbWav.encode(source, "REM", model), model = model).banks[0])

        assertFailsWith<IllegalArgumentException> { programSegments("10 PRINT 1:REM comment", model) }
        assertFailsWith<IllegalArgumentException> { programSegments("10 IF 1 THEN REM comment", model) }
        assertEquals(segments, programSegments(source, PbCassetteModel.PB100))
        val misplaced = listOf(0x02, 0x10, 0x00, 0xAA, 0xFE, 0xAF, 0xFF, 0xF0)
        assertFailsWith<IllegalArgumentException> { PbCassette.decode(listOf(segments.first(), misplaced), model) }
    }

    @Test fun pb110KeepsDataBankSuffixBytesAndTheVerifySpelling() {
        val model = PbCassetteModel.PB110
        val source = "10 SAVE#:LOAD#:READ#:LIST#:NEW#:RESTORE#:WRITE#:VERIFY"
        val segments = programSegments(source, model)
        assertEquals(listOf(0x02, 0x10, 0x00,
            0xC1, 0x08, 0xFE, 0xC2, 0x08, 0xFE, 0xAC, 0x08, 0xFE, 0xC4, 0x08, 0xFE,
            0xC6, 0x08, 0xFE, 0xAD, 0x08, 0xFE, 0xCA, 0xFE, 0xC3, 0xFF, 0xF0), segments.last())
        assertEquals(source, PbCassette.decode(segments, model).banks[0])
        val compactRestore = programSegments("10 RESTOREM", model)
        assertEquals("10 RESTORE M", PbCassette.decode(compactRestore, model).banks[0])
        assertEquals("10 VER", PbCassette.decode(programSegments("10 VERIFY", model)).banks[0])
    }

    @Test fun consoleSaveAndLoadUseTheBasicModeCassetteFormat() = runTest {
        val session = ExecutionSession(backgroundScope)
        val source = "10 CLEAR\n20 REM  A:\"  "
        val model = PbCassetteModel.PB110
        val writer = PbConsole(session).apply {
            restoreAreas(listOf(source))
        }
        var wave: ByteArray? = null
        writer.cassetteFile = { _, bytes ->
            wave = checkNotNull(bytes)
            byteArrayOf()
        }
        writer.replaceDraft("SAVE \"PB110\"")
        writer.press("EXE")
        val saved = checkNotNull(wave)
        assertFailsWith<IllegalArgumentException> { PbWav.decodeProgram(saved, model = PbCassetteModel.PB100) }

        val reader = PbConsole(session).apply {
            cassetteFile = { _, bytes -> if (bytes == null) saved else null }
        }
        reader.replaceDraft("LOAD \"PB110\"")
        reader.press("EXE")
        assertEquals(source, reader.programBanks()[0])
        session.close()
    }

    @Test fun strictV1CanWriteV2TokensWhileKeepingItsSharedCodes() = runTest {
        val session = ExecutionSession(backgroundScope)
        val console = PbConsole(session, initialBasicMode = BasicMode.V1)
        console.restoreAreas(listOf("10 CLEAR\n20 LET A$=STR$(1):A=RND(3)"))
        var wave: ByteArray? = null
        console.cassetteFile = { _, bytes ->
            wave = bytes
            byteArrayOf()
        }
        console.replaceDraft("""SAVE "MIXED"""")
        console.press("EXE")
        val saved = assertNotNull(wave)
        val expected = PbCassette.encode(console.programBanks()[0], "MIXED.wav", wav = true, allBanks = false,
            model = PbCassetteModel.PB100)
        assertContentEquals(PbWav.encodeSegments(expected), saved)
        val body = expected.last().map { it.toInt() and 0xff }
        assertEquals(listOf(0x8e, 0x1d), body.windowed(2).first { it[0] == 0x8e })
        assertTrue(0xc6 in body)
        assertTrue(0x9a in body)
        session.close()
    }

    private fun programSegments(source: String, model: PbCassetteModel) =
        PbCassette.encode(source, null, wav = false, allBanks = false, model = model)
            .map { segment -> segment.map { it.toInt() and 0xFF } }

    @Test
    fun realVariableHeadersAndSlotsDecode() {
        val negativeFraction = PbVariableCassette.decode(listOf(
            listOf(0xE7, 0x2D, 0x24, 0x26, 0x25, 0x31, 0x20, 0x22, 0x07, 0x00, 0x08),
            listOf(0x02, 0x98, 0x05, 0, 0, 0, 0, 0, 1, 0xF0, 0),
        ))
        assertEquals("NEGFRAC", negativeFraction.name)
        val number = assertIs<CassetteVariable.Number>(negativeFraction.variables.slots.single())
        assertEquals(-0.01, number.value.text.toDouble())

        val dedicated = PbVariableCassette.decode(listOf(
            listOf(0xEF, 0xFF, 0x27, 0x28, 0x32, 0x00, 0x28, 0x32, 0x00, 0x00, 0xF8),
            listOf(2, 14, 0x33, 0x27, 0x28, 0x32, 0, 0x28, 0x32, 0, 0x20, 0, 0x2F, 0x24, 0x2D, 0x1A, 0xFF) +
                List(15) { 0 } + listOf(0xFF, 0xF0, 0),
        ))
        assertEquals("", dedicated.name)
        assertEquals("THIS IS A PEN.", dedicated.variables.dedicated?.escaped())
        assertTrue(dedicated.variables.slots.isEmpty())
    }

    @Test
    fun programWaitsForPutAndGetAndAppliesOnlyReceivedSlots() = runTest {
        val session = ExecutionSession(backgroundScope, SessionClock { testScheduler.currentTime })
        session.submit(SessionCommand.SetInstructionDelay(1))
        val console = PbConsole(session, backgroundScope)
        val writer = CompletableDeferred<Unit>()
        val reader = CompletableDeferred<Unit>()
        var wave: ByteArray? = null
        console.cassetteDirect = { transfer ->
            val outgoing = transfer.outgoing
            if (outgoing != null) {
                wave = PbWav.encodeSegments(outgoing)
                writer.await()
                emptyList()
            } else {
                reader.await()
                val audio = PbWav.read(checkNotNull(wave))
                val decoded = PbWav.analyze(audio, 0)
                assertEquals("PAIR", decoded.variables?.name)
                checkNotNull(PbWav.decodedSegments(decoded.segments)).also {
                    assertTrue(transfer.accepts(it))
                }
            }
        }
        console.importSource(
            """
            10 A=123.45:B$="ABC":$="THIS IS A PEN."
            20 PUT "PAIR" $,A,B
            30 C=0:D=0:E=99:$="OLD TEXT"
            40 GET "PAIR" $,C,E
            50 F=1:END
            """.trimIndent(),
        )
        console.replaceDraft("RUN")
        console.press("EXE")
        advanceTimeBy(500)
        runCurrent()
        assertTrue(session.state.value.waitingForTransfer)
        assertEquals(20, session.state.value.nextInstruction?.lineNumber)
        assertEquals(0.0, session.state.value.variables[VariableId("E")]?.text?.toDouble())

        writer.complete(Unit)
        advanceTimeBy(500)
        runCurrent()
        assertTrue(session.state.value.waitingForTransfer)
        assertEquals(40, session.state.value.nextInstruction?.lineNumber)
        assertEquals("OLD TEXT", session.state.value.strings[StringVariableId("$")].escaped())

        reader.complete(Unit)
        advanceTimeBy(500)
        runCurrent()
        val result = session.state.value
        assertEquals(SessionStatus.COMPLETED, result.status)
        assertEquals(123.45, result.variables[VariableId("C")]?.text?.toDouble())
        assertEquals("ABC", result.strings[StringVariableId("D$")].escaped())
        assertEquals(99.0, result.variables[VariableId("E")]?.text?.toDouble())
        assertEquals("THIS IS A PEN.", result.strings[StringVariableId("$")].escaped())
        assertEquals(1.0, result.variables[VariableId("F")]?.text?.toDouble())
    }

    @Test
    fun cancellingGetFileSelectionReturnsToReadyAndKeepsVariables() = runTest {
        val session = ExecutionSession(backgroundScope, SessionClock { testScheduler.currentTime })
        val console = PbConsole(session, backgroundScope)
        console.cassetteFile = { _, _ -> null }
        console.replaceDraft("A=42")
        console.press("EXE")
        console.replaceDraft("GET A")
        console.press("EXE")
        assertNull(console.state.value.message)
        fun lcd() = (0 until LcdFrame.WIDTH).map {
            (console.state.value.lcd[it] as PbCharacter.Text).value
        }.joinToString("").trimEnd()
        assertEquals("READY P0", lcd())
        console.replaceDraft("A")
        console.press("EXE")
        assertEquals(42.0, lcd().trim().toDouble())
    }

    @Test
    fun cancellingGetFileSelectionDuringProgramStopsBeforeNextStatement() = runTest {
        val session = ExecutionSession(backgroundScope, SessionClock { testScheduler.currentTime })
        session.submit(SessionCommand.SetInstructionDelay(1))
        val console = PbConsole(session, backgroundScope)
        val closePicker = CompletableDeferred<Unit>()
        console.cassetteFile = { _, _ ->
            closePicker.await()
            null
        }
        console.importSource("10 A=42\n20 GET A\n30 A=99:END")
        console.replaceDraft("RUN")
        console.press("EXE")
        advanceTimeBy(20)
        runCurrent()
        assertTrue(session.state.value.waitingForTransfer)
        closePicker.complete(Unit)
        advanceTimeBy(20)
        runCurrent()
        val result = session.state.value
        assertEquals(SessionStatus.READY, result.status)
        assertFalse(result.waitingForTransfer)
        assertNull(result.diagnostic)
        assertEquals(42.0, result.variables[VariableId("A")]?.text?.toDouble())
    }

    @Test
    fun unnamedSaveKeepsTheOriginalWaveForMobilePlayback() = runTest {
        val session = ExecutionSession(backgroundScope)
        val console = PbConsole(session, backgroundScope)
        var saved: ByteArray? = null
        console.cassetteFile = { _, bytes ->
            saved = assertNotNull(bytes)
            byteArrayOf()
        }
        console.importSource("10 PRINT X")
        console.replaceDraft("SAVE")
        console.press("EXE")

        val before = assertNotNull(saved)
        assertNull(cassettePlaybackPcm16(before))
        val decoded = PbWav.analyze(PbWav.read(before), 0)
        assertTrue(decoded.issues.isEmpty(), decoded.issues.toString())
        assertEquals(0xD0, decoded.segments.first().first().value)
        assertEquals("10 PRINT X", decoded.program?.banks?.get(0))
        session.close()
    }

    @Test
    fun androidPlaybackConvertsAnUnnamedSaveTo48kWithoutChangingCassetteFrames() {
        val source = PbWav.encodeSegments(PbCassette.encode("10 PRINT X", null, wav = true, allBanks = false))
        val original = PbWav.read(source)
        val playback = assertNotNull(cassettePlaybackPcm16(source, sampleRate = 48000))
        val audio = PbWav.read(playback)
        assertEquals(48000, audio.sampleRate)
        assertEquals(16, audio.bitDepth)
        assertEquals(1, audio.channels.size)
        assertEquals(original.channels.single().size / 22050.0, audio.channels.single().size / 48000.0, 1.0 / 48000)
        val decoded = PbWav.analyze(audio, 0)
        assertTrue(decoded.issues.isEmpty(), decoded.issues.toString())
        assertContentEquals(PbWav.analyze(original, 0).raw(), decoded.raw())
        assertEquals("10 PRINT X", decoded.program?.banks?.get(0))
        assertNull(cassettePlaybackPcm16(playback, sampleRate = 48000))
    }

    @Test
    fun directSaveAndLoadRoundTripButProgramCommandsFailWithErr2() = runTest {
        val session = ExecutionSession(backgroundScope, SessionClock { testScheduler.currentTime })
        session.submit(SessionCommand.SetInstructionDelay(1))
        val console = PbConsole(session, backgroundScope)
        var wave: ByteArray? = null
        console.cassetteFile = { _, data ->
            if (data != null) {
                wave = data
                byteArrayOf()
            } else wave
        }
        console.importSource("10 A=1:END")
        console.replaceDraft("SAVE \"SAMPLE\"")
        console.press("EXE")
        console.importSource("10 A=2:END")
        console.replaceDraft("LOAD \"SAMPLE\"")
        console.press("EXE")
        assertEquals("10 A=1:END", console.programBanks()[0])

        for (command in listOf("SAVE", "LOAD")) {
            console.importSource("10 $command:END")
            console.replaceDraft("RUN")
            console.press("EXE")
            advanceTimeBy(100)
            runCurrent()
            assertEquals(SessionStatus.FAILED, session.state.value.status)
            assertEquals(2, session.state.value.diagnostic?.pbErrorNumber())
        }
    }
}
