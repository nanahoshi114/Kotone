package com.nanahoshi.audioplayer.ui.player

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Forward5
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Replay30
import androidx.compose.material.icons.filled.Replay5
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.WatchLater
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.WatchLater
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nanahoshi.audioplayer.AudioPlayerApplication
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.data.BedtimeAnchor
import com.nanahoshi.audioplayer.data.ConfirmedSubtitlePlan
import com.nanahoshi.audioplayer.data.SubtitleTask
import com.nanahoshi.audioplayer.data.TaskKey
import com.nanahoshi.audioplayer.data.TaskKind
import com.nanahoshi.audioplayer.data.TrackSource
import com.nanahoshi.audioplayer.data.WorkReturnTarget
import com.nanahoshi.audioplayer.data.db.DownloadStatus
import com.nanahoshi.audioplayer.data.db.QueuedTrack
import com.nanahoshi.audioplayer.data.effectiveWhisperBase
import com.nanahoshi.audioplayer.data.matches
import com.nanahoshi.audioplayer.data.operation
import com.nanahoshi.audioplayer.japaneseasmr.JapaneseAsmrClient
import com.nanahoshi.audioplayer.playback.PlaybackPhase
import com.nanahoshi.audioplayer.playback.PlaybackRecoveryOption
import com.nanahoshi.audioplayer.playback.PlaybackRecoveryPlan
import com.nanahoshi.audioplayer.playback.SleepTimerState
import com.nanahoshi.audioplayer.playback.SubtitleDisplayMode
import com.nanahoshi.audioplayer.playback.SubtitleExportSnapshot
import com.nanahoshi.audioplayer.playback.SubtitleLanguageDelete
import com.nanahoshi.audioplayer.playback.TrialSessionState
import com.nanahoshi.audioplayer.playback.hasTranslation
import com.nanahoshi.audioplayer.playback.line
import com.nanahoshi.audioplayer.playback.suggestedSubtitleExportFileName
import com.nanahoshi.audioplayer.text.PersistedErrors
import com.nanahoshi.audioplayer.ui.adaptive.AdaptiveRole
import com.nanahoshi.audioplayer.ui.adaptive.AdaptiveViewport
import com.nanahoshi.audioplayer.ui.adaptive.ContiguousColumn
import com.nanahoshi.audioplayer.ui.components.AppAssistChip
import com.nanahoshi.audioplayer.ui.components.AppOutlinedButton
import com.nanahoshi.audioplayer.ui.components.AppPrimaryButton
import com.nanahoshi.audioplayer.ui.components.AppTextButton
import com.nanahoshi.audioplayer.ui.components.AppTonalButton
import com.nanahoshi.audioplayer.ui.components.AppTopBar
import com.nanahoshi.audioplayer.ui.components.BookmarkExportDialog
import com.nanahoshi.audioplayer.ui.components.ChapterSplitConfirmDialog
import com.nanahoshi.audioplayer.ui.components.ChapterSplitProgressDialog
import com.nanahoshi.audioplayer.ui.components.ConfirmActionDialog
import com.nanahoshi.audioplayer.ui.components.CoverImage
import com.nanahoshi.audioplayer.ui.components.DeleteSubtitleLanguageDialog
import com.nanahoshi.audioplayer.ui.components.EmptyState
import com.nanahoshi.audioplayer.ui.components.InfoNoticeDialog
import com.nanahoshi.audioplayer.ui.components.ModalSheetHeader
import com.nanahoshi.audioplayer.ui.components.SourceBadge
import com.nanahoshi.audioplayer.ui.components.StatusBadge
import com.nanahoshi.audioplayer.ui.components.StatusTone
import com.nanahoshi.audioplayer.ui.components.SubtitleSearchSheet
import com.nanahoshi.audioplayer.ui.components.formatDuration
import com.nanahoshi.audioplayer.ui.components.rememberLocalNetworkAccess
import com.nanahoshi.audioplayer.ui.library.PlaylistPickDialog
import com.nanahoshi.audioplayer.ui.rememberNotificationPermissionRequester
import com.nanahoshi.audioplayer.ui.theme.LocalDarkTheme
import com.nanahoshi.audioplayer.ui.theme.LocalReduceMotion
import com.nanahoshi.audioplayer.ui.theme.Motion
import com.nanahoshi.audioplayer.ui.theme.SubtitleReader
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NowPlayingScreen(
    onBack: () -> Unit,
    onVerifyJapaneseAsmr: (String, Long, String?) -> Unit,
    viewModel: PlayerViewModel = viewModel(),
    coverModifier: Modifier = Modifier,
    onOpenCollection: (com.nanahoshi.audioplayer.bilibili.BiliCollection) -> Unit = {},
    onOpenLibraryWork: (Long) -> Unit = {},
    onOpenBiliVideo: (Long) -> Unit = {},
    onOpenLibraryFolder: (Long?) -> Unit = {},
    onOpenOnlineWork: (String) -> Unit = {},
    onOpenModelSettings: () -> Unit = {},
    onOpenTranslateSettings: () -> Unit = onOpenModelSettings,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val trialSession by viewModel.trialSession.collectAsStateWithLifecycle()
    val subtitlePrepReadiness by viewModel.subtitlePrepReadiness.collectAsStateWithLifecycle()
    val pendingSubtitlePlan by viewModel.pendingSubtitlePlan.collectAsStateWithLifecycle()
    val wrongTargetPrompt by viewModel.wrongTargetPrompt.collectAsStateWithLifecycle()
    val activeWhisperJob by viewModel.activeWhisperJob.collectAsStateWithLifecycle()
    val failedWhisperJob by viewModel.failedWhisperJob.collectAsStateWithLifecycle()
    val taskProgress by viewModel.taskProgress.collectAsStateWithLifecycle()
    val workReturnTarget by viewModel.workReturnTarget.collectAsStateWithLifecycle()
    val currentContentKey by viewModel.currentContentKey.collectAsStateWithLifecycle()
    val isCurrentFavorite by viewModel.isCurrentFavorite.collectAsStateWithLifecycle()
    val isCurrentWatchLater by viewModel.isCurrentWatchLater.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarksForCurrentItem.collectAsStateWithLifecycle()
    val subtitleDisplayMode by viewModel.subtitleDisplayMode.collectAsStateWithLifecycle()
    val subtitleOffsetMs by viewModel.subtitleOffsetMs.collectAsStateWithLifecycle()
    val readerFontScale by viewModel.readerFontScale.collectAsStateWithLifecycle()
    val readerLineSpacing by viewModel.readerLineSpacing.collectAsStateWithLifecycle()
    val embeddedPlainLyrics by viewModel.embeddedPlainLyrics.collectAsStateWithLifecycle()
    val desktopSubtitlesEnabled by viewModel.desktopSubtitlesEnabled.collectAsStateWithLifecycle()
    val desktopLocked by viewModel.desktopLocked.collectAsStateWithLifecycle()
    val showDesktopUnlockHint by viewModel.showDesktopUnlockHint.collectAsStateWithLifecycle()
    val repeatMode by viewModel.repeatMode.collectAsStateWithLifecycle()
    val playbackSpeed by viewModel.playbackSpeed.collectAsStateWithLifecycle()
    val channelMode by viewModel.channelMode.collectAsStateWithLifecycle()
    val channelStatus by viewModel.channelStatus.collectAsStateWithLifecycle()
    val playbackTuning by viewModel.playbackTuning.collectAsStateWithLifecycle()
    val recoveryPlan by viewModel.recoveryPlan.collectAsStateWithLifecycle()
    val abLoopState by viewModel.abLoopState.collectAsStateWithLifecycle()
    val bedtimeAnchor by viewModel.bedtimeAnchor.collectAsStateWithLifecycle()
    val sleepTimerState by viewModel.sleepTimerState.collectAsStateWithLifecycle()
    val jaFailure by viewModel.client.jaPlaybackFailure.collectAsStateWithLifecycle()
    jaFailure?.takeIf { it.queueId == state.queueItemId }?.let { failure ->
        val verifyPost = failure.postId?.takeIf { failure.reason == com.nanahoshi.audioplayer.japaneseasmr.JaFailure.VERIFY }
        val close = { viewModel.client.dismissJaPlaybackFailure(failure) }
        if (verifyPost != null) {
            ConfirmActionDialog(
                message = stringResource(failure.messageRes),
                confirmLabel = stringResource(R.string.download_verify_continue),
                dismissLabel = stringResource(R.string.common_close),
                destructive = false,
                onConfirm = {
                    close()
                    onVerifyJapaneseAsmr(JapaneseAsmrClient.postUrl(verifyPost), failure.queueId, failure.mediaKey)
                },
                onDismiss = close,
            )
        } else {
            InfoNoticeDialog(
                message = stringResource(failure.messageRes),
                confirmLabel = stringResource(R.string.common_close),
                onDismiss = close,
            )
        }
    }
    val collectionLink by viewModel.collectionLink.collectAsStateWithLifecycle()
    val queue by viewModel.queue.collectAsStateWithLifecycle(emptyList())
    val queueUndoEvent by viewModel.client.queueUndoEvent.collectAsStateWithLifecycle()
    val remaining by viewModel.client.sleepRemainingMs.collectAsStateWithLifecycle()
    val sleepNoticeAtMs by viewModel.client.sleepNoticeAtMs.collectAsStateWithLifecycle()
    var sleepDialog by remember { mutableStateOf(false) }
    val panels = rememberPlayerPanelState(state.queueItemId.takeIf { state.hasMedia })
    var confirmClear by remember { mutableStateOf(false) }
    val queueScope = rememberCoroutineScope()
    val queueListState = rememberLazyListState()
    val queueSheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val lastCentered = rememberSaveable { mutableStateOf<Long?>(null) }
    fun closeQueue() {
        queueScope.launch { queueSheet.hide() }.invokeOnCompletion {
            if (!queueSheet.isVisible) panels.requestQueue(false)
        }
    }
    val subtitleState by viewModel.subtitles.collectAsStateWithLifecycle()
    val subtitleSelection by viewModel.subtitleSelection.collectAsStateWithLifecycle()
    val selected = subtitleSelection.queueItemId == state.queueItemId
    val loaded = if (selected) subtitleState.forItem(state.queueItemId) else null
    val current = queue.find { it.queueItemId == state.queueItemId }
    // 点击时快照曲目身份；字幕弹层和确认框在自动切歌后仍操作原来那一首。
    var pickerRequest by remember { mutableStateOf<QueuedTrack?>(null) }
    var pickerTitle by remember { mutableStateOf("") }
    var pickerResolution by remember { mutableStateOf<SubtitlePickerResolution?>(null) }
    fun openSubtitlePicker() {
        val row = current ?: return
        pickerRequest = row
        pickerTitle = row.title.ifBlank { state.title }
        pickerResolution = SubtitlePickerResolution.Loading
    }
    LaunchedEffect(pickerRequest) {
        val row = pickerRequest ?: return@LaunchedEffect
        pickerResolution = run {
            val track = viewModel.trackForQueueItem(row)
            track?.takeIf { it.id > 0L }?.let { SubtitlePickerResolution.Ready(it) }
                ?: SubtitlePickerResolution.Unlisted
        }
    }
    val chapters by viewModel.chapters.collectAsStateWithLifecycle()
    val canSplitCurrent by viewModel.canSplitCurrent.collectAsStateWithLifecycle()
    val splitPreview by viewModel.splitPreview.collectAsStateWithLifecycle()
    val splitTaskState by viewModel.splitTaskState.collectAsStateWithLifecycle()
    var chaptersOpen by rememberSaveable(state.queueItemId) { mutableStateOf(false) }
    val chapter = chapters.lastOrNull { it.startMs <= state.positionMs }
    val totalDurationMs = state.durationMs.takeIf { it > 0L } ?: current?.durationMs?.takeIf { it > 0L }
    if (chaptersOpen && chapters.isNotEmpty()) {
        ModalBottomSheet(
            onDismissRequest = { chaptersOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            dragHandle = null,
            sheetGesturesEnabled = false,
        ) {
            ModalSheetHeader(
                title = stringResource(R.string.player_chapters),
                onDismiss = { chaptersOpen = false },
                titleStyle = MaterialTheme.typography.titleLarge,
                showDivider = false,
            )
            if (canSplitCurrent) {
                AppTonalButton(
                    text = stringResource(R.string.player_split_chapters),
                    leadingIcon = Icons.Default.ContentCut,
                    onClick = {
                        chaptersOpen = false
                        viewModel.requestSplitCurrent()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp).navigationBarsPadding()) {
                itemsIndexed(chapters, key = { _, entry -> entry.startMs }) { index, entry ->
                    val startText = formatDuration(entry.startMs)
                    val chapterDurationMs = if (index < chapters.lastIndex) {
                        (chapters[index + 1].startMs - entry.startMs).takeIf { it > 0L }
                    } else {
                        totalDurationMs?.let { (it - entry.startMs).takeIf { span -> span > 0L } }
                    }
                    ListItem(
                        headlineContent = { Text(entry.title) },
                        supportingContent = {
                            Text(
                                if (chapterDurationMs != null) {
                                    stringResource(
                                        R.string.player_chapter_time_with_duration,
                                        startText,
                                        formatDuration(chapterDurationMs),
                                    )
                                } else {
                                    startText
                                },
                            )
                        },
                        colors = ListItemDefaults.colors(
                            containerColor = if (entry == chapter) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                        ),
                        modifier = Modifier.clickable { viewModel.client.seekTo(entry.startMs) },
                    )
                }
            }
        }
    }
    val translationJobs by viewModel.translationJobs.collectAsStateWithLifecycle(emptyList())
    val subtitleTask = current?.let { row ->
        translationJobs.firstOrNull {
            it.status in setOf(DownloadStatus.QUEUED, DownloadStatus.RUNNING) &&
                it.matches(row, loaded?.generatedFingerprint)
        }
    }
    val subtitleBusy = subtitleTask != null || activeWhisperJob != null
    val cues = loaded?.cues.orEmpty()
    val effectiveDisplayMode = if (selected) subtitleDisplayMode else SubtitleDisplayMode.TRANSLATED
    val subtitle = cues.lastOrNull { state.positionMs in it.startMs until it.endMs }
        ?.line(effectiveDisplayMode).orEmpty()
    val readerState = rememberSubtitleReaderState(
        state.queueItemId, loaded?.editScopeKey, loaded?.baseDisplayRevision, loaded?.displayOrdinals.orEmpty(),
    )
    var moreMenu by remember { mutableStateOf(false) }
    var playlistTrackId by rememberSaveable { mutableStateOf<Long?>(null) }
    var audioTuningSheet by rememberSaveable { mutableStateOf(false) }
    var bookmarksSheet by rememberSaveable { mutableStateOf(false) }
    var bookmarkExportText by remember { mutableStateOf<String?>(null) }
    val canExportSubtitles by viewModel.canExportSubtitles.collectAsStateWithLifecycle()
    val savingSubtitles by viewModel.savingSubtitles.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val pendingSave = viewModel.pendingSubtitleSave
    val createDocument = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val save = pendingSave.consume()
        if (uri != null && save == null) {
            android.widget.Toast.makeText(context, R.string.player_subtitle_export_retry, android.widget.Toast.LENGTH_SHORT).show()
        } else if (uri != null && save != null) {
            viewModel.exportSubtitlesToUri(uri, save.snapshot, save.format, save.mode, save.includeOffset)
        }
    }
    var subtitleExportSnapshot by remember { mutableStateOf<SubtitleExportSnapshot?>(null) }
    var subtitleSearchOpen by rememberSaveable { mutableStateOf(false) }
    var subtitleSearchInitialQuery by rememberSaveable { mutableStateOf("") }
    var confirmDesktopLock by rememberSaveable { mutableStateOf(false) }
    var awaitingOverlayReturn by rememberSaveable { mutableStateOf(false) }
    var pendingDelete by remember(
        state.queueItemId, loaded?.editScopeKey, loaded?.baseDisplayRevision, loaded?.overlayOutputName,
    ) { mutableStateOf<PendingSubtitleDelete?>(null) }
    var pendingClearBindingTrackId by remember(state.queueItemId) { mutableStateOf<Long?>(null) }
    var pendingAltRecovery by remember(state.queueItemId, recoveryPlan?.generation) {
        mutableStateOf<PlaybackRecoveryOption.AltSourceTrack?>(null)
    }
    fun requestSubtitleDelete(mode: SubtitleDeleteMode) {
        current?.let {
            pendingDelete = PendingSubtitleDelete(it, mode, loaded)
        }
    }
    var fullTitle by rememberSaveable { mutableStateOf(false) }
    val appGraph = remember(context) { (context.applicationContext as AudioPlayerApplication).graph }
    val localNetwork = rememberLocalNetworkAccess { viewModel.reportLocalNetworkDenied() }
    val notificationPermission = rememberNotificationPermissionRequester()
    var prepWantTranslate by rememberSaveable { mutableStateOf(false) }
    var prepForceRegenerate by rememberSaveable { mutableStateOf(false) }
    var awaitingSettingsReturn by rememberSaveable { mutableStateOf(false) }
    fun openSubtitlePrep(translate: Boolean, forceRegenerate: Boolean = false, targetRow: QueuedTrack? = current) {
        prepWantTranslate = translate
        prepForceRegenerate = forceRegenerate
        viewModel.openSubtitlePrep(
            translate = translate,
            forceRegenerate = forceRegenerate,
            targetRow = targetRow,
        )
    }
    fun toggleDesktopSubtitles() {
        val target = !desktopSubtitlesEnabled
        if (!viewModel.setDesktopSubtitlesEnabled(target) && target) {
            awaitingOverlayReturn = true
            viewModel.showMessage(R.string.player_error_desktop_overlay)
            runCatching {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}"),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }.onFailure { awaitingOverlayReturn = false }
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentPendingPlan by rememberUpdatedState(pendingSubtitlePlan)
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (awaitingOverlayReturn) {
                    awaitingOverlayReturn = false
                    viewModel.setDesktopSubtitlesEnabled(true)
                }
                if (awaitingSettingsReturn || currentPendingPlan != null) {
                    awaitingSettingsReturn = false
                    currentPendingPlan?.let { parked ->
                        prepWantTranslate = parked.wantTranslate
                        prepForceRegenerate = parked.forceRegenerate
                    }
                    viewModel.resumePendingSubtitlePlan()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    WhisperPromptDialog(viewModel)
    if (fullTitle) {
        InfoNoticeDialog(
            title = stringResource(R.string.player_edit_title),
            message = listOfNotNull(
                state.title,
                state.artist.takeIf { it.isNotBlank() },
            ).joinToString("\n\n"),
            onDismiss = { fullTitle = false },
            scrollable = true,
        )
    }
    pendingDelete?.let { target ->
        if (target.mode == SubtitleDeleteMode.ALL_GENERATED) {
            ConfirmActionDialog(
                message = stringResource(R.string.player_delete_generated_subtitle_confirm),
                confirmLabel = stringResource(R.string.common_delete),
                destructive = true,
                onConfirm = {
                    pendingDelete = null
                    if (target.row.queueItemId == state.queueItemId && loaded?.hasManualBinding != true) {
                        panels.showCover()
                    }
                    viewModel.discardGeneratedSubtitles(target.row)
                },
                onDismiss = { pendingDelete = null },
            )
        } else {
            val langTarget = if (target.mode == SubtitleDeleteMode.CHINESE_ONLY) {
                SubtitleLanguageDelete.CHINESE
            } else {
                SubtitleLanguageDelete.ORIGINAL
            }
            DeleteSubtitleLanguageDialog(
                target = langTarget,
                translationOverlay = target.shown?.generatedFingerprint == null,
                onConfirm = {
                    pendingDelete = null
                    target.shown?.let { shown ->
                        viewModel.deleteSubtitleLanguage(target.row.queueItemId, shown, langTarget)
                    }
                },
                onDismiss = { pendingDelete = null },
            )
        }
    }
    if (confirmClear) {
        ConfirmActionDialog(
            message = stringResource(R.string.player_clear_queue_confirm),
            confirmLabel = stringResource(R.string.player_clear_queue),
            destructive = true,
            onConfirm = {
                confirmClear = false
                if (trialSession == null) viewModel.client.clearQueue()
                closeQueue()
            },
            onDismiss = { confirmClear = false },
        )
    }
    val dark = LocalDarkTheme.current
    val reduce = LocalReduceMotion.current
    val primaryGlow = MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (dark) 0.34f else 0.42f)
    val tertiaryGlow = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = if (dark) 0.22f else 0.26f)
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .drawBehind {
                drawRect(
                    Brush.radialGradient(
                        colors = listOf(primaryGlow, Color.Transparent),
                        center = Offset(size.width * 0.2f, size.height * 0.14f),
                        radius = size.maxDimension * 0.62f,
                    ),
                )
                drawRect(
                    Brush.radialGradient(
                        colors = listOf(tertiaryGlow, Color.Transparent),
                        center = Offset(size.width * 0.85f, size.height * 0.56f),
                        radius = size.maxDimension * 0.52f,
                    ),
                )
            },
    ) {
        if (!state.hasMedia) {
            ContiguousColumn {
                AppTopBar(
                    title = stringResource(R.string.player_now_playing),
                    onBack = onBack,
                    containerColor = Color.Transparent,
                )
                EmptyState(
                    title = stringResource(R.string.player_empty_no_track_title),
                    message = stringResource(R.string.player_empty_no_track_message),
                    modifier = Modifier.fillMaxSize(),
                )
            }
        } else {
            AdaptiveViewport(AdaptiveRole.Player, Modifier.fillMaxSize()) { layout ->
                val compactHeight = layout.height < 400.dp
                val queueExpanded = panels.sheetVisible(layout.split)
                val panel = panels.panel(cues.isNotEmpty())
                val showSubtitles = panels.showSubtitles
                DisposableEffect(viewModel.client, queueExpanded) {
                    viewModel.client.setQueueSheetVisible(queueExpanded)
                    onDispose {
                        if (queueExpanded) viewModel.client.setQueueSheetVisible(false)
                    }
                }
                if (layout.split) {
                    SideEffect { panels.syncSplitStage(cues.isNotEmpty()) }
                }
                val controls: @Composable () -> Unit = {
                    PlayerControlPane(layout.split, compactHeight) {
                        val isLoadingPhase = state.phase == PlaybackPhase.Preparing ||
                            state.phase == PlaybackPhase.Buffering ||
                            state.phase == PlaybackPhase.Recovering
                        val errorPhase = state.phase as? PlaybackPhase.Error
                        val bannerEnter = if (reduce) {
                            EnterTransition.None
                        } else {
                            fadeIn(tween(Motion.medium, easing = Motion.enter)) +
                                slideInVertically(tween(Motion.medium, easing = Motion.enter)) { it / 2 }
                        }
                        val bannerExit = if (reduce) {
                            ExitTransition.None
                        } else {
                            fadeOut(tween(Motion.short, easing = Motion.exit)) +
                                slideOutVertically(tween(Motion.short, easing = Motion.exit)) { it / 2 }
                        }
                        AnimatedVisibility(
                            visible = desktopSubtitlesEnabled && desktopLocked,
                            enter = bannerEnter,
                            exit = bannerExit,
                        ) {
                            DesktopSubtitleLockedBanner(
                                explanationRes = viewModel.desktopLockExplanation,
                                showUnlockHint = showDesktopUnlockHint,
                                onUnlock = viewModel::unlockDesktop,
                                onDismissHint = viewModel::dismissDesktopUnlockHint,
                                modifier = Modifier.padding(bottom = 8.dp),
                            )
                        }
                        AnimatedVisibility(
                            visible = trialSession != null,
                            enter = bannerEnter,
                            exit = bannerExit,
                        ) {
                            trialSession?.let { activeTrial ->
                                TrialSessionBanner(
                                    session = activeTrial,
                                    onReturn = viewModel::exitTrial,
                                    modifier = Modifier.padding(bottom = 8.dp),
                                )
                            }
                        }
                        AnimatedVisibility(
                            visible = errorPhase != null,
                            enter = bannerEnter,
                            exit = bannerExit,
                        ) {
                            errorPhase?.let { err ->
                                PlaybackErrorBanner(
                                    error = err,
                                    recoveryPlan = recoveryPlan,
                                    onRetry = viewModel::retryCurrentItem,
                                    onApplyLocalCopy = viewModel::applyRecoveryOption,
                                    onRequestAltSource = { option -> pendingAltRecovery = option },
                                    onOpenWorkDetails = { option ->
                                        if (option.isBiliVideo) onOpenBiliVideo(option.workId)
                                        else onOpenLibraryWork(option.workId)
                                    },
                                    onDismissRecovery = viewModel::dismissRecoveryPlan,
                                    modifier = Modifier.padding(bottom = 8.dp),
                                )
                            }
                        }
                        val bannerBedtimeAnchor = bedtimeAnchor?.takeIf { it.shouldShowBanner && trialSession == null }
                        AnimatedVisibility(
                            visible = sleepNoticeAtMs != null || bannerBedtimeAnchor != null,
                            enter = bannerEnter,
                            exit = bannerExit,
                        ) {
                            SleepNoticeBanner(
                                bedtimeAnchor = bannerBedtimeAnchor,
                                onRestoreAnchor = viewModel::restoreBedtimeAnchor,
                                onDismiss = {
                                    viewModel.client.dismissSleepNotice()
                                    viewModel.dismissBedtimeAnchorBanner()
                                },
                                modifier = Modifier.padding(bottom = 8.dp),
                            )
                        }
                        AnimatedVisibility(
                            visible = isLoadingPhase,
                            enter = if (reduce) EnterTransition.None else fadeIn(tween(Motion.short, easing = Motion.enter)),
                            exit = if (reduce) ExitTransition.None else fadeOut(tween(Motion.short, easing = Motion.exit)),
                        ) {
                            Text(
                                text = stringResource(R.string.player_buffering_cancel),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 4.dp),
                            )
                        }
                        if (!compactHeight || layout.split) {
                            PlayerQuickBar(
                                repeatMode = repeatMode,
                                onCycleRepeatMode = viewModel::cycleRepeatMode,
                                playbackSpeed = playbackSpeed,
                                channelMode = channelMode,
                                onOpenAudioTuning = { audioTuningSheet = true },
                                isFavorite = isCurrentFavorite,
                                favoriteEnabled = trialSession == null,
                                onToggleFavorite = { viewModel.toggleFavorite() },
                                bookmarkCount = bookmarks.size,
                                onOpenBookmarks = { bookmarksSheet = true },
                                abLoop = abLoopState,
                                onMarkAbLoopPoint = viewModel::markAbLoopPoint,
                                playbackTuning = playbackTuning,
                                modifier = Modifier.padding(bottom = 2.dp),
                            )
                        }
                        SeekBar(
                            state = state,
                            onSeek = viewModel.client::seekTo,
                            abLoop = abLoopState,
                            onMarkAbPoint = viewModel::markAbLoopPoint,
                            onClearAbLoop = viewModel::clearAbLoop,
                        )
                        BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = if (compactHeight) 0.dp else 4.dp)) {
                            val wrapControls = maxWidth < 268.dp
                            val ultraTight = maxWidth < 284.dp
                            val tight = maxWidth < 340.dp
                            val playHPadding = when {
                                ultraTight -> 0.dp
                                tight -> 4.dp
                                else -> 10.dp
                            }
                            val transportGap = when {
                                ultraTight -> 0.dp
                                tight -> 2.dp
                                else -> 6.dp
                            }
                            if (wrapControls) {
                                FlowRow(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                                    verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                                ) {
                                    IconButton(onClick = viewModel.client::previous, modifier = Modifier.size(48.dp)) {
                                        Icon(Icons.Default.SkipPrevious, contentDescription = stringResource(R.string.a11y_previous), modifier = Modifier.size(32.dp))
                                    }
                                    SeekStepButton(
                                        forward = false,
                                        seekStepSeconds = playbackTuning.seekStepSeconds,
                                        enabled = state.canSeekBack,
                                        onClick = { viewModel.seekBack() },
                                    )
                                    PlayButton(
                                        phase = state.phase,
                                        onClick = {
                                            if (state.phase is PlaybackPhase.Error) viewModel.retryPlayback()
                                            else viewModel.client.toggle()
                                        },
                                        horizontalPadding = 0.dp,
                                    )
                                    SeekStepButton(
                                        forward = true,
                                        seekStepSeconds = playbackTuning.seekStepSeconds,
                                        enabled = state.canSeekForward,
                                        onClick = { viewModel.seekForward() },
                                    )
                                    IconButton(onClick = viewModel.client::next, modifier = Modifier.size(48.dp)) {
                                        Icon(Icons.Default.SkipNext, contentDescription = stringResource(R.string.a11y_next), modifier = Modifier.size(32.dp))
                                    }
                                }
                            } else {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(transportGap, Alignment.CenterHorizontally),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    IconButton(onClick = viewModel.client::previous, modifier = Modifier.size(48.dp)) {
                                        Icon(Icons.Default.SkipPrevious, contentDescription = stringResource(R.string.a11y_previous), modifier = Modifier.size(32.dp))
                                    }
                                    SeekStepButton(
                                        forward = false,
                                        seekStepSeconds = playbackTuning.seekStepSeconds,
                                        enabled = state.canSeekBack,
                                        onClick = { viewModel.seekBack() },
                                    )
                                    PlayButton(
                                        phase = state.phase,
                                        onClick = {
                                            if (state.phase is PlaybackPhase.Error) viewModel.retryPlayback()
                                            else viewModel.client.toggle()
                                        },
                                        horizontalPadding = playHPadding,
                                    )
                                    SeekStepButton(
                                        forward = true,
                                        seekStepSeconds = playbackTuning.seekStepSeconds,
                                        enabled = state.canSeekForward,
                                        onClick = { viewModel.seekForward() },
                                    )
                                    IconButton(onClick = viewModel.client::next, modifier = Modifier.size(48.dp)) {
                                        Icon(Icons.Default.SkipNext, contentDescription = stringResource(R.string.a11y_next), modifier = Modifier.size(32.dp))
                                    }
                                }
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(top = if (compactHeight) 4.dp else 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val sleepActive = sleepTimerState != SleepTimerState.Off || remaining != null
                            val sleepLabel = when (val currentTimer = sleepTimerState) {
                                is SleepTimerState.EndOfTrack -> stringResource(R.string.player_sleep_end_of_track)
                                is SleepTimerState.EndOfChapter -> stringResource(R.string.player_sleep_end_of_chapter)
                                is SleepTimerState.Minutes -> formatDuration(remaining ?: currentTimer.totalMs)
                                SleepTimerState.Off -> remaining?.let { formatDuration(it) }
                                    ?: stringResource(R.string.player_sleep_timer)
                            }
                            PlayerDockAction(
                                icon = if (sleepActive) Icons.Filled.Timer else Icons.Outlined.Timer,
                                label = sleepLabel,
                                active = sleepActive,
                                onClick = { sleepDialog = true },
                                modifier = Modifier.weight(1f),
                            )
                            if (!layout.split) {
                                PlayerDockAction(
                                    icon = if (showSubtitles) Icons.Filled.Subtitles else Icons.Outlined.Subtitles,
                                    label = stringResource(R.string.player_subtitles),
                                    active = showSubtitles,
                                    contentDescription = stringResource(
                                        if (showSubtitles) R.string.a11y_show_cover else R.string.a11y_show_subtitles,
                                    ),
                                    onClick = {
                                        if (showSubtitles) panels.showCover()
                                        else panels.select(PlayerRightPane.Subtitles)
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (chapters.isNotEmpty()) {
                                PlayerDockAction(
                                    icon = Icons.Outlined.CollectionsBookmark,
                                    label = stringResource(R.string.player_chapters),
                                    active = chaptersOpen,
                                    onClick = { chaptersOpen = true },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (!layout.split) {
                                PlayerDockAction(
                                    icon = Icons.AutoMirrored.Filled.QueueMusic,
                                    label = stringResource(R.string.player_queue),
                                    active = queueExpanded,
                                    onClick = { panels.requestQueue(true) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
                val queueContent: @Composable (Boolean) -> Unit = { embedded ->
                    PlayerQueueContent(
                        queue = queue,
                        queueItemId = state.queueItemId,
                        queueEditingLocked = trialSession != null,
                        queueUndoEvent = if (embedded) null else queueUndoEvent,
                        listState = queueListState,
                        lastCentered = lastCentered,
                        viewModel = viewModel,
                        embedded = embedded,
                        onClear = { confirmClear = true },
                        closeQueue = { if (!embedded) closeQueue() },
                    )
                }
                AdaptivePlayerLayout(
                    layout = layout,
                    showSubtitles = showSubtitles,
                    panel = panel,
                    onPanel = panels::select,
                    controls = controls,
                    cover = {
                        val swipeDismissEnabled = !(
                            queueExpanded ||
                                chaptersOpen ||
                                audioTuningSheet ||
                                bookmarksSheet ||
                                sleepDialog ||
                                fullTitle ||
                                moreMenu ||
                                playlistTrackId != null ||
                                confirmDesktopLock ||
                                confirmClear ||
                                pendingDelete != null ||
                                pendingClearBindingTrackId != null ||
                                pendingAltRecovery != null ||
                                pickerRequest != null ||
                                subtitleSearchOpen ||
                                bookmarkExportText != null ||
                                subtitleExportSnapshot != null ||
                                subtitlePrepReadiness != null ||
                                pendingSubtitlePlan != null ||
                                wrongTargetPrompt != null ||
                                splitPreview != null ||
                                splitTaskState != null ||
                                viewModel.whisperPrompt != null ||
                                viewModel.translatePrompt ||
                                jaFailure?.queueId == state.queueItemId
                            )
                        PlayerCoverPane(
                            swipeDismissEnabled = swipeDismissEnabled,
                            compactHeight = compactHeight,
                            split = layout.split,
                            onBack = onBack,
                            actions = {
                                current?.takeIf { it.source == TrackSource.JAPANESE_ASMR }?.let { row ->
                                    val postId = row.workno?.takeIf { id -> id.isNotEmpty() && id.all { it in '0'..'9' } }
                                        ?: return@let
                                    IconButton(onClick = {
                                        onVerifyJapaneseAsmr(JapaneseAsmrClient.postUrl(postId), row.queueItemId, row.fileKey)
                                    }) {
                                        Icon(Icons.Default.OpenInBrowser, contentDescription = stringResource(R.string.a11y_verify_current_post))
                                    }
                                }
                                current?.let { SourceBadge(it.source, Modifier.padding(end = 4.dp)) }
                                val activeCollection = com.nanahoshi.audioplayer.playback.playingBiliCollection(current, collectionLink)
                                Box {
                                    IconButton(onClick = { moreMenu = true }) {
                                        Icon(
                                            Icons.Default.MoreVert,
                                            contentDescription = stringResource(R.string.a11y_player_more),
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = moreMenu,
                                        onDismissRequest = { moreMenu = false },
                                    ) {
                                        workReturnTarget?.let { target ->
                                            val returnLabelRes = when (target) {
                                                is WorkReturnTarget.Work -> R.string.player_return_to_work
                                                is WorkReturnTarget.BiliVideo -> R.string.player_return_to_video
                                                is WorkReturnTarget.Folder -> R.string.player_return_to_folder
                                            }
                                            DropdownMenuItem(
                                                text = { Text(stringResource(returnLabelRes)) },
                                                leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
                                                onClick = {
                                                    moreMenu = false
                                                    when (target) {
                                                        is WorkReturnTarget.Work -> onOpenLibraryWork(target.folderId)
                                                        is WorkReturnTarget.BiliVideo -> onOpenBiliVideo(target.folderId)
                                                        is WorkReturnTarget.Folder -> onOpenLibraryFolder(target.folderId)
                                                    }
                                                },
                                            )
                                        }
                                        if (activeCollection != null) {
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.player_collection_label, activeCollection.title)) },
                                                leadingIcon = { Icon(Icons.Default.CollectionsBookmark, contentDescription = null) },
                                                onClick = {
                                                    moreMenu = false
                                                    onOpenCollection(activeCollection)
                                                },
                                            )
                                        }
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    stringResource(
                                                        if (isCurrentFavorite) R.string.player_unfavorite else R.string.player_favorite,
                                                    ),
                                                )
                                            },
                                            enabled = trialSession == null,
                                            leadingIcon = {
                                                Icon(
                                                    if (isCurrentFavorite) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
                                                    contentDescription = null,
                                                    tint = if (isCurrentFavorite && trialSession == null) {
                                                        MaterialTheme.colorScheme.primary
                                                    } else {
                                                        LocalContentColor.current
                                                    },
                                                )
                                            },
                                            onClick = {
                                                moreMenu = false
                                                viewModel.toggleFavorite()
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    stringResource(
                                                        if (isCurrentWatchLater) R.string.player_remove_watch_later else R.string.player_watch_later,
                                                    ),
                                                )
                                            },
                                            enabled = trialSession == null,
                                            leadingIcon = {
                                                Icon(
                                                    if (isCurrentWatchLater) Icons.Default.WatchLater else Icons.Outlined.WatchLater,
                                                    contentDescription = null,
                                                    tint = if (isCurrentWatchLater && trialSession == null) {
                                                        MaterialTheme.colorScheme.primary
                                                    } else {
                                                        LocalContentColor.current
                                                    },
                                                )
                                            },
                                            onClick = {
                                                moreMenu = false
                                                viewModel.toggleWatchLater()
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.library_add_playlist)) },
                                            leadingIcon = {
                                                Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null)
                                            },
                                            enabled = trialSession == null && current != null,
                                            onClick = {
                                                moreMenu = false
                                                // Keep the selected track even if playback advances while picking.
                                                val trackId = current?.trackId?.takeIf { it > 0L }
                                                if (trackId == null) {
                                                    viewModel.showMessage(R.string.player_playlist_library_required)
                                                } else {
                                                    playlistTrackId = trackId
                                                }
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    if (bookmarks.isEmpty()) {
                                                        stringResource(R.string.player_bookmarks)
                                                    } else {
                                                        stringResource(R.string.player_bookmarks_count, bookmarks.size)
                                                    },
                                                )
                                            },
                                            leadingIcon = {
                                                Icon(
                                                    if (bookmarks.isNotEmpty()) Icons.Default.Bookmark else Icons.Outlined.BookmarkBorder,
                                                    contentDescription = null,
                                                )
                                            },
                                            onClick = {
                                                moreMenu = false
                                                bookmarksSheet = true
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.player_add_bookmark)) },
                                            leadingIcon = { Icon(Icons.Default.BookmarkAdd, contentDescription = null) },
                                            onClick = {
                                                moreMenu = false
                                                if (trialSession != null) {
                                                    viewModel.showMessage(R.string.player_bookmark_trial_disabled)
                                                } else {
                                                    viewModel.addBookmark()
                                                }
                                            },
                                        )
                                        HorizontalDivider()
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.player_audio_tuning)) },
                                            leadingIcon = { Icon(Icons.Default.Speed, contentDescription = null) },
                                            onClick = {
                                                moreMenu = false
                                                audioTuningSheet = true
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    stringResource(
                                                        if (desktopSubtitlesEnabled) {
                                                            R.string.player_desktop_subtitle_disable
                                                        } else {
                                                            R.string.player_desktop_subtitle_enable
                                                        },
                                                    ),
                                                )
                                            },
                                            leadingIcon = {
                                                Icon(
                                                    if (desktopSubtitlesEnabled) Icons.Filled.Subtitles else Icons.Outlined.Subtitles,
                                                    contentDescription = null,
                                                    tint = if (desktopSubtitlesEnabled) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                                                )
                                            },
                                            onClick = {
                                                moreMenu = false
                                                toggleDesktopSubtitles()
                                            },
                                        )
                                        if (desktopSubtitlesEnabled) {
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        stringResource(
                                                            if (desktopLocked) {
                                                                R.string.player_unlock_desktop_subtitle
                                                            } else {
                                                                R.string.desktop_subtitle_lock
                                                            },
                                                        ),
                                                    )
                                                },
                                                leadingIcon = {
                                                    Icon(
                                                        if (desktopLocked) Icons.Default.LockOpen else Icons.Default.Lock,
                                                        contentDescription = null,
                                                    )
                                                },
                                                onClick = {
                                                    moreMenu = false
                                                    if (desktopLocked) {
                                                        viewModel.unlockDesktop()
                                                    } else {
                                                        confirmDesktopLock = true
                                                    }
                                                },
                                            )
                                        }
                                    }
                                }
                            },
                        ) { cover ->
                            Box(Modifier.padding(top = 8.dp)) {
                                CoverImage(
                                    state.coverUri,
                                    modifier = coverModifier
                                        .size(cover)
                                        .shadow(16.dp, MaterialTheme.shapes.extraLarge),
                                    size = null,
                                    shape = MaterialTheme.shapes.extraLarge,
                                )
                            }
                            Text(
                                state.title,
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(top = 16.dp)
                                    .clip(MaterialTheme.shapes.small)
                                    .clickable(onClickLabel = stringResource(R.string.player_view_full_title)) { fullTitle = true }
                                    .padding(vertical = 4.dp),
                            )
                            if (state.artist.isNotBlank()) {
                                Text(
                                    state.artist,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                )
                            }
                            val hasCollection = com.nanahoshi.audioplayer.playback.playingBiliCollection(current, collectionLink) != null
                            if (hasCollection || chapters.isNotEmpty()) {
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    PlayerCollectionAction(current, collectionLink, onOpenCollection)
                                    if (chapters.isNotEmpty()) {
                                        AppAssistChip(
                                            label = chapter?.let { stringResource(R.string.player_chapter_label, it.title) }
                                                ?: stringResource(R.string.player_chapters),
                                            onClick = { chaptersOpen = true },
                                            leadingIcon = Icons.Default.CollectionsBookmark,
                                            modifier = Modifier.widthIn(max = 260.dp),
                                        )
                                    }
                                }
                            }
                            if (layout.split) {
                                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                                    controls()
                                }
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 96.dp)
                                        .clip(MaterialTheme.shapes.medium)
                                        .then(
                                            if (cues.isNotEmpty()) {
                                                Modifier.clickable(onClickLabel = stringResource(R.string.player_view_full_subtitle)) {
                                                    panels.select(PlayerRightPane.Subtitles)
                                                }
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .padding(vertical = 10.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    val activeJob = activeWhisperJob
                                    when {
                                        subtitle.isNotEmpty() -> CueLine(subtitle)
                                        cues.isNotEmpty() -> Text(
                                            stringResource(R.string.player_tap_for_subtitles),
                                            textAlign = TextAlign.Center,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                        )
                                        activeJob != null -> WhisperProgress(
                                            job = activeJob,
                                            progress = taskProgress[TaskKey(TaskKind.WHISPER, activeJob.id)],
                                            onStop = { viewModel.cancelWhisper(activeJob.id) },
                                        )
                                        loaded?.generatedEmpty == true -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text(
                                                stringResource(R.string.player_no_voice),
                                                textAlign = TextAlign.Center,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(bottom = 8.dp),
                                            )
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                AppOutlinedButton(
                                                    text = stringResource(R.string.player_delete_subtitle),
                                                    onClick = { requestSubtitleDelete(SubtitleDeleteMode.ALL_GENERATED) },
                                                    destructive = true,
                                                )
                                                AppOutlinedButton(
                                                    text = stringResource(R.string.player_choose_subtitle),
                                                    onClick = { openSubtitlePicker() },
                                                )
                                            }
                                        }
                                        loaded != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            val disabled = loaded.disabledByUser
                                            val notice = loaded.notice
                                            when {
                                                disabled -> Text(
                                                    stringResource(R.string.player_subtitle_disabled_notice),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    textAlign = TextAlign.Center,
                                                    modifier = Modifier.padding(bottom = 8.dp),
                                                )
                                                notice != null -> Text(
                                                    notice,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    textAlign = TextAlign.Center,
                                                    modifier = Modifier.padding(bottom = 8.dp),
                                                )
                                                failedWhisperJob?.takeIf { !PersistedErrors.isCancelled(it.error) } != null -> Text(
                                                    stringResource(R.string.player_subtitle_failed_notice),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.error,
                                                    textAlign = TextAlign.Center,
                                                    modifier = Modifier.padding(bottom = 8.dp),
                                                )
                                            }
                                            FlowRow(
                                                Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                // 用户明确关闭字幕时只保留「选择字幕」，避免误触重新生成。
                                                if (!disabled) {
                                                    AppTonalButton(
                                                        text = stringResource(R.string.player_generate_subtitle_translate),
                                                        onClick = {
                                                            openSubtitlePrep(
                                                                translate = true,
                                                                forceRegenerate = false,
                                                                targetRow = current,
                                                            )
                                                        },
                                                    )
                                                    AppOutlinedButton(
                                                        text = stringResource(R.string.player_generate_subtitle),
                                                        onClick = {
                                                            openSubtitlePrep(
                                                                translate = false,
                                                                forceRegenerate = false,
                                                                targetRow = current,
                                                            )
                                                        },
                                                    )
                                                }
                                                AppOutlinedButton(
                                                    text = stringResource(R.string.player_choose_subtitle),
                                                    onClick = { openSubtitlePicker() },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    },
                    subtitles = {
                        Box(Modifier.fillMaxSize()) {
                            val failedReaderNotice = if (loaded?.notice == null && failedWhisperJob?.takeIf { !PersistedErrors.isCancelled(it.error) } != null) {
                                stringResource(R.string.player_subtitle_failed_notice)
                            } else {
                                null
                            }
                            BoxWithConstraints(Modifier.fillMaxSize()) {
                                SubtitleReader(
                                    mediaId = state.queueItemId,
                                    state = readerState,
                                    handleBack = !layout.split,
                                    cues = cues,
                                    positionMs = state.positionMs,
                                    displayMode = effectiveDisplayMode,
                                    translating = subtitleTask?.operation == SubtitleTask.TRANSLATE,
                                    canDelete = loaded?.generated == true,
                                    onDisplayMode = viewModel::setSubtitleDisplayMode,
                                    readerFontScale = readerFontScale,
                                    readerLineSpacing = readerLineSpacing,
                                    embeddedPlainLyrics = embeddedPlainLyrics,
                                    onReaderFontScale = viewModel::setReaderFontScale,
                                    onReaderLineSpacing = viewModel::setReaderLineSpacing,
                                    canAdjustOffset = loaded?.offsetKey != null &&
                                        (loaded.unshiftedCues.isNotEmpty() || subtitleOffsetMs != 0L),
                                    subtitleOffsetMs = subtitleOffsetMs,
                                    onAdjustOffset = viewModel::adjustSubtitleOffset,
                                    onResetOffset = viewModel::resetSubtitleOffset,
                                    onTranslate = {
                                        val targetRow = current
                                        val targetLoaded = loaded
                                        notificationPermission.run {
                                            viewModel.requestTranslation(targetRow, targetLoaded)
                                        }
                                    },
                                    canTranslate = loaded?.canTranslate == true,
                                    onStop = { subtitleTask?.id?.let(viewModel::cancelSubtitleOperation) },
                                    polishing = subtitleTask?.operation == SubtitleTask.POLISH,
                                    onPolish = {
                                        val targetRow = current
                                        val targetLoaded = loaded
                                        notificationPermission.run {
                                            viewModel.requestPolish(targetRow, targetLoaded)
                                        }
                                    },
                                    onStopPolish = { subtitleTask?.id?.let(viewModel::cancelSubtitleOperation) },
                                    whisperJob = activeWhisperJob,
                                    whisperProgress = activeWhisperJob?.let { taskProgress[TaskKey(TaskKind.WHISPER, it.id)] },
                                    onStopWhisper = { activeWhisperJob?.let { viewModel.cancelWhisper(it.id) } },
                                    canSelectSubtitle = current != null,
                                    hasManualBinding = loaded?.hasManualBinding == true,
                                    disabledByUser = loaded?.disabledByUser == true,
                                    canRegenerate = current != null && activeWhisperJob == null && loaded?.disabledByUser != true,
                                    onSelectSubtitle = { openSubtitlePicker() },
                                    onRegenerate = {
                                        openSubtitlePrep(
                                            translate = cues.hasTranslation(),
                                            forceRegenerate = true,
                                            targetRow = current,
                                        )
                                    },
                                    // 解除关联同样以点击时的曲目为准。
                                    onClearBinding = {
                                        pendingClearBindingTrackId = current?.trackId?.takeIf { it > 0L }
                                    },
                                    canDeleteChinese = !subtitleBusy && loaded?.baseDisplayCues?.hasTranslation() == true &&
                                        (loaded.generated || loaded.overlayOutputName != null),
                                    canDeleteOriginal = !subtitleBusy && loaded?.generated == true &&
                                        loaded.baseDisplayCues.hasTranslation() && loaded.editedCues.hasTranslation(),
                                    onDeleteChinese = { requestSubtitleDelete(SubtitleDeleteMode.CHINESE_ONLY) },
                                    onDeleteOriginal = { requestSubtitleDelete(SubtitleDeleteMode.ORIGINAL_ONLY) },
                                    onDelete = { requestSubtitleDelete(SubtitleDeleteMode.ALL_GENERATED) },
                                    onSeek = { viewModel.client.seekTo(it, clearLoopIfOutside = true) },
                                    onBookmarkCue = { cue ->
                                        val key = currentContentKey
                                        if (trialSession != null) {
                                            viewModel.showMessage(R.string.player_bookmark_trial_disabled)
                                        } else if (!key.isNullOrBlank()) {
                                            viewModel.addBookmarkAt(
                                                expectedContentKey = key,
                                                positionMs = cue.startMs,
                                                subtitleExcerpt = cue.line(effectiveDisplayMode).takeIf { it.isNotBlank() },
                                            )
                                        }
                                    },
                                    onBookmarkClip = { clipCues, note ->
                                        val key = currentContentKey
                                        if (trialSession != null) {
                                            viewModel.showMessage(R.string.player_bookmark_trial_disabled)
                                        } else if (!key.isNullOrBlank()) {
                                            viewModel.addSubtitleClipBookmark(
                                                expectedContentKey = key,
                                                cues = clipCues,
                                                displayMode = effectiveDisplayMode,
                                                note = note,
                                            )
                                        }
                                    },
                                    onAbLoopRange = { startMs, endMs ->
                                        viewModel.setAbLoopRange(startMs, endMs)
                                    },
                                    onOpenLibrarySearch = { queryText ->
                                        subtitleSearchInitialQuery = queryText
                                        subtitleSearchOpen = true
                                    },
                                    trackDurationMs = state.durationMs,
                                    onBack = { panels.showCover() },
                                    embedded = true,
                                    compactEmbedded = maxHeight < 160.dp || (layout.split && maxWidth < 420.dp),
                                    trackTitle = state.title,
                                    coverUri = state.coverUri,
                                    originalLanguageLabel = formatSubtitleLanguageLabel(loaded?.language),
                                    subtitleLoading = current != null && loaded == null,
                                    generatedEmpty = loaded?.generatedEmpty == true,
                                    canGenerate = current != null && loaded != null && !loaded.disabledByUser && !loaded.generatedEmpty,
                                    onGenerateTranslate = {
                                        openSubtitlePrep(
                                            translate = true,
                                            forceRegenerate = false,
                                            targetRow = current,
                                        )
                                    },
                                    onGenerateOriginal = {
                                        openSubtitlePrep(
                                            translate = false,
                                            forceRegenerate = false,
                                            targetRow = current,
                                        )
                                    },
                                    emptyNotice = loaded?.notice,
                                    emptyErrorNotice = failedReaderNotice,
                                    baseCueCount = loaded?.baseDisplayCues?.size ?: cues.size,
                                    displayOrdinals = loaded?.displayOrdinals ?: cues.indices.toList(),
                                    editedOrdinals = loaded?.editedOrdinals.orEmpty(),
                                    editScopeKey = loaded?.editScopeKey,
                                    editRevision = loaded?.baseDisplayRevision,
                                    unmatchedEdits = loaded?.unmatchedEdits.orEmpty(),
                                    onSaveCueEdit = { ordinal, text, translation ->
                                        loaded?.let { viewModel.saveSubtitleCueEdit(subtitleState.queueItemId, it, ordinal, text, translation) }
                                    },
                                    onResetCueEdit = { ordinal ->
                                        loaded?.let { viewModel.resetSubtitleCueEdit(subtitleState.queueItemId, it, ordinal) }
                                    },
                                    onDeleteUnmatchedEdit = { editId ->
                                        loaded?.let { viewModel.deleteUnmatchedSubtitleEdit(subtitleState.queueItemId, it, editId) }
                                    },
                                    onExportSubtitles = if (!canExportSubtitles) null else ({
                                        val snapshot = viewModel.buildSubtitleExportSnapshot()
                                        if (snapshot != null) {
                                            subtitleExportSnapshot = snapshot
                                        } else {
                                            viewModel.showMessage(R.string.player_subtitle_export_empty)
                                        }
                                    }),
                                )
                            }
                        }
                    },
                    queue = { queueContent(true) },
                )
                if (!layout.split && queueExpanded) {
                    ModalBottomSheet(
                        onDismissRequest = { panels.requestQueue(false) },
                        sheetState = queueSheet,
                        sheetGesturesEnabled = false,
                        dragHandle = null,
                        modifier = Modifier.imePadding(),
                    ) {
                        queueContent(false)
                    }
                }
            }
        }
    }
    playlistTrackId?.let { trackId ->
        val playlists by viewModel.editablePlaylists.collectAsStateWithLifecycle(initialValue = null)
        playlists?.let { choices ->
            PlaylistPickDialog(
                playlists = choices,
                onPick = { playlistId ->
                    playlistTrackId = null
                    viewModel.addToPlaylist(trackId, playlistId)
                },
                onCreateAndAdd = { name ->
                    playlistTrackId = null
                    viewModel.createPlaylistAndAdd(trackId, name)
                },
                onDismiss = { playlistTrackId = null },
            )
        }
    }

    if (sleepDialog) {
        SleepTimerDialog(
            onDismiss = { sleepDialog = false },
            onStartMinutes = viewModel::startSleepMinutes,
            onStartCustomMs = viewModel.client::startSleepTimer,
            onStartAtTrackEnd = viewModel::startSleepAtTrackEnd,
            onStartAtChapterEnd = viewModel::startSleepAtChapterEnd,
            sleepTimerState = sleepTimerState,
            remainingMs = remaining,
            hasChapters = chapters.isNotEmpty(),
            onCancelTimer = viewModel::cancelSleepTimer,
            bedtimeAnchor = bedtimeAnchor?.takeIf { trialSession == null },
            onRestoreBedtimeAnchor = viewModel::restoreBedtimeAnchor,
            onExtendTimer = viewModel::extendSleepTimer,
        )
    }
    if (audioTuningSheet) {
        AudioTuningSheet(
            repeatMode = repeatMode,
            onRepeatModeChange = viewModel::setRepeatMode,
            playbackSpeed = playbackSpeed,
            onPlaybackSpeedChange = viewModel::setPlaybackSpeed,
            channelMode = channelMode,
            channelStatus = channelStatus,
            onChannelModeChange = viewModel::setChannelMode,
            onBalanceChange = viewModel::setChannelBalance,
            onDismiss = { audioTuningSheet = false },
            abLoop = abLoopState,
            onSetAbLoopA = viewModel::setAbLoopA,
            onSetAbLoopB = viewModel::setAbLoopB,
            onClearAbLoop = viewModel::clearAbLoop,
            playbackTuning = playbackTuning,
            onPeakProtectionChange = viewModel::setPeakProtection,
            onLoudnessBoostEnabledChange = viewModel::setLoudnessBoostEnabled,
            onLoudnessBoostLevelMbChange = viewModel::setLoudnessBoostLevelMb,
            onPauseRewindEnabledChange = viewModel::setPauseRewindEnabled,
            onPauseRewindSecondsChange = viewModel::setPauseRewindSeconds,
            onSeekStepSecondsChange = viewModel::setSeekStepSeconds,
        )
    }
    if (bookmarksSheet) {
        BookmarksSheet(
            contentKey = currentContentKey,
            bookmarks = bookmarks,
            trialActive = trialSession != null,
            onJump = viewModel::jumpToBookmark,
            onAddBookmark = { note -> viewModel.addBookmark(note = note, expectedContentKey = currentContentKey) },
            onDeleteBookmark = viewModel::deleteBookmark,
            onEditBookmark = viewModel::editBookmark,
            onAbLoopBookmark = viewModel::setAbLoopRange,
            onExportBookmarks = {
                queueScope.launch {
                    val exported = viewModel.exportCurrentBookmarksText(state.title.takeIf { it.isNotBlank() })
                    if (exported.isNotBlank()) {
                        bookmarkExportText = exported
                    } else {
                        viewModel.showMessage(R.string.bookmark_export_empty)
                    }
                }
            },
            onDismiss = { bookmarksSheet = false },
        )
    }
    bookmarkExportText?.let { text ->
        BookmarkExportDialog(
            text = text,
            onDismiss = { bookmarkExportText = null },
        )
    }
    subtitleExportSnapshot?.let { snapshot ->
        SubtitleExportDialog(
            snapshot = snapshot,
            initialMode = effectiveDisplayMode,
            saveEnabled = pendingSave.value == null && !savingSubtitles,
            onSave = { format, mode, includeOffset ->
                if (pendingSave.value == null && !savingSubtitles) {
                    pendingSave.value = PendingSubtitleSave(snapshot, format, mode, includeOffset)
                    try {
                        createDocument.launch(suggestedSubtitleExportFileName(snapshot.trackTitle, format))
                        subtitleExportSnapshot = null
                    } catch (_: RuntimeException) {
                        pendingSave.consume()
                        viewModel.showMessage(R.string.player_subtitle_export_picker_unavailable)
                    }
                }
            },
            onShareStarted = viewModel::retainSubtitleShareDir,
            onShare = { format, mode, includeOffset ->
                viewModel.prepareSubtitleShareUri(snapshot, format, mode, includeOffset)
            },
            onReleaseShareDir = viewModel::releaseSubtitleShareDir,
            onDismiss = { subtitleExportSnapshot = null },
        )
    }
    if (subtitleSearchOpen) {
        SubtitleSearchSheet(
            initialQuery = subtitleSearchInitialQuery,
            workFolderId = (workReturnTarget as? WorkReturnTarget.Work)?.folderId,
            workTitle = null,
            defaultToCurrentWork = false,
            onSearch = viewModel::searchLibrarySubtitles,
            onJumpHit = viewModel::jumpToSubtitleHit,
            onDismiss = { subtitleSearchOpen = false },
        )
    }
    pendingClearBindingTrackId?.let { trackId ->
        ConfirmActionDialog(
            title = stringResource(R.string.player_clear_subtitle_binding),
            message = stringResource(R.string.player_clear_subtitle_binding_confirm),
            confirmLabel = stringResource(R.string.common_confirm),
            destructive = true,
            onConfirm = {
                pendingClearBindingTrackId = null
                viewModel.clearSubtitleBinding(trackId)
            },
            onDismiss = { pendingClearBindingTrackId = null },
        )
    }
    pendingAltRecovery?.let { altOption ->
        AltSourceRecoveryConfirmDialog(
            option = altOption,
            onConfirm = {
                pendingAltRecovery = null
                viewModel.applyRecoveryOption(altOption)
            },
            onDismiss = { pendingAltRecovery = null },
        )
    }
    if (confirmDesktopLock) {
        ConfirmActionDialog(
            title = stringResource(R.string.player_desktop_subtitle_lock_title),
            message = stringResource(viewModel.desktopLockExplanation),
            confirmLabel = stringResource(R.string.player_desktop_subtitle_lock_confirm),
            destructive = false,
            onConfirm = {
                confirmDesktopLock = false
                viewModel.setDesktopLocked(true)
            },
            onDismiss = { confirmDesktopLock = false },
        )
    }
    pickerRequest?.let { request ->
        val resolution = pickerResolution ?: SubtitlePickerResolution.Loading
        com.nanahoshi.audioplayer.ui.components.TrackSubtitlePickerSheet(
            track = (resolution as? SubtitlePickerResolution.Ready)?.track,
            trackTitle = pickerTitle.ifBlank { request.title },
            loading = resolution == SubtitlePickerResolution.Loading,
            actions = viewModel.subtitlePickerActions,
            onDismiss = {
                pickerRequest = null
                pickerTitle = ""
                pickerResolution = null
            },
        )
    }
    splitPreview?.let { preview ->
        ChapterSplitConfirmDialog(
            preview = preview,
            onConfirm = viewModel::confirmSplit,
            onDismiss = viewModel::dismissSplitPreview,
        )
    }
    splitTaskState?.let { task ->
        ChapterSplitProgressDialog(
            state = task,
            onCancel = viewModel::cancelSplit,
        )
    }
    subtitlePrepReadiness?.let { readiness ->
        val engineId = appGraph.credentials.resolvedWhisperModel()
        val endpoint = effectiveWhisperBase(engineId, appGraph.credentials.whisperBaseUrl(engineId))
        val effectiveTranslate = pendingSubtitlePlan?.wantTranslate ?: prepWantTranslate
        val effectiveForceRegenerate = pendingSubtitlePlan?.forceRegenerate ?: prepForceRegenerate
        fun parkAndNavigate(navigate: () -> Unit) {
            viewModel.parkPendingSubtitlePlan(
                ConfirmedSubtitlePlan(
                    target = readiness.target,
                    requestedAtMs = System.currentTimeMillis(),
                    wantTranslate = effectiveTranslate,
                    forceRegenerate = effectiveForceRegenerate,
                    engineId = engineId,
                    endpoint = endpoint,
                    saveToLibraryConfirmed = false,
                    cloudUploadConfirmed = false,
                    dlsiteMode = null,
                ),
            )
            awaitingSettingsReturn = true
            viewModel.dismissSubtitlePrep()
            navigate()
        }
        SubtitlePrepSheet(
            readiness = readiness,
            wantTranslate = effectiveTranslate,
            forceRegenerate = effectiveForceRegenerate,
            engineId = engineId,
            endpoint = endpoint,
            onConfirm = { plan ->
                notificationPermission.run {
                    localNetwork.run(readiness.needsLocalNetworkPermission || viewModel.generateNeedsLocalNetwork()) {
                        viewModel.executeConfirmedSubtitlePlan(plan)
                    }
                }
            },
            onDismiss = viewModel::dismissSubtitlePrep,
            onConfigureModel = { parkAndNavigate(onOpenModelSettings) },
            onConfigureTranslate = { parkAndNavigate(onOpenTranslateSettings) },
            onRequestLocalNetworkPermission = {
                localNetwork.run(true) {
                    viewModel.reinspectParkedSubtitlePrep(
                        translate = effectiveTranslate,
                        forceRegenerate = effectiveForceRegenerate,
                    )
                }
            },
        )
    }
    wrongTargetPrompt?.let { plan ->
        ConfirmActionDialog(
            title = stringResource(R.string.subtitle_prep_wrong_target_title),
            message = stringResource(R.string.subtitle_prep_wrong_target_message, plan.target.title),
            confirmLabel = stringResource(R.string.subtitle_prep_wrong_target_confirm),
            dismissLabel = stringResource(R.string.common_cancel),
            destructive = false,
            onConfirm = {
                notificationPermission.run {
                    viewModel.confirmWrongTargetExecution()
                }
            },
            onDismiss = viewModel::dismissWrongTargetPrompt,
        )
    }
}

