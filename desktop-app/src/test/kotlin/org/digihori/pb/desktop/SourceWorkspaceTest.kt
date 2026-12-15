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

    @Test fun atelierOpenAndSaveUseTheConfirmedBankScope() = runBlocking {
        val directory = Files.createTempDirectory("pb-atelier-file-scope")
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = ExecutionSession(owner)
        try {
            val console = PbConsole(session)
            val workspace = SourceWorkspace(session, console = console)
            console.importSource("10 END")
            val original = console.programBanks()
            val single = Files.writeString(directory.resolve("single.bas"), "20 PRINT 2")
            val singleLoad = workspace.prepareProgramLoad(single, 2)
            assertEquals(2, singleLoad.targetBank)
            assertEquals(original, console.programBanks())
            assertTrue(workspace.loadPreparedPrograms(singleLoad).accepted)
            val updated = original.toMutableList().apply { this[2] = "20 PRINT 2" }
            assertEquals(updated, console.programBanks())

            for (model in PbCassetteModel.entries) {
                for (bank in listOf(2, null)) {
                    val source = assertNotNull(workspace.cassetteSource(bank))
                    val segments = PbCassette.encode(source, "TEST", wav = true, allBanks = bank == null, model = model)
                    val wave = PbWav.read(org.digihori.pb.session.PbWav.encodeSegments(segments))
                    val program = assertNotNull(prepareOpenedCassetteWave(wave, model).analysis?.program)
                    if (bank == null) {
                        assertEquals("SAVE A", program.format)
                        assertEquals(updated, (0..9).map { program.banks[it].orEmpty() })
                    } else {
                        assertEquals("SAVE", program.format)
                        assertEquals(mapOf(0 to updated[bank]), program.banks)
                    }
                }
            }

            val singleSave = directory.resolve("P2.bas")
            assertTrue(workspace.savePrograms(singleSave, bank = 2).accepted)
            assertEquals("20 PRINT 2\n", Files.readString(singleSave))
            val allSave = directory.resolve("all.bas")
            assertTrue(workspace.savePrograms(allSave).accepted)
            assertEquals(updated, ProgramBankFile.decode(Files.readString(allSave)).values.toList())

            val emptySave = directory.resolve("empty.bas")
            assertTrue(workspace.savePrograms(emptySave, bank = 9).accepted)
            val emptyLoad = workspace.prepareProgramLoad(emptySave, 2)
            assertEquals(2, emptyLoad.targetBank)
            assertTrue(workspace.loadPreparedPrograms(emptyLoad).accepted)
            assertEquals(original, console.programBanks())

            val headed = Files.writeString(directory.resolve("headed.bas"), "[P3]\n30 END\n")
            val allLoad = workspace.prepareProgramLoad(headed, 2)
            assertNull(allLoad.targetBank)
            assertEquals(original, console.programBanks())
            assertTrue(workspace.loadPreparedPrograms(allLoad).accepted)
            assertEquals(List(10) { if (it == 3) "30 END" else "" }, console.programBanks())
            assertFalse(workspace.loadPreparedPrograms(allLoad).accepted)
        } finally { session.close(); owner.cancel(); directory.toFile().deleteRecursively() }
    }

    @Test fun openingAndClosingOnlyPromptForUnsavedChangesToAnOpenFile() = runBlocking {
        val directory = Files.createTempDirectory("pb-open-close-file")
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = ExecutionSession(owner)
        try {
            val first = Files.writeString(directory.resolve("first.bas"), "[P3]\n30 END\n")
            val second = Files.writeString(directory.resolve("second.bas"), "[P5]\n50 END\n")
            val console = PbConsole(session)
            val workspace = SourceWorkspace(session, console = console)
            console.importSource("10 END")
            val initialLoad = workspace.prepareProgramLoad(first, 0)
            assertFalse(workspace.needsProgramLoadConfirmation(initialLoad))
            assertTrue(workspace.loadPreparedPrograms(initialLoad).accepted)
            assertFalse(workspace.needsProgramLoadConfirmation(workspace.prepareProgramLoad(second, 0)))

            console.importSource("20 END")
            val edited = console.programBanks()
            assertTrue(workspace.needsProgramLoadConfirmation(workspace.prepareProgramLoad(second, 0)))
            assertTrue(workspace.closeProgramFile().requiresDiscardConfirmation)
            assertEquals(first.toRealPath(), workspace.state.value.programSavePath)

            assertTrue(workspace.overwritePrograms(workspace.prepareProgramSave(0)).accepted)
            assertFalse(workspace.needsProgramLoadConfirmation(workspace.prepareProgramLoad(second, 0)))
            assertTrue(workspace.closeProgramFile().accepted)
            assertNull(workspace.state.value.programSavePath)
            assertEquals(edited, console.programBanks())
            assertFalse(workspace.needsProgramLoadConfirmation(workspace.prepareProgramLoad(second, 0)))
        } finally { session.close(); owner.cancel(); directory.toFile().deleteRecursively() }
    }

    @Test fun overwritingAnOpenFileUsesItsFormatAndTheSelectedBank() = runBlocking {
        val directory = Files.createTempDirectory("pb-overwrite-open-file")
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = ExecutionSession(owner)
        try {
            val console = PbConsole(session)
            val workspace = SourceWorkspace(session, console = console)
            val source = Files.writeString(directory.resolve("single.bas"), "10 END")
            assertTrue(workspace.loadPreparedPrograms(workspace.prepareProgramLoad(source, 3)).accepted)
            assertEquals(source.toRealPath(), workspace.state.value.programSavePath)
            assertFalse(workspace.prepareProgramSave(3).needsConfirmation)

            val emptyBank = workspace.prepareProgramSave(5)
            assertTrue(emptyBank.needsConfirmation)
            assertEquals("", emptyBank.text)
            assertEquals("10 END", Files.readString(source))
            val before = console.programBanks()
            assertNotNull(console.replaceProgramBanks(mapOf(5 to "20 END"), before))
            assertFalse(workspace.overwritePrograms(emptyBank).accepted)
            val otherBank = workspace.prepareProgramSave(5)
            assertTrue(otherBank.needsConfirmation)
            assertTrue(workspace.overwritePrograms(otherBank).accepted)
            assertEquals("20 END\n", Files.readString(source))

            assertTrue(workspace.overwritePrograms(workspace.prepareProgramSave(8)).accepted)
            assertEquals("", Files.readString(source))
            Files.writeString(source, "90 END")
            assertFalse(workspace.overwritePrograms(workspace.prepareProgramSave(3)).accepted)
            assertEquals("90 END", Files.readString(source))

            val headed = Files.writeString(directory.resolve("all.bas"), "[P3]\n30 END\n")
            assertTrue(workspace.loadPreparedPrograms(workspace.prepareProgramLoad(headed, 5)).accepted)
            val allBanks = workspace.prepareProgramSave(5)
            assertNull(allBanks.bank)
            assertFalse(allBanks.needsConfirmation)
            assertTrue(workspace.overwritePrograms(allBanks).accepted)
            val savedBanks = ProgramBankFile.decode(Files.readString(headed))
            assertEquals((0..9).toSet(), savedBanks.keys)
            assertEquals("30 END", savedBanks[3])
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
