package org.digihori.pb.desktop

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.*
import java.security.MessageDigest
import org.digihori.pb.core.*

open class SourceFileFailure(message: String) : IOException(message)
data class SourceOverwrite(val destination: Path, internal val fingerprint: String, internal val source: SourceDocument)
class SourceOverwriteRequired(val confirmation: SourceOverwrite) :
    SourceFileFailure("保存先に同名のファイルがあります。")
enum class SourceEncoding(val label: String, val charset: Charset) {
    Utf8("UTF-8", StandardCharsets.UTF_8),
    Windows31J("Windows-31J", Charset.forName("windows-31j")),
}

class SourceFileRead(
    val path: Path, val text: String, val fingerprint: String, val encoding: SourceEncoding,
    private val originalBytes: ByteArray,
) {
    internal fun bytesForCopy() = originalBytes.copyOf()
}

/** Source text and original bytes are retained; only the compiler interprets the text. */
class SourceFiles {
    companion object { const val MAX_BYTES = 1_048_576 }
    private fun bytes(path: Path): ByteArray = Files.newInputStream(path).use {
        val bytes = it.readNBytes(MAX_BYTES + 1)
        if (bytes.size > MAX_BYTES) throw SourceFileFailure("ソースファイルが現在の読込上限を超えています。")
        bytes
    }
    private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    fun read(path: Path, encoding: SourceEncoding = SourceEncoding.Utf8): SourceFileRead {
        val resolved = path.toRealPath()
        val bytes = bytes(resolved)
        val decoder = encoding.charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        val text = try { decoder.decode(ByteBuffer.wrap(bytes)).toString() }
        catch (_: java.nio.charset.CharacterCodingException) { throw SourceFileFailure("${encoding.label}として読み込めません。ファイルの文字コードを確認してください。") }
        return SourceFileRead(resolved, text, digest(bytes), encoding, bytes)
    }
    fun saveCopy(
        document: SourceDocument,
        path: Path,
        opened: SourceFileRead?,
        overwrite: SourceOverwrite? = null,
    ): SourceFileRead {
        val destination = if (Files.exists(path)) path.toRealPath() else path.toAbsolutePath().normalize()
        val existing = Files.exists(destination)
        if (overwrite != null && (overwrite.destination != destination || overwrite.source != document)) {
            throw SourceFileFailure("確認後に実行対象か保存先が変わりました。もう一度保存先を選んでください。")
        }
        if (existing && opened?.path != destination && overwrite == null)
            throw SourceOverwriteRequired(SourceOverwrite(destination, digest(bytes(destination)), document))
        fun checkExternalChange() {
            if (overwrite != null && (!Files.exists(destination) || digest(bytes(destination)) != overwrite.fingerprint)) {
                throw SourceFileFailure("確認後に保存先の内容が変わりました。もう一度保存先を選んでください。")
            }
            if (opened?.path == destination) {
                if (!Files.exists(destination) || digest(bytes(destination)) != opened.fingerprint) {
                    throw SourceFileFailure("元のファイルは外部で変更されています。再読込するか、別名で保存してください。")
                }
            }
        }
        checkExternalChange()
        val encoding = opened?.encoding?.takeIf { opened.path == destination || opened.text == document.text } ?: SourceEncoding.Utf8
        val data = opened?.takeIf { it.text == document.text }?.bytesForCopy() ?: try {
            val encoded = encoding.charset.newEncoder().encode(java.nio.CharBuffer.wrap(document.text))
            ByteArray(encoded.remaining()).also { encoded.get(it) }
        } catch (_: java.nio.charset.CharacterCodingException) {
            throw SourceFileFailure("${encoding.label}で保存できない文字が含まれています。")
        }
        if (data.size > MAX_BYTES) throw SourceFileFailure("ソースが現在の保存上限を超えています。")
        val parent = destination.parent ?: throw SourceFileFailure("保存先フォルダが見つかりません。")
        val temporary = Files.createTempFile(parent, ".pb-source-", ".tmp")
        try {
            Files.write(temporary, data)
            if (existing && Files.getFileStore(destination).supportsFileAttributeView("posix")) {
                Files.setPosixFilePermissions(temporary, Files.getPosixFilePermissions(destination))
            }
            checkExternalChange()
            val replace = if (existing) arrayOf(StandardCopyOption.REPLACE_EXISTING) else emptyArray()
            if (!existing) {
                // A non-replacing move refuses a destination created since the initial check.
                Files.move(temporary, destination)
            } else {
                try { Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, *replace) }
                catch (_: AtomicMoveNotSupportedException) { Files.move(temporary, destination, *replace) }
            }
        } finally { Files.deleteIfExists(temporary) }
        return SourceFileRead(destination, document.text, digest(data), encoding, data)
    }
}
