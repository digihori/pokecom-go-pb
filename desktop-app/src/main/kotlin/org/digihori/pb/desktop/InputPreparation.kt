package org.digihori.pb.desktop

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.digihori.pb.core.*
import org.digihori.pb.session.*

internal sealed interface InputPreparation {
    data class Ready(val command: SessionCommand) : InputPreparation
    data class Invalid(val message: String) : InputPreparation
}

/** Pure conversion shared by the input field and desktop acceptance checks. Does not mutate a session. */
internal fun prepareInput(request: InputRequest, source: String): InputPreparation = when (val target = request.target) {
    is InputTarget.Numeric -> DecimalValue.parse(source)?.let {
        InputPreparation.Ready(SessionCommand.SupplyInput(request.id, it))
    } ?: InputPreparation.Invalid("数値を入力してください。")
    is InputTarget.Text -> when (val decoded = PbTextCodec.decodeEscaped(source)) {
        is PbTextDecoding.Invalid -> InputPreparation.Invalid(when (decoded.code) {
            "INVALID_ESCAPE" -> "特殊記号のエスケープ表記を確認してください（位置 ${decoded.start + 1}）。"
            "UNSUPPORTED_CHARACTER" -> "PBで表示できない文字があります（位置 ${decoded.start + 1}）。"
            else -> "入力が長すぎます。"
        })
        is PbTextDecoding.Value -> if (decoded.text.length > target.variable.capacity)
            InputPreparation.Invalid("${target.name}は最大${target.variable.capacity}文字です（現在${decoded.text.length}文字）。")
        else InputPreparation.Ready(SessionCommand.SupplyStringInput(request.id, decoded.text))
    }
}

/** Edit at the input selection. A partial selection of a PB cell includes the whole cell. */
internal fun editInput(
    value: TextFieldValue, action: DesktopKeyAction.Edit, pbCells: Boolean = false,
): TextFieldValue {
    if (action == DesktopKeyAction.EditControl.Clear) return TextFieldValue()
    if (!pbCells && (action == DesktopKeyAction.EditControl.InsertBlank || action == DesktopKeyAction.InsertPi)) return value
    val start = value.selection.min
    val end = value.selection.max
    val text = value.text
    val boundaries = inputBoundaries(text, pbCells)
    val startIndex = boundaries.binarySearch(start)
    val endIndex = boundaries.binarySearch(end)
    val left = boundaries[if (startIndex >= 0) startIndex else -startIndex - 2]
    val right = boundaries[if (endIndex >= 0) endIndex else -endIndex - 1]
    val previous = if (startIndex > 0) boundaries[startIndex - 1] else left
    val next = if (endIndex >= 0 && endIndex < boundaries.lastIndex) boundaries[endIndex + 1] else right
    fun insert(inserted: String): TextFieldValue {
        val from = if (start == end) right else left
        return TextFieldValue(text.replaceRange(from, right, inserted), TextRange(from + inserted.length))
    }
    return when (action) {
        is DesktopKeyAction.Insert -> insert(action.text)
        DesktopKeyAction.InsertExponent -> insert(if (pbCells) PbSymbol.POSITIVE_EXPONENT.escape else "E")
        DesktopKeyAction.InsertPi -> insert(PbSymbol.PI.escape)
        DesktopKeyAction.EditControl.Left -> TextFieldValue(text, TextRange(if (start == end) previous else left))
        DesktopKeyAction.EditControl.Right -> TextFieldValue(text, TextRange(if (start == end) next else right))
        DesktopKeyAction.EditControl.Delete -> {
            val from = if (start == end) previous else left
            TextFieldValue(text.removeRange(from, right), TextRange(from))
        }
        DesktopKeyAction.EditControl.ForwardDelete -> {
            val to = if (start == end) next else right
            TextFieldValue(text.removeRange(left, to), TextRange(left))
        }
        DesktopKeyAction.EditControl.InsertBlank -> {
            if (left == text.length) value
            else TextFieldValue(text.replaceRange(left, left, " "), TextRange(left))
        }
        DesktopKeyAction.EditControl.Clear -> TextFieldValue()
    }
}

private fun inputBoundaries(text: String, pbCells: Boolean): List<Int> = buildList {
    var offset = 0
    add(offset)
    while (offset < text.length) {
        val escape = if (pbCells && text[offset] == '\\') PbTextCodec.escapeAt(text, offset) else null
        offset = if (escape == null) text.offsetByCodePoints(offset, 1) else offset + escape.length
        add(offset)
    }
}
