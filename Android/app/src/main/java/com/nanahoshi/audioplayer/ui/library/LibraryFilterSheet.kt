package com.nanahoshi.audioplayer.ui.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.outlined.FilterAlt
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.data.LibrarySort
import com.nanahoshi.audioplayer.ui.components.AppFilterChip
import com.nanahoshi.audioplayer.ui.components.AppOutlinedButton
import com.nanahoshi.audioplayer.ui.components.DropdownFilterButton
import com.nanahoshi.audioplayer.ui.components.LabelBadge
import com.nanahoshi.audioplayer.ui.components.ModalSheetHeader
import com.nanahoshi.audioplayer.ui.components.SegmentedTabBar
import com.nanahoshi.audioplayer.ui.components.pressScale

internal fun countActiveLibraryFilters(
    isRoot: Boolean,
    sourceFilter: LibrarySourceFilter,
    offlineOnly: Boolean,
    withSubtitlesOnly: Boolean,
    completionFilter: WorkCompletionFilter,
    activeFacet: LibraryFacetFilter?,
): Int {
    var count = 0
    if (isRoot && sourceFilter != LibrarySourceFilter.ALL) count++
    if (offlineOnly) count++
    if (withSubtitlesOnly) count++
    if (isRoot && completionFilter != WorkCompletionFilter.ALL) count++
    if (isRoot && activeFacet != null) count++
    return count
}

@Composable
internal fun sourceFilterLabel(filter: LibrarySourceFilter): String = when (filter) {
    LibrarySourceFilter.ALL -> stringResource(R.string.library_filter_all)
    LibrarySourceFilter.BILIBILI -> stringResource(R.string.library_filter_bilibili)
    LibrarySourceFilter.YOUTUBE -> "YouTube"
    LibrarySourceFilter.ASMR -> stringResource(R.string.library_filter_online)
    LibrarySourceFilter.LOCAL -> stringResource(R.string.library_filter_local)
}

@Composable
internal fun completionFilterLabel(filter: WorkCompletionFilter): String = stringResource(
    when (filter) {
        WorkCompletionFilter.ALL -> R.string.library_filter_completion_all
        WorkCompletionFilter.UNSTARTED -> R.string.library_filter_completion_unstarted
        WorkCompletionFilter.IN_PROGRESS -> R.string.library_filter_completion_in_progress
        WorkCompletionFilter.COMPLETED -> R.string.library_filter_completion_completed
    },
)

@Composable
internal fun facetKindLabel(kind: LibraryFacetKind): String = stringResource(
    when (kind) {
        LibraryFacetKind.VA -> R.string.library_facet_kind_va
        LibraryFacetKind.CIRCLE -> R.string.library_facet_kind_circle
        LibraryFacetKind.TAG -> R.string.library_facet_kind_tag
    },
)

@Composable
internal fun LibraryFilterButton(
    activeCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    if (activeCount == 0) {
        OutlinedIconButton(
            onClick = onClick,
            modifier = modifier
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                .pressScale(interactionSource),
            shape = CircleShape,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            interactionSource = interactionSource,
        ) {
            Icon(
                imageVector = Icons.Outlined.FilterAlt,
                contentDescription = stringResource(R.string.a11y_library_filter),
            )
        }
    } else {
        FilledTonalIconButton(
            onClick = onClick,
            modifier = modifier
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                .pressScale(interactionSource),
            shape = CircleShape,
            colors = IconButtonDefaults.filledTonalIconButtonColors(),
            interactionSource = interactionSource,
        ) {
            BadgedBox(
                badge = {
                    Badge(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ) {
                        Text(activeCount.toString())
                    }
                },
            ) {
                Icon(
                    imageVector = Icons.Default.FilterAlt,
                    contentDescription = stringResource(R.string.a11y_library_filter_active, activeCount),
                )
            }
        }
    }
}

