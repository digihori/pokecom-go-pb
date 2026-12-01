package org.digihori.pb.desktop

import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.digihori.pb.core.*
import org.digihori.pb.session.*
import kotlin.test.*

class SourceWorkspaceTest {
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
            assertFalse(workspace.saveCopy(path, true).accepted)
            val copy = directory.resolve("copy.bas"); assertTrue(workspace.saveCopy(copy).accepted)
            assertEquals(original, Files.readString(copy))
            assertTrue(workspace.reload().accepted)
            assertNotEquals(old.revision, session.state.value.source!!.revision)
            assertEquals(original, old.text)
            Files.writeString(path, "10 DATA1\n")
            val current = session.state.value.source
            assertFalse(workspace.reload().accepted)
            assertEquals(current, session.state.value.source)
            assertNotNull(workspace.state.value.failedSource)
            assertTrue(workspace.state.value.failedSource!!.diagnostics.isNotEmpty())
            Files.writeString(path, "10 END\n"); assertTrue(workspace.reload().accepted)
            assertNull(workspace.state.value.failedSource)
        } finally { session.close(); owner.cancel(); directory.toFile().deleteRecursively() }
    }
}
