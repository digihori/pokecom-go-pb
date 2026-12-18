package org.digihori.pb.session

import org.digihori.pb.core.*

data class CassetteVariableFile(val name: String, val variables: CassetteVariables)

object PbVariableCassette {
    fun encode(request: VariableTransferRequest): List<ByteArray> {
        val variables = requireNotNull(request.outgoing)
        val name = request.name
        require(name.length <= 8)
        val dedicated = variables.dedicated
        val header = ByteArray(11)
        header[0] = (if (name.isEmpty()) 0xEF else 0xE0 + name.length).toByte()
        name.forEachIndexed { index, char ->
            header[index + 1] = requireNotNull(ProgramCapacity.cassetteCharacterCode(char)).toByte()
        }
        if (name.length < 8) {
            var index = name.length + 1
            fun append(value: Int) {
                if (index < 10) header[index++] = value.toByte()
            }
            if (name.isNotEmpty()) append(7)
            if (dedicated != null) append(9)
            request.firstSlot?.let { first ->
                if (dedicated != null) append(0x5D)
                val id = if (first < 26) 'A' + first else 'Z'
                append(requireNotNull(ProgramCapacity.cassetteCharacterCode(id)))
                if (request.slotCount > 1) append(0x5D)
            }
            append(0xFF)
        }
        header[10] = (if (dedicated == null) 0x08 else 0xF8).toByte()
        val slots = variables.slots
        val body = ByteArray(3 + slots.size * 8 + if (dedicated == null) 0 else 32)
        body[0] = 2
        var offset = 1
        if (dedicated != null) {
            require(dedicated.length <= 30)
            body[offset] = dedicated.length.toByte()
            encodeText(dedicated, body, offset + 1)
            body[offset + dedicated.length + 1] = 0xFF.toByte()
            body[offset + 31] = 0xFF.toByte()
            offset += 32
        }
        for (slot in slots) {
            when (slot) {
                is CassetteVariable.Number -> encodeNumber(slot.value, body, offset)
                is CassetteVariable.Text -> {
                    require(slot.value.length in 1..7)
                    encodeText(slot.value, body, offset)
                    body[offset + 7] = (slot.value.length shl 4).toByte()
                }
            }
            offset += 8
        }
        body[offset] = 0xF0.toByte()
        return listOf(header, body)
    }

    fun decode(segments: List<List<Int>>): CassetteVariableFile {
        require(segments.size == 2) { "Expected two PB variable cassette segments" }
        val (header, body) = segments
        require(header.size == 11 && header[0] shr 4 == 0xE) { "Invalid PB variable cassette header" }
        val length = header[0] and 0xF
        require(length <= 8 || length == 0xF) { "Invalid cassette file name length" }
        val name = if (length == 0xF) "" else header.subList(1, 1 + length).joinToString("") {
            requireNotNull(ProgramCapacity.cassetteCharacter(it)) { "Invalid cassette file name" }
        }
        val withDedicated = header[10] == 0xF8
        require(withDedicated || header[10] == 8) { "Unsupported PB variable cassette header" }
        // Real PUT recordings end with F0, sometimes followed by a zero byte.
        val end = body.lastIndex - if (body.lastOrNull() == 0) 1 else 0
        require(end > 0 && body[0] == 2 && body[end] == 0xF0) {
            "Invalid PB variable cassette body"
        }
        val start = if (withDedicated) 33 else 1
        require(end >= start && (end - start) % 8 == 0) { "Incomplete PB variable slot" }
        val dedicated = if (withDedicated) {
            val count = body[1]
            require(count in 0..30) { "Invalid dedicated string length" }
            decodeText(body.subList(2, 2 + count))
        } else null
        val slots = (start until end step 8).map { offset ->
            val lengthByte = body[offset + 7]
            if (lengthByte >= 0x10) {
                val count = lengthByte shr 4
                require(count in 1..7 && lengthByte and 0xF == 0) { "Invalid PB string slot" }
                CassetteVariable.Text(decodeText(body.subList(offset, offset + count)))
            } else CassetteVariable.Number(decodeNumber(body.subList(offset, offset + 8)))
        }
        return CassetteVariableFile(name, CassetteVariables(dedicated, slots, name))
    }

    private fun encodeText(text: LcdText, bytes: ByteArray, offset: Int) {
        repeat(text.length) { index ->
            bytes[offset + index] = requireNotNull(ProgramCapacity.cassetteCharacterCode(text[index])) {
                "Unsupported PB cassette character"
            }.toByte()
        }
    }

    private fun decodeText(codes: List<Int>): LcdText {
        val escaped = codes.joinToString("") {
            requireNotNull(ProgramCapacity.cassetteCharacter(it)) { "Invalid PB cassette character" }
        }
        val decoded = PbTextCodec.decodeEscaped(escaped)
        require(decoded is PbTextDecoding.Value) { "Invalid cassette string" }
        return decoded.text
    }

    private val decimal = Regex("""([+-]?)([0-9]*)(?:\.([0-9]*))?(?:[Ee]([+-]?[0-9]+))?""")

    private fun encodeNumber(value: DecimalValue, bytes: ByteArray, offset: Int) {
        val parts = checkNotNull(decimal.matchEntire(value.text)).groupValues
        val digits = parts[2] + parts[3]
        val first = digits.indexOfFirst { it != '0' }
        if (first < 0) return
        val exponent = parts[2].length - first - 1 + (parts[4].toIntOrNull() ?: 0)
        require(exponent in -99..99) { "PB cassette exponent is out of range" }
        val bcdExponent = if (exponent < 0) exponent + 100 else exponent
        bytes[offset] = ((bcdExponent / 10 shl 4) or (bcdExponent % 10)).toByte()
        bytes[offset + 1] = ((if (parts[1] == "-") 5 else 0) + if (exponent >= 0) 1 else 0).toByte()
        val mantissa = ("0" + digits.drop(first).take(11)).padEnd(12, '0')
        for (index in 0..5) {
            bytes[offset + 7 - index] =
                ((mantissa[index * 2].digitToInt() shl 4) or mantissa[index * 2 + 1].digitToInt()).toByte()
        }
    }

    private fun decodeNumber(bytes: List<Int>): DecimalValue {
        // PB-110 also recorded zero as 00 01 00 00 00 00 00 00.
        if (bytes[1] in 0..1 && bytes.indices.all { it == 1 || bytes[it] == 0 }) return checkNotNull(DecimalValue.parse("0"))
        fun bcd(byte: Int): Int {
            val high = byte shr 4
            val low = byte and 0xF
            require(high < 10 && low < 10) { "Invalid PB cassette BCD digit" }
            return high * 10 + low
        }
        val sign = bytes[1]
        require(sign in setOf(0, 1, 5, 6)) { "Invalid PB cassette number sign" }
        val exponent = bcd(bytes[0]) - if (sign == 0 || sign == 5) 100 else 0
        val digits = bytes.subList(2, 8).asReversed().joinToString("") { bcd(it).toString().padStart(2, '0') }
        require(digits[0] == '0' && digits[1] != '0') { "Invalid PB cassette mantissa" }
        val prefix = if (sign >= 5) "-" else ""
        return checkNotNull(DecimalValue.parse("$prefix${digits[1]}.${digits.drop(2)}E$exponent"))
    }
}
