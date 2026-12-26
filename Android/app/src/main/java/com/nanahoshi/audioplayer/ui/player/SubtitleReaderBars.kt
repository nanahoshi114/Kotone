package com.nanahoshi.audioplayer.ui.player

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.ui.components.AppOutlinedButton
import com.nanahoshi.audioplayer.ui.components.AppTonalButton

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SubtitleOffsetInlineBar(
    offsetMs: Long,
    onAdjust: (Long) -> Unit,
    onReset: () -> Unit,
    onClose: () -> Unit,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val offsetLabel = if (offsetMs == 0L) {
        stringResource(R.string.subtitle_picker_offset_zero)
    } else {
        stringResource(R.string.subtitle_picker_offset_value, offsetMs / 1000f)
    }
    val compactPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
    val minusLargeDesc = stringResource(R.string.a11y_subtitle_offset_minus)
    val minusSmallDesc = stringResource(R.string.a11y_subtitle_offset_minus_small)
    val resetDesc = stringResource(R.string.a11y_subtitle_offset_reset)
    val plusSmallDesc = stringResource(R.string.a11y_subtitle_offset_plus_small)
    val plusLargeDesc = stringResource(R.string.a11y_subtitle_offset_plus)
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier,
    ) {
        if (compact) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = offsetLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                AppOutlinedButton(
                    text = stringResource(R.string.player_subtitle_offset_minus_large),
                    onClick = { onAdjust(-500L) },
                    contentPadding = compactPadding,
                    modifier = Modifier.semantics { contentDescription = minusLargeDesc },
                )
                AppOutlinedButton(
                    text = stringResource(R.string.player_subtitle_offset_minus_small),
                    onClick = { onAdjust(-100L) },
                    contentPadding = compactPadding,
                    modifier = Modifier.semantics { contentDescription = minusSmallDesc },
                )
                AppTonalButton(
                    text = stringResource(R.string.subtitle_picker_offset_reset),
                    onClick = onReset,
                    enabled = offsetMs != 0L,
                    contentPadding = compactPadding,
                    modifier = Modifier.semantics { contentDescription = resetDesc },
                )
                AppOutlinedButton(
                    text = stringResource(R.string.player_subtitle_offset_plus_small),
                    onClick = { onAdjust(100L) },
                    contentPadding = compactPadding,
                    modifier = Modifier.semantics { contentDescription = plusSmallDesc },
                )
                AppOutlinedButton(
                    text = stringResource(R.string.player_subtitle_offset_plus_large),
                    onClick = { onAdjust(500L) },
                    contentPadding = compactPadding,
                    modifier = Modifier.semantics { contentDescription = plusLargeDesc },
                )
                IconButton(onClick = onClose) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = stringResource(R.string.a11y_close),
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${stringResource(R.string.player_subtitle_offset_action)} · $offsetLabel",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onClose) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = stringResource(R.string.a11y_close),
                        )
                    }
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AppOutlinedButton(
                        text = stringResource(R.string.player_subtitle_offset_minus_large),
                        onClick = { onAdjust(-500L) },
                        contentPadding = compactPadding,
                        modifier = Modifier.semantics { contentDescription = minusLargeDesc },
                    )
                    AppOutlinedButton(
                        text = stringResource(R.string.player_subtitle_offset_minus_small),
                        onClick = { onAdjust(-100L) },
                        contentPadding = compactPadding,
                        modifier = Modifier.semantics { contentDescription = minusSmallDesc },
                    )
                    AppTonalButton(
                        text = stringResource(R.string.subtitle_picker_offset_reset),
                        onClick = onReset,
                        enabled = offsetMs != 0L,
                        contentPadding = compactPadding,
                        modifier = Modifier.semantics { contentDescription = resetDesc },
                    )
                    AppOutlinedButton(
                        text = stringResource(R.string.player_subtitle_offset_plus_small),
                        onClick = { onAdjust(100L) },
                        contentPadding = compactPadding,
                        modifier = Modifier.semantics { contentDescription = plusSmallDesc },
                    )
                    AppOutlinedButton(
                        text = stringResource(R.string.player_subtitle_offset_plus_large),
                        onClick = { onAdjust(500L) },
                        contentPadding = compactPadding,
                        modifier = Modifier.semantics { contentDescription = plusLargeDesc },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SubtitleInlineSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    matchCount: Int,
    currentIndex: Int,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onOpenLibrarySearch: (() -> Unit)?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    placeholder = {
                        Text(
                            stringResource(R.string.subtitle_search_inline_placeholder),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onClose) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = stringResource(R.string.a11y_subtitle_search_close),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val counterText = if (matchCount > 0) {
                    stringResource(R.string.subtitle_search_counter, currentIndex + 1, matchCount)
                } else {
                    stringResource(R.string.subtitle_search_no_match)
                }
                Text(
                    text = counterText,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (matchCount > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                )
                IconButton(onClick = onPrev, enabled = matchCount > 1) {
                    Icon(
                        Icons.Default.KeyboardArrowUp,
                        contentDescription = stringResource(R.string.a11y_subtitle_search_prev),
                    )
                }
                IconButton(onClick = onNext, enabled = matchCount > 1) {
                    Icon(
                        Icons.Default.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.a11y_subtitle_search_next),
                    )
                }
                Spacer(Modifier.weight(1f))
                if (onOpenLibrarySearch != null) {
                    AppOutlinedButton(
                        text = stringResource(R.string.subtitle_search_in_library),
                        onClick = onOpenLibrarySearch,
                        compact = true,
                    )
                }
            }
        }
    }
}

