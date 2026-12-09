package org.digihori.pb.session

import java.io.ByteArrayOutputStream
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream

object ProgramQrCompression {
    fun compress(bytes: ByteArray): ByteArray {
        val output = ByteArrayOutputStream()
        DeflaterOutputStream(output).use { it.write(bytes) }
        return output.toByteArray()
    }

    fun decompress(bytes: ByteArray, expectedSize: Int): ByteArray =
        InflaterInputStream(bytes.inputStream()).use { input ->
            val output = ByteArray(expectedSize)
            var offset = 0
            while (offset < output.size) {
                val read = input.read(output, offset, output.size - offset)
                require(read > 0) { "QRのソースを復元できません。" }
                offset += read
            }
            require(input.read() == -1) { "QRのソースサイズが一致しません。" }
            output
        }
}
