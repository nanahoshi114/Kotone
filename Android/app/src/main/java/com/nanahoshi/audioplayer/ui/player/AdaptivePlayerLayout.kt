package com.nanahoshi.audioplayer.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.ui.adaptive.AdaptiveLayoutInfo
import com.nanahoshi.audioplayer.ui.components.SegmentedTabBar
import com.nanahoshi.audioplayer.ui.theme.LocalReduceMotion
import com.nanahoshi.audioplayer.ui.theme.Motion

internal enum class PlayerRightPane { Subtitles, Queue }

internal fun resolvePlayerPanel(
    selected: PlayerRightPane?,
    hasCues: Boolean,
    sheetOpen: Boolean,
): PlayerRightPane = when {
    sheetOpen -> PlayerRightPane.Queue
    selected != null -> selected
    hasCues -> PlayerRightPane.Subtitles
    else -> PlayerRightPane.Queue
}

@Composable
internal fun AdaptivePlayerLayout(
    layout: AdaptiveLayoutInfo,
    showSubtitles: Boolean,
    panel: PlayerRightPane,
    onPanel: (PlayerRightPane) -> Unit,
    controls: @Composable () -> Unit,
    cover: @Composable () -> Unit,
    subtitles: @Composable () -> Unit,
    queue: @Composable () -> Unit,
) {
    val reduce = LocalReduceMotion.current
    // Switching the host itself must not animate two copies of the shared cover.
    if (!layout.split) {
        Column(Modifier.fillMaxSize()) {
            AnimatedContent(
                targetState = showSubtitles,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                transitionSpec = {
                    if (reduce) EnterTransition.None togetherWith ExitTransition.None
                    else fadeIn(tween(Motion.medium, easing = Motion.enter)) togetherWith
                        fadeOut(tween(Motion.short, easing = Motion.exit))
                },
                label = "playerStage",
            ) { reading ->
                if (reading) subtitles() else cover()
            }
            controls()
        }
        return
    }
    Row(Modifier.fillMaxSize()) {
        // The split cover contains the controls in its own bounded scrolling stage.
        Box(Modifier.width(layout.leftWidth).semantics { isTraversalGroup = true }) { cover() }
        Spacer(Modifier.width(layout.gap))
        Column(
            Modifier.weight(1f).statusBarsPadding().imePadding().semantics { isTraversalGroup = true },
        ) {
            SegmentedTabBar(
                options = PlayerRightPane.entries,
                selected = panel,
                label = {
                    stringResource(if (it == PlayerRightPane.Subtitles) R.string.player_subtitles else R.string.player_queue)
                },
                onSelect = onPanel,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (panel == PlayerRightPane.Subtitles) subtitles() else queue()
            }
        }
    }
}

@Composable
internal fun PlayerControlPane(
    split: Boolean,
    compactHeight: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = if (split) 8.dp else 16.dp)
            .padding(top = if (compactHeight) 0.dp else 4.dp, bottom = if (compactHeight) 4.dp else 10.dp),
        content = content,
    )
}
