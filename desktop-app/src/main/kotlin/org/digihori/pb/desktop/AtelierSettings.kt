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
import org.digihori.pb.core.PbMemorySize
import org.digihori.pb.session.ExecutionSession
import org.digihori.pb.session.PbExecutionTiming
import org.digihori.pb.session.SessionCommand

internal class AtelierSettings(
    private val path: Path = Path.of(System.getProperty("user.home"), ".pokecom-pb-atelier", "settings.properties"),
) {
    enum class Update { Saved, AppliedOnly, Rejected }
    private val updates = Mutex()

    suspend fun applyPbSpeed(session: ExecutionSession, percent: Int): Update = updates.withLock {
        if (!session.submit(SessionCommand.SetPbSpeed(percent)).accepted) return@withLock Update.Rejected
        if (withContext(Dispatchers.IO) { savePbSpeed(percent) }) Update.Saved else Update.AppliedOnly
    }

    fun loadPbSpeed(): Int = try {
        Files.readString(path.resolveSibling("pb-speed")).trim().toIntOrNull()
            ?.takeIf { it in PbExecutionTiming.speedOptions } ?: PbExecutionTiming.NORMAL_PERCENT
    } catch (_: IOException) {
        PbExecutionTiming.NORMAL_PERCENT
    }

    fun savePbSpeed(percent: Int): Boolean {
        require(percent in PbExecutionTiming.speedOptions)
        return write(path.resolveSibling("pb-speed")) { Files.writeString(it, "$percent\n") }
    }

    fun loadFxSkin(): Boolean = try {
        Files.readString(path.resolveSibling("skin.properties")).trim() == "fx700p=true"
    } catch (_: IOException) {
        false
    }

    fun saveFxSkin(enabled: Boolean): Boolean =
        write(path.resolveSibling("skin.properties")) { Files.writeString(it, "fx700p=$enabled\n") }

    fun loadMemorySize(): PbMemorySize = try {
        val name = Files.readString(path.resolveSibling("memory.properties")).trim()
        PbMemorySize.entries.firstOrNull { it.name == name } ?: PbMemorySize.Standard
    } catch (_: IOException) {
        PbMemorySize.Standard
    }

    fun saveMemorySize(size: PbMemorySize): Boolean =
        write(path.resolveSibling("memory.properties")) { Files.writeString(it, size.name + "\n") }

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

    fun loadWindowBounds(inspector: Boolean = false): AtelierWindowBounds? = try {
        val properties = Properties()
        Files.newBufferedReader(path.resolveSibling(if (inspector) "debug-window.properties" else "window.properties")).use { properties.load(it) }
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

    fun saveWindowBounds(bounds: AtelierWindowBounds, inspector: Boolean = false): Boolean =
        write(path.resolveSibling(if (inspector) "debug-window.properties" else "window.properties")) {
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
