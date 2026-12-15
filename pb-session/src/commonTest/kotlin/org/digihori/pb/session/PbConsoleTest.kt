package org.digihori.pb.session

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.digihori.pb.core.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PbConsoleTest {
    @Test fun readKeepsItsDataBankAcrossGosubUntilRestoreChangesIt() = runTest {
        for (mode in listOf(BasicMode.Extended, BasicMode.V2)) {
            val session = ExecutionSession(backgroundScope, SessionClock { testScheduler.currentTime })
            val console = PbConsole(session, initialBasicMode = mode)
            console.restoreAreas(listOf(
                "10 READ A:GOSUB #1:READ D:RESTORE:READ E:GOTO #2\n20 DATA 1,2",
                "10 READ B:RESTORE:READ C:RETURN\n20 DATA 8,9",
                "10 READ F:END\n20 DATA 99",
            ))
            console.replaceDraft("RUN")
            console.press("EXE")
            advanceTimeBy(5_000)
            runCurrent()

            val state = session.state.value
            assertEquals(SessionStatus.COMPLETED, state.status)
            for ((name, expected) in mapOf("A" to "1", "B" to "2", "C" to "8", "D" to "9", "E" to "1", "F" to "2")) {
                assertEquals(expected, state.variables[VariableId(name)]?.text, name)
            }
            session.close()
        }
    }

    @Test fun firstReadAfterBankJumpSelectsThatBankAndExhaustionDoesNotSwitchBanks() = runTest {
        val session = ExecutionSession(backgroundScope, SessionClock { testScheduler.currentTime })
        val console = PbConsole(session)
        console.restoreAreas(listOf(
            "10 GOSUB #1:READ B:END\n30 DATA 90",
            "10 READ A:RETURN\n30 DATA 8",
        ))
        console.replaceDraft("RUN")
        console.press("EXE")
        advanceTimeBy(1_000)
        runCurrent()

        val state = session.state.value
        assertEquals(SessionStatus.FAILED, state.status)
        assertEquals("OUT_OF_DATA", state.diagnostic?.code)
        assertEquals("8", state.variables[VariableId("A")]?.text)
        assertEquals("0", state.variables[VariableId("B")]?.text)
        session.close()
    }

    @Test fun wrtKeepsDataItemsContainingKeywordPrefixes() = runTest {
        val session = ExecutionSession(backgroundScope)
        val console = PbConsole(session)
        console.press("MODE")
        console.press("1")
        console.replaceDraft("""10 DATA PRINTCASE,REM,"A,B:  """")
        console.press("EXE")
        assertEquals("""10 DATA PRINTCASE,REM,"A,B:  """", console.programBanks().first())
        session.close()
    }

    @Test fun beepReachesTheHostInProgramAndDirectMode() = runTest {
        val tones = mutableListOf<Pair<Long, PbBeep>>()
        val session = ExecutionSession(backgroundScope, clock = SessionClock { testScheduler.currentTime },
            onBeep = { tones += testScheduler.currentTime to it })
        val console = PbConsole(session)
        console.restoreAreas(listOf("""10 PRINT "OLD";:ON 2 GOSUB 90,#1:BEEP 1:END""", "10 BEEP 0:RETURN"))
        console.replaceDraft("RUN")
        console.press("EXE")
        advanceTimeBy(5_000)
        runCurrent()

        assertEquals(listOf(PbBeep.Low, PbBeep.High), tones.map { it.second })
        assertTrue(tones[1].first - tones[0].first >= PbBeep.DURATION_MILLIS)
        assertEquals(SessionStatus.COMPLETED, session.state.value.status)
        assertEquals("", session.state.value.lcd.readable())
        console.press("AC")
        val cleared = console.state.value
        for (argument in 0..1) {
            console.replaceDraft("BEEP $argument")
            console.press("EXE")
            assertEquals(cleared.lcd.readable(), console.state.value.lcd.readable())
            assertEquals(cleared.cursorColumn, console.state.value.cursorColumn)
            assertEquals("", console.state.value.draft)
        }
        assertEquals(listOf(PbBeep.Low, PbBeep.High, PbBeep.Low, PbBeep.High), tones.map { it.second })

        assertTrue(console.changeBasicMode(BasicMode.V1))
        console.replaceDraft("BEEP 1")
        console.press("EXE")
        assertEquals("ERR2", console.state.value.lcd.readable())
        assertEquals(4, tones.size)
        session.close()
    }

    @Test fun beepWaveContainsTheRequestedFrequency() {
        for (tone in PbBeep.entries) {
            val wave = PbWav.read(PbBeepAudio.wave(tone))
            val samples = wave.channels.single()
            assertEquals(PbBeep.DURATION_MILLIS * wave.sampleRate / 1_000, samples.size.toLong())
            val cycles = (1 until samples.size).count { i -> samples[i] > 0 && samples[i - 1] <= 0 }
            assertEquals(tone.frequencyHz * PbBeep.DURATION_MILLIS / 1_000, cycles.toLong())
        }
    }

    @Test fun directLetUsesTheCurrentModeAndReadsHeldKeys() = runTest {
        val session = ExecutionSession(backgroundScope)
        val console = PbConsole(session)

        suspend fun execute(text: String) {
            console.replaceDraft(text)
            console.press("EXE")
        }

        for (mode in listOf(BasicMode.Extended, BasicMode.V2)) {
            assertTrue(console.changeBasicMode(mode))
            execute("LET A=7")
            assertEquals("7", console.state.value.lcd.readable())
            session.submit(SessionCommand.KeyDown("host:K", PbKeyId("K")))
            execute("LET K\$=KEY\$")
            session.submit(SessionCommand.KeyUp("host:K"))
            execute("LET B=K\$=\"K\"")
            assertEquals("1", console.state.value.lcd.readable())
            execute("LET K\$=KEY\$")
            execute("LET B=K\$=\"\"")
            assertEquals("1", console.state.value.lcd.readable())
        }

        assertTrue(console.changeBasicMode(BasicMode.V1))
        execute("LET A=9")
        assertEquals("ERR2", console.state.value.lcd.readable())
        execute("A")
        assertEquals("7", console.state.value.lcd.readable())
        session.close()
    }

    @Test fun wrtAndBankFileKeepRemarkWhitespaceAndPunctuation() = runTest {
        val session = ExecutionSession(backgroundScope)
        var saved = emptyList<String>()
        val console = PbConsole(session) { banks -> saved = banks; true }
        val source = "10 REM  A:\"  "
        console.press("MODE")
        console.press("1")
        console.replaceDraft(source)
        console.press("EXE")
        assertEquals(source, saved.first())

        val reopened = PbConsole(session)
        reopened.restoreAreas(saved)
        assertEquals(source, reopened.programBanks().first())
        reopened.press("MODE")
        reopened.press("1")
        reopened.replaceDraft("LIST")
        reopened.press("EXE")
        assertEquals(source, reopened.state.value.draft)
        reopened.press("EXE")
        assertEquals(source, reopened.programBanks().first())
        val bankFile = ProgramBankFile.encode(mapOf(0 to source))
        assertEquals(source, ProgramBankFile.decode(bankFile)[0])
        session.close()
    }

    @Test fun basicModeControlsThenPrintAndSwitchingEndsAPausedRun() = runTest {
        val session = ExecutionSession(backgroundScope, SessionClock { testScheduler.currentTime })
        val console = PbConsole(session)
        val source = "10 IF 1 THEN PRINT 7\n20 END"
        console.restoreAreas(listOf(source))

        suspend fun runBank() {
            console.press("SHIFT")
            console.press("0")
            advanceTimeBy(1000)
            runCurrent()
        }

        assertEquals(BasicMode.Extended, console.state.value.basicMode)
        runBank()
        assertTrue(session.state.value.waitingForPrintConfirmation)
        assertTrue(console.changeBasicMode(BasicMode.V1))
        assertEquals(SessionStatus.READY, session.state.value.status)
        assertEquals("V1_THEN_TARGET_REQUIRED", console.state.value.compileFailure?.diagnostics?.single()?.code)
        runBank()
        val failure = checkNotNull(console.state.value.compileFailure)
        assertEquals("PRINT 7", failure.source.slice(checkNotNull(failure.diagnostics.single().span)))
        assertEquals(source, console.programBanks().first())

        assertTrue(console.changeBasicMode(BasicMode.V2))
        assertEquals(null, console.state.value.compileFailure)
        runBank()
        assertTrue(session.state.value.waitingForPrintConfirmation)
        session.close()
    }

    @Test fun confirmingWrtLineFormatsKeywordsAndPreservesQuotedSpaces() = runTest {
        val session = ExecutionSession(backgroundScope)
        val console = PbConsole(session)
        console.press("MODE")
        console.press("1")
        console.replaceDraft("""10  FORA = 1TO2:PRINT  CSR A;"A  B";:NEXTA""")
        console.press("EXE")
        val expected = """10 FOR A=1 TO 2:PRINT CSR A;"A  B";:NEXT A"""
        assertEquals(expected, console.programBanks()[0])
        assertEquals(expected.take(12), console.state.value.lcd.readable())
        assertEquals(expected.substringAfter(' '), console.state.value.wrtSource?.lines?.get(10))
        console.replaceDraft("LIST")
        console.press("EXE")
        assertEquals(expected, console.state.value.draft)
        session.close()
    }

    @Test fun v2ListFormatsKeywordBoundariesAndPreservesDataAndRem() = runTest {
        val session = ExecutionSession(backgroundScope)
        val inputs = listOf(
            """10 REM  V2: "TEST" """,
            "20 READA,$,B",
            "30 LETC$=MID$(2,2):LETD$=STR$(A)",
            "40 ONXGOSUB200,900",
            "50 IFX=1THENGOSUB100",
            "60 RESTORE:READF",
            "70 LETK$=KEY$",
            "80 RETURN:END",
            """90 DATA1,"ABCD",7""",
            """100 DATA  1, "A B", 7:READC""",
            "110 FORI=1SINTO2",
        )
        val expected = listOf(
            inputs[0],
            "20 READ A,$,B",
            "30 LET C$= MID$(2,2): LET D$= STR$(A)",
            "40 ON X GOSUB 200,900",
            "50 IF X=1 THEN GOSUB 100",
            "60 RESTORE : READ F",
            "70 LET K$= KEY$",
            "80 RETURN : END",
            inputs[8],
            """100 DATA  1, "A B", 7: READ C""",
            "110 FOR I=1SIN  TO 2",
        )
        val console = PbConsole(session, initialBasicMode = BasicMode.V2)
        console.restoreAreas(listOf(inputs.joinToString("\n")))
        console.replaceDraft("LIST 80")
        console.press("EXE")
        assertEquals("80 RETURN :", console.state.value.lcd.readable())
        console.press("MODE")
        console.press("1")
        console.replaceDraft("LIST")
        console.press("EXE")
        expected.forEach { line ->
            assertEquals(line, console.state.value.draft)
            console.press("EXE")
        }
        assertEquals(inputs.joinToString("\n"), console.programBanks()[0])
        console.replaceDraft("""120 DATA 2, "X Y"""")
        console.press("EXE")
        assertEquals("""120 DATA 2, "X Y"""", console.programBanks()[0].lineSequence().last())

        val v1 = PbConsole(session, initialBasicMode = BasicMode.V1)
        v1.restoreAreas(listOf("10 X=1:GOSUB100"))
        v1.press("MODE")
        v1.press("1")
        v1.replaceDraft("LIST")
        v1.press("EXE")
        assertEquals("10 X=1:GOSUB 100", v1.state.value.draft)
        session.close()
    }

    @Test fun wrtSourceFollowsBankLineAndCursor() = runTest {
        val session = ExecutionSession(backgroundScope)
        val console = PbConsole(session)
        console.restoreAreas(listOf("10 A=1\n20 A=2", "30 END"))
        console.press("MODE")
        console.press("1")
        assertEquals(setOf(10, 20), console.state.value.wrtSource?.lines?.keys)
        console.press("DA")
        assertEquals(10, console.state.value.wrtSource?.activeLine)
        val cursor = console.state.value.cursor
        console.press("LA")
        assertEquals(cursor - 1, console.state.value.cursor)
        assertEquals(10, console.state.value.wrtSource?.activeLine)
        console.press("DA")
        assertEquals(20, console.state.value.wrtSource?.activeLine)
        console.press("SHIFT")
        console.press("1")
        assertEquals(PbWrtSource(1, mapOf(30 to "END"), null), console.state.value.wrtSource)
        console.replaceDraft("40 STOP")
        assertEquals(40, console.state.value.wrtSource?.activeLine)
        console.press("EXE")
        assertEquals(PbWrtSource(1, mapOf(30 to "END", 40 to "STOP"), 40), console.state.value.wrtSource)
        console.press("MODE")
        console.press("0")
        assertEquals(null, console.state.value.wrtSource)
        session.close()
    }

    @Test fun remainingMemoryCountsStoredLinesAndDefmInBothConfigurations() = runTest {
        val session = ExecutionSession(backgroundScope)
        val console = PbConsole(session)
        assertEquals(544, console.state.value.remainingSteps)
        console.press("MODE")
        console.press("1")
        console.replaceDraft("10 PRINT A")
        console.press("EXE")
        assertEquals(539, console.state.value.remainingSteps)
        console.replaceDraft("10")
        console.press("EXE")
        assertEquals(544, console.state.value.remainingSteps)
        assertTrue(console.changeMemorySize(PbMemorySize.Expanded))
        assertEquals(1568, console.state.value.remainingSteps)
        console.press("MODE")
        console.press("0")
        console.replaceDraft("DEFM 196")
        console.press("EXE")
        assertEquals("*** VAR:222", console.state.value.lcd.readable())
        assertEquals(0, console.state.value.remainingSteps)
        assertEquals(false, console.changeMemorySize(PbMemorySize.Standard))
        console.replaceDraft("DEFM 0")
        console.press("EXE")
        assertTrue(console.changeMemorySize(PbMemorySize.Standard))
        assertEquals(544, console.state.value.remainingSteps)
        assertTrue(pbMemorySegments(544).all { it.left >= 379f })
        assertEquals(2, pbMemorySegments(1568).count { it.left < 379f })
        session.close()
    }

    @Test fun inputLimitChangesCursorAndAcceptsOnlyTheAvailablePartOfAKeyword() = runTest {
        val session = ExecutionSession(backgroundScope)
        val console = PbConsole(session)
        console.replaceDraft("A".repeat(54))
        assertEquals(false, console.state.value.blockCursor)
        console.press("B")
        assertTrue(console.state.value.blockCursor)
        console.replaceDraft("A".repeat(61))
        console.press("SHIFT")
        console.press("A")
        assertEquals("A".repeat(61) + "G", console.state.value.draft)
        console.press("B")
        assertEquals("A".repeat(61) + "G", console.state.value.draft)

        console.press("MODE")
        console.press("1")
        val body = "PRINT" + "A".repeat(55)
        console.replaceDraft("10$body")
        console.press("EXE")
        assertEquals("10PRINTAAAAA", console.state.value.lcd.readable())
        assertEquals("10 $body", console.programBanks()[0])
        console.replaceDraft("20 " + body.dropLast(1))
        console.press("EXE")
        assertEquals("20PRINT AAAA", console.state.value.lcd.readable())
        session.close()
    }

    @Test fun defmAllocatesSharedIndexedCellsAndVacKeepsTheAllocation() = runTest {
        val session = ExecutionSession(backgroundScope)
        val console = PbConsole(session)
        suspend fun execute(text: String): String {
            console.replaceDraft(text)
            console.press("EXE")
            return console.state.value.lcd.readable()
        }
        assertEquals("*** VAR:27", execute("DEFM 1"))
        assertEquals("42", execute("A(1)=42"))
        assertEquals("42", execute("B"))
        assertEquals("17", execute("Z(1)=17"))
        assertEquals("17", execute("X(3)"))
        execute("Z$(1)=\"PB\"")
        assertEquals("ERR6", execute("X(3)"))
        assertEquals("2", execute("LEN(X$(3))"))
        execute("VAC")
        assertEquals("*** VAR:27", execute("DEFM"))
        assertEquals("0", execute("Z(1)"))
        assertEquals("*** VAR:26", execute("DEFM 0"))
        assertEquals("ERR6", execute("Z(1)"))
        console.importSource("10 END")
        assertEquals("ERR1", execute("DEFM 68"))
        session.close()
    }

    @Test fun traceStopsAfterEachBasicLineAndResumesWithExe() = runTest {
        val session = ExecutionSession(backgroundScope, SessionClock { testScheduler.currentTime }, 5)
        session.submit(SessionCommand.SetInstructionDelay(1))
        val console = PbConsole(session)
        console.importSource("10 A=1:A=A+1\n20 A=A+1\n30 END")
        console.press("MODE")
        console.press("2")
        assertTrue(console.state.value.trace)
        console.press("SHIFT")
        console.press("0")
        advanceTimeBy(10)
        assertTrue(session.state.value.programStopped)
        assertEquals(20, session.state.value.nextInstruction?.lineNumber)
        assertEquals(0, EvaluationArithmetic().compare(DecimalValue.parse("2")!!, session.state.value.variables[VariableId("A")]!!))
        console.press("EXE")
        advanceTimeBy(10)
        assertTrue(session.state.value.programStopped)
        assertEquals(30, session.state.value.nextInstruction?.lineNumber)
        console.press("EXE")
        advanceTimeBy(10)
        assertEquals(SessionStatus.COMPLETED, session.state.value.status)
        console.press("MODE")
        console.press("3")
        assertEquals(false, console.state.value.trace)
        session.close()
    }

    @Test fun terminalStopWaitsForExeAndAnsRecallsOnlyTheLastNumber() = runTest {
        val session = ExecutionSession(backgroundScope, SessionClock { testScheduler.currentTime }, 5)
        session.submit(SessionCommand.SetInstructionDelay(1))
        val console = PbConsole(session)
        console.importSource("10 PRINT 12345\n20 PRINT \"TEXT\";:STOP")
        console.press("SHIFT")
        console.press("0")
        advanceTimeBy(10)
        console.press("EXE")
        advanceTimeBy(20)
        assertTrue(session.state.value.programStopped)
        assertEquals(SessionStatus.RUNNING, session.state.value.status)
        assertEquals("TEXT", session.state.value.lcd.readable())
        console.press("EXE")
        assertEquals(SessionStatus.COMPLETED, session.state.value.status)
        console.press("ANS")
        assertEquals(PbCharacter.Text('1'), console.state.value.lcd[0])
        assertEquals("12345", console.state.value.draft)
        session.close()
    }

    @Test fun syntaxAndRuntimeErrorsUseBankAndBasicLineOnTheLcd() = runTest {
        val session = ExecutionSession(backgroundScope, SessionClock { testScheduler.currentTime })
        session.submit(SessionCommand.SetInstructionDelay(1))
        val console = PbConsole(session)
        console.importSource("10 INVALID")
        console.press("SHIFT")
        console.press("0")
        assertEquals("ERR2 P0-10", console.state.value.frameFor(session.state.value).readable())
        console.importSource("10 A=1/0")
        console.press("SHIFT")
        console.press("0")
        advanceTimeBy(10)
        assertEquals("ERR3 P0-10", console.state.value.frameFor(session.state.value).readable())
        console.importSource("10 IF 1 THEN 99")
        console.press("SHIFT")
        console.press("0")
        advanceTimeBy(10)
        assertEquals("ERR4 P0-10", console.state.value.frameFor(session.state.value).readable())
        console.restoreAreas(listOf("10 IF 1 THEN #P+1", "120 INVALID"))
        console.press("SHIFT")
        console.press("0")
        advanceTimeBy(10)
        assertEquals("ERR2 P1-120", console.state.value.frameFor(session.state.value).readable())
        session.close()
    }

    @Test fun mixedInputPromptsUseQuestionMarkAndAcceptNumericVariables() = runTest {
        val session = ExecutionSession(backgroundScope, SessionClock { testScheduler.currentTime })
        session.submit(SessionCommand.SetInstructionDelay(1))
        val console = PbConsole(session)
        console.importSource("10 A=7:INPUT \"NAME\",B$,\"AGE\",C,D\n20 END")
        console.press("SHIFT")
        console.press("0")
        advanceTimeBy(10)
        var state = session.state.value
        assertEquals("NAME?", state.lcd.readable())
        assertEquals(null, console.state.value.displayFor(state, "", 0).cursorColumn)
        session.submit(SessionCommand.SupplyStringInput(state.input!!.id, LcdText.plain("PB")))
        advanceTimeBy(10)
        state = session.state.value
        assertEquals("AGE?", state.lcd.readable())
        session.submit(SessionCommand.SupplyInput(state.input!!.id, console.evaluateInput("A", state)!!))
        advanceTimeBy(10)
        assertEquals("7", session.state.value.variables[VariableId("C")]?.text)
        assertEquals("?", session.state.value.lcd.readable())
        session.close()
    }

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
            "10 A=1:X=1:P=2:FOR I=1 TO 2:GOSUB #X:NEXT I:GOTO #P+1:A=99",
            "20 A=A+2:GOSUB #X+1:RETURN",
            "30 GOTO 40:A=99\n40 A=A+4:RETURN",
            "10 X=4:GOTO #X",
            "10 GOTO #5",
            "10 PRINT A",
        ))
        console.press("SHIFT")
        console.press("0")
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals("13", session.state.value.lcd.readable())
        assertEquals("pb:P5", session.state.value.source?.id?.value)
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

    @Test fun modeZeroAndOneEndStoppedProgramsAndShowTheModeOverview() = runTest {
        for ((digit, expectedMode) in listOf("0" to PbMode.RUN, "1" to PbMode.WRT)) {
            val session = ExecutionSession(backgroundScope, SessionClock { testScheduler.currentTime }, 5)
            session.submit(SessionCommand.SetInstructionDelay(1))
            val console = PbConsole(session)
            console.importSource("10 STOP\n20 A=42")
            console.replaceDraft("RUN")
            console.press("EXE")
            if (digit == "0") {
                console.press("STOP")
            } else {
                advanceTimeBy(2)
                runCurrent()
                assertTrue(session.state.value.programStopped)
            }
            assertTrue(session.state.value.paused)
            console.press("MODE")
            console.press(digit)
            assertEquals(SessionStatus.READY, session.state.value.status)
            assertEquals(expectedMode, console.state.value.mode)
            val expectedFrame = if (digit == "0") "READY P0" else "P  123456789"
            assertEquals(expectedFrame, console.state.value.frameFor(session.state.value).readable())
            assertFalse(console.state.value.stopped)
            session.close()
        }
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

    @Test fun deleteRemovesTheCellAtTheCursorAndBackspaceRemovesThePreviousCell() = runTest {
        val session = ExecutionSession(backgroundScope)
        val console = PbConsole(session)
        console.replaceDraft("A\\BXBC", cursor = 1)
        console.press("DEL")
        assertEquals("ABC", console.state.value.draft)
        assertEquals(1, console.state.value.cursor)
        console.press("BS")
        assertEquals("BC", console.state.value.draft)
        console.replaceDraft("BC")
        console.press("DEL")
        assertEquals("BC", console.state.value.draft)
        session.close()
    }

    @Test fun wrtSpaceUsesTheSameLineLimitAsOtherKeys() = runTest {
        val session = ExecutionSession(backgroundScope)
        val console = PbConsole(session)
        console.press("MODE")
        console.press("1")
        val prefix = "10 PRINT "
        val nearLimit = prefix + "A".repeat(PB_INPUT_LIMIT - prefix.length - 1)
        for ((key, char) in listOf("SPC" to ' ', "B" to 'B')) {
            console.replaceDraft(nearLimit)
            console.press(key)
            val fullLine = nearLimit + char
            assertEquals(fullLine, console.state.value.draft)
            assertEquals(PB_INPUT_LIMIT, console.state.value.cursor)
            console.press("SPC")
            console.press("C")
            assertEquals(fullLine, console.state.value.draft)
            assertEquals(PB_INPUT_LIMIT, console.state.value.cursor)
        }
        session.close()
    }

    @Test fun overlongProgramDraftUsesSpaceInsideStringsOnly() = runTest {
        val session = ExecutionSession(backgroundScope)
        val console = PbConsole(session)
        console.press("MODE")
        console.press("1")
        val source = """10 PRINT "[GAME OVER!]","SCORE";F;:IF F\GEH;STOP:H=F:INPUT "NAME",J$"""
        val compact = """10PRINT"[GAME OVER!]","SCORE";F;:IFF\GEH;STOP:H=F:INPUT"NAME",J$"""
        console.typeText(source)
        assertEquals(compact, console.state.value.draft)
        assertEquals(compact.length, console.state.value.cursor)
        console.press("EXE")
        console.replaceDraft("LIST")
        console.press("EXE")
        assertTrue(console.state.value.draft.contains("[GAME OVER!]"))
        assertTrue(console.state.value.draft.endsWith("""INPUT"NAME",J$"""))
        val loop = """80 FOR D=0 TO 11:PRINT CSRD;"/";CSR COS TAN SIN 0*D;"_";:NEXT D:GOSUB #2"""
        val compactLoop = """80FORD=0TO11:PRINTCSRD;"/";CSRCOSTANSIN0*D;"_";:NEXTD:GOSUB#2"""
        console.replaceDraft(loop)
        assertEquals(compactLoop, console.state.value.draft)
        for (line in listOf(compact, compactLoop)) {
            val result = BasicCompiler.compile(SourceDocument(SourceId("compact"), SourceRevision(1), line))
            assertTrue(result.diagnostics.isEmpty(), result.diagnostics.toString())
        }
        assertTrue(console.loadProgramBanks(mapOf(0 to "$source\n$loop"), console.programBanks()))
        assertEquals("$source\n$loop", console.programBanks()[0])
        val file = "[P0]\n$loop\n90 END\n[P2]\n10 RETURN"
        assertTrue(console.loadProgramBanks(ProgramBankFile.decode(file), console.programBanks()))
        console.press("MODE")
        console.press("0")
        console.replaceDraft("RUN 80")
        console.press("EXE")
        assertEquals(null, console.state.value.compileFailure)
        assertEquals(80, session.state.value.nextInstruction?.lineNumber)
        session.close()
    }

    @Test fun overwriteReplacesAnEscapedSymbolAsOneCell() {
        val heart = org.digihori.pb.core.PbSymbol.HEART.escape
        assertEquals(PbInputEdit("AXB", 2), replacePbInput("A${heart}B", 1, 1, "X"))
        assertEquals(PbInputEdit("${heart}B", heart.length), replacePbInput("AB", 0, 0, heart))
        val line = "A${heart}B"
        assertEquals(2, pbCellPosition(line, 1))
        assertEquals(3, pbCellPosition(line, 1 + heart.length))
        assertEquals(4, pbCellPosition(line, line.length))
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

    @Test fun reportsUsedStepsEvenWhenAnImportedProgramExceedsCapacity() = runTest {
        val session = ExecutionSession(backgroundScope)
        val console = PbConsole(session)
        val line = ProgramCapacity.lineSteps(1, "END")
        val rows = PbMemorySize.Standard.steps / line + 1
        console.restoreAreas(listOf((1..rows).joinToString("\n") { "$it END" }))
        console.press("MODE")
        console.press("1")
        assertEquals(PbMode.WRT, console.state.value.mode)
        assertEquals(rows * line, console.state.value.usedSteps)
        assertEquals(0, console.state.value.remainingSteps)
        session.close()
    }

    @Test fun acClearsTheWrtOverviewAndAllowsEditingTheSelectedBank() = runTest {
        val session = ExecutionSession(backgroundScope)
        val console = PbConsole(session)
        console.restoreAreas(listOf("10 END"))
        console.press("MODE")
        console.press("1")
        assertEquals("P  123456789", console.state.value.lcd.readable())

        console.press("AC")
        assertTrue(console.state.value.lcd.readable().isBlank())
        assertEquals(PbMode.WRT, console.state.value.mode)
        assertEquals(0, console.state.value.area)
        assertEquals("10 END", console.programBanks()[0])

        console.replaceDraft("20 END")
        console.press("EXE")
        assertEquals("10 END\n20 END", console.programBanks()[0])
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

    @Test fun wrtDisplayRemovesOnlyTheSpacesNeededToFit() = runTest {
        val session = ExecutionSession(backgroundScope)
        val console = PbConsole(session)
        console.press("MODE")
        console.press("1")
        console.replaceDraft("50 PRINT MID(7,A+1);:NEXT A:GOSUB #1:GOSUB #8:GOSUB #9:GOSUB#7")
        console.press("EXE")
        console.press("DA")
        val expected = "50PRINT MID(7,A+1);:NEXT A:GOSUB #1:GOSUB #8:GOSUB #9:GOSUB #7"
        assertEquals(expected, console.state.value.draft)
        assertEquals(PB_INPUT_LIMIT, expected.length)
        session.close()
    }

    @Test fun wrtKeepsTheHiddenSuffixUntilExe() = runTest {
        val session = ExecutionSession(backgroundScope)
        val console = PbConsole(session)
        val body = List(14) { "GOSUB #1" }.joinToString(":")
        val source = "10 $body\n20 END"
        console.restoreAreas(listOf(source))
        console.press("MODE")
        console.press("1")
        console.press("DA")
        val visible = ("10" + body.replace(" ", "")).take(PB_INPUT_LIMIT)
        assertEquals(visible, console.state.value.draft)
        assertFalse(console.hasProgramDraft(setOf(0)))
        console.press("DA")
        assertEquals("20 END", console.state.value.draft)
        console.press("UA")
        assertEquals(source, console.programBanks()[0])
        console.press("EXE")
        assertEquals("20 END", console.state.value.draft)
        assertEquals(visible + "20END", console.programBanks()[0].filterNot(Char::isWhitespace))
        session.close()
    }

    @Test fun wrtVerticalArrowsLeaveEditsUncommittedUntilExe() = runTest {
        val session = ExecutionSession(backgroundScope)
        val console = PbConsole(session)
        console.restoreAreas(listOf("10 PRINT 1\n20 PRINT 2"))
        console.press("MODE")
        console.press("1")
        console.press("DA")
        console.replaceDraft("10 PRINT 9")
        console.press("DA")
        assertEquals("20 PRINT 2", console.state.value.draft)
        console.replaceDraft("20 PRINT 8")
        console.press("UA")
        assertEquals("10 PRINT 1", console.state.value.draft)
        console.replaceDraft("10 PRINT 7")
        console.press("EXE")
        assertEquals("20 PRINT 2", console.state.value.draft)
        console.press("UA")
        assertEquals("10 PRINT 7", console.state.value.draft)
        session.close()
    }

    @Test fun wrtHorizontalArrowsSelectBanksOnOverviewAndMoveCursorInListing() = runTest {
        val session = ExecutionSession(backgroundScope)
        val console = PbConsole(session)
        console.restoreAreas(listOf("", "10 PRINT 1"))
        console.press("MODE")
        console.press("1")
        console.press("LA")
        assertEquals(9, console.state.value.area)
        assertEquals(11, console.state.value.blinkDigitColumn)
        console.press("RA")
        assertEquals(0, console.state.value.area)
        console.press("RA")
        assertEquals(1, console.state.value.area)
        assertEquals(3, console.state.value.cursorColumn)
        console.press("DA")
        assertEquals("10 PRINT 1", console.state.value.lcd.readable())
        val cursor = console.state.value.cursor
        console.press("LA")
        assertEquals(cursor - 1, console.state.value.cursor)
        assertEquals(1, console.state.value.area)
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
        console.press("UA")
        assertEquals("P  123456789", console.state.value.lcd.readable())
        console.press("UA")
        assertEquals("50 PRINT 5", console.state.value.lcd.readable())
        console.press("UA")
        assertEquals("20 PRINT 2", console.state.value.lcd.readable())
        console.press("DA")
        assertEquals("50 PRINT 5", console.state.value.lcd.readable())
        console.press("DA")
        assertEquals("P  123456789", console.state.value.lcd.readable())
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
        assertEquals("2END", last.lcd.readable())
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
