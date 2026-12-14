package org.digihori.pb.desktop

import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.digihori.pb.core.*
import org.digihori.pb.session.*
import kotlin.test.*

class SourceWorkspaceTest {
    @Test fun linkedSourceUsesTheModeRestoredFromAtelierSettings() = runBlocking {
        val directory = Files.createTempDirectory("pb-workspace-mode")
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = ExecutionSession(owner)
        try {
            val path = directory.resolve("settings.properties")
            val settings = AtelierSettings(path)
            val source = "10 IF 1 THEN PRINT 7"
            val file = Files.writeString(directory.resolve("sample.bas"), source)
            val console = PbConsole(session, initialBasicMode = settings.loadBasicMode())
            val workspace = SourceWorkspace(session, console = console)
            assertTrue(workspace.openLinked(file).accepted)

            assertTrue(workspace.changeBasicMode(BasicMode.V1))
            assertTrue(settings.saveBasicMode(console.state.value.basicMode))
            assertEquals(source, console.programBanks().first())
            assertEquals("V1_THEN_TARGET_REQUIRED", console.state.value.compileFailure?.diagnostics?.single()?.code)

            val reopened = PbConsole(session, initialBasicMode = AtelierSettings(path).loadBasicMode())
            val reopenedWorkspace = SourceWorkspace(session, console = reopened)
            assertFalse(reopenedWorkspace.openLinked(file).accepted)
            assertEquals("V1_THEN_TARGET_REQUIRED", reopenedWorkspace.state.value.failedSource?.diagnostics?.single()?.code)
            assertTrue(reopenedWorkspace.changeBasicMode(BasicMode.V2))
            assertTrue(reopenedWorkspace.openLinked(file).accepted)
        } finally { session.close(); owner.cancel(); directory.toFile().deleteRecursively() }
    }

    @Test fun replacingAnEditedFileNeedsConfirmationAndClearAllDetachesTheFile() = runBlocking {
        val directory = Files.createTempDirectory("pb-load-confirmation")
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = ExecutionSession(owner)
        try {
            val first = Files.writeString(directory.resolve("first.bas"), "10 PRINT 1\n")
            val second = Files.writeString(directory.resolve("second.bas"), "20 PRINT 2\n")
            val console = PbConsole(session)
            val workspace = SourceWorkspace(session, console = console)
            assertTrue(workspace.openLinked(first).accepted)
            console.press("MODE")
            console.press("1")
            console.press("DA")
            console.replaceDraft("10 PRINT 8")
            assertTrue(workspace.openLinked(second).requiresDiscardConfirmation)
            assertEquals("10 PRINT 8", console.state.value.draft)
            assertTrue(workspace.openLinked(second, discardLocal = true).accepted)
            assertEquals("20 PRINT 2", console.programBanks()[0])
            assertEquals("10 PRINT 1\n", Files.readString(first))

            console.replaceDraft("CLEARA")
            console.press("EXE")
            workspace.reconcileProgramClear()
            assertNull(workspace.state.value.loadedPath)
            assertNull(workspace.state.value.sync)
            assertNull(workspace.syncLinked())
            assertTrue(console.programBanks().all(String::isBlank))
            assertTrue(workspace.loadPrograms(first).accepted)
        } finally { session.close(); owner.cancel(); directory.toFile().deleteRecursively() }
    }

    @Test fun linkedFileWaitsForPausedRunAndKeepsLastValidProgram() = runBlocking {
        val directory = Files.createTempDirectory("pb-linked")
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = ExecutionSession(owner)
        try {
            val path = directory.resolve("sample.bas")
            Files.writeString(path, "10 INPUT A\n20 END\n")
            val console = PbConsole(session)
            val workspace = SourceWorkspace(session, console = console)
            assertTrue(workspace.openLinked(path).accepted)
            console.replaceDraft("RUN")
            console.press("EXE")
            val run = withTimeout(5000) { session.state.first { it.input != null } }
            assertTrue(session.submit(SessionCommand.Pause, run.runId).accepted)
            Files.writeString(path, "10 PRINT 2\n20 END\n")
            workspace.syncLinked()
            workspace.syncLinked()
            assertEquals(SourceSync.Pending, workspace.state.value.sync)
            assertEquals("10 INPUT A\n20 END", console.programBanks()[0])

            assertTrue(assertNotNull(workspace.syncLinked(endRun = true)).accepted)
            assertEquals(SourceSync.Current, workspace.state.value.sync)
            assertEquals("10 PRINT 2\n20 END", console.programBanks()[0])

            Files.writeString(path, "10 INVALID\n")
            workspace.syncLinked()
            assertFalse(assertNotNull(workspace.syncLinked()).accepted)
            assertEquals(SourceSync.Error, workspace.state.value.sync)
            assertNotNull(workspace.state.value.failedSource)
            assertEquals("10 PRINT 2\n20 END", console.programBanks()[0])
            Files.writeString(path, "10 END\n")
            workspace.syncLinked()
            assertTrue(assertNotNull(workspace.syncLinked()).accepted)
            assertEquals("10 END", console.programBanks()[0])
            assertNull(workspace.state.value.failedSource)
        } finally { session.close(); owner.cancel(); directory.toFile().deleteRecursively() }
    }

