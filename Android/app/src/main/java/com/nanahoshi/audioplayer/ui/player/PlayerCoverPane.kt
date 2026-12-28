package com.nanahoshi.audioplayer.ui.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.ui.components.AppTopBar
import com.nanahoshi.audioplayer.ui.theme.LocalReduceMotion

@Composable
internal fun PlayerCoverPane(
    swipeDismissEnabled: Boolean,
    compactHeight: Boolean,
    split: Boolean,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    content: @Composable (Dp) -> Unit,
) {
    val reduce = LocalReduceMotion.current
    val coverScrollState = rememberScrollState()
    val density = LocalDensity.current
    val swipeHaptic = LocalHapticFeedback.current
    val thresholdPx = with(density) { 112.dp.toPx() }
    val velocityThresholdPx = with(density) { 900.dp.toPx() }
    val minDragForFlingPx = with(density) { 28.dp.toPx() }
    var rawDragOffsetPx by remember { mutableFloatStateOf(0f) }
    var swipeDragging by remember { mutableStateOf(false) }
    val latestSwipeEnabled by rememberUpdatedState(swipeDismissEnabled)
    val latestOnBack by rememberUpdatedState(onBack)
    val settledOffsetPx by animateFloatAsState(
        targetValue = if (reduce) 0f else dampenedSwipeOffset(rawDragOffsetPx),
        animationSpec = if (reduce || swipeDragging) snap() else spring(dampingRatio = 0.78f, stiffness = 420f),
        label = "nowPlayingSwipeOffset",
    )
    val displayOffsetPx = if (reduce) 0f else if (swipeDragging) dampenedSwipeOffset(rawDragOffsetPx) else settledOffsetPx
    val swipeConnection = remember(coverScrollState, thresholdPx, velocityThresholdPx, minDragForFlingPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (!latestSwipeEnabled || source != NestedScrollSource.UserInput) return Offset.Zero
                if (rawDragOffsetPx > 0f && available.y < 0f) {
                    swipeDragging = true
                    val consumedY = available.y.coerceAtLeast(-rawDragOffsetPx)
                    rawDragOffsetPx = (rawDragOffsetPx + consumedY).coerceAtLeast(0f)
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (!latestSwipeEnabled || source != NestedScrollSource.UserInput) return Offset.Zero
                if (coverScrollState.value == 0 && available.y > 0f) {
                    swipeDragging = true
                    rawDragOffsetPx += available.y
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (rawDragOffsetPx <= 0f) return Velocity.Zero
                val dismissed = latestSwipeEnabled && shouldDismissNowPlayingSwipe(
                    dragOffsetPx = rawDragOffsetPx,
                    velocityYPx = available.y,
                    thresholdPx = thresholdPx,
                    velocityThresholdPx = velocityThresholdPx,
                    minDragForFlingPx = minDragForFlingPx,
                )
                swipeDragging = false
                rawDragOffsetPx = 0f
                if (dismissed) {
                    swipeHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    latestOnBack()
                }
                return available
            }
        }
    }
    LaunchedEffect(swipeDismissEnabled) {
        if (!swipeDismissEnabled && (rawDragOffsetPx != 0f || swipeDragging)) {
            swipeDragging = false
            rawDragOffsetPx = 0f
        }
    }
    Column(
        Modifier
            .fillMaxSize()
            .nestedScroll(swipeConnection)
            .graphicsLayer {
                if (!reduce && displayOffsetPx > 0f) {
                    translationY = displayOffsetPx
                    alpha = 1f - (displayOffsetPx / (thresholdPx * 3f)).coerceIn(0f, 0.25f)
                }
            },
    ) {
        AppTopBar(
            title = stringResource(R.string.player_now_playing),
            onBack = onBack,
            containerColor = Color.Transparent,
            modifier = Modifier.pointerInput(coverScrollState) {
                var velocityTracker: VelocityTracker? = null
                detectVerticalDragGestures(
                    onDragStart = {
                        if (latestSwipeEnabled && coverScrollState.value == 0) {
                            swipeDragging = true
                            velocityTracker = VelocityTracker()
                        }
                    },
                    onDragCancel = {
                        swipeDragging = false
                        rawDragOffsetPx = 0f
                        velocityTracker = null
                    },
                    onDragEnd = {
                        val velocityY = velocityTracker?.calculateVelocity()?.y ?: 0f
                        velocityTracker = null
                        val dismissed = latestSwipeEnabled && shouldDismissNowPlayingSwipe(
                            dragOffsetPx = rawDragOffsetPx,
                            velocityYPx = velocityY,
                            thresholdPx = thresholdPx,
                            velocityThresholdPx = velocityThresholdPx,
                            minDragForFlingPx = minDragForFlingPx,
                        )
                        swipeDragging = false
                        rawDragOffsetPx = 0f
                        if (dismissed) {
                            swipeHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            latestOnBack()
                        }
                    },
                    onVerticalDrag = { change, dragAmount ->
                        if (!latestSwipeEnabled || coverScrollState.value != 0) return@detectVerticalDragGestures
                        velocityTracker?.addPosition(change.uptimeMillis, change.position)
                        val next = (rawDragOffsetPx + dragAmount).coerceAtLeast(0f)
                        if (next != rawDragOffsetPx) {
                            rawDragOffsetPx = next
                            change.consume()
                        }
                    },
                )
            },
            actions = actions,
        )
        if (!compactHeight) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp, bottom = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 36.dp, height = 4.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f)),
                )
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val viewportHeight = maxHeight
            val compact = maxHeight < 480.dp || LocalDensity.current.fontScale >= 1.3f
            val cover = minOf(maxWidth * 0.74f, maxHeight * (if (split) 0.24f else 0.42f), if (compact) 144.dp else 296.dp)
                .coerceAtLeast(48.dp)
            FillTailScrollColumn(
                minHeight = viewportHeight,
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(coverScrollState)
                    .padding(horizontal = if (split) 0.dp else 20.dp),
            ) {
                content(cover)
            }
        }
    }
}

