package com.nanahoshi.audioplayer.ui.settings

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.data.DiagnosticCategory
import com.nanahoshi.audioplayer.data.DiagnosticEntry
import com.nanahoshi.audioplayer.data.DiagnosticStatus
import com.nanahoshi.audioplayer.data.DiagnosticTarget
import com.nanahoshi.audioplayer.graph
import com.nanahoshi.audioplayer.ui.components.AppOutlinedButton
import com.nanahoshi.audioplayer.ui.components.AppTopBar
import com.nanahoshi.audioplayer.ui.components.StatusBadge
import com.nanahoshi.audioplayer.ui.components.StatusTone
import com.nanahoshi.audioplayer.ui.components.rememberLocalNetworkAccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private val DIAGNOSTIC_GROUPS: List<Pair<DiagnosticCategory, List<DiagnosticTarget>>> = listOf(
    DiagnosticCategory.SOURCE to listOf(
        DiagnosticTarget.ASMR_ONE,
        DiagnosticTarget.DLSITE_PUBLIC,
        DiagnosticTarget.DLSITE_ACCOUNT,
        DiagnosticTarget.JAPANESE_ASMR,
        DiagnosticTarget.BILIBILI_PUBLIC,
        DiagnosticTarget.BILIBILI_ACCOUNT,
        DiagnosticTarget.YOUTUBE_PUBLIC,
        DiagnosticTarget.YOUTUBE_ACCOUNT,
        DiagnosticTarget.YOUTUBE_SOLVER,
    ),
    DiagnosticCategory.ASR to listOf(
        DiagnosticTarget.ASR_LOCAL,
        DiagnosticTarget.ASR_LAN,
        DiagnosticTarget.ASR_CLOUD,
    ),
    DiagnosticCategory.TRANSLATE to listOf(
        DiagnosticTarget.TRANSLATE_PLATFORM,
    ),
)

