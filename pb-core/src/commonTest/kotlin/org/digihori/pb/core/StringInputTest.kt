package org.digihori.pb.core

import kotlin.test.*

class StringInputTest {
    private fun program(text: String): CompiledProgram {
        val result = BasicCompiler.compile(SourceDocument(SourceId("string-input"), SourceRevision(4), text))
        assertTrue(result.diagnostics.isEmpty(), result.diagnostics.toString()); return result.program!!
    }
    private fun decode(text: String) = assertIs<PbTextDecoding.Value>(PbTextCodec.decodeEscaped(text)).text
    @Test fun inputDestinationIsTypedAndInstructionWaitsUntilAccepted() {
        for (name in listOf("A$", "Z$", "$")) {
            val p = program("10 INPUT$name:END"); val m = ExecutionMachine(p)
            val effect = assertIs<ExecutionEffect.InputRequired>(m.step())
            assertEquals(InputTarget.Text(StringVariableId(name)), effect.target)
            assertEquals(effect.target, m.snapshot().input)
            assertEquals("INPUT$name", p.source.slice(m.snapshot().next!!.span))
            assertNull(m.snapshot().lastExecuted)
            assertFailsWith<IllegalStateException> { m.step() }
            assertTrue(m.acceptInput(LcdText.plain("PB")))
            assertNull(m.snapshot().input); assertEquals("END", p.source.slice(m.snapshot().next!!.span))
            assertEquals("INPUT$name", p.source.slice(m.snapshot().lastExecuted!!.span))
        }
    }
    @Test fun capacityRejectionRetainsDestinationAndSharedNumericValue() {
        for ((name, capacity) in listOf("A$" to 7, "$" to 30)) {
            val m = ExecutionMachine(program("10 A=7:$name=\"KEEP\":INPUT$name:END"))
            m.step(); m.step(); m.step(); val saved = m.snapshot()
            assertFalse(m.acceptInput(LcdText.plain("X".repeat(capacity + 1))))
            assertEquals(saved.input, m.snapshot().input); assertEquals(saved.next, m.snapshot().next)
            assertEquals("KEEP", m.snapshot().strings[StringVariableId(name)].escaped())
            assertTrue(m.acceptInput(decode("\\HT".repeat(capacity))))
            assertEquals(capacity, m.snapshot().strings[StringVariableId(name)].length)
            assertEquals("KEEP", saved.strings[StringVariableId(name)].escaped())
            assertEquals(if (name == "$") "7" else "0", m.snapshot().variables[VariableId("A")]!!.text)
        }
        val m = ExecutionMachine(program("10 A=7:INPUTA$:END")); m.step(); m.step()
        assertFalse(m.acceptInput(LcdText.plain("12345678")))
        assertEquals("7", m.snapshot().variables[VariableId("A")]!!.text)
    }
    @Test fun payloadTypesCannotBeImplicitlyConvertedOrAcceptedTwice() {
        val m = ExecutionMachine(program("10 INPUTA$:INPUTB:END")); m.step()
        assertFalse(m.acceptInput(DecimalValue.parse("123")!!)); assertNotNull(m.snapshot().input)
        assertTrue(m.acceptInput(LcdText.plain("123")))
        assertFalse(m.acceptInput(LcdText.plain("AGAIN")))
        m.step(); assertFalse(m.acceptInput(LcdText.plain("123")))
        assertTrue(m.acceptInput(DecimalValue.parse("123")!!)); assertNull(m.snapshot().input)
    }
    @Test fun emptyAndRawInputPreserveSpacesQuotesAndDoNotEvaluateBasic() {
        for (value in listOf("", "  PB  ", "\"PB\"", "1+2", ":END")) {
            val m = ExecutionMachine(program("10 A=7:INPUTA$:PRINTA$:END")); m.step(); m.step()
            assertTrue(m.acceptInput(decode(value)))
            assertEquals(value, m.snapshot().strings[StringVariableId("A$")].escaped())
            val output = assertIs<ExecutionEffect.Output>(m.step())
            assertEquals(value, output.text.escaped()); assertNull(output.number)
            assertEquals("0", m.snapshot().variables[VariableId("A")]!!.text)
        }
    }
    @Test fun allSymbolEscapesShareSourceDecoderAndRoundTrip() {
        for (symbol in PbSymbol.entries) {
            val input = decode(symbol.escape)
            val output = assertIs<ExecutionEffect.Output>(ExecutionMachine(program("10 PRINT\"${symbol.escape}\"")).step()).text
            assertEquals(1, input.length); assertEquals(output[0], input[0])
            assertEquals(input[0], decode(input.escaped())[0])
        }
        assertEquals(PbCharacter.Special(PbSymbol.UP_ARROW), decode("^")[0])
        assertEquals(PbCharacter.Text('\\'), decode("\\\\")[0])
        assertEquals(2, decode("<>").length)
        assertEquals(1, decode("\\NE").length)
    }
    @Test fun editorKeepsDecodedSymbolsWhenAnotherEscapeIsIncomplete() {
        val prefix = PbSymbol.entries.joinToString("") { it.escape }
        val preview = PbTextCodec.preview(prefix + "\\H")
        assertEquals(PbSymbol.entries.size + 2, preview.length)
        PbSymbol.entries.forEachIndexed { index, symbol ->
            assertEquals(PbCharacter.Special(symbol), preview[index])
        }
        assertEquals(PbCharacter.Text('\\'), preview[PbSymbol.entries.size])
        assertEquals(PbCharacter.Text('H'), preview[PbSymbol.entries.size + 1])
    }

