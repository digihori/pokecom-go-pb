package org.digihori.pb.desktop

import java.awt.Rectangle
import java.nio.file.Files
import org.digihori.pb.session.InstructionTiming
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AtelierSettingsTest {
    @Test fun savedDelaySurvivesReopeningAndInvalidFilesUseTheDefault() {
        val directory = Files.createTempDirectory("pb-settings")
        try {
            val path = directory.resolve("preferences/settings.properties")
            val settings = AtelierSettings(path)
            assertEquals(InstructionTiming.DEFAULT_MILLIS, settings.loadInstructionDelay())
            assertTrue(settings.saveInstructionDelay(1234))
            assertEquals(1234L, AtelierSettings(path).loadInstructionDelay())
            assertTrue(settings.saveInstructionDelay(1))
            assertEquals(1L, AtelierSettings(path).loadInstructionDelay())
            Files.writeString(path, "instructionDelayMillis=10001\n")
            assertEquals(InstructionTiming.DEFAULT_MILLIS, settings.loadInstructionDelay())
            Files.writeString(path, "instructionDelayMillis=unknown\n")
            assertEquals(InstructionTiming.DEFAULT_MILLIS, settings.loadInstructionDelay())
        } finally { directory.toFile().deleteRecursively() }
    }
    @Test fun windowBoundsSurviveReopeningWithoutOverwritingInstructionDelay() {
        val directory = Files.createTempDirectory("pb-window")
        try {
            val settings = AtelierSettings(directory.resolve("settings.properties"))
            assertNull(settings.loadWindowBounds())
            assertTrue(settings.saveInstructionDelay(456))
            val stored = AtelierWindowBounds(-1260, 80, 960, 510)
            assertTrue(settings.saveWindowBounds(stored))
            val reopened = AtelierSettings(directory.resolve("settings.properties"))
            assertEquals(stored, reopened.loadWindowBounds())
            assertEquals(456L, reopened.loadInstructionDelay())
            Files.writeString(directory.resolve("window.properties"), "x=20\ny=20\nwidth=0\nheight=400")
            assertNull(reopened.loadWindowBounds())
        } finally { directory.toFile().deleteRecursively() }
    }

    @Test fun skinSelectionSurvivesReopeningAlongsideInstructionDelay() {
        val directory = Files.createTempDirectory("pb-skin")
        try {
            val path = directory.resolve("settings.properties")
            val settings = AtelierSettings(path)
            assertEquals(false, settings.loadFxSkin())
            assertTrue(settings.saveFxSkin(true))
            assertTrue(settings.saveInstructionDelay(456))
            assertTrue(AtelierSettings(path).loadFxSkin())
            assertTrue(settings.saveFxSkin(false))
            assertEquals(false, AtelierSettings(path).loadFxSkin())
            assertEquals(456L, AtelierSettings(path).loadInstructionDelay())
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
