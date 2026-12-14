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
import org.digihori.pb.core.BasicMode
import org.digihori.pb.core.PbCassetteModel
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

    fun loadBasicMode(): BasicMode = try {
        BasicMode.fromPreference(Files.readString(path.resolveSibling("basic-mode")).trim())
    } catch (_: IOException) {
        BasicMode.Extended
    }

    fun saveBasicMode(mode: BasicMode): Boolean =
        write(path.resolveSibling("basic-mode")) { Files.writeString(it, mode.preferenceValue + "\n") }

    fun loadMemorySize(): PbMemorySize = try {
        val name = Files.readString(path.resolveSibling("memory.properties")).trim()
        PbMemorySize.entries.firstOrNull { it.name == name } ?: PbMemorySize.Standard
    } catch (_: IOException) {
        PbMemorySize.Standard
    }

    fun saveMemorySize(size: PbMemorySize): Boolean =
        write(path.resolveSibling("memory.properties")) { Files.writeString(it, size.name + "\n") }

    fun loadCassetteModel(): PbCassetteModel = readChoice("cassette-model", PbCassetteModel.PB100)

    fun saveCassetteModel(model: PbCassetteModel): Boolean =
        write(path.resolveSibling("cassette-model")) { Files.writeString(it, model.name + "\n") }

    fun loadCassetteMode(): DesktopCassetteMode = readChoice("cassette-mode", DesktopCassetteMode.Wav)

    fun saveCassetteMode(mode: DesktopCassetteMode): Boolean =
        write(path.resolveSibling("cassette-mode")) { Files.writeString(it, mode.name + "\n") }

    fun loadMode(): AtelierMode = readChoice("display-mode", AtelierMode.Compact)

    fun saveMode(mode: AtelierMode): Boolean =
        write(path.resolveSibling("display-mode")) { Files.writeString(it, mode.name + "\n") }

    fun loadDebugVisible(): Boolean = try {
        Files.readString(path.resolveSibling("debug-visible")).trim() == "true"
    } catch (_: IOException) {
        false
    }

    fun saveDebugVisible(visible: Boolean): Boolean =
        write(path.resolveSibling("debug-visible")) { Files.writeString(it, "$visible\n") }

    fun loadLanguage(): AtelierLanguage = readChoice("display-language", AtelierLanguage.System)

    fun saveLanguage(language: AtelierLanguage): Boolean =
        write(path.resolveSibling("display-language")) { Files.writeString(it, language.name + "\n") }

    private inline fun <reified T : Enum<T>> readChoice(file: String, fallback: T): T = try {
        val value = Files.readString(path.resolveSibling(file)).trim()
        enumValues<T>().firstOrNull { it.name == value } ?: fallback
    } catch (_: IOException) {
        fallback
    }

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

    fun loadSplitSizes(): AtelierSplitSizes = try {
        val values = Properties()
        Files.newBufferedReader(path.resolveSibling("split-sizes.properties")).use { values.load(it) }
        AtelierSplitSizes(
            values.getProperty("sidebarWidth")?.toIntOrNull()?.takeIf { it in 1..8192 } ?: ATELIER_SIDEBAR_WIDTH,
            values.getProperty("debugHeight")?.toIntOrNull()?.takeIf { it in ATELIER_MIN_DEBUG_HEIGHT..8192 }
                ?: ATELIER_DEBUG_HEIGHT,
        )
    } catch (_: IOException) {
        AtelierSplitSizes()
    } catch (_: IllegalArgumentException) {
        AtelierSplitSizes()
    }

    fun saveSplitSizes(sizes: AtelierSplitSizes): Boolean = write(path.resolveSibling("split-sizes.properties")) {
        Files.writeString(it, "sidebarWidth=${sizes.sidebarWidth}\ndebugHeight=${sizes.debugHeight}\n")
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
