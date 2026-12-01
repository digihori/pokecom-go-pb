package org.digihori.pb.desktop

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