@Composable
private fun SeekStepButton(
    forward: Boolean,
    seekStepSeconds: Int,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val contentDesc = stringResource(
        if (forward) R.string.a11y_seek_forward_seconds else R.string.a11y_seek_back_seconds,
        seekStepSeconds,
    )
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(48.dp),
    ) {
        if (seekStepSeconds == 15) {
            Icon(
                painter = painterResource(if (forward) R.drawable.ic_forward_15 else R.drawable.ic_replay_15),
                contentDescription = contentDesc,
                modifier = Modifier.size(28.dp),
            )
        } else {
            val icon = when (seekStepSeconds) {
                5 -> if (forward) Icons.Default.Forward5 else Icons.Default.Replay5
                30 -> if (forward) Icons.Default.Forward30 else Icons.Default.Replay30
                else -> if (forward) Icons.Default.Forward10 else Icons.Default.Replay10
            }
            Icon(
                imageVector = icon,
                contentDescription = contentDesc,
                modifier = Modifier.size(28.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrialSessionBanner(
    session: TrialSessionState,
    onReturn: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                StatusBadge(
                    text = stringResource(R.string.player_trial_badge),
                    tone = StatusTone.Active,
                )
                val returnDesc = stringResource(R.string.a11y_player_trial_return)
                AppOutlinedButton(
                    text = stringResource(R.string.player_trial_return),
                    onClick = onReturn,
                    compact = true,
                    modifier = Modifier.semantics { contentDescription = returnDesc },
                )
            }
            session.suspendedTitle?.takeIf { it.isNotBlank() }?.let { suspended ->
                Text(
                    text = suspended,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun formatRecoverySourceLabel(sourceLabel: String): String = when (sourceLabel.uppercase(java.util.Locale.ROOT)) {
    TrackSource.ASMR.name -> "asmr.one"
    TrackSource.DLSITE.name -> "DLsite"
    TrackSource.JAPANESE_ASMR.name -> "Japanese ASMR"
    TrackSource.BILIBILI.name -> stringResource(R.string.library_badge_bilibili)
    TrackSource.YOUTUBE.name -> stringResource(R.string.clipboard_source_youtube)
    TrackSource.LOCAL.name -> stringResource(R.string.online_source_local)
    else -> sourceLabel
}

@Composable
private fun AltSourceRecoveryConfirmDialog(
    option: PlaybackRecoveryOption.AltSourceTrack,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sourceDisplay = formatRecoverySourceLabel(option.sourceLabel)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.player_recovery_alt_confirm_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.player_recovery_alt_source_row, sourceDisplay),
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (option.workTitle.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.player_recovery_alt_work_row, option.workTitle),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (option.trackTitle.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.player_recovery_alt_track_row, option.trackTitle),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                option.durationDeltaMs?.takeIf { it > 0L }?.let { deltaMs ->
                    val deltaText = if (deltaMs in 1L..999L) {
                        stringResource(R.string.player_recovery_alt_duration_delta_subsecond)
                    } else {
                        formatDuration(deltaMs)
                    }
                    Text(
                        text = stringResource(R.string.player_recovery_alt_duration_delta, deltaText),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!option.sameVersion) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.player_recovery_alt_version_warning),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            AppPrimaryButton(
                text = stringResource(R.string.player_recovery_alt_confirm_action),
                onClick = onConfirm,
            )
        },
        dismissButton = {
            AppTextButton(
                text = stringResource(R.string.common_cancel),
                onClick = onDismiss,
            )
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlaybackErrorBanner(
    error: PlaybackPhase.Error,
    recoveryPlan: PlaybackRecoveryPlan?,
    onRetry: () -> Unit,
    onApplyLocalCopy: (PlaybackRecoveryOption.LocalCopy) -> Unit,
    onRequestAltSource: (PlaybackRecoveryOption.AltSourceTrack) -> Unit,
    onOpenWorkDetails: (PlaybackRecoveryOption.OpenWorkDetails) -> Unit,
    onDismissRecovery: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val options = recoveryPlan?.options.orEmpty()
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    Icons.Outlined.ErrorOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = error.message.ifBlank { stringResource(R.string.player_status_failed) },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (recoveryPlan != null) {
                    IconButton(onClick = onDismissRecovery) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = stringResource(R.string.a11y_player_recovery_dismiss),
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (error.retryable) {
                    AppTonalButton(
                        text = stringResource(R.string.common_retry),
                        onClick = onRetry,
                        leadingIcon = Icons.Default.Refresh,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                    )
                }
                options.forEach { option ->
                    when (option) {
                        is PlaybackRecoveryOption.LocalCopy -> {
                            val localCopyDesc = stringResource(R.string.a11y_player_play_local_copy)
                            AppOutlinedButton(
                                text = stringResource(R.string.player_recovery_local_copy),
                                onClick = { onApplyLocalCopy(option) },
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                modifier = Modifier.semantics { contentDescription = localCopyDesc },
                            )
                        }
                        is PlaybackRecoveryOption.AltSourceTrack -> {
                            AppOutlinedButton(
                                text = stringResource(
                                    R.string.player_recovery_alt_source_action,
                                    formatRecoverySourceLabel(option.sourceLabel),
                                ),
                                onClick = { onRequestAltSource(option) },
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            )
                        }
                        is PlaybackRecoveryOption.OpenWorkDetails -> {
                            AppOutlinedButton(
                                text = stringResource(R.string.player_recovery_open_work),
                                onClick = { onOpenWorkDetails(option) },
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SleepNoticeBanner(
    bedtimeAnchor: BedtimeAnchor?,
    onRestoreAnchor: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = if (bedtimeAnchor != null) MaterialTheme.shapes.large else CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = modifier.fillMaxWidth(),
    ) {
        if (bedtimeAnchor != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        Icons.Outlined.Timer,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.player_sleep_timer_notice_banner),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                val restoreDesc = stringResource(R.string.a11y_player_bedtime_anchor_restore)
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AppOutlinedButton(
                        text = stringResource(
                            R.string.player_bedtime_anchor_restore_short,
                            formatDuration(bedtimeAnchor.positionMs),
                        ),
                        onClick = onRestoreAnchor,
                        compact = true,
                        modifier = Modifier.semantics { contentDescription = restoreDesc },
                    )
                    AppOutlinedButton(
                        text = stringResource(R.string.player_got_it),
                        onClick = onDismiss,
                        compact = true,
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    Icons.Outlined.Timer,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.player_sleep_timer_notice_banner),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                AppOutlinedButton(
                    text = stringResource(R.string.player_got_it),
                    onClick = onDismiss,
                    compact = true,
                )
            }
        }
    }
}

internal fun formatSubtitleLanguageLabel(language: String?): String? {
    val raw = language.orEmpty().trim().replace('_', '-').removePrefix("ai-").removePrefix("AI-")
    if (raw.isEmpty()) return null
    val lower = raw.lowercase(java.util.Locale.ROOT)
    if (lower == "und" || lower == "auto" || lower == "unknown") return null
    val locale = java.util.Locale.forLanguageTag(raw)
    val langCode = locale.language.lowercase(java.util.Locale.ROOT)
    if (langCode.isEmpty() || langCode == "und") return null
    val display = locale.getDisplayLanguage(java.util.Locale.SIMPLIFIED_CHINESE).trim()
    return display.takeIf { it.isNotEmpty() && !it.equals(raw, ignoreCase = true) && !it.equals(langCode, ignoreCase = true) }
}