@Composable
fun DiagnosticsScreen(
    onBack: () -> Unit,
    viewModel: DiagnosticsViewModel = viewModel(),
) {
    val localNetwork = rememberLocalNetworkAccess { viewModel.reportLocalNetworkDenied() }
    LaunchedEffect(Unit) {
        viewModel.runInitialIfNeeded()
    }
    Column(Modifier.fillMaxSize()) {
        AppTopBar(
            title = stringResource(R.string.diagnostics_title),
            onBack = onBack,
            actions = {
                IconButton(
                    onClick = viewModel::runAll,
                    enabled = !viewModel.runningAll,
                ) {
                    Icon(
                        Icons.Default.Refresh,
                        contentDescription = stringResource(R.string.a11y_diagnostics_refresh),
                    )
                }
            },
        )
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            if (viewModel.runningAll) {
                item(key = "running-indicator") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            text = stringResource(R.string.diagnostics_running),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            DIAGNOSTIC_GROUPS.forEachIndexed { groupIndex, (category, targets) ->
                item(key = "title-${category.name}") {
                    SettingsSectionTitle(
                        title = diagnosticCategoryLabel(category),
                        modifier = Modifier.padding(
                            top = if (groupIndex == 0) 16.dp else 20.dp,
                            bottom = 8.dp,
                        ),
                    )
                }
                item(key = "group-${category.name}") {
                    SettingsGroup {
                        targets.forEachIndexed { index, target ->
                            if (index > 0) HorizontalDivider()
                            val entry = viewModel.entries[target]
                            val probing = viewModel.runningAll || target in viewModel.probingTargets
                            DiagnosticTargetRow(
                                target = target,
                                entry = entry,
                                probing = probing,
                                onAuthorizeLan = if (
                                    target == DiagnosticTarget.ASR_LAN &&
                                    entry?.status == DiagnosticStatus.PERMISSION_REQUIRED
                                ) {
                                    {
                                        localNetwork.run(true) {
                                            viewModel.probe(DiagnosticTarget.ASR_LAN)
                                        }
                                    }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }
            item(key = "privacy-note") {
                Text(
                    text = stringResource(R.string.diagnostics_privacy_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiagnosticTargetRow(
    target: DiagnosticTarget,
    entry: DiagnosticEntry?,
    probing: Boolean,
    onAuthorizeLan: (() -> Unit)?,
) {
    val (statusText, statusTone) = when {
        probing -> stringResource(R.string.diagnostics_status_checking) to StatusTone.Active
        entry == null -> stringResource(R.string.diagnostics_status_idle) to StatusTone.Neutral
        else -> diagnosticStatusLabel(entry.status) to diagnosticStatusTone(entry.status)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = diagnosticTargetLabel(target),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            StatusBadge(text = statusText, tone = statusTone)
        }
        val latencyMs = entry?.latencyMs
        if (!probing && latencyMs != null) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.diagnostics_latency_ms, latencyMs),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (onAuthorizeLan != null) {
            AppOutlinedButton(
                text = stringResource(R.string.diagnostics_authorize_and_retest),
                onClick = onAuthorizeLan,
                enabled = !probing,
                compact = true,
            )
        }
    }
}

@Composable
private fun diagnosticCategoryLabel(category: DiagnosticCategory): String = stringResource(
    when (category) {
        DiagnosticCategory.SOURCE -> R.string.diagnostics_category_source
        DiagnosticCategory.ASR -> R.string.diagnostics_category_asr
        DiagnosticCategory.TRANSLATE -> R.string.diagnostics_category_translate
    },
)

@Composable
private fun diagnosticTargetLabel(target: DiagnosticTarget): String = stringResource(
    when (target) {
        DiagnosticTarget.ASMR_ONE -> R.string.diagnostics_target_asmr_one
        DiagnosticTarget.DLSITE_PUBLIC -> R.string.diagnostics_target_dlsite_public
        DiagnosticTarget.DLSITE_ACCOUNT -> R.string.diagnostics_target_dlsite_account
        DiagnosticTarget.JAPANESE_ASMR -> R.string.diagnostics_target_japanese_asmr
        DiagnosticTarget.BILIBILI_PUBLIC -> R.string.diagnostics_target_bilibili_public
        DiagnosticTarget.BILIBILI_ACCOUNT -> R.string.diagnostics_target_bilibili_account
        DiagnosticTarget.YOUTUBE_PUBLIC -> R.string.diagnostics_target_youtube_public
        DiagnosticTarget.YOUTUBE_ACCOUNT -> R.string.diagnostics_target_youtube_account
        DiagnosticTarget.YOUTUBE_SOLVER -> R.string.diagnostics_target_youtube_solver
        DiagnosticTarget.ASR_LOCAL -> R.string.diagnostics_target_asr_local
        DiagnosticTarget.ASR_LAN -> R.string.diagnostics_target_asr_lan
        DiagnosticTarget.ASR_CLOUD -> R.string.diagnostics_target_asr_cloud
        DiagnosticTarget.TRANSLATE_PLATFORM -> R.string.diagnostics_target_translate_platform
    },
)

@Composable
private fun diagnosticStatusLabel(status: DiagnosticStatus): String = stringResource(
    when (status) {
        DiagnosticStatus.REACHABLE -> R.string.diagnostics_status_reachable
        DiagnosticStatus.AUTHENTICATED -> R.string.diagnostics_status_authenticated
        DiagnosticStatus.CHALLENGE -> R.string.diagnostics_status_challenge
        DiagnosticStatus.PERMISSION_REQUIRED -> R.string.diagnostics_status_permission_required
        DiagnosticStatus.UNSUPPORTED -> R.string.diagnostics_status_unsupported
        DiagnosticStatus.UNCONFIGURED -> R.string.diagnostics_status_unconfigured
        DiagnosticStatus.ERROR -> R.string.diagnostics_status_error
    },
)

private fun diagnosticStatusTone(status: DiagnosticStatus): StatusTone = when (status) {
    DiagnosticStatus.REACHABLE, DiagnosticStatus.AUTHENTICATED -> StatusTone.Success
    DiagnosticStatus.CHALLENGE, DiagnosticStatus.PERMISSION_REQUIRED -> StatusTone.Active
    DiagnosticStatus.UNSUPPORTED, DiagnosticStatus.UNCONFIGURED -> StatusTone.Neutral
    DiagnosticStatus.ERROR -> StatusTone.Error
}

class DiagnosticsViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = app.graph()
    var entries by mutableStateOf<Map<DiagnosticTarget, DiagnosticEntry>>(emptyMap())
        private set
    var runningAll by mutableStateOf(false)
        private set
    var probingTargets by mutableStateOf<Set<DiagnosticTarget>>(emptySet())
        private set
    private var initialStarted = false
    private var runGeneration = 0L
    private var runAllJob: Job? = null

    fun runInitialIfNeeded() {
        if (initialStarted) return
        initialStarted = true
        runAll()
    }

    fun runAll() {
        val generation = ++runGeneration
        runAllJob?.cancel()
        runAllJob = viewModelScope.launch {
            runningAll = true
            try {
                graph.serviceDiagnostics.runAllFlow().collect { result ->
                    if (generation == runGeneration) entries = entries + (result.target to result)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                if (generation == runGeneration) runningAll = false
            }
        }
    }

    fun probe(target: DiagnosticTarget) {
        if (runningAll || target in probingTargets) return
        val generation = runGeneration
        viewModelScope.launch {
            probingTargets = probingTargets + target
            try {
                val result = graph.serviceDiagnostics.probe(target)
                if (generation == runGeneration) entries = entries + (target to result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                probingTargets = probingTargets - target
            }
        }
    }

    fun reportLocalNetworkDenied() {
        graph.show(R.string.whisper_error_local_network)
    }
}
