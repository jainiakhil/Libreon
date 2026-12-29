// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.ui.viewers.pdf

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.offlineoffice.app.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlin.math.roundToInt

/**
 * A handle on the right edge for moving through a long document (issue #24). It appears while
 * the pages scroll, can be dragged to any point of the document, shows the page while dragged,
 * and fades away when left alone.
 */
@Composable
fun PdfScrollThumb(state: PdfViewerState, listState: LazyListState, trackHeightPx: Int, modifier: Modifier = Modifier) {
    val pages = state.session.pageSizes.size
    val scale = state.scale
    val spacing = state.paddingPx
    // Where each page starts in the list, in pixels, with the list's own padding at the top.
    val tops = remember(scale, spacing, pages) {
        FloatArray(pages + 1).also { t ->
            t[0] = spacing
            for (i in 0 until pages) t[i + 1] = t[i] + state.pageHeightPx(i, scale) + spacing
        }
    }
    val scrollRange = tops[pages] - trackHeightPx
    if (pages < 2 || scrollRange < trackHeightPx) return

    val density = LocalDensity.current
    val thumbHeightPx = with(density) { 48.dp.toPx() }
    val travel = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)

    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    var visible by remember { mutableStateOf(false) }

    val scrolled = tops[listState.firstVisibleItemIndex.coerceIn(0, pages - 1)] - spacing + listState.firstVisibleItemScrollOffset
    val fraction = dragFraction ?: (scrolled / scrollRange).coerceIn(0f, 1f)
    val currentFraction by rememberUpdatedState(fraction)

    fun anchorFor(f: Float): Pair<Int, Int> {
        val y = f * scrollRange + spacing
        var lo = 0
        var hi = pages - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (tops[mid] <= y) lo = mid else hi = mid - 1
        }
        return lo to (y - tops[lo]).roundToInt().coerceAtLeast(0)
    }

    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress || dragging }.collectLatest { active ->
            if (active) visible = true else { delay(1500); visible = false }
        }
    }
    LaunchedEffect(listState, tops) {
        snapshotFlow { dragFraction }.filterNotNull().collectLatest { f ->
            val (index, offset) = anchorFor(f)
            listState.scrollToItem(index, offset)
        }
    }

    AnimatedVisibility(visible, modifier.fillMaxHeight(), enter = fadeIn(), exit = fadeOut()) {
        Box(Modifier.fillMaxHeight()) {
            Row(
                Modifier.offset { IntOffset(0, (fraction * travel).roundToInt()) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (dragging) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.inverseSurface,
                    ) {
                        Text(
                            "${anchorFor(fraction).first + 1} / $pages",
                            Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            color = MaterialTheme.colorScheme.inverseOnSurface,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
                val scrollHandleDesc = stringResource(R.string.pdf_scroll_handle_description)
                Box(
                    Modifier
                        .size(width = 32.dp, height = 48.dp)
                        .semantics { contentDescription = scrollHandleDesc }
                        .pointerInput(travel, tops) {
                            var start = 0f
                            var moved = 0f
                            detectVerticalDragGestures(
                                onDragStart = { dragging = true; start = currentFraction; moved = 0f },
                                onDragEnd = { dragging = false; dragFraction = null },
                                onDragCancel = { dragging = false; dragFraction = null },
                            ) { change, dy ->
                                change.consume()
                                moved += dy
                                dragFraction = (start + moved / travel).coerceIn(0f, 1f)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(width = if (dragging) 8.dp else 6.dp, height = 40.dp)
                            .background(
                                MaterialTheme.colorScheme.primary.copy(alpha = if (dragging) 1f else 0.8f),
                                RoundedCornerShape(4.dp),
                            ),
                    )
                }
            }
        }
    }
}