/**
 * 垂直可滚动舞台布局：保证总高不低于 [minHeight]，并把剩余高度分给最后一个子项。
 * 在竖屏下让字幕区填满到底部进度条之间；在横屏或分屏等高度不足时仍按内容自然高度滚动。
 */
@Composable
private fun FillTailScrollColumn(
    minHeight: Dp,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val minHeightPx = with(LocalDensity.current) { minHeight.roundToPx().coerceAtLeast(0) }
    Layout(
        content = content,
        modifier = modifier,
    ) { measurables, constraints ->
        if (measurables.isEmpty()) {
            val h = minHeightPx.coerceIn(constraints.minHeight, constraints.maxHeight)
            return@Layout layout(constraints.minWidth, h) {}
        }
        // 滚动容器会给出 Infinity 最大高度；先把除最后一项外的内容按自然高度测量，再计算余量。
        val childConstraints = constraints.copy(
            minWidth = 0,
            minHeight = 0,
            maxHeight = Constraints.Infinity,
        )
        val head = measurables.dropLast(1).map { it.measure(childConstraints) }
        val headHeight = head.sumOf { it.height }
        val remaining = (minHeightPx - headHeight).coerceAtLeast(0)
        val tail = measurables.last().measure(
            childConstraints.copy(minHeight = remaining),
        )
        val contentWidth = maxOf(
            head.maxOfOrNull { it.width } ?: 0,
            tail.width,
        )
        val totalWidth = contentWidth.coerceIn(constraints.minWidth, constraints.maxWidth)
        val totalHeight = maxOf(constraints.minHeight, minHeightPx, headHeight + tail.height)
            .coerceAtMost(constraints.maxHeight)
        layout(totalWidth, totalHeight) {
            var y = 0
            for (placeable in head) {
                placeable.placeRelative(x = (totalWidth - placeable.width) / 2, y = y)
                y += placeable.height
            }
            tail.placeRelative(x = (totalWidth - tail.width) / 2, y = y)
        }
    }
}
