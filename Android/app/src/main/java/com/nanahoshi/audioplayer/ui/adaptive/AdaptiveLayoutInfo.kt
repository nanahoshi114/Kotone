package com.nanahoshi.audioplayer.ui.adaptive

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal enum class AdaptiveRole { Player, Detail }

/** A separating fold, in logical start-to-end coordinates relative to the measured content. */
internal data class Divider(val start: Dp, val end: Dp) {
    fun clipped(extent: Dp): Divider? {
        if (start > end || end <= 0.dp || start >= extent) return null
        return Divider(start.coerceAtLeast(0.dp), end.coerceAtMost(extent))
    }

    fun largerSide(extent: Dp): SafeSpan =
        if (start >= extent - end) SafeSpan(0.dp, start) else SafeSpan(end, extent - end)
}

internal data class SafeSpan(val offset: Dp, val size: Dp)

internal data class AdaptiveLayoutInfo(
    val width: Dp,
    val height: Dp,
    val compact: Boolean = false,
    val leftWidth: Dp = 0.dp,
    val gap: Dp = 0.dp,
    val offset: Dp = 0.dp,
) {
    val split get() = leftWidth > 0.dp
}

internal fun useNavigationRail(width: Dp, height: Dp, spanningCut: Divider? = null): Boolean {
    // Single-pane hosts already pass the selected side, not the width of the entire window.
    val cut = spanningCut?.clipped(width)
    val usable = width - (cut?.let { it.end - it.start } ?: 0.dp)
    return usable >= 840.dp && height >= 480.dp && (cut == null || cut.start >= 120.dp)
}

/** Width is already net of host padding and any rail. Keep the edge-to-edge top for the Hero. */
internal fun layoutFor(
    role: AdaptiveRole,
    width: Dp,
    height: Dp,
    topInset: Dp = 0.dp,
    divider: Divider? = null,
    forceSingle: Boolean = false,
): AdaptiveLayoutInfo {
    val safeHeight = (height - topInset).coerceAtLeast(0.dp)
    val fold = divider?.clipped(width)
    val gap = fold?.let { it.end - it.start } ?: 0.dp
    val available = width - gap
    val player = role == AdaptiveRole.Player
    val standard = available >= 840.dp && safeHeight >= 480.dp
    val compact = player && !standard && available >= 640.dp && safeHeight >= 280.dp && available > safeHeight
    val canSplit = if (player) standard || compact else available >= 720.dp && safeHeight >= 400.dp
    val fraction = when {
        !player -> .4f
        compact -> .5f
        else -> .44f
    }
    val left = fold?.start ?: (available * fraction)
    val fits = if (player) {
        left >= 320.dp && available - left >= 320.dp
    } else {
        left >= 280.dp && available - left >= 360.dp
    }
    if (!forceSingle && canSplit && fits) return AdaptiveLayoutInfo(width, height, compact, left, gap)
    val side = fold?.largerSide(width) ?: SafeSpan(0.dp, width)
    return AdaptiveLayoutInfo(side.size, height, offset = side.offset)
}
