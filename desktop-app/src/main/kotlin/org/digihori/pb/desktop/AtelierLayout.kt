package org.digihori.pb.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.awt.Cursor

internal const val ATELIER_SIDEBAR_WIDTH = 205
internal const val ATELIER_SIDEBAR_DIVIDER = 8
internal const val ATELIER_DEBUG_HEIGHT = 280
internal const val ATELIER_MIN_DEBUG_HEIGHT = 100

internal fun upperHeightWithDebug(windowHeight: Int, preferredUpperHeight: Int): Int =
    minOf(preferredUpperHeight, (windowHeight - ATELIER_MIN_DEBUG_HEIGHT).coerceAtLeast(1))

internal fun sidebarWidths(available: Dp): ClosedRange<Dp> {
    val minimum = minOf(140.dp, available * 0.4f)
    return minimum..(available - 260.dp).coerceAtLeast(minimum)
}

@Composable
internal fun AtelierLayout(
    development: Boolean,
    debugOpen: Boolean,
    sidebarWidth: Dp,
    onSidebarWidthChange: (Dp) -> Unit,
    debugHeight: Dp,
    onDebugHeightChange: (Dp) -> Unit,
    sidebar: @Composable () -> Unit,
    debug: @Composable () -> Unit,
    emulator: @Composable () -> Unit,
) {
    MaterialTheme {
        Surface(Modifier.fillMaxSize()) {
            BoxWithConstraints {
                val available = (maxWidth - ATELIER_SIDEBAR_DIVIDER.dp).coerceAtLeast(0.dp)
                val maximumDebugHeight = (maxHeight - 140.dp).coerceAtLeast(0.dp)
                val minimumDebugHeight = minOf(ATELIER_MIN_DEBUG_HEIGHT.dp, maximumDebugHeight)
                val lowerHeight = debugHeight.coerceIn(minimumDebugHeight, maximumDebugHeight)
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        if (development) {
                            val widths = sidebarWidths(available)
                            val width = sidebarWidth.coerceIn(widths)
                            val density = LocalDensity.current
                            var draggedWidth by remember { mutableStateOf(width) }
                            val drag = rememberDraggableState { delta ->
                                draggedWidth = (draggedWidth + with(density) { delta.toDp() }).coerceIn(widths)
                                onSidebarWidthChange(draggedWidth)
                            }
                            Box(Modifier.width(width).fillMaxHeight()) { sidebar() }
                            Box(
                                Modifier.width(ATELIER_SIDEBAR_DIVIDER.dp).fillMaxHeight()
                                    .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR)))
                                    .draggable(drag, Orientation.Horizontal, onDragStarted = { draggedWidth = width }),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
                            }
                        }
                        Box(Modifier.weight(1f).fillMaxHeight()) { emulator() }
                    }
                    if (development && debugOpen) {
                        Column(Modifier.height(lowerHeight).fillMaxWidth()) {
                            val density = LocalDensity.current
                            var draggedHeight by remember { mutableStateOf(lowerHeight) }
                            val resize = rememberDraggableState { delta ->
                                draggedHeight = (draggedHeight - with(density) { delta.toDp() })
                                    .coerceIn(minimumDebugHeight, maximumDebugHeight)
                                onDebugHeightChange(draggedHeight)
                            }
                            Box(
                                Modifier.fillMaxWidth().height(8.dp)
                                    .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.N_RESIZE_CURSOR)))
                                    .draggable(resize, Orientation.Vertical, onDragStarted = { draggedHeight = lowerHeight }),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
                            }
                            Box(Modifier.weight(1f).fillMaxWidth()) { debug() }
                        }
                    }
                }
            }
        }
    }
}
