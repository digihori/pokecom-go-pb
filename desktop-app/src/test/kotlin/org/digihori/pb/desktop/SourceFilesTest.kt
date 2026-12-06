package org.digihori.pb.desktop

import java.nio.file.Files
import org.digihori.pb.core.*
import kotlin.test.*

class SourceFilesTest {
    @Test fun utf8BomCrlfEscapesAndSpacesRoundTripWithoutReformatting() {
        val directory = Files.createTempDirectory("PB 日本語 file ")
        try {
            val original = directory.resolve("元の ソース.bas")
            val content = "\uFEFF20 PRINT\"<>:\\NE\"\r\n10 A=0.1+0.2\r\n"
            Files.writeString(original, content)
            val io = SourceFiles(); val read = io.read(original)
            assertEquals(content, read.text)
            val doc = SourceDocument(SourceId("file"), SourceRevision(1), read.text)
            val copy = directory.resolve("保存.bas")
            io.saveCopy(doc, copy, read)
            assertContentEquals(Files.readAllBytes(original), Files.readAllBytes(copy))
            Files.writeString(original, "10 END\n")
            assertFailsWith<SourceFileFailure> { io.saveCopy(doc, original, read) }
            assertEquals("10 END\n", Files.readString(original))
            assertFailsWith<SourceFileFailure> { io.saveCopy(doc, copy, read) }
            assertEquals(listOf("保存.bas", "元の ソース.bas").sorted(), Files.list(directory).use { it.map { p -> p.fileName.toString() }.toList().sorted() })
        } finally { directory.toFile().deleteRecursively() }
    }
    @Test fun malformedOrOverlargeFilesDoNotGetSilentlyDecoded() {
        val directory = Files.createTempDirectory("pb-source-errors")
        try {
            val malformed = directory.resolve("bad.bas"); Files.write(malformed, byteArrayOf(0xC3.toByte(), 0x28))
            assertFailsWith<SourceFileFailure> { SourceFiles().read(malformed) }
            val large = directory.resolve("large.bas"); Files.write(large, ByteArray(SourceFiles.MAX_BYTES + 1))
            assertFailsWith<SourceFileFailure> { SourceFiles().read(large) }
        } finally { directory.toFile().deleteRecursively() }
    }
    @Test fun explicitWindows31JDecodesStrictlyAndCopiesOriginalBytes() {
        val directory = Files.createTempDirectory("pb-legacy-encoding")
        try {
            val path = directory.resolve("source.bas")
            val original = "10 PRINT \"日本語\"\r"
            val bytes = original.toByteArray(SourceEncoding.Windows31J.charset)
            Files.write(path, bytes)
            val files = SourceFiles()
            assertFailsWith<SourceFileFailure> { files.read(path) }
            val read = files.read(path, SourceEncoding.Windows31J)
            assertEquals(original, read.text)
            val source = SourceDocument(SourceId("legacy"), SourceRevision(1), read.text)
            val copy = directory.resolve("copy.bas")
            files.saveCopy(source, copy, read)
            assertContentEquals(bytes, Files.readAllBytes(copy))
            Files.write(path, byteArrayOf(0x82.toByte()))
            assertFailsWith<SourceFileFailure> { files.read(path, SourceEncoding.Windows31J) }
        } finally { directory.toFile().deleteRecursively() }
    }
    @Test fun overwriteRequiresConfirmationForTheSameDestinationBytesAndSource() {
        val directory = Files.createTempDirectory("pb-save-confirmation")
        try {
            val destination = directory.resolve("existing.bas")
            val doc = SourceDocument(SourceId("file"), SourceRevision(1), "10 END")
            val files = SourceFiles()
            Files.writeString(destination, "original")
            val first = assertFailsWith<SourceOverwriteRequired> {
                files.saveCopy(doc, destination, null)
            }.confirmation
            assertEquals("original", Files.readString(destination))
            Files.writeString(destination, "changed")
            assertFailsWith<SourceFileFailure> { files.saveCopy(doc, destination, null, first) }
            assertEquals("changed", Files.readString(destination))
            val latest = assertFailsWith<SourceOverwriteRequired> {
                files.saveCopy(doc, destination, null)
            }.confirmation
            assertFailsWith<SourceFileFailure> {
                files.saveCopy(doc.copy(revision = SourceRevision(2)), destination, null, latest)
            }
            files.saveCopy(doc, destination, null, latest)
            assertEquals(doc.text, Files.readString(destination))
        } finally { directory.toFile().deleteRecursively() }
    }
}
