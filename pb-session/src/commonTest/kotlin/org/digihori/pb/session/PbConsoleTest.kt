package org.digihori.pb.session

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.digihori.pb.core.LcdFrame
import org.digihori.pb.core.PbCharacter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PbConsoleTest {
    @Test fun startsInRunAndUpdatesEachKeyBeforeExe() = runTest {
        val session = ExecutionSession(backgroundScope)
        val console = PbConsole(session)
        assertEquals(PbMode.RUN, console.state.value.mode)
        assertEquals("READY P0", console.state.value.lcd.readable())
        console.press("7")
        assertEquals("7", console.state.value.lcd.readable())
        console.press("MLT")
        console.press("8")
        assertEquals("7*8", console.state.value.lcd.readable())
        console.press("EXE")
        assertEquals("56", console.state.value.lcd.readable())
        console.press("ANS")
        console.press("PLS")
        console.press("2")
        console.press("EXE")
        assertEquals("58", console.state.value.lcd.readable())
        session.close()
    }

    @Test fun runsAcrossBanksAndReturnsToTheCallingStatement() = runTest {
        val session = ExecutionSession(backgroundScope, SessionClock { testScheduler.currentTime })
        val console = PbConsole(session)
        console.restoreAreas(listOf(
            "10 A=1:FOR I=1 TO 2:GOSUB #1:NEXT I:GOTO #3:A=99",
            "20 A=A+2:GOSUB #(1+1):RETURN",
            "30 GOTO 40:A=99\n40 A=A+4:RETURN",
            "10 PRINT A",
        ))
        console.press("SHIFT")
        console.press("0")
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals("13", session.state.value.lcd.readable())
        assertEquals("pb:P3", session.state.value.source?.id?.value)
        assertEquals(0, session.state.value.subroutines.depth)
        assertTrue(session.state.value.waitingForPrintConfirmation)
        session.close()
    }

    @Test fun writesTenIndependentAreasAndStartsOnlyWhenRequested() = runTest {
        val session = ExecutionSession(backgroundScope)
        var stored = emptyList<String>()
        val console = PbConsole(session) { stored = it; true }
        console.press("MODE")
        console.press("1")
        assertEquals(PbMode.WRT, console.state.value.mode)
        for (area in 0..9) {
            console.press("SHIFT")
            console.press(area.toString())
            console.replaceDraft("10 PRINT $area")
            console.press("EXE")
        }
        assertEquals((0..9).map { "10 PRINT $it" }, stored)
        console.press("MODE")
        console.press("0")
        assertEquals(SessionStatus.EMPTY, session.state.value.status)
        val restarted = PbConsole(session)
        restarted.restoreAreas(stored)
        restarted.press("SHIFT")
        restarted.press("0")
        assertEquals("pb:P0", session.state.value.source?.id?.value)
        assertEquals(SessionStatus.RUNNING, session.state.value.status)
        session.close()
    }

    @Test fun runFromNextLineAndContinueAfterStopStatement() = runTest {
        val session = ExecutionSession(backgroundScope, SessionClock { testScheduler.currentTime }, 5)
        session.submit(SessionCommand.SetInstructionDelay(1))
        val console = PbConsole(session)
        console.importSource("10 PRINT 1\n20 STOP\n30 PRINT 3")
        console.replaceDraft("RUN 15")
        console.press("EXE")
        assertEquals(20, session.state.value.nextInstruction?.lineNumber)
        advanceTimeBy(2)
        runCurrent()
        assertTrue(session.state.value.paused)
        assertTrue(session.state.value.programStopped)
        console.press("EXE")
        advanceTimeBy(10)
        runCurrent()
        assertEquals("3", console.state.value.frameFor(session.state.value).readable())
        assertTrue(session.state.value.waitingForPrintConfirmation)
        console.press("EXE")
        assertEquals(SessionStatus.COMPLETED, session.state.value.status)
        session.close()
    }

    @Test fun listsTimedInRunAndByExeInWrt() = runTest {
        val session = ExecutionSession(backgroundScope)
        val console = PbConsole(session, backgroundScope)
        console.importSource("10 PRINT 1\n20 PRINT 2")
        console.replaceDraft("LIST")
        console.press("EXE")
        assertEquals("10 PRINT 1", console.state.value.lcd.readable())
        console.press("STOP")
        advanceTimeBy(2_100)
        assertEquals("10 PRINT 1", console.state.value.lcd.readable())
        console.press("EXE")
        advanceTimeBy(2_001)
        assertEquals("20 PRINT 2", console.state.value.lcd.readable())
        console.press("MODE")
        console.press("1")
        console.replaceDraft("LIST")
        console.press("EXE")
        advanceTimeBy(2_100)
        assertEquals("10 PRINT 1", console.state.value.lcd.readable())
        console.press("EXE")
        assertEquals("20 PRINT 2", console.state.value.lcd.readable())
        session.close()
    }

    @Test fun shiftUsesTheUpperLegendsAndExtUsesLowercaseAndLowerLegends() = runTest {
        val session = ExecutionSession(backgroundScope)
        val console = PbConsole(session)
        assertEquals(null, console.state.value.cursorColumn)
        console.press("Q")
        assertEquals("Q", console.state.value.draft)
        assertEquals(1, console.state.value.cursorColumn)
        console.press("SHIFT")
        assertTrue(console.state.value.shifted)
        console.press("Q")
        assertEquals("Q!", console.state.value.draft)
        assertEquals(false, console.state.value.shifted)
        console.press("MODE")
        console.press("DOT")
        assertTrue(console.state.value.extended)
        console.press("Q")
        console.press("SHIFT")
        console.press("Q")
        assertEquals("Q!q%", console.state.value.draft)
        console.press("SHIFT")
        console.press("1")
        assertEquals(PbMode.WRT, console.state.value.mode)
        console.press("SHIFT")
        console.press("5")
        assertEquals(PbMode.WRT, console.state.value.mode)
        assertEquals(false, console.state.value.shifted)
        console.press("MODE")
        console.press("DOT")
        assertEquals(false, console.state.value.extended)
        console.press("MODE")
        console.press("0")
        assertEquals(PbMode.RUN, console.state.value.mode)
        assertEquals("READY P0", console.state.value.lcd.readable())
        assertEquals(null, console.state.value.cursorColumn)
        console.replaceDraft("ABCDEFGHIJKL")
        assertEquals(11, console.state.value.cursorColumn)
        assertEquals("BCDEFGHIJKL", console.state.value.lcd.readable())
        session.close()
    }

    @Test fun panelFitsWideAndTallViewportsWithoutStretching() {
        val wide = fitPbPanel(1800f, 428f)
        assertEquals(428f * 1218f / 579f, wide.width, 0.01f)
        assertEquals(428f, wide.height, 0.01f)
        val tall = fitPbPanel(450f, 1000f)
        assertEquals(450f, tall.width, 0.01f)
        assertEquals(450f * 579f / 1218f, tall.height, 0.01f)
    }

    @Test fun typingOverwritesAndShiftDeleteInsertsBlank() = runTest {
        val session = ExecutionSession(backgroundScope)
        val console = PbConsole(session)
        console.replaceDraft("ABCD")
        console.press("LA")
        console.press("LA")
        console.press("X")
        assertEquals("ABXD", console.state.value.draft)
        assertEquals(3, console.state.value.cursor)
        console.press("SHIFT")
        console.press("DEL")
        assertEquals("ABX D", console.state.value.draft)
        assertEquals(3, console.state.value.cursor)
        assertEquals(false, console.state.value.shifted)
        console.press("Y")
        assertEquals("ABXYD", console.state.value.draft)
        session.close()
    }

    @Test fun overwriteReplacesAnEscapedSymbolAsOneCell() {
        val heart = org.digihori.pb.core.PbSymbol.HEART.escape
        assertEquals(PbInputEdit("AXB", 2), replacePbInput("A${heart}B", 1, 1, "X"))
        assertEquals(PbInputEdit("${heart}B", heart.length), replacePbInput("AB", 0, 0, heart))
    }

    @Test fun returningToRunShowsReadyWithoutCursorForEveryArea() = runTest {
        val session = ExecutionSession(backgroundScope)
        val console = PbConsole(session)
        for (area in 0..9) {
            console.press("MODE")
            console.press("1")
            console.press("SHIFT")
            console.press(area.toString())
            console.press("MODE")
            console.press("0")
            val display = console.state.value.displayFor(session.state.value, "", 0)
            assertEquals("READY P$area", display.frame.readable())
            assertEquals(null, display.cursorColumn)
            console.press("2")
            assertEquals(1, console.state.value.cursorColumn)
        }
        session.close()
    }

    @Test fun wrtBankOverviewBlinksADigitWhenEmptyAndACursorWhenOccupied() = runTest {
        val session = ExecutionSession(backgroundScope)
        val console = PbConsole(session)
        console.press("MODE")
        console.press("1")
        assertEquals("P 0123456789", console.state.value.lcd.readable())
        assertEquals(2, console.state.value.blinkDigitColumn)
        console.replaceDraft("LIST")
        console.press("EXE")
        assertEquals(2, console.state.value.blinkDigitColumn)
        console.replaceDraft("10X=1")
        console.press("EXE")
        assertEquals("10 X=1", console.state.value.lcd.readable())
        assertEquals(null, console.state.value.cursorColumn)
        console.press("LA")
        console.press("RA")
        assertEquals(null, console.state.value.cursorColumn)
        console.press("SHIFT")
        console.press("1")
        assertEquals("P  123456789", console.state.value.lcd.readable())
        assertEquals(3, console.state.value.blinkDigitColumn)
        console.press("SHIFT")
        console.press("0")
        assertEquals(null, console.state.value.blinkDigitColumn)
        assertEquals(2, console.state.value.cursorColumn)
        session.close()
    }

    @Test fun wrtListDisplaysFirstWindowAndCommitsEditsBeforeAdvancing() = runTest {
        val session = ExecutionSession(backgroundScope)
        var memory = emptyList<String>()
        val console = PbConsole(session) { memory = it; true }
        console.press("MODE")
        console.press("1")
        for (line in listOf("50 PRINT \"HELLO WORLD\"", "20 Y=X+2", "10 X=1")) {
            console.replaceDraft(line)
            console.press("EXE")
            assertEquals(null, console.state.value.cursorColumn)
        }
        console.replaceDraft("LIST")
        console.press("EXE")
        assertEquals("10 X=1", console.state.value.lcd.readable())
        assertEquals(6, console.state.value.cursorColumn)
        console.press("LA")
        console.press("7")
        console.press("EXE")
        assertTrue(memory[0].startsWith("10 X=7\n"))
        assertEquals("20 Y=X+2", console.state.value.lcd.readable())
        assertEquals(8, console.state.value.cursorColumn)
        console.press("DA")
        assertEquals("50 PRINT \"HE", console.state.value.lcd.readable())
        assertEquals(11, console.state.value.cursorColumn)
        console.press("UA")
        assertEquals("20 Y=X+2", console.state.value.lcd.readable())
        console.press("EXE")
        console.press("EXE")
        assertEquals("P  123456789", console.state.value.lcd.readable())
        assertEquals(2, console.state.value.cursorColumn)
        session.close()
    }

    @Test fun wrtArrowsOpenFirstAndLastLinesWithoutList() = runTest {
        val session = ExecutionSession(backgroundScope)
        val console = PbConsole(session)
        console.press("MODE")
        console.press("1")
        console.press("UA")
        assertEquals("P 0123456789", console.state.value.lcd.readable())
        console.importSource("50 PRINT 5\n10 PRINT 1\n20 PRINT 2")
        console.press("DA")
        assertEquals("10 PRINT 1", console.state.value.lcd.readable())
        console.press("AC")
        console.press("UA")
        assertEquals("50 PRINT 5", console.state.value.lcd.readable())
        console.press("UA")
        assertEquals("20 PRINT 2", console.state.value.lcd.readable())
        session.close()
    }

    @Test fun printStopsUntilExeAndTerminalPrintClearsLcd() = runTest {
        val session = ExecutionSession(backgroundScope, SessionClock { testScheduler.currentTime }, 5)
        session.submit(SessionCommand.SetInstructionDelay(1))
        val console = PbConsole(session)
        console.importSource("10 PRINT 1\n20 PRINT 2;\n30 PRINT \"END\"")
        console.press("SHIFT")
        console.press("0")
        advanceTimeBy(20)
        runCurrent()
        val first = session.state.value
        assertEquals("1", first.lcd.readable())
        assertTrue(first.waitingForPrintConfirmation && first.programStopped)
        assertEquals(null, console.state.value.displayFor(first, "", 0).cursorColumn)
        assertEquals(Rejection.INVALID_STATE, session.submit(SessionCommand.Step).rejection)
        console.press("EXE")
        advanceTimeBy(30)
        runCurrent()
        val last = session.state.value
        assertEquals("END", last.lcd.readable())
        assertTrue(last.waitingForPrintConfirmation && last.programStopped)
        assertEquals(SessionStatus.RUNNING, last.status)
        console.press("EXE")
        val finished = session.state.value
        val display = console.state.value.displayFor(finished, "", 0)
        assertEquals(SessionStatus.COMPLETED, finished.status)
        assertEquals(false, finished.programStopped)
        assertEquals("", display.frame.readable())
        assertEquals(0, display.cursorColumn)
        session.close()
    }

    @Test fun fSkinUsesTheFunctionLegendsOnlyWithExtAndShift() = runTest {
        val session = ExecutionSession(backgroundScope)
        val console = PbConsole(session)
        console.press("SHIFT")
        console.press("A", functionSkin = true)
        assertEquals("GOSUB", console.state.value.draft)
        console.press("AC")
        console.press("MODE")
        console.press("DOT")
        console.press("A", functionSkin = true)
        assertEquals("a", console.state.value.draft)
        console.press("AC")
        val expected = listOf("SIN", "COS", "TAN", "ASN", "ACS", "ATN", "LOG", "LN", "EXP",
            "SQR", "ABS", "SGN", "INT", "FRAC", "RAN#", "CSR")
        for ((key, legend) in "ASDFGHJKLZXCVBNM".toList().zip(expected)) {
            console.press("SHIFT")
            console.press(key.toString(), functionSkin = true)
            assertEquals(legend, console.state.value.draft)
            assertEquals(false, console.state.value.shifted)
            console.press("AC")
        }
        console.press("SHIFT")
        console.press("A")
        assertEquals(org.digihori.pb.core.PbSymbol.CIRCLE.escape, console.state.value.draft)
        session.close()
    }

    @Test fun deletingALineClearsTheLcdAndReturnsToTheFirstInputCell() = runTest {
        val session = ExecutionSession(backgroundScope)
        var memory = emptyList<String>()
        val console = PbConsole(session) { memory = it; true }
        console.press("MODE")
        console.press("1")
        console.importSource("10 X=1\n20 Y=2\n50 PRINT 5")
        console.replaceDraft("50")
        console.press("EXE")
        assertEquals("10 X=1\n20 Y=2", memory[0])
        assertEquals("", console.state.value.lcd.readable())
        assertEquals(0, console.state.value.cursorColumn)

        console.replaceDraft("LIST")
        console.press("EXE")
        console.replaceDraft("10")
        console.press("EXE")
        assertEquals("20 Y=2", memory[0])
        assertEquals("", console.state.value.lcd.readable())
        assertEquals(0, console.state.value.cursorColumn)
        session.close()
    }

    @Test fun clearAndNewVariantsDeleteTheRequestedBanks() = runTest {
        val session = ExecutionSession(backgroundScope)
        var memory = emptyList<String>()
        val console = PbConsole(session) { memory = it; true }

        suspend fun populateTwoBanks() {
            console.press("SHIFT")
            console.press("0")
            console.importSource("10 X=1")
            console.press("SHIFT")
            console.press("1")
            console.importSource("20 Y=2")
        }

        console.press("MODE")
        console.press("1")
        for (command in listOf("CLEAR", "NEW")) {
            populateTwoBanks()
            console.replaceDraft(command)
            console.press("EXE")
            assertEquals("10 X=1", memory[0])
            assertEquals("", memory[1])
            assertEquals("P  123456789", console.state.value.lcd.readable())
            assertEquals(3, console.state.value.blinkDigitColumn)
        }

        for (command in listOf("CLEAR A", "CLEARA", "NEW A", "NEWA", "NEW ALL", "NEWALL")) {
            populateTwoBanks()
            console.replaceDraft(command)
            console.press("EXE")
            assertEquals(List(10) { "" }, memory)
            assertEquals("P 0123456789", console.state.value.lcd.readable())
            assertEquals(3, console.state.value.blinkDigitColumn)
        }
        session.close()
    }

    private fun LcdFrame.readable() = (0 until LcdFrame.WIDTH).joinToString("") {
        (this[it] as PbCharacter.Text).value.toString()
    }.trim()
}
