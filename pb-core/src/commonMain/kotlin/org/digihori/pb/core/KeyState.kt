package org.digihori.pb.core

import kotlin.jvm.JvmInline

@JvmInline value class PbKeyId(val value: String)
data class PbKeyDefinition(val id: PbKeyId, val numericCode: Int, val textCell: PbCharacter?, val priority: Int)
data class KeyHold(val owner: String, val key: PbKeyId)
data class KeyReading(val key: PbKeyId, val numericCode: Int, val textCell: PbCharacter?)
class KeySnapshot(holds: List<KeyHold> = emptyList()) {
    private val data = holds.toList()
    init { require(data.size <= KeyMatrix.MAX_OWNERS && data.map { it.owner }.distinct().size == data.size && data.all { PbKeyDefinitions.find(it.key) != null }) }
    fun holds(): List<KeyHold> = data.toList()
    val reading: KeyReading? get() = data.mapNotNull { PbKeyDefinitions.find(it.key) }.minByOrNull { it.priority }
        ?.let { KeyReading(it.id, it.numericCode, it.textCell) }
}
enum class KeyChange { CHANGED, UNCHANGED, INVALID, LIMIT }
/** Mutable only at the session boundary. Multiple sources can hold one logical key independently. */
class KeyMatrix {
    companion object { const val MAX_OWNERS = 128 }
    private val active = mutableMapOf<String, PbKeyId>()
    private fun validOwner(owner: String) = Regex("[A-Za-z0-9:_./-]{1,100}").matches(owner)
    fun press(owner: String, key: PbKeyId): KeyChange {
        if (!validOwner(owner) || PbKeyDefinitions.find(key) == null) return KeyChange.INVALID
        active[owner]?.let { return if (it == key) KeyChange.UNCHANGED else KeyChange.INVALID }
        if (active.size >= MAX_OWNERS) return KeyChange.LIMIT
        active[owner] = key
        return KeyChange.CHANGED
    }
    fun release(owner: String): KeyChange {
        if (!validOwner(owner)) return KeyChange.INVALID
        return if (active.remove(owner) == null) KeyChange.UNCHANGED else KeyChange.CHANGED
    }
    fun clear() { active.clear() }
    fun snapshot() = KeySnapshot(active.map { KeyHold(it.key, it.value) })
}