@Composable
internal fun SubtitleActionCluster(
    polishing: Boolean,
    translating: Boolean,
    whisperActive: Boolean,
    hasTranslation: Boolean,
    canStartTranslation: Boolean,
    onStopPolish: () -> Unit,
    onStop: () -> Unit,
    onStopWhisper: () -> Unit,
    onPolish: () -> Unit,
    onTranslate: () -> Unit,
    hasMenu: Boolean,
    menuExpanded: Boolean,
    onOpenMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    canSelectSubtitle: Boolean,
    canAdjustOffset: Boolean,
    showSearchOption: Boolean = false,
    showStyleOption: Boolean,
    hasManageActions: Boolean,
    onSelectSubtitle: () -> Unit,
    onToggleSearch: () -> Unit = {},
    onToggleOffsetBar: () -> Unit,
    onOpenStyleDialog: () -> Unit,
    onOpenManageDialog: () -> Unit,
    languageOption: (@Composable () -> Unit)? = null,
    showExportOption: Boolean = false,
    onExportSubtitles: () -> Unit = {},
    showEmbeddedLyricsOption: Boolean = false,
    onOpenEmbeddedLyrics: () -> Unit = {},
) {
    val compactPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp)
    when {
        polishing -> AppOutlinedButton(
            text = stringResource(R.string.common_stop),
            onClick = onStopPolish,
            compact = true,
        )
        translating -> AppOutlinedButton(
            text = stringResource(R.string.common_stop),
            onClick = onStop,
            compact = true,
        )
        whisperActive -> AppOutlinedButton(
            text = stringResource(R.string.common_stop),
            onClick = onStopWhisper,
            compact = true,
        )
        hasTranslation -> AppTonalButton(
            text = stringResource(R.string.player_polish),
            onClick = onPolish,
            contentPadding = compactPadding,
        )
        canStartTranslation -> AppTonalButton(
            text = stringResource(R.string.player_translate),
            onClick = onTranslate,
            contentPadding = compactPadding,
        )
    }
    if (hasMenu) {
        Box {
            IconButton(onClick = onOpenMenu) {
                Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.a11y_subtitle_actions))
            }
            DropdownMenu(expanded = menuExpanded, onDismissRequest = onDismissMenu) {
                languageOption?.invoke()
                if (showEmbeddedLyricsOption) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.player_embedded_lyrics)) },
                        onClick = {
                            onDismissMenu()
                            onOpenEmbeddedLyrics()
                        },
                    )
                }
                if (showSearchOption) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.subtitle_search_title)) },
                        onClick = {
                            onDismissMenu()
                            onToggleSearch()
                        },
                    )
                }
                if (canSelectSubtitle) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.player_switch_subtitle)) },
                        onClick = {
                            onDismissMenu()
                            onSelectSubtitle()
                        },
                    )
                }
                if (canAdjustOffset) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.player_subtitle_offset_action)) },
                        onClick = {
                            onDismissMenu()
                            onToggleOffsetBar()
                        },
                    )
                }
                if (showStyleOption) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.player_reader_style_action)) },
                        onClick = {
                            onDismissMenu()
                            onOpenStyleDialog()
                        },
                    )
                }
                if (showExportOption) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.player_export_subtitles)) },
                        onClick = {
                            onDismissMenu()
                            onExportSubtitles()
                        },
                    )
                }
                if (hasManageActions) {
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.player_subtitle_manage)) },
                        onClick = {
                            onDismissMenu()
                            onOpenManageDialog()
                        },
                    )
                }
            }
        }
    }
}

internal suspend fun LazyListState.centerOn(index: Int, animated: Boolean) {
    val viewport = (layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset).coerceAtLeast(0)
    val sample = layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: 0
    val offset = if (viewport > 0 && sample > 0) -((viewport - sample) / 2) else 0
    if (animated) animateScrollToItem(index, offset) else scrollToItem(index, offset)
}
