package org.digihori.pb.core

data class VariableTransferTarget(val variable: VariableId, val offset: Expression?)

sealed interface CassetteVariable {
    data class Number(val value: DecimalValue) : CassetteVariable
    data class Text(val value: LcdText) : CassetteVariable
}

data class CassetteVariables(
    val dedicated: LcdText?,
    val slots: List<CassetteVariable>,
    val fileName: String = "",
)

data class VariableTransferRequest(
    val name: String,
    val firstSlot: Int?,
    val slotCount: Int,
    val includeDedicated: Boolean,
    val outgoing: CassetteVariables?,
)
