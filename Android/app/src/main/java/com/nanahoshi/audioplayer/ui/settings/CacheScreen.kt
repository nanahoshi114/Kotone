package com.nanahoshi.audioplayer.ui.settings

import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.data.CleanupAction
import com.nanahoshi.audioplayer.data.CleanupCopy
import com.nanahoshi.audioplayer.data.CACHE_LIMIT_OPTIONS
import com.nanahoshi.audioplayer.data.WorkStorageItem
import com.nanahoshi.audioplayer.data.WorkStorageSummary
import com.nanahoshi.audioplayer.data.WorkStorageTargetKind
import com.nanahoshi.audioplayer.data.cacheLimitLabel
import com.nanahoshi.audioplayer.data.formatCacheBytes
import com.nanahoshi.audioplayer.graph
import com.nanahoshi.audioplayer.ui.components.AppOutlinedButton
import com.nanahoshi.audioplayer.ui.components.AppPrimaryButton
import com.nanahoshi.audioplayer.ui.components.AppTextButton
import com.nanahoshi.audioplayer.ui.components.AppTopBar
import com.nanahoshi.audioplayer.ui.components.LabelBadge
import com.nanahoshi.audioplayer.ui.components.SourceBadge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private const val WORK_STORAGE_COLLAPSED_LIMIT = 8

