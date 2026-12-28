package com.nanahoshi.audioplayer.ui.components

import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.ui.adaptive.AdaptiveLayoutInfo
import com.nanahoshi.audioplayer.ui.library.WorkPageScrollConnection

/** Controls stay outside the file list. Only a single column chains scroll and fling. */
@Composable
internal fun WorkFileBrowser(
    state: LazyListState,
    modifier: Modifier = Modifier,
    layout: AdaptiveLayoutInfo? = null,
    bottomPadding: PaddingValues = PaddingValues(bottom = 24.dp),
    loading: Boolean = false,
    loadingMessage: String? = null,
    pageState: ScrollState = rememberScrollState(),
    pinnedTopInset: Dp = 0.dp,
    header: @Composable ColumnScope.() -> Unit,
    controls: @Composable ColumnScope.() -> Unit,
    files: LazyListScope.() -> Unit,
) {
    val controlScroll = rememberScrollState()
    if (layout?.split == true) {
        Row(modifier) {
            Column(
                Modifier.width(layout.leftWidth).verticalScroll(pageState),
                content = header,
            )
            Spacer(Modifier.width(layout.gap))
            BoxWithConstraints(Modifier.weight(1f).statusBarsPadding()) {
                val controlLimit = maxHeight * .5f
                Column(Modifier.fillMaxSize()) {
                    // Long paths, filters and large fonts must not push the entire list out.
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = controlLimit).verticalScroll(controlScroll),
                        content = controls,
                    )
                    FileList(state, bottomPadding, loading, loadingMessage, null, files)
                }
            }
        }
    } else {
        BoxWithConstraints(modifier) {
            val pageHeight = maxHeight
            val decay = rememberSplineBasedDecay<Float>()
            val connection = remember(pageState, state, decay) { WorkPageScrollConnection(pageState, state, decay) }
            Column(Modifier.fillMaxSize().verticalScroll(pageState)) {
                header()
                Column(Modifier.fillMaxWidth().height((pageHeight - pinnedTopInset).coerceAtLeast(0.dp))) {
                    controls()
                    FileList(state, bottomPadding, loading, loadingMessage, connection, files)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.FileList(
    state: LazyListState,
    bottomPadding: PaddingValues,
    loading: Boolean,
    loadingMessage: String?,
    connection: WorkPageScrollConnection?,
    files: LazyListScope.() -> Unit,
) {
    val viewport = Modifier.fillMaxWidth().weight(1f)
    if (loading) {
        LoadingState(loadingMessage ?: stringResource(R.string.stored_loading), viewport)
    } else {
        LazyColumn(
            state = state,
            modifier = if (connection == null) viewport else viewport.nestedScroll(connection),
            contentPadding = bottomPadding,
            flingBehavior = connection?.fileFlingBehavior ?: ScrollableDefaults.flingBehavior(),
            content = files,
        )
    }
}
