package org.digihori.pb.core

import kotlin.test.*

class ForLoopTest {
    private fun compile(text: String): CompiledProgram {
        val result = BasicCompiler.compile(SourceDocument(SourceId("for-test"), SourceRevision(8), text))
        assertTrue(result.diagnostics.isEmpty(), result.diagnostics.toString())
        return result.program!!
    }
    private fun machine(text: String) = ExecutionMachine(compile(text))
    private fun execute(text: String): ExecutionMachine {
        val m = machine(text); var count = 0
        while (!m.snapshot().finished) { assertTrue(++count < 300); m.step() }
        return m
    }
    private fun number(expected: String, actual: DecimalValue?) {
        assertNotNull(actual)
        assertEquals(0, EvaluationArithmetic().compare(DecimalValue.parse(expected)!!, actual))
    }
    private fun number(expected: String, m: ExecutionMachine, variable: String) = number(expected, m.snapshot().variables[VariableId(variable)])

    @Test fun positiveNegativeNonunitAndDecimalStepsIncludeTheLimit() {
        for ((loop, sum, after) in listOf(
            Triple("FORI=1TO3", "6", "4"), Triple("FORI=3TO1STEP-1", "6", "0"),
            Triple("FORI=1TO5STEP2", "9", "7"), Triple("FORI=0.1TO0.3STEP0.1", "0.6", "0.4"),
            Triple("FORI=2TO2", "2", "3"), Triple("FORI=2TO2STEP-1", "2", "1"))) {
            val m = execute("10 $loop:A=A+I:NEXTI:END")
            assertNull(m.snapshot().diagnostic, loop); number(sum, m, "A"); number(after, m, "I")
            assertEquals(0, m.snapshot().loops.depth)
        }
    }
    @Test fun outOfRangeEntrySkipsNestedBodyAndResumesAfterNextOnTheSameLine() {
        for (loop in listOf("FORI=3TO1", "FORI=1TO3STEP-1")) {
            val m = execute("10 $loop:FORJ=1TO2:A=99:NEXTJ:NEXTI:B=7:END")
            assertNull(m.snapshot().diagnostic); number("0", m, "A"); number("0", m, "J"); number("7", m, "B")
            assertEquals(0, m.snapshot().loops.depth)
        }
        val eof = execute("10 FORI=3TO1:A=99:NEXTI")
        number("3", eof, "I"); number("0", eof, "A"); assertNull(eof.snapshot().next)
        val sameVariable = execute("10 FORI=3TO1:FORI=1TO1:A=99:NEXTI:NEXTI:B=7:END")
        number("0", sameVariable, "A"); number("7", sameVariable, "B"); assertNull(sameVariable.snapshot().diagnostic)
        val conditional = execute("10 IF1THENFORI=3TO1:A=99:NEXTI:B=7:END")
        number("0", conditional, "A"); number("7", conditional, "B")
    }
    @Test fun boundsAndStepSeeInitializedVariableButAreCapturedForLaterIterations() {
        val own = execute("10 I=99:FORI=2TOI+2STEPI-1:A=A+I:NEXTI:END")
        number("9", own, "A"); number("5", own, "I")
        val captured = execute("10 B=3:C=1:FORI=1TOBSTEPC:B=0:C=99:A=A+I:NEXTI:END")
        number("6", captured, "A"); number("4", captured, "I"); assertNull(captured.snapshot().diagnostic)
    }
    @Test fun zeroStepAndFailingBoundsDoNotPartiallyAssignTheCounter() {
        for (step in listOf("0", "-0", "0.00", "(1-1)")) {
            val m = execute("10 I=7:FORI=1TO3STEP$step:NEXTI")
            assertEquals("ZERO_FOR_STEP", m.snapshot().diagnostic?.code)
            assertEquals(step, m.program.source.slice(m.snapshot().diagnostic!!.span!!))
            number("7", m, "I"); assertEquals(0, m.snapshot().loops.depth)
        }
        for (loop in listOf("FORI=1TO1/0", "FORI=1TO3STEP1/0")) {
            val m = execute("10 I=7:$loop:NEXTI")
            assertEquals("DIVISION_BY_ZERO", m.snapshot().diagnostic?.code)
            number("7", m, "I"); assertEquals(0, m.snapshot().loops.depth)
        }
    }
    @Test fun fourLevelsWorkAndFifthFailsWithoutAssigningOrPushing() {
        val prefix = "FORI=1TO1:FORJ=1TO1:FORK=1TO1:FORL=1TO1:"
        val valid = execute("10 ${prefix}A=A+1:NEXTL:NEXTK:NEXTJ:NEXTI:END")
        assertNull(valid.snapshot().diagnostic); number("1", valid, "A"); assertEquals(0, valid.snapshot().loops.depth)
        val failed = execute("10 M=9:${prefix}FORM=1TO1:NEXTM:NEXTL:NEXTK:NEXTJ:NEXTI:END")
        assertEquals("FOR_STACK_OVERFLOW", failed.snapshot().diagnostic?.code)
        number("9", failed, "M"); assertEquals(4, failed.snapshot().loops.depth)
        val skipAtCapacity = execute("10 ${prefix}FORM=2TO1:A=99:NEXTM:NEXTL:NEXTK:NEXTJ:NEXTI:END")
        assertNull(skipAtCapacity.snapshot().diagnostic); number("0", skipAtCapacity, "A")
    }
    @Test fun nextOfOuterVariableDiscardsInnerFramesLikeTheLegacyDynamicSearch() {
        val m = execute("10 FORI=1TO2:FORJ=1TO3:A=A+1:NEXTI:END")
        assertNull(m.snapshot().diagnostic); number("2", m, "A"); number("3", m, "I"); number("1", m, "J")
        assertEquals(0, m.snapshot().loops.depth)
    }
    @Test fun sameVariableForCreatesAnotherFrameAndNearestNextWins() {
        val m = machine("10 FORI=1TO1:FORI=1TO1:A=A+1:NEXTI:NEXTI:END")
        m.step(); m.step(); assertEquals(2, m.snapshot().loops.depth)
        while (!m.snapshot().finished) m.step()
        number("1", m, "A"); number("3", m, "I"); assertNull(m.snapshot().diagnostic)
    }
    @Test fun unmatchedNextKeepsPreviouslyInspectableFramesAndCounters() {
        val m = execute("10 FORI=1TO2:FORJ=1TO2:NEXTK")
        assertEquals("NEXT_WITHOUT_FOR", m.snapshot().diagnostic?.code); assertEquals(2, m.snapshot().loops.depth)
        number("1", m, "I"); number("1", m, "J")
        val skipped = execute("10 IF0THENNEXTI\n20 END")
        assertNull(skipped.snapshot().diagnostic)
    }
    @Test fun missingSkipTargetFailsInsteadOfScanningForeverAndEndCanLeaveActiveFrames() {
        val missing = execute("10 I=7:FORI=3TO1:END")
        assertEquals("FOR_WITHOUT_NEXT", missing.snapshot().diagnostic?.code); number("7", missing, "I")
        val ended = execute("10 FORI=1TO2:END")
        assertNull(ended.snapshot().diagnostic); assertEquals(1, ended.snapshot().loops.depth)
    }
    @Test fun loopSnapshotsTrackLiveCounterButDoNotChangeAfterLaterInstructions() {
        val m = machine("10 FORI=1TO3:I=2:NEXTI:END")
        m.step(); val first = m.snapshot(); val frame = first.loops.entries().single()
        number("1", frame.current); assertEquals(1, frame.iteration)
        assertEquals("I=2", m.program.source.slice(frame.body!!.span))
        m.step(); number("2", m.snapshot().loops.entries().single().current)
        m.step(); val next = m.snapshot().loops.entries().single()
        number("3", next.current); assertEquals(2, next.iteration)
        number("1", first.loops.entries().single().current)
    }
    @Test fun nextArithmeticFailureLeavesCounterAndFramesUnchanged() {
        val m = execute("10 FORI=9E1000TO9E1000STEP9E1000:NEXTI")
        assertEquals("NUMERIC_RESOURCE_LIMIT", m.snapshot().diagnostic?.code)
        number("9E1000", m, "I"); assertEquals(1, m.snapshot().loops.depth)
        assertEquals(1, m.snapshot().loops.entries().single().iteration)
    }
    @Test fun loopAndSubroutineStacksAreIndependentAndShareTheCounterVariables() {
        val m = execute("10 FORI=1TO2:GOSUB100:NEXTI:END\n100 FORJ=2TO1STEP-1:A=A+I*J:NEXTJ:RETURN")
        assertNull(m.snapshot().diagnostic); number("9", m, "A")
        assertEquals(0, m.snapshot().loops.depth); assertEquals(0, m.snapshot().subroutines.depth)
    }
    @Test fun loopLocationsPreserveOriginalSourceAcrossUnsortedCrLfLines() {
        val p = compile("\uFEFF30 NEXT I:END\r\n10 FOR I = 1 TO 2 STEP 1\r\n20 A=A+I\r\n")
        assertEquals(listOf("FOR I = 1 TO 2 STEP 1", "A=A+I", "NEXT I", "END"), p.locations().entries().map { p.source.slice(it.span) })
        val m = ExecutionMachine(p); while (!m.snapshot().finished) m.step()
        number("3", m, "A"); assertNull(m.snapshot().diagnostic)
        val conditional = execute("10 IF1THENFORI=1TO2:A=A+I:NEXTI:END")
        number("3", conditional, "A"); assertNull(conditional.snapshot().diagnostic)
    }
    @Test fun unsupportedOrIncompleteLoopGrammarNeverReturnsPartialProgram() {
        for (loop in listOf("FORI=1", "FORI=TO2", "FORI=1TO", "FORI=1TO2STEP", "FORI$=1TO2", "FORI(1)=1TO2", "NEXT", "NEXTI,J")) {
            val result = BasicCompiler.compile(SourceDocument(SourceId("bad-for"), SourceRevision(0), "10 $loop"))
            assertNull(result.program, loop); assertTrue(result.diagnostics.isNotEmpty(), loop)
        }
    }
}
