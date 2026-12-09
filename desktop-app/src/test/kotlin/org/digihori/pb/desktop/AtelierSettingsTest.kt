package org.digihori.pb.desktop

import java.awt.Rectangle
import java.nio.file.Files
import org.digihori.pb.session.PbExecutionTiming
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AtelierSettingsTest {
    @Test fun savedSpeedSurvivesReopeningAndLegacyFixedDelayUsesTheDefault() {
        val directory = Files.createTempDirectory("pb-settings")
        try {
            val path = directory.resolve("preferences/settings.properties")
            val settings = AtelierSettings(path)
            assertEquals(PbExecutionTiming.NORMAL_PERCENT, settings.loadPbSpeed())
            Files.createDirectories(path.parent)
            Files.writeString(path, "instructionDelayMillis=8\n")
            assertEquals(PbExecutionTiming.NORMAL_PERCENT, settings.loadPbSpeed())
            assertTrue(settings.savePbSpeed(110))
            assertEquals(110, AtelierSettings(path).loadPbSpeed())
            for (invalid in listOf("0", "777", "unknown")) {
                Files.writeString(path.resolveSibling("pb-speed"), invalid)
                assertEquals(PbExecutionTiming.NORMAL_PERCENT, settings.loadPbSpeed())
            }
        } finally { directory.toFile().deleteRecursively() }
    }
    @Test fun windowBoundsSurviveReopeningWithoutOverwritingPbSpeed() {
        val directory = Files.createTempDirectory("pb-window")
        try {
            val settings = AtelierSettings(directory.resolve("settings.properties"))
            assertNull(settings.loadWindowBounds())
            assertTrue(settings.savePbSpeed(120))
            val stored = AtelierWindowBounds(-1260, 80, 960, 510)
            assertTrue(settings.saveWindowBounds(stored))
            val inspector = AtelierWindowBounds(150, 180, 920, 560)
            val inspectorStore = AtelierWindowBoundsStore(settings, inspector = true)
            inspectorStore.latest = inspector
            inspectorStore.flush()
            val reopened = AtelierSettings(directory.resolve("settings.properties"))
            assertEquals(stored, reopened.loadWindowBounds())
            assertEquals(inspector, AtelierWindowBoundsStore(reopened, inspector = true).initial)
            assertEquals(120, reopened.loadPbSpeed())
            Files.writeString(directory.resolve("window.properties"), "x=20\ny=20\nwidth=0\nheight=400")
            assertNull(reopened.loadWindowBounds())
        } finally { directory.toFile().deleteRecursively() }
    }

    @Test fun skinSelectionSurvivesReopeningAlongsidePbSpeed() {
        val directory = Files.createTempDirectory("pb-skin")
        try {
            val path = directory.resolve("settings.properties")
            val settings = AtelierSettings(path)
            assertEquals(false, settings.loadFxSkin())
            assertTrue(settings.saveFxSkin(true))
            assertTrue(settings.savePbSpeed(120))
            assertTrue(AtelierSettings(path).loadFxSkin())
            assertTrue(settings.saveFxSkin(false))
            assertEquals(false, AtelierSettings(path).loadFxSkin())
            assertEquals(120, AtelierSettings(path).loadPbSpeed())
        } finally { directory.toFile().deleteRecursively() }
    }

    @Test fun restoredBoundsFitTheAvailableDisplays() {
        val primary = Rectangle(0, 30, 1440, 850)
        val secondary = Rectangle(-1280, 0, 1280, 800)
        val stored = AtelierWindowBounds(-1200, 45, 900, 470)
        assertEquals(stored, stored.fitTo(listOf(primary, secondary)))
        assertEquals(AtelierWindowBounds(270, 220, 900, 470), stored.fitTo(listOf(primary)))
        assertEquals(AtelierWindowBounds(0, 30, 1440, 850),
            AtelierWindowBounds(-100, 0, 1800, 1000).fitTo(listOf(primary)))
    }
}
