package org.digihori.pb.core

import kotlin.test.*

class StringVariablesTest {
    private fun program(text: String): CompiledProgram {
        val result = BasicCompiler.compile(SourceDocument(SourceId("strings"), SourceRevision(3), text))
        assertTrue(result.diagnostics.isEmpty(), result.diagnostics.toString())
        return result.program!!
    }
    private fun string(m: ExecutionMachine, name: String) = m.snapshot().strings[StringVariableId(name)].escaped()
    @Test fun assignmentConcatenationAndDedicatedStoragePreserveSourceAndCells() {
        val text = "10 A$=\"PB\":B$=A$+\"\\HT\":$=B$+\":END\":PRINT$:END\r\n"
        val p = program(text); val m = ExecutionMachine(p)
        repeat(3) { assertIs<ExecutionEffect.Advanced>(m.step()) }
        assertEquals("PB\\HT", string(m, "B$"))
        val output = assertIs<ExecutionEffect.Output>(m.step())
        assertNull(output.number); assertEquals(7, output.text.length)
        assertEquals("PB\\HT:END", output.text.escaped())
        assertEquals(PbCharacter.Special(PbSymbol.HEART), output.text[2])
        assertEquals(text, p.source.text)
    }
    @Test fun numericalAndStringSlotsShareStorageButDedicatedDollarDoesNot() {
        val m = ExecutionMachine(program("10 A=12:A$=\"PB\":$=A$:A=3:PRINTA$:A$=\"\":B=A:END"))
        m.step(); m.step()
        assertTrue(m.snapshot().variables.holdsString(VariableId("A")))
        assertEquals("0", m.snapshot().variables[VariableId("A")]!!.text)
        val old = m.snapshot()
        m.step(); m.step()
        assertEquals("", string(m, "A$")); assertEquals("PB", string(m, "$"))
        assertEquals(0, assertIs<ExecutionEffect.Output>(m.step()).text.length)
        m.step(); m.step()
        assertEquals("0", m.snapshot().variables[VariableId("B")]!!.text)
        assertEquals("PB", old.strings[StringVariableId("A$")].escaped())
        assertTrue(old.variables.holdsString(VariableId("A")))
    }
    @Test fun readingNumericSlotOccupiedByStringFailsAtOriginalReference() {
        for (tail in listOf("B=A+1", "PRINTA", "IFA;B=1", "GOTOA", "FORI=A TO2", "MODEA")) {
            val p = program("10 A$=\"PB\":$=\"KEEP\":$tail:END")
            val m = ExecutionMachine(p); m.step(); m.step()
            val failed = assertIs<ExecutionEffect.Failed>(m.step(), tail)
            assertEquals("VARIABLE_TYPE", failed.diagnostic.code, tail)
            assertEquals("A", p.source.slice(failed.diagnostic.span!!), tail)
            assertEquals("PB", string(m, "A$")); assertEquals("KEEP", string(m, "$"))
        }
    }
    @Test fun capacityCountsDecodedCellsAndFailedAssignmentIsAtomic() {
        for ((name, limit) in listOf("A$" to 7, "$" to 30)) {
            val valid = "\\HT".repeat(limit)
            val p = program("10 ${name}=\"$valid\":${name}=${name}+\"X\":END")
            val m = ExecutionMachine(p); m.step()
            assertEquals(limit, m.snapshot().strings[StringVariableId(name)].length)
            val saved = m.snapshot()
            val failed = assertIs<ExecutionEffect.Failed>(m.step())
            assertEquals("STRING_CAPACITY", failed.diagnostic.code)
            assertEquals("${name}+\"X\"", p.source.slice(failed.diagnostic.span!!))
            assertEquals(valid, string(m, name))
            assertEquals(valid, saved.strings[StringVariableId(name)].escaped())
        }
        val m = ExecutionMachine(program("10 A=7:A$=\"12345678\":END")); m.step()
        assertIs<ExecutionEffect.Failed>(m.step()); assertEquals("7", m.snapshot().variables[VariableId("A")]!!.text)
        assertEquals("", string(m, "A$"))
    }
    @Test fun failedNumericalAssignmentDoesNotClearString() {
        val m = ExecutionMachine(program("10 A$=\"KEEP\":A=1/0:END")); m.step()
        assertIs<ExecutionEffect.Failed>(m.step()); assertEquals("KEEP", string(m, "A$"))
    }
    @Test fun forInitializationClearsStringProvisionallyAndNextRejectsStringCounter() {
        val m = ExecutionMachine(program("10 I$=\"X\":FORI=1TOI+1:I$=\"BAD\":NEXTI:END"))
        m.step(); assertIs<ExecutionEffect.Advanced>(m.step()); assertEquals("", string(m, "I$"))
        m.step(); val failed = assertIs<ExecutionEffect.Failed>(m.step())
        assertEquals("VARIABLE_TYPE", failed.diagnostic.code); assertEquals(1, m.snapshot().loops.depth)
        assertEquals("BAD", string(m, "I$"))
        val atomic = ExecutionMachine(program("10 I$=\"KEEP\":FORI=1TO(1/0):NEXTI"))
        atomic.step(); assertIs<ExecutionEffect.Failed>(atomic.step()); assertEquals("KEEP", string(atomic, "I$"))
    }
    @Test fun numericInputClearsTheSharedStringAfterAcceptance() {
        val m = ExecutionMachine(program("10 A$=\"PB\":INPUTA:PRINTA$:END"))
        m.step(); assertIs<ExecutionEffect.InputRequired>(m.step())
        assertTrue(m.acceptInput(DecimalValue.parse("2")!!)); assertEquals("", string(m, "A$"))
    }
    @Test fun escapedNotationIsReversibleAndSnapshotCopiesInputCollections() {
        val m = ExecutionMachine(program("10 A$=\"^\\\\\\HT\":PRINTA$:END")); m.step()
        assertEquals("\\UA\\\\\\HT", string(m, "A$"))
        assertEquals(3, m.snapshot().strings[StringVariableId("A$")].length)
        val source = mutableListOf(StringVariableValue(StringVariableId("A$"), LcdText.plain("X")))
        val snapshot = StringVariableSnapshot(source); source.clear()
        assertEquals("X", snapshot[StringVariableId("A$")].escaped())
        assertFalse(VariableSnapshot(emptyList()).holdsString(VariableId("LONG")))
    }
    @Test fun unsupportedStringFormsFailCompilationWithoutPartialProgram() {
        for (text in listOf("A$=1", "A$=\"X\"+", "A$=\"X\"-\"Y\"", "A$=(\"X\")", "PRINTA$+1", "INPUTA$,,B$", "B=LEN(A$", "IF A$=1;B=1", "A$(1)=\"X\"")) {
            assertNull(BasicCompiler.compile(SourceDocument(SourceId("bad"), SourceRevision(1), "10 $text:END")).program, text)
        }
    }
    @Test fun concatenationHasSourceAndRuntimeResourceBounds() {
        val tooMany = "10 PRINT" + List(257) { "\"X\"" }.joinToString("+")
        assertEquals("STRING_RESOURCE_LIMIT", BasicCompiler.compile(SourceDocument(SourceId("large"), SourceRevision(1), tooMany)).diagnostics.first().code)
        val expr = StringExpression.Concatenation(List(2) { StringExpression.Literal(LcdText.plain("X".repeat(5000)), SourceSpan(SourceId("host"), SourceRevision(1), 0, 1)) }, SourceSpan(SourceId("host"), SourceRevision(1), 0, 1))
        assertEquals("STRING_RESOURCE_LIMIT", assertFailsWith<EvaluationFailure> { StringExpressionEvaluator().evaluate(expr, StringVariableSnapshot()) }.diagnostic.code)
    }
}