    @Test fun linkedFileDetectsLocalDraftsAndSavesOnlyOnRequestWithoutClobberingDisk() = runBlocking {
        val directory = Files.createTempDirectory("pb-linked-conflict")
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = ExecutionSession(owner)
        try {
            val path = directory.resolve("sample.bas")
            Files.writeString(path, "10 END\n")
            val console = PbConsole(session)
            console.importSource("20 END")
            console.press("MODE")
            console.press("1")
            console.press("SHIFT")
            console.press("1")
            val workspace = SourceWorkspace(session, console = console)
            assertTrue(workspace.openLinked(path).accepted)
            assertEquals("20 END", console.programBanks()[0])
            assertEquals("10 END", console.programBanks()[1])
            console.replaceDraft("10 PRINT 3")
            workspace.syncLinked()
            assertEquals(SourceSync.LocalChanges, workspace.state.value.sync)
            assertFalse(workspace.saveLinked().accepted)
            console.press("EXE")
            assertEquals("10 END\n", Files.readString(path))
            assertTrue(workspace.saveLinked().accepted)
            assertEquals("10 PRINT 3\n", Files.readString(path))

            console.replaceDraft("10 PRINT 4")
            console.press("EXE")
            Files.writeString(path, "10 PRINT 5\n")
            workspace.syncLinked()
            assertEquals(SourceSync.Conflict, workspace.state.value.sync)
            assertFalse(workspace.saveLinked().accepted)
            assertEquals("10 PRINT 5\n", Files.readString(path))
            assertEquals("10 PRINT 4", console.programBanks()[1])
            assertTrue(assertNotNull(workspace.syncLinked(discardLocal = true)).accepted)
            assertEquals("10 PRINT 5", console.programBanks()[1])
            assertEquals("20 END", console.programBanks()[0])
        } finally { session.close(); owner.cancel(); directory.toFile().deleteRecursively() }
    }

    @Test fun reloadKeepsRunningSourceFrozenAndSaveCannotOverwriteExternalEdits() = runBlocking {
        val directory = Files.createTempDirectory("pb-workspace")
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = ExecutionSession(owner, outputIntervalMillis = 1)
        try {
            val path = directory.resolve("program.bas")
            val original = "10 A=0.1+0.2\r\n20 INPUTB\r\n30 C=(A+B)*2:PRINTC\r\n40 END\r\n"
            Files.writeString(path, original)
            val workspace = SourceWorkspace(session)
            assertTrue(workspace.open(path).accepted)
            val old = session.state.value.source!!
            session.submit(SessionCommand.SetInstructionDelay(1)); session.submit(SessionCommand.Start)
            val waiting = withTimeout(5000) { session.state.first { it.input != null } }
            Files.writeString(path, original.replace("0.1", "0.4"))
            assertFalse(workspace.reload().accepted)
            assertEquals(old, session.state.value.source)
            session.submit(SessionCommand.SupplyInput(waiting.input!!.id, DecimalValue.parse("2")!!))
            val end = withTimeout(5000) { session.state.first { it.status == SessionStatus.COMPLETED } }
            assertEquals("4.6", end.variables[VariableId("C")]?.text)
            assertFalse(workspace.saveCopy(path).accepted)
            val copy = directory.resolve("copy.bas"); assertTrue(workspace.saveCopy(copy).accepted)
            assertEquals(original, Files.readString(copy))
            assertTrue(workspace.reload().accepted)
            assertNotEquals(old.revision, session.state.value.source!!.revision)
            assertEquals(original, old.text)
            Files.writeString(path, "10 ERASE1\n")
            val current = session.state.value.source
            assertFalse(workspace.reload().accepted)
            assertEquals(current, session.state.value.source)
            assertNotNull(workspace.state.value.failedSource)
            assertTrue(workspace.state.value.failedSource!!.diagnostics.isNotEmpty())
            Files.writeString(path, "10 END\n"); assertTrue(workspace.reload().accepted)
            assertNull(workspace.state.value.failedSource)
        } finally { session.close(); owner.cancel(); directory.toFile().deleteRecursively() }
    }
    @Test fun mixedLegacyLineEndingsRetainOriginalOffsetsAndRejectedCandidateIdentity() = runBlocking {
        val directory = Files.createTempDirectory("pb-legacy-lines")
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = ExecutionSession(owner)
        try {
            val workspace = SourceWorkspace(session)
            val accepted = directory.resolve("accepted.bas")
            val original = "\uFEFF10 A=1\r20 B=A+1\r\n30 END\n"
            Files.writeString(accepted, original)
            assertTrue(workspace.open(accepted).accepted)
            val snapshot = session.state.value
            assertEquals(listOf("A=1", "B=A+1", "END"),
                snapshot.instructions.entries().map { snapshot.source!!.slice(it.span) })
            val copy = directory.resolve("copy.bas")
            assertTrue(workspace.saveCopy(copy).accepted)
            assertEquals(original, Files.readString(copy))

            val rejected = directory.resolve("candidate.bas")
            Files.writeString(rejected, "10 A=1\r20 ERASE1\r")
            assertFalse(workspace.open(rejected).accepted)
            val failed = assertNotNull(workspace.state.value.failedSource)
            assertEquals(rejected.toRealPath(), failed.path)
            assertNotEquals(snapshot.source?.revision, failed.document.revision)
            assertTrue(diagnosticLabel(failed.document, failed.diagnostics.single()).startsWith("2:4 "))
            assertEquals(snapshot.source, session.state.value.source)
        } finally { session.close(); owner.cancel(); directory.toFile().deleteRecursively() }
    }
    @Test fun programFilesRoundTripAllBanksWithoutRunning() = runBlocking {
        val directory = Files.createTempDirectory("pb-program-banks")
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = ExecutionSession(owner)
        try {
            var persisted = emptyList<String>()
            val console = PbConsole(session) { persisted = it; true }
            val workspace = SourceWorkspace(session, console = console)
            console.press("MODE")
            console.press("1")
            console.replaceDraft("10 PRINT \"PB\"")
            console.press("EXE")
            console.press("SHIFT")
            console.press("1")
            console.importSource("10 PRINT \"PB\"")
            console.press("SHIFT")
            console.press("9")
            console.importSource("20 PRINT \"${PbSymbol.HEART.escape}\"")
            val before = console.programBanks()
            val all = directory.resolve("all.bas")
            assertTrue(workspace.savePrograms(all).accepted)
            assertEquals((0..9).map { "[P$it]" }, Files.readAllLines(all).filter { it.startsWith("[P") })

            console.replaceDraft("NEW ALL")
            console.press("EXE")
            assertEquals(List(10) { "" }, console.programBanks())
            assertTrue(workspace.loadPrograms(all).accepted)
            assertEquals(before, console.programBanks())
            assertEquals(before, persisted)
            assertEquals(SessionStatus.EMPTY, session.state.value.status)
            console.press("MODE")
            console.press("0")
            console.press("SHIFT")
            console.press("1")
            assertEquals("pb:P1", session.state.value.source?.id?.value)
        } finally { session.close(); owner.cancel(); directory.toFile().deleteRecursively() }
    }

