package org.digihori.pb.desktop

import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Properties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.digihori.pb.session.ExecutionSession
import org.digihori.pb.session.InstructionTiming
import org.digihori.pb.session.SessionCommand

internal class AtelierSettings(
    private val path: Path = Path.of(System.getProperty("user.home"), ".pokecom-pb-atelier", "settings.properties"),
) {
    enum class Update { Saved, AppliedOnly, Rejected }
    private val updates = Mutex()

    suspend fun applyInstructionDelay(session: ExecutionSession, millis: Long): Update = updates.withLock {
        if (!session.submit(SessionCommand.SetInstructionDelay(millis)).accepted) return@withLock Update.Rejected
        if (withContext(Dispatchers.IO) { saveInstructionDelay(millis) }) Update.Saved else Update.AppliedOnly
    }

    fun loadInstructionDelay(): Long = try {
        val properties = Properties()
        Files.newBufferedReader(path).use { properties.load(it) }
        properties.getProperty("instructionDelayMillis")?.toLongOrNull()
            ?.takeIf { it in InstructionTiming.allowedMillis } ?: InstructionTiming.DEFAULT_MILLIS
    } catch (_: IOException) {
        InstructionTiming.DEFAULT_MILLIS
    } catch (_: IllegalArgumentException) {
        InstructionTiming.DEFAULT_MILLIS
    }

    fun saveInstructionDelay(millis: Long): Boolean {
        require(millis in InstructionTiming.allowedMillis)
        return write(path) { Files.writeString(it, "instructionDelayMillis=$millis\n") }
    }

    fun loadFxSkin(): Boolean = try {
        Files.readString(path.resolveSibling("skin.properties")).trim() == "fx700p=true"
    } catch (_: IOException) {
        false
    }

    fun saveFxSkin(enabled: Boolean): Boolean =
        write(path.resolveSibling("skin.properties")) { Files.writeString(it, "fx700p=$enabled\n") }

    fun loadProgramAreas(): List<String> = try {
        val properties = Properties()
        Files.newBufferedReader(path.resolveSibling("programs.properties")).use { properties.load(it) }
        List(10) { properties.getProperty("P$it", "") }
    } catch (_: IOException) {
        emptyList()
    } catch (_: IllegalArgumentException) {
        emptyList()
    }

    fun saveProgramAreas(areas: List<String>): Boolean {
        val properties = Properties()
        areas.forEachIndexed { index, source -> properties.setProperty("P$index", source) }
        return write(path.resolveSibling("programs.properties")) { temporary ->
            Files.newBufferedWriter(temporary).use { properties.store(it, null) }
        }
    }

    fun loadWindowBounds(): AtelierWindowBounds? = try {
        val properties = Properties()
        Files.newBufferedReader(path.resolveSibling("window.properties")).use { properties.load(it) }
        val values = listOf("x", "y", "width", "height").map { properties.getProperty(it)?.toIntOrNull() }
        val (x, y, width, height) = values
        if (x != null && y != null && width != null && width > 0 && height != null && height > 0) {
            AtelierWindowBounds(x, y, width, height)
        } else null
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    fun saveWindowBounds(bounds: AtelierWindowBounds): Boolean =
        write(path.resolveSibling("window.properties")) {
            Files.writeString(it, "x=${bounds.x}\ny=${bounds.y}\nwidth=${bounds.width}\nheight=${bounds.height}\n")
        }

    private fun write(path: Path, content: (Path) -> Unit): Boolean = try {
        val parent = path.toAbsolutePath().parent
        Files.createDirectories(parent)
        val temporary = Files.createTempFile(parent, ".settings-", ".tmp")
        try {
            content(temporary)
            try {
                Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally { Files.deleteIfExists(temporary) }
        true
    } catch (_: IOException) {
        false
    }
}
