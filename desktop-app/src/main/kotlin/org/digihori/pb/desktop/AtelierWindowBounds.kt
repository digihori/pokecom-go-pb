package org.digihori.pb.desktop

import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.Toolkit

internal data class AtelierWindowBounds(val x: Int, val y: Int, val width: Int, val height: Int) {
    fun fitTo(screens: List<Rectangle>): AtelierWindowBounds {
        val requested = Rectangle(x, y, width, height)
        val screen = screens.maxByOrNull { candidate ->
            val intersection = candidate.intersection(requested)
            if (intersection.isEmpty) 0L else intersection.width.toLong() * intersection.height
        } ?: return this
        val fittedWidth = width.coerceAtMost(screen.width)
        val fittedHeight = height.coerceAtMost(screen.height)
        val overlapsScreen = screen.intersects(requested)
        return AtelierWindowBounds(
            if (overlapsScreen) x.coerceIn(screen.x, screen.x + screen.width - fittedWidth)
            else screen.x + (screen.width - fittedWidth) / 2,
            if (overlapsScreen) y.coerceIn(screen.y, screen.y + screen.height - fittedHeight)
            else screen.y + (screen.height - fittedHeight) / 2,
            fittedWidth,
            fittedHeight,
        )
    }

    companion object {
        fun from(bounds: Rectangle) = AtelierWindowBounds(bounds.x, bounds.y, bounds.width, bounds.height)
    }
}

internal fun atelierUsableScreens(): List<Rectangle> {
    val environment = GraphicsEnvironment.getLocalGraphicsEnvironment()
    val primary = environment.defaultScreenDevice
    return (listOf(primary) + environment.screenDevices.filter { it != primary }).mapNotNull { device ->
        val configuration = device.defaultConfiguration
        val bounds = configuration.bounds
        val insets = Toolkit.getDefaultToolkit().getScreenInsets(configuration)
        Rectangle(bounds.x + insets.left, bounds.y + insets.top,
            bounds.width - insets.left - insets.right, bounds.height - insets.top - insets.bottom)
            .takeUnless(Rectangle::isEmpty)
    }
}

internal class AtelierWindowBoundsStore(private val settings: AtelierSettings, private val inspector: Boolean = false) {
    val initial = settings.loadWindowBounds(inspector)

    @Volatile
    var latest = initial

    private var saved = initial

    @Synchronized
    fun flush() {
        val bounds = latest ?: return
        if (bounds != saved && settings.saveWindowBounds(bounds, inspector)) saved = bounds
    }
}


internal data class AtelierSplitSizes(
    val sidebarWidth: Int = ATELIER_SIDEBAR_WIDTH,
    val debugHeight: Int = ATELIER_DEBUG_HEIGHT,
)

internal class AtelierSplitSizesStore(private val settings: AtelierSettings) {
    val initial = settings.loadSplitSizes()

    @Volatile
    var latest = initial

    private var saved = initial

    @Synchronized
    fun flush() {
        val sizes = latest
        if (sizes != saved && settings.saveSplitSizes(sizes)) saved = sizes
    }
}