    @Test fun bankLoadClearsOmittedBanksAndRejectsMalformedFilesBeforeChangingMemory() = runBlocking {
        val directory = Files.createTempDirectory("pb-bank-load")
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = ExecutionSession(owner)
        try {
            var persisted = emptyList<String>()
            val console = PbConsole(session) { persisted = it; true }
            val workspace = SourceWorkspace(session, console = console)
            val path = directory.resolve("program.bas")
            Files.writeString(path, "\uFEFF10 PRINT 7\r\n")
            assertTrue(workspace.loadPrograms(path).accepted)
            assertEquals("10 PRINT 7", console.programBanks()[0])
            console.importSource("10 INVALID")
            console.replaceDraft("RUN")
            console.press("EXE")
            assertNotNull(console.state.value.compileFailure)
            Files.writeString(path, "[P4]\r20 END\r[P5]\r")
            assertTrue(workspace.loadPrograms(path).requiresDiscardConfirmation)
            assertEquals("10 INVALID", console.programBanks()[0])
            assertTrue(workspace.loadPrograms(path, discardLocal = true).accepted)
            assertNull(console.state.value.compileFailure)
            assertEquals(session.state.value.runId, workspace.state.value.bankLoadRunId)
            val before = console.programBanks()
            assertEquals(List(10) { if (it == 4) "20 END" else "" }, before)
            assertEquals(before, persisted)
            Files.writeString(path, "[P2]\n20 END\n[P4]\nBAD\n")
            assertFalse(workspace.loadPrograms(path).accepted)
            assertEquals(before, console.programBanks())
            assertEquals(before, persisted)
        } finally { session.close(); owner.cancel(); directory.toFile().deleteRecursively() }
    }
    @Test fun loadSkipsCommentAndBlankLinesWithoutChangingProgramLines() = runBlocking {
        val directory = Files.createTempDirectory("pb-file-comments")
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = ExecutionSession(owner)
        try {
            val console = PbConsole(session)
            val workspace = SourceWorkspace(session, console = console)
            val path = directory.resolve("comments.bas")
            Files.writeString(path, "\uFEFF  # header\r\n\r\n[P2]\r' comment\r10 PRINT \"#'\"\r\n" +
                "  \"comment\n20 END\n\t# between banks\n[P3]\n\t\n10 A=1\n")
            assertTrue(workspace.loadPrograms(path).accepted)
            val before = console.programBanks()
            assertEquals("10 PRINT \"#'\"\n20 END", before[2])
            assertEquals("10 A=1", before[3])
            Files.writeString(path, "# only a comment\n  \"another comment\n\n")
            assertFalse(workspace.loadPrograms(path).accepted)
            assertEquals(before, console.programBanks())
        } finally { session.close(); owner.cancel(); directory.toFile().deleteRecursively() }
    }
}
