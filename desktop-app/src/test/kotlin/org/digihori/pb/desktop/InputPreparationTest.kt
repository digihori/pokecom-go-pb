package org.digihori.pb.desktop

import org.digihori.pb.core.*
import org.digihori.pb.session.*
import kotlin.test.*

class InputPreparationTest {
    private fun request(target: InputTarget) = InputRequest(42, 7, target, InstructionLocation(0, SourceSpan(SourceId("input"), SourceRevision(1), 0, 1)))
    @Test fun numericAndTextDraftsHaveDifferentInterpretations() {
        val numeric = request(InputTarget.Numeric(VariableId("A")))
        assertIs<InputPreparation.Invalid>(prepareInput(numeric, "1+2"))
        val ready = assertIs<InputPreparation.Ready>(prepareInput(numeric, "1.25"))
        val command = assertIs<SessionCommand.SupplyInput>(ready.command)
        assertEquals(42, command.requestId); assertEquals("1.25", command.value.text)
        val text = request(InputTarget.Text(StringVariableId("A$")))
        val textCommand = assertIs<SessionCommand.SupplyStringInput>(assertIs<InputPreparation.Ready>(prepareInput(text, "1+2")).command)
        assertEquals("1+2", textCommand.value.escaped())
    }
    @Test fun capacityIsCheckedAfterEscapeDecoding() {
        for ((name, count) in listOf("A$" to 7, "$" to 30)) {
            val input = request(InputTarget.Text(StringVariableId(name)))
            val ready = assertIs<InputPreparation.Ready>(prepareInput(input, "\\HT".repeat(count)))
            assertEquals(count, assertIs<SessionCommand.SupplyStringInput>(ready.command).value.length)
            assertIs<InputPreparation.Invalid>(prepareInput(input, "\\HT".repeat(count + 1)))
        }
    }
    @Test fun malformedEscapeUnsupportedCharacterAndHostLengthDoNotProduceCommands() {
        val input = request(InputTarget.Text(StringVariableId("$")))
        for (source in listOf("\\", "\\ZZ", "あ", "\n", "X".repeat(8193))) assertIs<InputPreparation.Invalid>(prepareInput(input, source))
    }
    @Test fun emptyWhitespaceAndQuotesAreSentWithoutTrimmingOrSourceQuoting() {
        val input = request(InputTarget.Text(StringVariableId("A$")))
        for (source in listOf("", "  PB  ", "\"PB\"", ":END")) {
            val command = assertIs<SessionCommand.SupplyStringInput>(assertIs<InputPreparation.Ready>(prepareInput(input, source)).command)
            assertEquals(source, command.value.escaped()); assertEquals(42, command.requestId)
        }
    }
}