    @Test fun expressionDiagnosticsPointToTheCompleteEscape() {
        for ((token, code) in listOf("\\HT" to "ESCAPE_IN_EXPRESSION", "\\ZZ" to "INVALID_ESCAPE")) {
            val source = SourceDocument(SourceId("expression-escape"), SourceRevision(1), "10 A=1+$token")
            val diagnostic = BasicCompiler.compile(source).diagnostics.single()
            assertEquals(code, diagnostic.code)
            assertEquals(token, source.slice(diagnostic.span!!))
        }
    }
    @Test fun invalidEscapesAndCharactersExposeOffsetsAndHostLimit() {
        for ((text, code, position) in listOf(Triple("PB\\ZZ", "INVALID_ESCAPE", 2), Triple("PB\\", "INVALID_ESCAPE", 2),
            Triple("PBあ", "UNSUPPORTED_CHARACTER", 2), Triple("PB\n", "UNSUPPORTED_CHARACTER", 2))) {
            val error = assertIs<PbTextDecoding.Invalid>(PbTextCodec.decodeEscaped(text))
            assertEquals(code, error.code); assertEquals(position, error.start)
        }
        assertEquals("STRING_RESOURCE_LIMIT", assertIs<PbTextDecoding.Invalid>(PbTextCodec.decodeEscaped("X".repeat(8193))).code)
        val p = BasicCompiler.compile(SourceDocument(SourceId("offset"), SourceRevision(1), "10 PRINT\"PB\\ZZ\""))
        assertEquals("INVALID_ESCAPE", p.diagnostics.single().code)
        assertEquals("\\ZZ", SourceDocument(SourceId("offset"), SourceRevision(1), "10 PRINT\"PB\\ZZ\"").slice(p.diagnostics.single().span!!))
    }
    @Test fun terminalInputFinishesOnlyAfterAcceptance() {
        val m = ExecutionMachine(program("10 INPUT$")); m.step()
        assertFalse(m.snapshot().finished); assertTrue(m.acceptInput(LcdText.plain("")))
        assertTrue(m.snapshot().finished); assertNull(m.snapshot().next)
        assertFalse(m.acceptInput(LcdText.plain("X")))
    }
    @Test fun multipleInputTargetsAndPrintItemsRunInOrder() {
        val m = ExecutionMachine(program("10 INPUT A$, N, B$:PRINT A$;\";\";N;B$;"))
        assertEquals(InputTarget.Text(StringVariableId("A$")), assertIs<ExecutionEffect.InputRequired>(m.step()).target)
        assertTrue(m.acceptInput(LcdText.plain("X")))
        assertEquals(InputTarget.Numeric(VariableId("N")), assertIs<ExecutionEffect.InputRequired>(m.step()).target)
        assertTrue(m.acceptInput(DecimalValue.parse("3")!!))
        assertEquals(InputTarget.Text(StringVariableId("B$")), assertIs<ExecutionEffect.InputRequired>(m.step()).target)
        assertTrue(m.acceptInput(LcdText.plain("Y")))
        val output = assertIs<ExecutionEffect.Output>(m.step())
        assertEquals("X;3Y", output.text.escaped())
        assertTrue(output.continuous)
    }

    @Test fun unsupportedPromptsMalformedListsAndSubscriptsRemainRejected() {
        for (text in listOf("INPUT\"NAME\",A$", "INPUTA$,", "INPUTA$(1)", "INPUT$$", "INPUTAB$")) {
            assertNull(BasicCompiler.compile(SourceDocument(SourceId("bad"), SourceRevision(1), "10 $text")).program, text)
        }
    }
}
