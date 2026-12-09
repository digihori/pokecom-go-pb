package org.digihori.pb.session

import kotlin.io.encoding.Base64

/** A single QR payload containing compressed UTF-8 source in the bank file format. */
object ProgramQrTransfer {
    private const val PREFIX = "PBPB1:"
    const val MAX_QR_BYTES = 2953
    private const val MAX_SOURCE_BYTES = 64 * 1024

    fun encode(source: String, compress: (ByteArray) -> ByteArray): String {
        val bytes = source.encodeToByteArray()
        require(bytes.size in 1..MAX_SOURCE_BYTES) { "転送するソースが大きすぎます。" }
        val payload = "$PREFIX${bytes.size}:${Base64.UrlSafe.encode(compress(bytes))}"
        require(payload.length <= MAX_QR_BYTES) { "圧縮してもQRコード1枚に収まりません。ファイルで転送してください。" }
        return payload
    }

    fun decode(payload: String, decompress: (ByteArray, Int) -> ByteArray): String {
        require(payload.startsWith(PREFIX) && payload.length <= MAX_QR_BYTES) {
            "Pokecom PBのプログラムQRを読み取ってください。"
        }
        val sizeEnd = payload.indexOf(':', PREFIX.length)
        val size = if (sizeEnd < 0) null else payload.substring(PREFIX.length, sizeEnd).toIntOrNull()
        require(size != null && size in 1..MAX_SOURCE_BYTES) { "QRデータのサイズが不正です。" }
        val compressed = Base64.UrlSafe.decode(payload.substring(sizeEnd + 1))
        require(compressed.isNotEmpty()) { "QRにソースがありません。" }
        val bytes = decompress(compressed, size)
        require(bytes.size == size) { "QRのソースを復元できません。" }
        return bytes.decodeToString(throwOnInvalidSequence = true)
    }
}
