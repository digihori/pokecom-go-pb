package org.digihori.pb.desktop

import java.awt.Rectangle
import java.nio.file.Files
import java.util.Locale
import org.digihori.pb.core.BasicMode
import org.digihori.pb.core.PbCassetteModel
import org.digihori.pb.session.PbExecutionTiming
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AtelierSettingsTest {
    @Test fun cassetteModelIsPersistedIndependentlyOfBasicMode() {
        val directory = Files.createTempDirectory("pb-cassette-model")
        try {
            val path = directory.resolve("settings.properties")
            val settings = AtelierSettings(path)
            assertEquals(PbCassetteModel.PB100, settings.loadCassetteModel())
            assertTrue(settings.saveBasicMode(BasicMode.V1))
            assertTrue(settings.saveCassetteModel(PbCassetteModel.PB110))
            val reopened = AtelierSettings(path)
            assertEquals(BasicMode.V1, reopened.loadBasicMode())
            assertEquals(PbCassetteModel.PB110, reopened.loadCassetteModel())
        } finally { directory.toFile().deleteRecursively() }
    }

    @Test fun allBasicModesSurviveReopeningAndUnknownValuesUseDefault() {
        val directory = Files.createTempDirectory("pb-basic-mode")
        try {
            val path = directory.resolve("settings.properties")
            assertEquals(BasicMode.Extended, AtelierSettings(path).loadBasicMode())
            for (mode in BasicMode.entries) {
                assertTrue(AtelierSettings(path).saveBasicMode(mode))
                assertEquals(mode, AtelierSettings(path).loadBasicMode())
            }
            Files.writeString(path.resolveSibling("basic-mode"), "unknown")
            assertEquals(BasicMode.Extended, AtelierSettings(path).loadBasicMode())
        } finally { directory.toFile().deleteRecursively() }
    }

    @Test fun dividerSizesSurviveReopeningIndependentlyOfWindowBounds() {
        val directory = Files.createTempDirectory("pb-split-sizes")
        try {
            val path = directory.resolve("settings.properties")
            val settings = AtelierSettings(path)
            val store = AtelierSplitSizesStore(settings)
            assertEquals(AtelierSplitSizes(), store.initial)
            val bounds = AtelierWindowBounds(100, 50, 1050, 600)
            assertTrue(settings.saveWindowBounds(bounds))
            store.latest = AtelierSplitSizes(sidebarWidth = 263, debugHeight = 341)
            store.flush()
            val reopened = AtelierSettings(path)
            assertEquals(AtelierSplitSizes(263, 341), AtelierSplitSizesStore(reopened).initial)
            assertEquals(bounds, reopened.loadWindowBounds())
            Files.writeString(path.resolveSibling("split-sizes.properties"), "sidebarWidth=-1\ndebugHeight=190\n")
            assertEquals(AtelierSplitSizes(debugHeight = 190), reopened.loadSplitSizes())
        } finally { directory.toFile().deleteRecursively() }
    }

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

    @Test fun displayPreferencesDefaultAndPersistIndependently() {
        val directory = Files.createTempDirectory("pb-display")
        try {
            val path = directory.resolve("settings.properties")
            val settings = AtelierSettings(path)
            assertEquals(AtelierMode.Compact, settings.loadMode())
            assertEquals(AtelierLanguage.System, settings.loadLanguage())
            assertFalse(settings.loadDebugVisible())
            assertTrue(settings.saveMode(AtelierMode.Development))
            assertTrue(settings.saveLanguage(AtelierLanguage.Japanese))
            assertTrue(settings.saveDebugVisible(true))
            val reopened = AtelierSettings(path)
            assertEquals(AtelierMode.Development, reopened.loadMode())
            assertEquals(AtelierLanguage.Japanese, reopened.loadLanguage())
            assertTrue(reopened.loadDebugVisible())
            assertTrue(reopened.saveDebugVisible(false))
            assertFalse(AtelierSettings(path).loadDebugVisible())
            Files.writeString(path.resolveSibling("display-mode"), "unknown")
            Files.writeString(path.resolveSibling("display-language"), "unknown")
            assertEquals(AtelierMode.Compact, reopened.loadMode())
            assertEquals(AtelierLanguage.System, reopened.loadLanguage())
        } finally { directory.toFile().deleteRecursively() }
    }

    @Test fun systemDisplayLanguageUsesJapaneseOnlyForJapaneseLocales() {
        val japanese = AtelierLanguage.Japanese.text()
        val english = AtelierLanguage.English.text()
        assertEquals(japanese, AtelierLanguage.System.text(Locale.JAPAN))
        assertEquals(english, AtelierLanguage.System.text(Locale.FRANCE))
        assertEquals(english, AtelierLanguage.System.text(Locale.US))
        assertEquals(japanese, AtelierLanguage.Japanese.text(Locale.US))
        assertEquals(english, AtelierLanguage.English.text(Locale.JAPAN))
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
