package org.digihori.pb.session

import org.digihori.pb.core.PbCassetteModel
import org.digihori.pb.core.ProgramCapacity

data class CassetteProgram(val format: String, val name: String, val banks: Map<Int, String>)

object PbCassette {
    const val MAX_PAYLOAD = 8_192
    private const val SAVE_BLOCK_SIZE = 64
    private val legacyLine = Regex("^([ \\t]*[0-9]+)[ \\t]*:")

    fun word(value: Int): Int = (value shl 1) or ((value.countOneBits() and 1) shl 9) or 0xC00

    fun validWord(word: Int): Boolean = word == word((word shr 1) and 0xFF)

    fun encode(
        source: String,
        filename: String?,
        wav: Boolean,
        allBanks: Boolean = true,
        model: PbCassetteModel = PbCassetteModel.PB100,
    ): List<ByteArray> {
        val banks = ProgramBankFile.decode(source.removePrefix("\uFEFF").lineSequence()
            .joinToString("\n") { legacyLine.replaceFirst(it, "$1 ") })
        val body = mutableListOf<Byte>()
        val chunks = mutableListOf<ByteArray>()
        var blockStart = 0
        var firstLine: ByteArray? = null
        val pages = if (allBanks) 0..9 else 0..0
        for (bank in pages) {
            for (line in banks[bank].orEmpty().lineSequence().filter(String::isNotBlank)) {
                val number = line.substringBefore(' ').toInt()
                val encoded = ProgramCapacity.encodeCassetteLine(number, line.substringAfter(' '), model)
                    ?: throw IllegalArgumentException("P$bank $number: BASIC line cannot be encoded for ${model.label}")
                if (firstLine == null) firstLine = encoded.copyOf(2)
                require(body.size + encoded.size <= MAX_PAYLOAD) { "BASIC program is too large for transfer" }
                // Device SAVE packs whole lines. Keep an oversized line intact in its own block.
                if (!allBanks && body.size > blockStart && body.size - blockStart + encoded.size > SAVE_BLOCK_SIZE) {
                    chunks.add(body.subList(blockStart, body.size).toByteArray())
                    blockStart = body.size
                }
                body.addAll(encoded.asList())
            }
            if (allBanks) body.add(0xE0.toByte())
        }
        val stem = filename.orEmpty().substringBeforeLast('.').take(8)
        val name = stem.map { ProgramCapacity.cassetteCharacterCode(it) ?: 0x75 }
        val header = ByteArray(11)
        header[0] = when {
            allBanks && name.isEmpty() -> 0xFF
            allBanks -> 0xF0 + name.size
            else -> 0xD0 + name.size
        }.toByte()
        name.forEachIndexed { index, code -> header[index + 1] = code.toByte() }
        firstLine?.copyInto(header, 9)

        chunks.add(body.subList(blockStart, body.size).toByteArray())
        return listOf(header) + chunks.mapIndexed { index, data ->
            val last = index == chunks.lastIndex
            byteArrayOf(2) + data + byteArrayOf((if (last) 0xF0 else 0xF1).toByte()) +
                if (wav && last) byteArrayOf(0) else byteArrayOf()
        }
    }

    fun decode(segments: List<List<Int>>, model: PbCassetteModel = PbCassetteModel.PB100): CassetteProgram {
        require(segments.size >= 2) { "No complete PB cassette header and data segments found" }
        val header = segments.first()
        require(header.size == 11) { "Expected an 11-byte PB cassette header, found ${header.size}" }
        val kind = header[0] shr 4
        require(kind == 0xD || kind == 0xF) { "Unsupported PB cassette file type: ${header[0].toString(16)}" }
        val lengthCode = header[0] and 0xF
        // Real SAVE captures may mark an unnamed file with DF, like FF for SAVE A.
        // The fixed eight-byte name field does not affect the program payload.
        val nameBytes = header.subList(1, 9)
        val name = when {
            lengthCode == 0xF -> emptyList()
            lengthCode <= 8 -> nameBytes.take(lengthCode)
            else -> nameBytes.dropLastWhile { it == 0 }
        }.joinToString("") { ProgramCapacity.cassetteCharacter(it) ?: "?" }
        val bodies = segments.drop(1)
        require(kind != 0xF || bodies.size == 1) { "SAVE A should have one data segment" }
        val contents = mutableListOf<Byte>()
        for ((index, segment) in bodies.withIndex()) {
            val bytes = segment
            val last = index == bodies.lastIndex
            val end = bytes.lastIndex - if (last && bytes.lastOrNull() == 0) 1 else 0
            require(end > 0 && bytes[0] == 2 && bytes[end] == if (last) 0xF0 else 0xF1) {
                "Invalid data segment ${index + 1} start or terminator"
            }
            bytes.subList(1, end).forEach { contents.add(it.toByte()) }
        }
        val body = contents.toByteArray()
        val banks = linkedMapOf<Int, String>()
        val lines = mutableListOf<String>()
        var bank = 0
        var index = 0
        var previousLine = 0
        while (index < body.size) {
            if (kind == 0xF && body[index].u8() == 0xE0) {
                require(bank < 10) { "Too many SAVE A banks" }
                banks[bank++] = lines.joinToString("\n")
                lines.clear()
                previousLine = 0
                index++
                continue
            }
            require(index + 2 < body.size && bank < 10) { "Truncated BASIC line" }
            val line = bcd(body[index].u8()) + 100 * bcd(body[index + 1].u8())
            var end = index + 2
            while (end < body.size && body[end].u8() != 0xFF) end++
            require(line > previousLine && end < body.size && end > index + 2) { "Invalid BASIC line $line in P$bank" }
            val source = ProgramCapacity.decodeCassetteBody(body.copyOfRange(index + 2, end), model)
            require(source != null) { "Unsupported BASIC byte for ${model.label} in P$bank line $line" }
            lines += "$line $source"
            previousLine = line
            index = end + 1
        }
        if (kind == 0xD) banks[0] = lines.joinToString("\n")
        else require(bank == 10 && lines.isEmpty()) { "Missing SAVE A bank terminators" }
        return CassetteProgram(if (kind == 0xD) "SAVE" else "SAVE A", name, banks)
    }

    private fun bcd(value: Int): Int {
        val low = value and 0xF
        val high = value shr 4
        require(low <= 9 && high <= 9) { "Invalid BCD line number" }
        return high * 10 + low
    }

    private fun Byte.u8() = toInt() and 0xFF
}
