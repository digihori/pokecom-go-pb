package org.digihori.pb.session

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.digihori.pb.core.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class ExecutionSessionTest {
    private val a = VariableId("A")
    private fun number(text: String) = DecimalValue.parse(text)!!
    private fun program(vararg instructions: Instruction): CompiledProgram {
        val source = SourceDocument(SourceId("test"), SourceRevision(1), instructions.indices.joinToString("\n") { "INSTRUCTION $it" })
        var offset = 0
        val code = instructions.mapIndexed { index, instruction ->
            val end = offset + "INSTRUCTION $index".length
            LocatedInstruction(InstructionLocation(index, source.span(offset, end)), instruction).also { offset = end + 1 }
        }
        return CompiledProgram(source, code)
    }
    private fun TestScope.session(scope: CoroutineScope = backgroundScope) = ExecutionSession(scope, SessionClock { testScheduler.currentTime }, 100)
    private suspend fun ExecutionSession.load(vararg instructions: Instruction) = submit(SessionCommand.Load(program(*instructions)))

    @Test fun pbSpeedAccountsForNestedFunctionsBeforeUpdatingTheDisplay() = runTest {
        val s = session()
        val source = SourceDocument(SourceId("timing"), SourceRevision(1),
            "10 A=0\n20 PRINT CSR COS TAN SIN 0;\"X\";\n30 END")
        val compiled = assertNotNull(BasicCompiler.compile(source).program)
        s.submit(SessionCommand.SetPbSpeed(100))
        s.submit(SessionCommand.StartProgram(compiled))
        advanceTimeBy(8)
        runCurrent()
        assertEquals(20, s.state.value.nextInstruction?.lineNumber)
        advanceTimeBy(157)
        runCurrent()
        assertEquals(PbCharacter.Text(' '), s.state.value.lcd[1])
        s.submit(SessionCommand.SetPbSpeed(120))
        advanceTimeBy(1)
        runCurrent()
        assertEquals(PbCharacter.Text('X'), s.state.value.lcd[1])
        advanceTimeBy(7)
        runCurrent()
        assertEquals(SessionStatus.COMPLETED, s.state.value.status)
        s.close()
    }

    @Test fun dominoPrintShowsTheSlashWhileEvaluatingTheNextCsrPosition() = runTest {
        val s = session()
        val source = SourceDocument(SourceId("domino-timing"), SourceRevision(1),
            """10 PRINT CSR 0;"IIIIIIIIIIII";
                |80 FOR D=0 TO 11:PRINT CSRD;"/";CSR COS TAN SIN 0*D;"_";:NEXT D
                |90 END""".trimMargin())
        val compiled = assertNotNull(BasicCompiler.compile(source).program)
        s.submit(SessionCommand.SetPbSpeed(100))
        s.submit(SessionCommand.StartProgram(compiled))
        advanceTimeBy(100)
        runCurrent()
        assertEquals(PbCharacter.Text('/'), s.state.value.lcd[0])
        assertEquals(PbCharacter.Text('I'), s.state.value.lcd[1])
        advanceTimeBy(150)
        runCurrent()
        assertEquals(PbCharacter.Text('_'), s.state.value.lcd[0])
        assertEquals(PbCharacter.Text('/'), s.state.value.lcd[1])
        assertEquals(PbCharacter.Text('I'), s.state.value.lcd[2])
        s.close()
    }

    @Test fun emptyLoadRunInputAndCompletionAreDistinct() = runTest {
        val s = session()
        assertEquals(Rejection.INVALID_STATE, s.submit(SessionCommand.Start).rejection)
        s.load(Instruction.Assign(a, number("1")), Instruction.Input(a), Instruction.PrintVariable(a), Instruction.End)
        assertEquals(SessionStatus.READY, s.state.value.status)
        s.submit(SessionCommand.SetInstructionDelay(1)); s.submit(SessionCommand.Start)
        advanceTimeBy(3); runCurrent()
        val waiting = s.state.value
        assertEquals(SessionStatus.RUNNING, waiting.status)
        assertEquals(1, waiting.nextInstruction?.index)
        assertEquals("1", waiting.variables[a]?.text)
        assertNotNull(waiting.input)
        s.submit(SessionCommand.SupplyInput(waiting.input.id, number("2")))
        advanceTimeBy(200); runCurrent()
        assertEquals(SessionStatus.COMPLETED, s.state.value.status)
        assertEquals("2", s.state.value.variables[a]?.text)
        assertNull(s.state.value.nextInstruction)
        assertEquals("1", waiting.variables[a]?.text)
        s.close()
    }

    @Test fun pauseAndStepExecuteOnlyOneInstructionAndRejectInputWait() = runTest {
        val s = session()
        s.load(Instruction.Assign(a, number("1")), Instruction.Input(a), Instruction.Assign(a, number("3")), Instruction.End)
        s.submit(SessionCommand.Start); s.submit(SessionCommand.Pause)
        advanceTimeBy(10000); runCurrent(); assertEquals(0, s.state.value.nextInstruction?.index)
        s.submit(SessionCommand.Step); assertEquals(1, s.state.value.nextInstruction?.index)
        s.submit(SessionCommand.Step); val request = s.state.value.input!!
        assertEquals(Rejection.INVALID_STATE, s.submit(SessionCommand.Step).rejection)
        s.submit(SessionCommand.SupplyInput(request.id, number("2")))
        advanceTimeBy(1000); runCurrent()
        assertTrue(s.state.value.paused); assertEquals("2", s.state.value.variables[a]?.text)
        s.submit(SessionCommand.Step); assertEquals("3", s.state.value.variables[a]?.text)
        s.submit(SessionCommand.Resume); advanceTimeBy(1000); runCurrent()
        assertEquals(SessionStatus.COMPLETED, s.state.value.status)
        assertFalse(s.state.value.paused)
        s.close()
    }

    @Test fun staleInputRunAndRevisionCannotModifyAnotherExecution() = runTest {
        val s = session()
        s.load(Instruction.Input(a), Instruction.End)
        s.submit(SessionCommand.SetInstructionDelay(1)); s.submit(SessionCommand.Start)
        advanceTimeBy(2); runCurrent(); val old = s.state.value
        s.submit(SessionCommand.Start); advanceTimeBy(2); runCurrent(); val current = s.state.value
        assertNotEquals(old.input!!.id, current.input!!.id)
        assertEquals(Rejection.STALE_INPUT, s.submit(SessionCommand.SupplyInput(old.input.id, number("9"))).rejection)
        assertEquals(Rejection.STALE_RUN, s.submit(SessionCommand.Pause, expectedRunId = old.runId).rejection)
        assertEquals(Rejection.STALE_REVISION, s.submit(SessionCommand.Pause, expectedRevision = old.revision).rejection)
        assertEquals(current.input, s.state.value.input)
        assertEquals(0, s.state.value.variables.size)
        s.close()
    }

    @Test fun printingScrollsByCellEvenWhilePausedAndDoesNotExecuteTwice() = runTest {
        val text = LcdText(List(13) { if (it == 12) PbCharacter.Special(PbSymbol.HEART) else PbCharacter.Text('1') })
        val s = session()
        s.load(Instruction.PrintText(text), Instruction.Assign(a, number("2")), Instruction.End)
        s.submit(SessionCommand.Start); s.submit(SessionCommand.Pause); s.submit(SessionCommand.Step)
        assertTrue(s.state.value.waitingForOutput)
        assertEquals(1, s.state.value.nextInstruction?.index)
        assertEquals(Rejection.INVALID_STATE, s.submit(SessionCommand.Step).rejection)
        advanceTimeBy(101); runCurrent()
        assertEquals(PbCharacter.Special(PbSymbol.HEART), s.state.value.lcd[11])
        assertEquals(1, s.state.value.outputOffset)
        advanceTimeBy(100); runCurrent()
        assertFalse(s.state.value.waitingForOutput)
        assertEquals(0, s.state.value.variables.size)
        s.submit(SessionCommand.Step); assertEquals("2", s.state.value.variables[a]?.text)
        s.close()
    }

    @Test fun foregroundSuspendsTimersWithoutLosingInputOrRun() = runTest {
        val s = session()
        s.load(Instruction.Input(a), Instruction.End)
        s.submit(SessionCommand.Start); s.submit(SessionCommand.SetForeground(false))
        advanceTimeBy(10000); runCurrent(); assertNull(s.state.value.input)
        s.submit(SessionCommand.SetForeground(true)); advanceTimeBy(201); runCurrent()
        val input = s.state.value.input
        s.submit(SessionCommand.SetForeground(false)); advanceTimeBy(10000); runCurrent()
        assertEquals(input, s.state.value.input)
        assertEquals(Rejection.INVALID_STATE, s.submit(SessionCommand.Step).rejection)
        s.close()
    }

    @Test fun rejectedOperationsHaveUniqueAcknowledgementsAndDoNotKillActor() = runTest {
        val s = session()
        val first = s.submit(SessionCommand.SetInstructionDelay(0))
        val second = s.submit(SessionCommand.Resume)
        assertEquals(Rejection.INVALID_SPEED, first.rejection)
        assertEquals(Rejection.INVALID_STATE, second.rejection)
        assertNotEquals(first.operationId, second.operationId)
        assertEquals(first.stateRevision, second.stateRevision)
        assertTrue(s.submit(SessionCommand.SetInstructionDelay(5)).accepted)
        s.close()
        assertEquals(Rejection.CLOSED, s.submit(SessionCommand.Start).rejection)
        s.close()
    }

    @Test fun commandsDoNotContinuouslyPostponeTheNextInstruction() = runTest {
        val s = session()
        s.load(Instruction.Assign(a, number("1")), Instruction.End)
        s.submit(SessionCommand.Start)
        repeat(20) {
            advanceTimeBy(20)
            s.submit(SessionCommand.SetInstructionDelay(200))
        }
        runCurrent()
        assertEquals(SessionStatus.COMPLETED, s.state.value.status)
        assertFalse(s.state.value.paused)
        s.close()
    }

    @Test fun runRestartResetsVariablesAndSourceCannotChangeWhileRunning() = runTest {
        val s = session()
        val p = program(Instruction.Assign(a, number("1")), Instruction.Input(a), Instruction.End)
        s.submit(SessionCommand.Load(p)); s.submit(SessionCommand.Start); s.submit(SessionCommand.Pause)
        s.submit(SessionCommand.Step); assertEquals("1", s.state.value.variables[a]?.text)
        assertEquals(Rejection.INVALID_STATE, s.submit(SessionCommand.Load(p)).rejection)
        val oldRun = s.state.value.runId
        s.submit(SessionCommand.Start)
        assertEquals(oldRun + 1, s.state.value.runId)
        assertEquals(0, s.state.value.variables.size)
        assertEquals(p.source, s.state.value.source)
        s.close()
    }

    @Test fun failureCarriesSourceAndCanBeRestarted() = runTest {
        val s = session()
        s.load(Instruction.PrintVariable(a))
        s.submit(SessionCommand.Start); advanceTimeBy(201); runCurrent()
        assertEquals(SessionStatus.FAILED, s.state.value.status)
        assertEquals(s.state.value.source!!.id, s.state.value.diagnostic?.span?.source)
        assertTrue(s.submit(SessionCommand.Start).accepted)
        s.close()
    }

    @Test fun ownerCancellationResolvesQueuedOperationsIncludingFullQueue() = runTest {
        val owner = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val s = session(owner)
        val replies = List(100) { async(start = CoroutineStart.UNDISPATCHED) { s.submit(SessionCommand.SetInstructionDelay(1)) } }
        owner.cancel(); runCurrent()
        withTimeout(1000) { replies.awaitAll() }
        assertEquals(SessionStatus.CLOSED, s.state.value.status)
        assertNull(s.state.value.input)
        assertFalse(s.state.value.waitingForOutput)
        assertEquals(Rejection.CLOSED, s.submit(SessionCommand.Start).rejection)
    }

    @Test fun cancellationBeforeFirstDispatchStillClosesTheSession() = runTest {
        val owner = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val s = session(owner)
        owner.cancel(); runCurrent()
        assertEquals(SessionStatus.CLOSED, s.state.value.status)
        assertEquals(Rejection.CLOSED, s.submit(SessionCommand.Start).rejection)
    }
    @Test fun answerRecallUsesTheLastNumericAssignmentAndDoesNotAdvanceExecution() = runTest {
        val s = session()
        s.load(Instruction.Assign(a, number("12.3400")), Instruction.Input(a), Instruction.End)
        assertTrue(s.submit(SessionCommand.RecallAnswer).accepted)
        assertEquals("0", s.state.value.numberOutput?.readable)
        s.submit(SessionCommand.Start)
        assertEquals(Rejection.INVALID_STATE, s.submit(SessionCommand.RecallAnswer).rejection)
        s.submit(SessionCommand.Pause)
        s.submit(SessionCommand.Step)
        val before = s.state.value
        assertTrue(s.submit(SessionCommand.RecallAnswer).accepted)
        val recalled = s.state.value
        assertEquals("12.3400", recalled.numberOutput?.value?.text)
        assertEquals("12.34", recalled.numberOutput?.readable)
        assertEquals(before.nextInstruction, recalled.nextInstruction)
        assertTrue(recalled.paused)
        s.submit(SessionCommand.Step)
        val waiting = s.state.value.input!!
        assertEquals(Rejection.INVALID_STATE, s.submit(SessionCommand.RecallAnswer).rejection)
        assertEquals(waiting, s.state.value.input)
        s.submit(SessionCommand.SupplyInput(waiting.id, number("7")))
        s.submit(SessionCommand.Step)
        assertTrue(s.submit(SessionCommand.RecallAnswer).accepted)
        assertEquals("12.34", s.state.value.numberOutput?.readable)
        assertEquals("7", s.state.value.variables[a]?.text)
        s.load(Instruction.End)
        assertTrue(s.submit(SessionCommand.RecallAnswer).accepted)
        assertEquals("0", s.state.value.numberOutput?.readable)
        s.close()
    }
    @Test fun guardedLoadIgnoresKeyAndTimingRevisionsButRejectsAnInterveningLoad() = runTest {
        val s = session()
        s.load(Instruction.End)
        val before = s.state.value
        val candidate = program(Instruction.Assign(a, number("2")), Instruction.End)
        val guarded = SessionCommand.Load(candidate, SourceLoadGuard(before.source))
        assertTrue(s.submit(SessionCommand.KeyDown("keyboard:a", PbKeyId("A"))).accepted)
        assertTrue(s.submit(SessionCommand.KeyUp("keyboard:a")).accepted)
        assertTrue(s.submit(SessionCommand.SetInstructionDelay(777)).accepted)
        assertNotEquals(before.revision, s.state.value.revision)
        assertTrue(s.submit(guarded, expectedRunId = before.runId).accepted)
        assertEquals(777L, s.state.value.instructionDelayMillis)
        assertEquals(candidate.source, s.state.value.source)
        assertEquals(Rejection.STALE_SOURCE, s.submit(guarded, expectedRunId = before.runId).rejection)
        assertEquals(candidate.source, s.state.value.source)
        assertEquals(Rejection.STALE_SOURCE, s.submit(SessionCommand.Load(candidate, SourceLoadGuard(null))).rejection)
        s.close()
    }

    @Test fun guardedLoadRejectsARunEvenIfItHasAlreadyCompleted() = runTest {
        val s = session()
        s.load(Instruction.End)
        val before = s.state.value
        val guarded = SessionCommand.Load(program(Instruction.Assign(a, number("2")), Instruction.End),
            SourceLoadGuard(before.source))
        s.submit(SessionCommand.SetInstructionDelay(1))
        assertTrue(s.submit(SessionCommand.Start).accepted)
        assertEquals(Rejection.INVALID_STATE, s.submit(guarded).rejection)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(SessionStatus.COMPLETED, s.state.value.status)
        assertEquals(Rejection.STALE_RUN, s.submit(guarded, expectedRunId = before.runId).rejection)
        assertEquals(before.source, s.state.value.source)
        s.close()
    }
    @Test fun endingInputWaitAllowsReloadAndRejectsLateInput() = runTest {
        val s = session()
        s.load(Instruction.Input(a), Instruction.End)
        s.submit(SessionCommand.SetInstructionDelay(1))
        s.submit(SessionCommand.Start)
        advanceTimeBy(2)
        runCurrent()
        val waiting = s.state.value.input!!
        assertTrue(s.submit(SessionCommand.EndRun, expectedRunId = waiting.runId).accepted)
        assertEquals(SessionStatus.READY, s.state.value.status)
        assertNull(s.state.value.input)
        assertEquals(Rejection.STALE_INPUT, s.submit(SessionCommand.SupplyInput(waiting.id, number("1"))).rejection)
        assertTrue(s.load(Instruction.End).accepted)
        assertTrue(s.submit(SessionCommand.Start).accepted)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(SessionStatus.COMPLETED, s.state.value.status)
        s.close()
    }
}