@Composable
internal fun LibraryActiveFiltersRow(
    isRoot: Boolean,
    sourceFilter: LibrarySourceFilter,
    offlineOnly: Boolean,
    withSubtitlesOnly: Boolean,
    completionFilter: WorkCompletionFilter,
    activeFacet: LibraryFacetFilter?,
    activeFilterCount: Int,
    onSelectSource: (LibrarySourceFilter) -> Unit,
    onClearOffline: () -> Unit,
    onClearSubtitlesOnly: () -> Unit,
    onSelectCompletion: (WorkCompletionFilter) -> Unit,
    onClearFacet: () -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 2.dp, bottom = 4.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isRoot && sourceFilter != LibrarySourceFilter.ALL) {
            item(key = "active-source") {
                LibraryActiveFilterPill(
                    label = stringResource(R.string.library_active_source_chip, sourceFilterLabel(sourceFilter)),
                    onRemove = { onSelectSource(LibrarySourceFilter.ALL) },
                )
            }
        }
        if (offlineOnly) {
            item(key = "active-offline") {
                LibraryActiveFilterPill(
                    label = stringResource(R.string.library_filter_offline),
                    onRemove = onClearOffline,
                )
            }
        }
        if (withSubtitlesOnly) {
            item(key = "active-subtitles") {
                LibraryActiveFilterPill(
                    label = stringResource(R.string.library_filter_with_subtitles),
                    onRemove = onClearSubtitlesOnly,
                )
            }
        }
        if (isRoot && completionFilter != WorkCompletionFilter.ALL) {
            item(key = "active-completion") {
                LibraryActiveFilterPill(
                    label = completionFilterLabel(completionFilter),
                    onRemove = { onSelectCompletion(WorkCompletionFilter.ALL) },
                )
            }
        }
        if (isRoot && activeFacet != null) {
            item(key = "active-facet") {
                LibraryActiveFilterPill(
                    label = stringResource(
                        R.string.library_active_facet_chip,
                        facetKindLabel(activeFacet.kind),
                        activeFacet.name,
                    ),
                    onRemove = onClearFacet,
                )
            }
        }
        if (activeFilterCount >= 2) {
            item(key = "clear-all-filters") {
                AppOutlinedButton(
                    text = stringResource(R.string.library_clear_filters),
                    onClick = onClearAll,
                    compact = true,
                )
            }
        }
    }
}

