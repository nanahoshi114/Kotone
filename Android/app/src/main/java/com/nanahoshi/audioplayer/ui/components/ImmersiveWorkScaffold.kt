package com.nanahoshi.audioplayer.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nanahoshi.audioplayer.ui.adaptive.AdaptiveRole
import com.nanahoshi.audioplayer.ui.adaptive.AdaptiveViewport
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.roundToInt

/** Shared by library/online works, Bilibili videos and collections. */
@Composable
internal fun ImmersiveWorkScaffold(
    listState: LazyListState,
    modifier: Modifier = Modifier,
    pageState: ScrollState = rememberScrollState(),
    bottomPadding: PaddingValues = PaddingValues(bottom = 24.dp),
    loading: Boolean = false,
    loadingMessage: String? = null,
    selectionBar: (@Composable () -> Unit)? = null,
    topBar: @Composable (containerAlpha: Float) -> Unit,
    header: @Composable ColumnScope.(topBarInset: Dp, heroMeasureModifier: Modifier) -> Unit,
    controls: @Composable ColumnScope.() -> Unit,
    floatingActionButton: @Composable BoxScope.() -> Unit = {},
    files: LazyListScope.() -> Unit,
) {
    var topBarHeightPx by remember { mutableIntStateOf(0) }
    var heroHeightPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val topBarInset = if (topBarHeightPx > 0) {
        with(density) { topBarHeightPx.toDp() }
    } else {
        WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 64.dp
    }
    // Save the position within the information itself, not a fraction of the scroll range:
    // a single column has a file viewport below the header, a split column does not.
    var anchor by rememberSaveable { mutableDoubleStateOf(-1.0) }
    AdaptiveViewport(AdaptiveRole.Detail, modifier.fillMaxSize()) { layout ->
        val pinnedPx = with(density) { topBarInset.roundToPx() }
        LaunchedEffect(pageState, layout.split, pinnedPx) {
            var previousHeight = -1
            var previousLimit = -1
            var displayed = -1
            snapshotFlow { Triple(pageState.maxValue, pageState.viewportSize, pageState.value) }
                .collectLatest { (limit, viewport, offset) ->
                    if (limit == Int.MAX_VALUE || viewport == 0) return@collectLatest
                    val height = limit + if (layout.split) viewport else pinnedPx
                    if (height <= 0) return@collectLatest
                    if (previousHeight != height || previousLimit != limit) {
                        previousHeight = height
                        previousLimit = limit
                        if (anchor < 0) anchor = offset.toDouble() / height
                        // Clamping in a shorter pane must not erase the saved position.
                        displayed = (anchor * height).roundToInt().coerceIn(0, limit)
                        if (displayed != offset) pageState.scrollTo(displayed)
                    } else if (displayed != offset) {
                        displayed = offset
                        anchor = offset.toDouble() / height
                    }
                }
        }
        Box(Modifier.fillMaxSize()) {
            WorkFileBrowser(
                state = listState,
                layout = layout,
                modifier = Modifier.fillMaxSize(),
                bottomPadding = bottomPadding,
                loading = loading,
                loadingMessage = loadingMessage,
                pageState = pageState,
                pinnedTopInset = topBarInset,
                header = {
                    header(topBarInset, Modifier.onSizeChanged { heroHeightPx = it.height })
                },
                controls = controls,
                files = files,
            )
            // Pin both variants to the Hero; no action or selection target straddles a hinge.
            Box(
                Modifier
                    .width(if (layout.split) layout.leftWidth else layout.width)
                    .onSizeChanged { topBarHeightPx = it.height },
            ) {
                if (selectionBar != null) {
                    selectionBar()
                } else {
                    topBar(heroTopBarAlpha(pageState.value.toFloat(), heroHeightPx.toFloat(), topBarHeightPx.toFloat()))
                }
            }
            floatingActionButton()
        }
    }
}
