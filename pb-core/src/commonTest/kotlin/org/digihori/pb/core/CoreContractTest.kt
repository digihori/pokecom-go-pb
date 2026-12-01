package org.digihori.pb.core

import kotlin.test.*

class CoreContractTest {
    @Test fun spansRequireTheExactSourceRevision() {
        val d = SourceDocument(SourceId("sample"), SourceRevision(1), "10 A=1:PRINT A\r\n")
        val span = d.span(7, 14)
        assertEquals("PRINT A", d.slice(span))
        assertFails { d.copy(revision = SourceRevision(2)).slice(span) }
        assertFails { d.span(0, 100) }
    }

    @Test fun decimalBoundaryPreservesTextWithoutAdoptingRounding() {
        for (text in listOf("0.10000000000001", "-0", "+1.2300", ".5", "1E-100", "9E100")) {
            assertEquals(text, DecimalValue.parse(text)?.text)
        }
        for (text in listOf("", "NaN", "Infinity", "1,2", "１", "1 2", "1E")) assertNull(DecimalValue.parse(text))
    }

    @Test fun lcdCountsLogicalCellsAndUsesImportedFixedGlyphs() {
        val cells = mutableListOf<PbCharacter>(PbCharacter.Special(PbSymbol.NOT_EQUAL))
        val text = LcdText(cells)
        cells.clear()
        assertEquals(1, text.length)
        assertEquals(PbCharacter.Special(PbSymbol.NOT_EQUAL), text.window()[0])
        assertEquals(PbCharacter.Text(' '), text.window()[11])
        assertEquals(115, FixedGlyphs.count)
        for (symbol in PbSymbol.entries) {
            val glyph = FixedGlyphs.glyph(PbCharacter.Special(symbol))
            repeat(5) { assertTrue(glyph[it] in 0..127) }
        }
        val long = LcdText.plain("1234567890123")
        assertEquals(PbCharacter.Text('2'), long.window(1)[0])
        assertFails { long.window(2) }
        assertFails { LcdText.plain("あ") }
        assertFails { LcdText.plain("à") } // A Unicode code point must not alias a legacy special-glyph ID.
    }

    @Test fun executionAndInputKeepOldSnapshotsDetached() {
        val source = SourceDocument(SourceId("machine"), SourceRevision(0), "SET INPUT PRINT END")
        val a = VariableId("A")
        val input = mutableListOf(
            LocatedInstruction(InstructionLocation(0, source.span(0, 3)), Instruction.Assign(a, DecimalValue.parse("1")!!)),
            LocatedInstruction(InstructionLocation(1, source.span(4, 9)), Instruction.Input(a)),
            LocatedInstruction(InstructionLocation(2, source.span(10, 15)), Instruction.PrintVariable(a)),
            LocatedInstruction(InstructionLocation(3, source.span(16, 19)), Instruction.End),
        )
        val program = CompiledProgram(source, input)
        input.clear()
        val machine = ExecutionMachine(program)
        machine.step()
        val old = machine.snapshot()
        assertIs<ExecutionEffect.InputRequired>(machine.step())
        assertEquals(1, machine.snapshot().next?.index)
        assertTrue(machine.acceptInput(DecimalValue.parse("2")!!))
        assertFalse(machine.acceptInput(DecimalValue.parse("3")!!))
        assertEquals("1", old.variables[a]?.text)
        assertEquals("2", machine.snapshot().variables[a]?.text)
        assertIs<ExecutionEffect.Output>(machine.step())
        assertEquals(3, machine.snapshot().next?.index)
        machine.step()
        assertTrue(machine.snapshot().finished)
        assertFails { machine.step() }
    }

    @Test fun executionFaultHasOriginalLocationWithoutPretendingPbErrorCodes() {
        val source = SourceDocument(SourceId("fault"), SourceRevision(0), "PRINT")
        val location = InstructionLocation(0, source.span(0, 5))
        val machine = ExecutionMachine(CompiledProgram(source, listOf(LocatedInstruction(location, Instruction.PrintVariable(VariableId("X"))))))
        val fault = assertIs<ExecutionEffect.Failed>(machine.step())
        assertEquals(location.span, fault.diagnostic.span)
        assertEquals("UNDEFINED_VARIABLE", fault.diagnostic.code)
        assertTrue(machine.snapshot().finished)
    }
}