@Composable
fun CacheScreen(
    onBack: () -> Unit,
    onOpenWorkFolder: (Long, WorkStorageTargetKind) -> Unit = { _, _ -> },
    viewModel: CacheViewModel = viewModel(),
) {
    Column(Modifier.fillMaxSize()) {
        AppTopBar(title = stringResource(R.string.cache_title), onBack = onBack)
        CacheSettingsBody(
            viewModel = viewModel,
            onOpenWorkFolder = onOpenWorkFolder,
            modifier = Modifier.weight(1f),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CacheSettingsBody(
    viewModel: CacheViewModel = viewModel(),
    onOpenWorkFolder: (Long, WorkStorageTargetKind) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    val limit by viewModel.limitBytes.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { viewModel.refresh() }
    val used = viewModel.usedBytes
    val tempUsed = viewModel.tempMediaUsedBytes
    val usageText = if (used == null) {
        stringResource(R.string.settings_cache_stats_loading)
    } else {
        stringResource(R.string.cache_usage, formatCacheBytes(used))
    }
    val tempMediaText = if (tempUsed == null) {
        stringResource(R.string.settings_cache_stats_loading)
    } else {
        stringResource(R.string.cache_temp_media_usage, formatCacheBytes(tempUsed))
    }
    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp),
    ) {
        SettingsGroup(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            ListItem(
                headlineContent = { Text(usageText) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
            HorizontalDivider()
            ListItem(
                headlineContent = { Text(stringResource(R.string.cache_temp_media_title)) },
                supportingContent = { Text(tempMediaText) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
            HorizontalDivider()
            ListItem(
                headlineContent = { Text(stringResource(R.string.cache_limit_title)) },
                supportingContent = { Text(stringResource(R.string.cache_limit_summary, cacheLimitLabel(limit))) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).clickable { picking = true },
            )
        }
        AppPrimaryButton(
            text = stringResource(R.string.settings_clear_cache),
            onClick = viewModel::clear,
            enabled = !viewModel.clearing,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )
        if (viewModel.cleared) {
            Text(stringResource(R.string.cache_cleared), modifier = Modifier.padding(horizontal = 16.dp))
        }
        Text(
            stringResource(R.string.cache_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
        )
        WorkStorageSection(
            summary = viewModel.workStorage,
            failed = viewModel.workStorageFailed,
            onRetry = viewModel::refresh,
            onOpenWorkFolder = onOpenWorkFolder,
        )
        viewModel.workStorage?.takeUnless { viewModel.workStorageFailed }?.let { summary ->
            for (action in CleanupAction.entries) {
                val copies = summary.cleanup.filter { it.action == action }
                if (copies.isEmpty()) continue
                val risk = action != CleanupAction.PURGE_AUDIO_COPIES
                val label = stringResource(if (risk) R.string.storage_archive_action else R.string.storage_purge_action)
                var confirm by remember(summary, action) { mutableStateOf(false) }
                AppOutlinedButton(
                    text = label, destructive = risk, enabled = !viewModel.purging,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    onClick = { confirm = true },
                )
                if (confirm) androidx.compose.material3.AlertDialog(
                    onDismissRequest = { confirm = false },
                    title = { Text(label) },
                    text = {
                        Text(stringResource(
                            if (risk) R.string.storage_archive_warning else R.string.storage_purge_warning,
                            copies.size, formatCacheBytes(copies.sumOf { it.size }),
                        ))
                    },
                    confirmButton = {
                        AppPrimaryButton(text = stringResource(R.string.common_confirm), destructive = true, onClick = {
                            confirm = false
                            viewModel.purge(action, copies)
                        })
                    },
                    dismissButton = {
                        AppTextButton(text = stringResource(R.string.common_cancel), onClick = { confirm = false })
                    },
                )
            }
        }
    }
    if (picking) {
        SettingsRadioDialog(
            title = stringResource(R.string.cache_limit_title),
            message = stringResource(R.string.cache_dialog_message),
            options = CACHE_LIMIT_OPTIONS.toList(),
            selected = limit,
            optionTitle = { cacheLimitLabel(it) },
            onSelect = { bytes ->
                viewModel.setLimit(bytes)
                picking = false
            },
            onDismiss = { picking = false },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkStorageSection(
    summary: WorkStorageSummary?,
    failed: Boolean,
    onRetry: () -> Unit,
    onOpenWorkFolder: (Long, WorkStorageTargetKind) -> Unit,
) {
    SettingsSectionTitle(
        title = stringResource(R.string.cache_work_storage_title),
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
    )
    Text(
        text = stringResource(R.string.cache_work_storage_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
    SettingsGroup(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (failed) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.cache_work_storage_failed)) },
                trailingContent = {
                    AppOutlinedButton(text = stringResource(R.string.common_retry), compact = true, onClick = onRetry)
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
            return@SettingsGroup
        }
        if (summary == null) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_cache_stats_loading)) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
            return@SettingsGroup
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.cache_work_storage_total, formatCacheBytes(summary.totalAppBytes)),
                style = MaterialTheme.typography.titleMedium,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(
                        R.string.cache_work_storage_breakdown_audio,
                        formatCacheBytes(summary.totalReclaimableAudioBytes),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(
                        R.string.cache_work_storage_breakdown_archive,
                        formatCacheBytes(summary.totalArchiveAndSplitBytes),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(
                        R.string.cache_work_storage_breakdown_extra,
                        formatCacheBytes(summary.totalSubtitleAndAttachmentBytes),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val nonEmpty = remember(summary) { summary.items.filter { it.totalBytes > 0L } }
        if (nonEmpty.isEmpty()) {
            HorizontalDivider()
            ListItem(
                headlineContent = {
                    Text(
                        text = stringResource(R.string.cache_work_storage_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        } else {
            var expanded by rememberSaveable { mutableStateOf(false) }
            val visible = if (expanded) nonEmpty else nonEmpty.take(WORK_STORAGE_COLLAPSED_LIMIT)
            visible.forEach { item ->
                HorizontalDivider()
                WorkStorageRow(
                    item = item,
                    onClick = { onOpenWorkFolder(item.folderId, item.targetKind) },
                )
            }
            if (nonEmpty.size > WORK_STORAGE_COLLAPSED_LIMIT) {
                HorizontalDivider()
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    AppTextButton(
                        text = if (expanded) {
                            stringResource(R.string.cache_work_storage_collapse)
                        } else {
                            stringResource(R.string.cache_work_storage_expand, nonEmpty.size)
                        },
                        onClick = { expanded = !expanded },
                        trailingIcon = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkStorageRow(
    item: WorkStorageItem,
    onClick: () -> Unit,
) {
    val breakdownParts = buildList {
        if (item.reclaimableAudioBytes > 0L) {
            add(
                stringResource(
                    R.string.cache_work_storage_breakdown_audio,
                    formatCacheBytes(item.reclaimableAudioBytes),
                ),
            )
        }
        if (item.archiveAndSplitBytes > 0L) {
            add(
                stringResource(
                    R.string.cache_work_storage_breakdown_archive,
                    formatCacheBytes(item.archiveAndSplitBytes),
                ),
            )
        }
        if (item.subtitleAndAttachmentBytes > 0L) {
            add(
                stringResource(
                    R.string.cache_work_storage_breakdown_extra,
                    formatCacheBytes(item.subtitleAndAttachmentBytes),
                ),
            )
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                text = if (item.targetKind == WorkStorageTargetKind.STANDALONE)
                    stringResource(R.string.cache_work_storage_standalone) else item.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = formatCacheBytes(item.totalBytes),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                softWrap = false,
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (item.targetKind != WorkStorageTargetKind.STANDALONE) SourceBadge(item.source)
            Text(
                stringResource(R.string.cache_work_storage_counts, item.reclaimableTrackCount, item.archiveOrSplitTrackCount),
                style = MaterialTheme.typography.bodySmall,
            )
            item.sourceId?.takeIf { it.isNotBlank() }?.let { code ->
                LabelBadge(code, MaterialTheme.colorScheme.primary)
            }
        }
        if (breakdownParts.isNotEmpty()) {
            Text(
                text = breakdownParts.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

internal suspend fun analyzeWorkStorage(
    analyze: suspend () -> WorkStorageSummary,
): WorkStorageSummary? = runCatching { analyze() }.getOrElse {
    if (it is CancellationException) throw it
    null
}

class CacheViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = app.graph()
    private val cache = graph.cache
    val limitBytes = cache.limitBytes
    var usedBytes by mutableStateOf<Long?>(null)
        private set
    var tempMediaUsedBytes by mutableStateOf<Long?>(null)
        private set
    var workStorageFailed by mutableStateOf(false)
        private set
    var workStorage by mutableStateOf<WorkStorageSummary?>(null)
        private set
    var clearing by mutableStateOf(false)
        private set
    var cleared by mutableStateOf(false)
        private set
    private var refreshJob: Job? = null

    private suspend fun reloadUsage() {
        workStorageFailed = false
        val (total, temp, works) = coroutineScope {
            val totalDeferred = async(Dispatchers.IO) { cache.usage() }
            val tempDeferred = async(Dispatchers.IO) { graph.tempMedia.usageBytes() }
            val worksDeferred = async(Dispatchers.IO) {
                analyzeWorkStorage { graph.workStorageAnalyzer.analyze() }
            }
            Triple(totalDeferred.await(), tempDeferred.await(), worksDeferred.await())
        }
        usedBytes = total
        tempMediaUsedBytes = temp
        workStorage = works
        workStorageFailed = works == null
    }

    var purging by mutableStateOf(false)
        private set

    internal fun purge(action: CleanupAction, copies: List<CleanupCopy>) {
        if (purging) return
        purging = true
        viewModelScope.launch {
            try {
                val ids = graph.workStorageAnalyzer.purge(action, copies)
                graph.player.refreshBindings(ids)
                graph.show(R.string.storage_purge_result, ids.size, copies.size - ids.size)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                graph.show(R.string.storage_purge_failed)
            } finally {
                purging = false
                refresh()
            }
        }
    }

    fun refresh() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            reloadUsage()
        }
    }

    fun setLimit(bytes: Long) {
        viewModelScope.launch {
            cleared = false
            cache.setLimit(bytes)
            reloadUsage()
        }
    }

    fun clear() {
        viewModelScope.launch {
            clearing = true
            cleared = false
            try {
                // OfflineHubTab.CACHE owns cacheDir only; downloads and staging are not cache.
                cache.clearAll()
                reloadUsage()
                cleared = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                graph.showError(failure, R.string.cache_clear_failed)
            } finally {
                clearing = false
            }
        }
    }
}