@Composable
private fun LibraryActiveFilterPill(
    label: String,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val removeLabel = stringResource(R.string.a11y_remove_library_filter, label)
    Surface(
        onClick = onRemove,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        interactionSource = interactionSource,
        modifier = modifier
            .pressScale(interactionSource)
            .semantics { onClick(label = removeLabel, action = null) },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(start = 10.dp, end = 8.dp, top = 5.dp, bottom = 5.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                // LazyRow measures items with unbounded width. Reserve padding, gap and close icon.
                modifier = Modifier.widthIn(max = 220.dp - 18.dp - 4.dp - 16.dp),
            )
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun LibraryFilterBottomSheet(
    isRoot: Boolean,
    sourceFilter: LibrarySourceFilter,
    offlineOnly: Boolean,
    withSubtitlesOnly: Boolean,
    completionFilter: WorkCompletionFilter,
    activeFacet: LibraryFacetFilter?,
    availableFacets: Map<LibraryFacetKind, List<LibraryFacet>>,
    activeFilterCount: Int,
    onSelectSource: (LibrarySourceFilter) -> Unit,
    onToggleOffline: () -> Unit,
    onToggleSubtitlesOnly: () -> Unit,
    onSelectCompletion: (WorkCompletionFilter) -> Unit,
    onOpenFacets: () -> Unit,
    onClearFacet: () -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        ModalSheetHeader(
            title = stringResource(R.string.library_filter_prefix),
            onDismiss = onDismiss,
            trailing = if (activeFilterCount > 0) {
                {
                    AppOutlinedButton(
                        text = stringResource(R.string.library_clear_filters),
                        onClick = onClearAll,
                        compact = true,
                        modifier = Modifier.padding(end = 4.dp),
                    )
                }
            } else {
                null
            },
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(top = 12.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (isRoot) {
                Text(
                    text = stringResource(R.string.library_filter_section_source),
                    style = MaterialTheme.typography.titleMedium,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        LibrarySourceFilter.ALL,
                        LibrarySourceFilter.BILIBILI,
                        LibrarySourceFilter.YOUTUBE,
                        LibrarySourceFilter.ASMR,
                        LibrarySourceFilter.LOCAL,
                    ).forEach { filter ->
                        val selected = sourceFilter == filter
                        AppFilterChip(
                            selected = selected,
                            onClick = { onSelectSource(filter) },
                            label = sourceFilterLabel(filter),
                            leadingIcon = filterSelectedCheckIcon(selected),
                        )
                    }
                }
                HorizontalDivider()
            }
            Text(
                text = stringResource(R.string.library_filter_section_content),
                style = MaterialTheme.typography.titleMedium,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AppFilterChip(
                    selected = offlineOnly,
                    onClick = onToggleOffline,
                    label = stringResource(R.string.library_filter_offline),
                    leadingIcon = filterSelectedCheckIcon(offlineOnly),
                )
                AppFilterChip(
                    selected = withSubtitlesOnly,
                    onClick = onToggleSubtitlesOnly,
                    label = stringResource(R.string.library_filter_with_subtitles),
                    leadingIcon = filterSelectedCheckIcon(withSubtitlesOnly),
                )
            }
            if (isRoot) {
                HorizontalDivider()
                Text(
                    text = stringResource(R.string.library_filter_completion),
                    style = MaterialTheme.typography.titleMedium,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    WorkCompletionFilter.entries.forEach { option ->
                        val selected = completionFilter == option
                        AppFilterChip(
                            selected = selected,
                            onClick = { onSelectCompletion(option) },
                            label = completionFilterLabel(option),
                            leadingIcon = filterSelectedCheckIcon(selected),
                        )
                    }
                }
                HorizontalDivider()
                Text(
                    text = stringResource(R.string.library_filter_facets),
                    style = MaterialTheme.typography.titleMedium,
                )
                val facetTotal = availableFacets.values.sumOf { it.size }
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    ListItem(
                        headlineContent = {
                            if (activeFacet != null) {
                                Text(
                                    text = stringResource(
                                        R.string.library_active_facet_chip,
                                        facetKindLabel(activeFacet.kind),
                                        activeFacet.name,
                                    ),
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            } else {
                                Text(
                                    text = stringResource(R.string.library_filter_facets_any),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        },
                        supportingContent = {
                            Text(
                                text = when {
                                    facetTotal == 0 -> stringResource(R.string.library_facets_empty)
                                    activeFacet != null -> stringResource(R.string.library_filter_facets_change)
                                    else -> stringResource(R.string.library_filter_facets_available, facetTotal)
                                },
                            )
                        },
                        trailingContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (activeFacet != null) {
                                    IconButton(onClick = onClearFacet) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = stringResource(R.string.a11y_clear_facet_filter),
                                        )
                                    }
                                }
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = null,
                                )
                            }
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .clickable(onClick = onOpenFacets),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibraryFacetsBottomSheet(
    availableFacets: Map<LibraryFacetKind, List<LibraryFacet>>,
    activeFacet: LibraryFacetFilter?,
    onSelect: (LibraryFacetFilter?) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedKind by rememberSaveable(activeFacet?.kind) {
        mutableStateOf(activeFacet?.kind ?: LibraryFacetKind.VA)
    }
    val facets = availableFacets[selectedKind].orEmpty()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        ModalSheetHeader(
            title = stringResource(R.string.library_facets_sheet_title),
            onDismiss = onDismiss,
        )
        SegmentedTabBar(
            options = LibraryFacetKind.entries,
            selected = selectedKind,
            label = { facetKindLabel(it) },
            onSelect = { selectedKind = it },
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        if (facets.isEmpty()) {
            Text(
                text = stringResource(R.string.library_facets_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 32.dp),
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .navigationBarsPadding(),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                items(facets, key = { "${it.kind.name}-${it.name}" }) { facet ->
                    val isSelected = activeFacet?.kind == facet.kind &&
                        activeFacet.name.equals(facet.name, ignoreCase = true)
                    ListItem(
                        headlineContent = {
                            Text(
                                text = facet.name,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                        },
                        leadingContent = if (isSelected) {
                            {
                                Icon(
                                    Icons.Default.Check,
                                    contentDescription = stringResource(R.string.a11y_selected),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        } else {
                            null
                        },
                        trailingContent = {
                            LabelBadge(
                                text = stringResource(R.string.library_facet_work_count, facet.workCount),
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .clickable {
                                onSelect(if (isSelected) null else LibraryFacetFilter(facet.kind, facet.name))
                            },
                    )
                }
            }
        }
    }
}

@Composable
internal fun LibrarySortMenu(sort: LibrarySort, onChoose: (LibrarySort) -> Unit) {
    DropdownFilterButton(
        options = LibrarySort.entries,
        selected = sort,
        optionLabel = {
            stringResource(
                when (it) {
                    LibrarySort.NAME -> R.string.library_sort_name
                    LibrarySort.ADDED -> R.string.library_sort_added
                    LibrarySort.RECENT_PLAYED -> R.string.library_sort_recent_played
                    LibrarySort.RELEASE_DATE -> R.string.library_sort_release_date
                },
            )
        },
        onSelect = onChoose,
        icon = Icons.AutoMirrored.Filled.Sort,
        iconContentDescription = stringResource(
            when (sort) {
                LibrarySort.NAME -> R.string.a11y_sort_name
                LibrarySort.ADDED -> R.string.a11y_sort_added
                LibrarySort.RECENT_PLAYED -> R.string.a11y_sort_recent_played
                LibrarySort.RELEASE_DATE -> R.string.a11y_sort_release_date
            },
        ),
    )
}
