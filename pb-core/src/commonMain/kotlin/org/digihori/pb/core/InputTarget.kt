package org.digihori.pb.core

/** The pending destination carries its BASIC type; payloads are never implicitly converted. */
sealed interface InputTarget {
    val name: String
    data class Numeric(val variable: VariableId) : InputTarget { override val name: String get() = variable.value }
    data class Text(val variable: StringVariableId) : InputTarget { override val name: String get() = variable.value }
}
