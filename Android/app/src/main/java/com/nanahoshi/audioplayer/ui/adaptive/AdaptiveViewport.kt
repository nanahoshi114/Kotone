package com.nanahoshi.audioplayer.ui.adaptive

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.mandatorySystemGestures
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import kotlinx.coroutines.flow.map

internal data class WindowFold(val vertical: Boolean, val bounds: Divider)

// Dialog windows need the original feature, including horizontal and single-pane folds.
internal val LocalWindowFold = staticCompositionLocalOf<WindowFold?> { null }
private val LocalFold = staticCompositionLocalOf<WindowFold?> { null }
private val LocalSinglePane = staticCompositionLocalOf { false }

private fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

@Composable
private fun windowFold(): WindowFold? {
    val activity = LocalContext.current.activity() ?: return null
    val density = LocalDensity.current
    val folds = remember(activity, density) {
        WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity).map { layout ->
            val fold = layout.displayFeatures.filterIsInstance<FoldingFeature>()
                .firstOrNull { it.isSeparating || it.occlusionType == FoldingFeature.OcclusionType.FULL }
                ?: return@map null
            val vertical = fold.orientation == FoldingFeature.Orientation.VERTICAL
            val bounds = fold.bounds
            with(density) {
                val boundsDp = if (vertical) {
                    Divider(bounds.left.toDp(), bounds.right.toDp())
                } else {
                    Divider(bounds.top.toDp(), bounds.bottom.toDp())
                }
                WindowFold(vertical, boundsDp)
            }
        }
    }
    return folds.collectAsStateWithLifecycle(initialValue = null).value
}

@Composable
private fun safeInsets() = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    .union(WindowInsets.mandatorySystemGestures)

// WindowManager reports physical window coordinates. A nested host can begin after a rail,
// inset or a split-window offset. Observe its real origin only on folding devices.
@Composable
private fun FoldBounds(
    fold: WindowFold?,
    modifier: Modifier,
    activityView: View? = null,
    content: @Composable (width: Dp, height: Dp, divider: Divider?) -> Unit,
) {
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var origin by remember(fold, density) { mutableStateOf(0.dp) }
    val observer = if (fold == null) Modifier else Modifier.onGloballyPositioned {
        val axis = if (fold.vertical) 0 else 1
        val point = if (activityView == null) it.positionInWindow() else it.positionOnScreen()
        // A dialog can have a different window origin, particularly in multi-window mode.
        val windowOffset = if (activityView == null) 0 else {
            val screen = IntArray(2).also(activityView::getLocationOnScreen)
            val window = IntArray(2).also(activityView::getLocationInWindow)
            screen[axis] - window[axis]
        }
        origin = with(density) { ((if (fold.vertical) point.x else point.y) - windowOffset).toDp() }
    }
    BoxWithConstraints(modifier.then(observer)) {
        val divider = fold?.let {
            val start = it.bounds.start - origin
            val end = it.bounds.end - origin
            if (it.vertical && rtl) Divider(maxWidth - end, maxWidth - start) else Divider(start, end)
        }
        content(maxWidth, maxHeight, divider)
    }
}

@Composable
internal fun AdaptiveShell(
    showNavigation: Boolean,
    modifier: Modifier = Modifier,
    allowPaneSplit: Boolean = true,
    fold: WindowFold? = windowFold(),
    rail: @Composable () -> Unit,
    content: @Composable (useRail: Boolean) -> Unit,
) {
    val safe = safeInsets()
    val density = LocalDensity.current
    val top = with(density) { safe.getTop(this).toDp() }
    val bottom = with(density) { safe.getBottom(this).toDp() }
    FoldBounds(fold, modifier.fillMaxSize().windowInsetsPadding(safe.only(WindowInsetsSides.Horizontal))) { width, height, divider ->
        val vertical = fold?.vertical == true
        val horizontalCut = divider?.takeUnless { vertical }?.clipped(height)
        val verticalCut = divider?.takeIf { vertical }?.clipped(width)
        val y = horizontalCut?.largerSide(height) ?: SafeSpan(0.dp, height)
        val x = verticalCut?.takeUnless { allowPaneSplit }?.largerSide(width) ?: SafeSpan(0.dp, width)
        val below = (height - y.offset - y.size).coerceAtLeast(0.dp)
        val usableHeight = y.size - (top - y.offset).coerceAtLeast(0.dp) - (bottom - below).coerceAtLeast(0.dp)
        val padding = PaddingValues(x.offset, y.offset, (width - x.offset - x.size).coerceAtLeast(0.dp), below)
        val useRail = showNavigation && useNavigationRail(
            x.size, usableHeight, verticalCut?.takeIf { allowPaneSplit },
        )
        Row(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            if (useRail) rail()
            CompositionLocalProvider(
                LocalWindowFold provides fold,
                LocalFold provides fold?.takeIf { allowPaneSplit && vertical },
                LocalSinglePane provides (horizontalCut != null),
            ) {
                Box(Modifier.weight(1f)) { content(useRail) }
            }
        }
    }
}

@Composable
internal fun AdaptiveViewport(
    role: AdaptiveRole,
    modifier: Modifier = Modifier,
    content: @Composable (AdaptiveLayoutInfo) -> Unit,
) {
    // Both immersive routes omit hostPadding.top; hostPadding.bottom is already applied.
    val top = with(LocalDensity.current) { safeInsets().getTop(this).toDp() }
    FoldBounds(LocalFold.current, modifier) { width, height, divider ->
        val info = layoutFor(role, width, height, top, divider, LocalSinglePane.current)
        Box(Modifier.fillMaxSize().padding(start = info.offset, end = (width - info.width - info.offset).coerceAtLeast(0.dp))) {
            content(info)
        }
    }
}

@Composable
internal fun ContiguousColumn(content: @Composable ColumnScope.() -> Unit) {
    HingeSafeDock {
        Column(Modifier.fillMaxSize(), content = content)
    }
}

@Composable
internal fun HingeSafeDock(content: @Composable () -> Unit) {
    // Scaffold falls back to system insets only for a 0 x 0 bottom bar. Keep measuring
    // the dock during its exit animation, but collapse its width once it is empty.
    val dock = Modifier.layout { measurable, constraints ->
        val child = measurable.measure(constraints)
        val width = if (child.height == 0) constraints.minWidth else child.width
        layout(width, child.height) { child.place(0, 0) }
    }
    FoldBounds(LocalFold.current, dock.fillMaxWidth()) { width, _, divider ->
        val x = divider?.clipped(width)?.largerSide(width) ?: SafeSpan(0.dp, width)
        Box(Modifier.fillMaxWidth().padding(start = x.offset, end = (width - x.offset - x.size).coerceAtLeast(0.dp))) {
            content()
        }
    }
}

@Composable
internal fun ContiguousDialogArea(
    modifier: Modifier,
    activityView: View?,
    content: @Composable () -> Unit,
) {
    val fold = LocalWindowFold.current
    FoldBounds(fold, modifier, activityView) { width, height, divider ->
        val vertical = fold?.vertical == true
        val extent = if (vertical) width else height
        val side = divider?.clipped(extent)?.largerSide(extent) ?: SafeSpan(0.dp, extent)
        val trailing = (extent - side.offset - side.size).coerceAtLeast(0.dp)
        val padding = if (vertical) {
            PaddingValues(start = side.offset, end = trailing)
        } else {
            PaddingValues(top = side.offset, bottom = trailing)
        }
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
            content()
        }
    }
}
