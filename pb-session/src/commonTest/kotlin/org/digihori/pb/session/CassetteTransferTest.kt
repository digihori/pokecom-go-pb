package org.digihori.pb.session

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.digihori.pb.core.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class CassetteTransferTest {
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
