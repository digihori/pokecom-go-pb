package org.digihori.pb.desktop

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.digihori.pb.core.KeyHold
import org.digihori.pb.core.KeySnapshot
import org.digihori.pb.core.PbKeyId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SoftInputEditTest {
    @Test fun arrowsCollapseASelectionAndMoveWithoutEditing() {
        val selection = TextFieldValue("1234", TextRange(3, 1))
        val left = editInput(selection, DesktopKeyAction.EditControl.Left)
        val right = editInput(selection, DesktopKeyAction.EditControl.Right)
        assertEquals(TextFieldValue("1234", TextRange(1)), left)
        assertEquals(TextFieldValue("1234", TextRange(3)), right)
        assertEquals(TextFieldValue("1234", TextRange(0)), editInput(left, DesktopKeyAction.EditControl.Left))
        assertEquals(TextFieldValue("1234", TextRange(4)), editInput(right, DesktopKeyAction.EditControl.Right))
    }

    @Test fun deleteRespectsSelectionAndRemovesWholeUnicodeCodePoints() {
        assertEquals(TextFieldValue("AD", TextRange(1)),
            editInput(TextFieldValue("ABCD", TextRange(3, 1)), DesktopKeyAction.EditControl.Delete))
        assertEquals(TextFieldValue("AB", TextRange(1)),
            editInput(TextFieldValue("A😀B", TextRange(3)), DesktopKeyAction.EditControl.Delete))
        assertEquals(TextFieldValue("AB", TextRange(0)),
            editInput(TextFieldValue("AB", TextRange(0)), DesktopKeyAction.EditControl.Delete))
    }

    @Test fun clearEmptiesOnlyTheBufferAndTheKeyKeepsItsNormalReading() {
        val key = PbKeyId("AC")
        assertEquals(TextFieldValue(), editInput(TextFieldValue("123", TextRange(1)), softEditControl(key)!!))
        val reading = KeySnapshot(listOf(KeyHold("desktop:soft:ac", key))).reading!!
        assertEquals(26, reading.numericCode)
        assertNull(reading.textCell)
    }
    @Test fun arrowsAndDeleteTreatRecognizedEscapesAsWholeCells() {
        val text = "A\\CIB"
        val afterCircle = TextFieldValue(text, TextRange(4))
        assertEquals(TextFieldValue(text, TextRange(1)),
            editInput(afterCircle, DesktopKeyAction.EditControl.Left, pbCells = true))
        assertEquals(afterCircle,
            editInput(TextFieldValue(text, TextRange(1)), DesktopKeyAction.EditControl.Right, pbCells = true))
        assertEquals(TextFieldValue("AB", TextRange(1)),
            editInput(afterCircle, DesktopKeyAction.EditControl.Delete, pbCells = true))
        assertEquals(TextFieldValue("AB", TextRange(1)),
            editInput(TextFieldValue(text, TextRange(2)), DesktopKeyAction.EditControl.Delete, pbCells = true))
    }

    @Test fun partialEscapeSelectionAndInvalidEscapeRemainEditable() {
        val text = "A\\CIB"
        assertEquals(TextFieldValue("AXB", TextRange(2)),
            editInput(TextFieldValue(text, TextRange(3, 2)), DesktopKeyAction.Insert("X"), pbCells = true))
        assertEquals(TextFieldValue("A\\CIXB", TextRange(5)),
            editInput(TextFieldValue(text, TextRange(2)), DesktopKeyAction.Insert("X"), pbCells = true))
        assertEquals(TextFieldValue("AB", TextRange(1)),
            editInput(TextFieldValue("A\\\\B", TextRange(3)), DesktopKeyAction.EditControl.Delete, pbCells = true))
        assertEquals(TextFieldValue("A\\ZB", TextRange(3)),
            editInput(TextFieldValue("A\\ZZB", TextRange(4)), DesktopKeyAction.EditControl.Delete, pbCells = true))
    }
    @Test fun insertBlankPreservesTheCellAndKeepsTheCaretAtTheNewSpace() {
        val value = TextFieldValue("A\\CIB", TextRange(3))
        val ins = DesktopKeyAction.EditControl.InsertBlank
        val inserted = editInput(value, ins, pbCells = true)
        assertEquals(TextFieldValue("A \\CIB", TextRange(1)), inserted)
        assertEquals(TextFieldValue("A7 \\CIB", TextRange(2)),
            editInput(inserted, DesktopKeyAction.Insert("7"), pbCells = true))
        val atEnd = TextFieldValue(value.text, TextRange(value.text.length))
        assertEquals(atEnd, editInput(atEnd, ins, pbCells = true))
        assertEquals(value, editInput(value, ins))
    }

    @Test fun shiftedDeleteUsesTheInsertOperationAndPollsAsDelete() {
        val key = PbKeyId("DEL")
        assertEquals(DesktopKeyAction.EditControl.InsertBlank, keyAction(key, shifted = true))
        assertNull(keyAction(key, shifted = true, extended = true))
        assertNull(keyAction(key, shifted = true, functionHeld = true))
        val reading = KeySnapshot(listOf(KeyHold("desktop:soft:ins", key))).reading!!
        assertEquals(29, reading.numericCode)
        assertNull(reading.textCell)
    }
}
