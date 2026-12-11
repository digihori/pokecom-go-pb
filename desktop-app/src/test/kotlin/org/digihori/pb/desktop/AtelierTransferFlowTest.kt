package org.digihori.pb.desktop

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.digihori.pb.session.ExecutionSession
import org.digihori.pb.session.PbConsole
import org.digihori.pb.session.ProgramBankFile
import kotlin.test.*

class AtelierTransferFlowTest {
    @Test fun externalSaveFeedsWavAndSerialRoundTrips() = runBlocking {
        val directory = Files.createTempDirectory("atelier-transfer-flow")
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = ExecutionSession(owner)
        try {
            val sample = "[P0]\n10 PRINT \"VERIFY-1\"\n20 END\n[P3]\n100 A=42\n110 END\n"
            val edited = sample.replace("VERIFY-1", "VERIFY-2")
            val source = Files.writeString(directory.resolve("sample.bas"), sample)
            val console = PbConsole(session)
            val workspace = SourceWorkspace(session, console = console)
            assertTrue(workspace.openLinked(source).accepted)

            val editorOutput = Files.writeString(directory.resolve("editor-save"), edited)
            Files.move(editorOutput, source, StandardCopyOption.REPLACE_EXISTING)
            workspace.syncLinked()
            assertEquals(SourceSync.Pending, workspace.state.value.sync)
            assertTrue(assertNotNull(workspace.syncLinked()).accepted)
            assertEquals(SourceSync.Current, workspace.state.value.sync)
            val bankSources = assertNotNull(workspace.sourceForTransfer())

            val wav = Files.write(directory.resolve("sample.wav"), PbWav.encode(bankSources, "sample.bas"))
            val analysis = PbWav.analyze(PbWav.read(wav), 0)
            val audioProgram = assertNotNull(analysis.program, analysis.issues.toString())
            assertTrue(workspace.loadCassettePrograms(wav, audioProgram).accepted)
            assertEquals("10 PRINT \"VERIFY-2\"\n20 END", console.programBanks()[0])
            assertEquals("100 A=42\n110 END", console.programBanks()[3])

            val wire = PbSerial.encode(assertNotNull(workspace.sourceForTransfer()))
            val receiveBuffer = ByteArrayOutputStream()
            wire.asList().chunked(37).forEach { receiveBuffer.write(it.toByteArray()) }
            val serialProgram = PbSerial.decode(receiveBuffer.toByteArray())
            assertEquals(audioProgram.banks, serialProgram.banks)
            assertTrue(workspace.loadCassettePrograms(null, serialProgram).accepted)
            assertEquals(audioProgram.banks.values.toList(), console.programBanks())
            val saved = Files.writeString(directory.resolve("received.bas"), ProgramBankFile.encode(serialProgram.banks))
            assertEquals(serialProgram.banks, ProgramBankFile.decode(Files.readString(saved)))
            assertEquals(edited, Files.readString(source))
        } finally {
            session.close()
            owner.cancel()
            directory.toFile().deleteRecursively()
        }
    }
}
