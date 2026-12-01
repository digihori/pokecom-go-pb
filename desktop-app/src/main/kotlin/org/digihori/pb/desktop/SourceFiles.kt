package org.digihori.pb.desktop

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.*
import java.security.MessageDigest
import org.digihori.pb.core.*

class SourceFileFailure(message: String) : IOException(message)
data class SourceFileRead(val path: Path, val text: String, val fingerprint: String)

/** UTF-8 text is retained exactly, including BOM and line endings. Only the compiler interprets it. */
class SourceFiles {
    companion object { const val MAX_BYTES = 1_048_576 }
    private fun bytes(path: Path): ByteArray = Files.newInputStream(path).use {
        val bytes = it.readNBytes(MAX_BYTES + 1)
        if (bytes.size > MAX_BYTES) throw SourceFileFailure("ソースファイルが現在の読込上限を超えています。")
        bytes
    }
    private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    fun read(path: Path): SourceFileRead {
        val resolved = path.toRealPath()
        val bytes = bytes(resolved)
        val decoder = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        val text = try { decoder.decode(ByteBuffer.wrap(bytes)).toString() }
        catch (_: java.nio.charset.CharacterCodingException) { throw SourceFileFailure("UTF-8として読み込めません。ファイルの文字コードを確認してください。") }
        return SourceFileRead(resolved, text, digest(bytes))
    }
    fun saveCopy(document: SourceDocument, path: Path, opened: SourceFileRead?, overwriteConfirmed: Boolean = false) {
        val destination = if (Files.exists(path)) path.toRealPath() else path.toAbsolutePath().normalize()
        val existing = Files.exists(destination)
        if (existing && opened?.path != destination && !overwriteConfirmed) throw SourceFileFailure("同名のファイルが存在します。別の名前を選んでください。")
        fun checkExternalChange() {
            if (opened?.path == destination) {
                if (!Files.exists(destination) || digest(bytes(destination)) != opened.fingerprint) {
                    throw SourceFileFailure("元のファイルは外部で変更されています。再読込するか、別名で保存してください。")
                }
            }
        }
        checkExternalChange()
        val data = document.text.toByteArray(StandardCharsets.UTF_8)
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
    }
}
