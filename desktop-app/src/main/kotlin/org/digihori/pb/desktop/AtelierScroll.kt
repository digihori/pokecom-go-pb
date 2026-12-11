package org.digihori.pb.desktop

import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

private val scrollbarGutter = 10.dp

@Composable
internal fun AtelierLazyColumn(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: LazyListScope.() -> Unit,
) {
    Box(modifier) {
        LazyColumn(Modifier.fillMaxWidth().padding(end = scrollbarGutter), state = state,
            verticalArrangement = verticalArrangement, content = content)
        if (state.canScrollBackward || state.canScrollForward) {
            Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) {
                VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.fillMaxHeight())
            }
        }
    }
}

@Composable
internal fun AtelierVerticalScroll(
    modifier: Modifier = Modifier,
    state: ScrollState = rememberScrollState(),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier) {
        Column(Modifier.fillMaxWidth().padding(end = scrollbarGutter).verticalScroll(state),
            verticalArrangement = verticalArrangement, content = content)
        if (state.canScrollBackward || state.canScrollForward) {
            Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) {
                VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.fillMaxHeight())
            }
        }
    }
}

@Composable
internal fun AtelierHorizontalScroll(
    modifier: Modifier = Modifier,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Start,
    content: @Composable RowScope.() -> Unit,
) {
    val state = rememberScrollState()
    Column(modifier) {
        Row(Modifier.fillMaxWidth().horizontalScroll(state), horizontalArrangement = horizontalArrangement, content = content)
        if (state.canScrollBackward || state.canScrollForward) {
            HorizontalScrollbar(rememberScrollbarAdapter(state), Modifier.fillMaxWidth())
        }
    }
}
