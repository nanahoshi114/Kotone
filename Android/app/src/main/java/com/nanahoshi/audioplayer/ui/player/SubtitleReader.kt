package com.nanahoshi.audioplayer.ui.player

import com.nanahoshi.audioplayer.text.asString
import com.nanahoshi.audioplayer.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.lazy.items
import com.nanahoshi.audioplayer.data.db.DownloadStatus
import com.nanahoshi.audioplayer.data.matches
import com.nanahoshi.audioplayer.data.operation
import com.nanahoshi.audioplayer.data.SubtitleTask
import com.nanahoshi.audioplayer.playback.SubtitleLanguageDelete
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.horizontalScroll
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.nanahoshi.audioplayer.playback.SubtitleDisplayMode
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nanahoshi.audioplayer.playback.PlayerUiState
import com.nanahoshi.audioplayer.data.TaskKey
import com.nanahoshi.audioplayer.data.TaskKind
import com.nanahoshi.audioplayer.data.TaskProgressSnapshot
import com.nanahoshi.audioplayer.data.TrackSource
import com.nanahoshi.audioplayer.data.db.QueuedTrack
import com.nanahoshi.audioplayer.data.db.SubtitleCueEditEntity
import com.nanahoshi.audioplayer.data.db.TrackEntity
import com.nanahoshi.audioplayer.data.db.TranslateMark
import com.nanahoshi.audioplayer.data.db.WhisperJobEntity
import com.nanahoshi.audioplayer.data.fraction
import com.nanahoshi.audioplayer.japaneseasmr.JapaneseAsmrClient
import com.nanahoshi.audioplayer.text.PersistedErrors
import com.nanahoshi.audioplayer.playback.SubtitleCue
import com.nanahoshi.audioplayer.playback.displayedEmbeddedLyrics
import com.nanahoshi.audioplayer.playback.hasTranslation
import com.nanahoshi.audioplayer.playback.indexAt
import com.nanahoshi.audioplayer.playback.line
import com.nanahoshi.audioplayer.playback.playbackProgress
import com.nanahoshi.audioplayer.playback.playbackSeekPosition
import com.nanahoshi.audioplayer.playback.resolveCueEndMs
import com.nanahoshi.audioplayer.playback.searchSubtitleCues
import com.nanahoshi.audioplayer.playback.textAt
import com.nanahoshi.audioplayer.ui.components.AppOutlinedButton
import com.nanahoshi.audioplayer.ui.components.AppPrimaryButton
import com.nanahoshi.audioplayer.ui.components.AppTextButton
import com.nanahoshi.audioplayer.ui.components.AppTonalButton
import com.nanahoshi.audioplayer.ui.components.AppTopBar
import com.nanahoshi.audioplayer.ui.components.BookmarkEditDialog
import com.nanahoshi.audioplayer.ui.components.ConfirmActionDialog
import com.nanahoshi.audioplayer.ui.components.CoverImage
import com.nanahoshi.audioplayer.ui.components.DeleteSubtitleLanguageDialog
import com.nanahoshi.audioplayer.ui.components.EmptyState
import com.nanahoshi.audioplayer.ui.components.InfoNoticeDialog
import com.nanahoshi.audioplayer.ui.components.LoadingState
import com.nanahoshi.audioplayer.ui.components.ModalSheetHeader
import com.nanahoshi.audioplayer.ui.components.RoundedProgress
import com.nanahoshi.audioplayer.ui.components.SegmentedTabBar
import com.nanahoshi.audioplayer.ui.components.SourceBadge
import com.nanahoshi.audioplayer.ui.components.formatDuration
import com.nanahoshi.audioplayer.ui.components.highlightSubtitleText
import com.nanahoshi.audioplayer.ui.components.pressScale
import com.nanahoshi.audioplayer.ui.components.rememberLocalNetworkAccess
import com.nanahoshi.audioplayer.ui.theme.LocalDarkTheme
import com.nanahoshi.audioplayer.ui.theme.LocalReduceMotion
import com.nanahoshi.audioplayer.ui.theme.Motion
import com.nanahoshi.audioplayer.ui.theme.SubtitleLarge
import com.nanahoshi.audioplayer.ui.theme.SubtitleReader
import com.nanahoshi.audioplayer.ui.theme.pressSpec
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun SubtitleReader(
    mediaId: Long,
    cues: List<SubtitleCue>,
    positionMs: Long,
    displayMode: SubtitleDisplayMode,
    translating: Boolean,
    canDelete: Boolean,
    onDisplayMode: (SubtitleDisplayMode) -> Unit,
    onTranslate: () -> Unit,
    onStop: () -> Unit,
    polishing: Boolean,
    onPolish: () -> Unit,
    onStopPolish: () -> Unit,
    onDelete: () -> Unit,
    onSeek: (Long) -> Unit,
    onBack: () -> Unit,
    canTranslate: Boolean,
    readerFontScale: Float = 1f,
    readerLineSpacing: Float = 1f,
    embeddedPlainLyrics: String? = null,
    onReaderFontScale: (Float) -> Unit = {},
    onReaderLineSpacing: (Float) -> Unit = {},
    canAdjustOffset: Boolean = false,
    subtitleOffsetMs: Long = 0L,
    onAdjustOffset: (Long) -> Unit = {},
    onResetOffset: () -> Unit = {},
    onBookmarkCue: (SubtitleCue) -> Unit = {},
    onBookmarkClip: (List<SubtitleCue>, String) -> Unit = { _, _ -> },
    onAbLoopRange: (Long, Long) -> Unit = { _, _ -> },
    onOpenLibrarySearch: ((String) -> Unit)? = null,
    trackDurationMs: Long = 0L,
    whisperJob: WhisperJobEntity? = null,
    whisperProgress: TaskProgressSnapshot? = null,
    onStopWhisper: () -> Unit = {},
    canSelectSubtitle: Boolean = false,
    hasManualBinding: Boolean = false,
    disabledByUser: Boolean = false,
    canRegenerate: Boolean = false,
    onSelectSubtitle: () -> Unit = {},
    onRegenerate: () -> Unit = {},
    onClearBinding: () -> Unit = {},
    canDeleteChinese: Boolean = false,
    canDeleteOriginal: Boolean = false,
    onDeleteChinese: () -> Unit = {},
    onDeleteOriginal: () -> Unit = {},
    embedded: Boolean = false,
    trackTitle: String = "",
    coverUri: String? = null,
    compactEmbedded: Boolean = false,
    originalLanguageLabel: String? = null,
    subtitleLoading: Boolean = false,
    generatedEmpty: Boolean = false,
    canGenerate: Boolean = false,
    onGenerateTranslate: () -> Unit = {},
    onGenerateOriginal: () -> Unit = {},
    emptyNotice: String? = null,
    emptyErrorNotice: String? = null,
    onExportSubtitles: (() -> Unit)? = null,
    baseCueCount: Int = cues.size,
    displayOrdinals: List<Int> = cues.indices.toList(),
    editedOrdinals: Set<Int> = emptySet(),
    editScopeKey: String? = null,
    editRevision: String? = null,
    unmatchedEdits: List<SubtitleCueEditEntity> = emptyList(),
    onSaveCueEdit: (Int, String?, String?) -> Unit = { _, _, _ -> },
    onResetCueEdit: (Int) -> Unit = {},
    onDeleteUnmatchedEdit: (Long) -> Unit = {},
) {
    BackHandler(onBack = onBack)
    val listState = key(mediaId) { rememberLazyListState() }
    val follow = remember(mediaId) { SubtitleFollowState() }
    val active = cues.indexAt(positionMs)
    val anchor = follow.anchorIndex(cues, positionMs)
    val autoTranslating = whisperJob?.let { TranslateMark.isActive(it.translateStatus) } == true
    var placed by remember(mediaId) { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var styleDialog by remember(mediaId) { mutableStateOf(false) }
    var embeddedLyricsDialog by remember(mediaId) { mutableStateOf(false) }
    var manageDialog by remember(mediaId) { mutableStateOf(false) }
    var offsetBarExpanded by rememberSaveable(mediaId) { mutableStateOf(false) }
    var searchExpanded by rememberSaveable(mediaId) { mutableStateOf(false) }
    var searchQuery by rememberSaveable(mediaId) { mutableStateOf("") }
    var matchCursor by remember(mediaId) { mutableIntStateOf(0) }
    var lineActionIndex by remember(mediaId, editScopeKey, editRevision, displayOrdinals) { mutableStateOf<Int?>(null) }
    // Scope the saved-state slots too: rememberSaveable inputs alone reset live state,
    // but do not validate a restored draft against a different track or base revision.
    var editOrdinal by key(mediaId, editScopeKey, editRevision) {
        rememberSaveable { mutableIntStateOf(-1) }
    }
    var editField by key(mediaId, editScopeKey, editRevision) {
        rememberSaveable { mutableStateOf("") }
    }
    var editDraft by key(mediaId, editScopeKey, editRevision) {
        rememberSaveable { mutableStateOf("") }
    }
    var unmatchedDialog by key(mediaId, editScopeKey, editRevision) {
        rememberSaveable { mutableStateOf(false) }
    }
    var clipAnchorIndex by remember(mediaId) { mutableStateOf<Int?>(null) }
    var clipEndIndex by remember(mediaId) { mutableStateOf<Int?>(null) }
    var pendingClipBookmark by remember(mediaId) { mutableStateOf<List<SubtitleCue>?>(null) }
    val clipSelectionActive = clipAnchorIndex != null && cues.isNotEmpty()
    val clipRange: IntRange? = if (clipSelectionActive) {
        val a = clipAnchorIndex!!.coerceIn(0, cues.lastIndex)
        val b = (clipEndIndex ?: a).coerceIn(0, cues.lastIndex)
        minOf(a, b)..maxOf(a, b)
    } else {
        null
    }
    fun toggleSearchBar() {
        val next = !searchExpanded
        searchExpanded = next
        if (next) {
            offsetBarExpanded = false
            clipAnchorIndex = null
            clipEndIndex = null
            lineActionIndex = null
        }
    }
    fun toggleOffsetBar() {
        val next = !offsetBarExpanded
        offsetBarExpanded = next
        if (next) {
            searchExpanded = false
            clipAnchorIndex = null
            clipEndIndex = null
            lineActionIndex = null
        }
    }
    BackHandler(enabled = clipSelectionActive) {
        clipAnchorIndex = null
        clipEndIndex = null
    }
    BackHandler(enabled = !clipSelectionActive && searchExpanded) {
        searchExpanded = false
    }
    val hasTranslation = cues.hasTranslation()
    val effectiveMode = if (hasTranslation) displayMode else SubtitleDisplayMode.ORIGINAL
    val searchMatches = remember(cues, searchQuery, searchExpanded, effectiveMode) {
        if (searchExpanded && searchQuery.isNotBlank()) {
            searchSubtitleCues(cues, searchQuery, effectiveMode)
        } else {
            emptyList()
        }
    }
    val safeMatchCursor = if (searchMatches.isEmpty()) 0 else matchCursor.coerceIn(0, searchMatches.lastIndex)
    val focusedMatchCueIndex = searchMatches.getOrNull(safeMatchCursor)?.cueIndex
    val reduce = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    val scrolling = remember(follow) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && consumed.y != 0f) follow.onUserScroll()
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(searchMatches, safeMatchCursor, searchExpanded) {
        if (!searchExpanded || searchMatches.isEmpty()) return@LaunchedEffect
        val targetIndex = searchMatches[safeMatchCursor].cueIndex
        follow.onUserScroll()
        listState.centerOn(targetIndex, animated = !reduce)
    }
    LaunchedEffect(anchor, cues, follow.following, mediaId) {
        if (!follow.following || anchor < 0) return@LaunchedEffect
        listState.centerOn(anchor, animated = placed && !reduce)
        placed = true
    }
    val regenerateAllowed = canRegenerate && !disabledByUser
    val originalLabel = originalLanguageLabel?.takeIf { it.isNotBlank() }?.let {
        stringResource(R.string.player_original_with_lang, it)
    } ?: stringResource(R.string.player_japanese)
    val chineseLabel = stringResource(R.string.player_chinese)
    val bilingualLabel = stringResource(R.string.player_bilingual)
    val languageInMenu = embedded && compactEmbedded && hasTranslation
    val hasEmbeddedLyrics = displayedEmbeddedLyrics(embeddedPlainLyrics) != null
    val hasManageActions = regenerateAllowed || hasManualBinding || canDeleteChinese || canDeleteOriginal || canDelete
    val hasMenu = languageInMenu || hasEmbeddedLyrics || canSelectSubtitle || canAdjustOffset || cues.isNotEmpty() ||
        onExportSubtitles != null || hasManageActions
    val currentModeLabel = when (effectiveMode) {
        SubtitleDisplayMode.ORIGINAL -> originalLabel
        SubtitleDisplayMode.TRANSLATED -> chineseLabel
        SubtitleDisplayMode.BILINGUAL -> bilingualLabel
    }
    val nextMode = when (effectiveMode) {
        SubtitleDisplayMode.ORIGINAL -> SubtitleDisplayMode.TRANSLATED
        SubtitleDisplayMode.TRANSLATED -> SubtitleDisplayMode.BILINGUAL
        SubtitleDisplayMode.BILINGUAL -> SubtitleDisplayMode.ORIGINAL
    }
    val sharedGeneratedEdits = editScopeKey?.startsWith("generated:") == true
    val unmatchedEntryDesc = stringResource(R.string.a11y_subtitle_unmatched_edits)
    val resetEditDesc = stringResource(R.string.a11y_subtitle_reset_edit)
    val editedBadgeDesc = stringResource(R.string.a11y_subtitle_edited_badge)
    fun ordinalAt(index: Int): Int = displayOrdinals.getOrNull(index) ?: index
    fun openCueEdit(index: Int, original: Boolean) {
        val cue = cues.getOrNull(index) ?: return
        val ordinal = ordinalAt(index)
        if (ordinal !in 0 until baseCueCount) return
        lineActionIndex = null
        editOrdinal = ordinal
        editField = if (original) "original" else "translation"
        editDraft = if (original) cue.text else cue.translation.orEmpty()
    }
    LaunchedEffect(unmatchedEdits.isEmpty()) {
        if (unmatchedEdits.isEmpty()) unmatchedDialog = false
    }
    if (styleDialog) {
        ReaderStyleDialog(
            fontScale = readerFontScale,
            lineSpacing = readerLineSpacing,
            onFontScaleChange = onReaderFontScale,
            onLineSpacingChange = onReaderLineSpacing,
            onDismiss = { styleDialog = false },
        )
    }
    displayedEmbeddedLyrics(embeddedPlainLyrics)?.let { lyricsText ->
        if (embeddedLyricsDialog) {
            EmbeddedLyricsDialog(
                lyrics = lyricsText,
                fontScale = readerFontScale,
                lineSpacing = readerLineSpacing,
                onDismiss = { embeddedLyricsDialog = false },
            )
        }
    }
    if (manageDialog && hasManageActions) {
        SubtitleManageDialog(
            regenerateAllowed = regenerateAllowed,
            hasManualBinding = hasManualBinding,
            canDeleteChinese = canDeleteChinese,
            canDeleteOriginal = canDeleteOriginal,
            canDeleteGenerated = canDelete,
            onRegenerate = onRegenerate,
            onClearBinding = onClearBinding,
            onDeleteChinese = onDeleteChinese,
            onDeleteOriginal = onDeleteOriginal,
            onDeleteGenerated = onDelete,
            onDismiss = { manageDialog = false },
            canExport = onExportSubtitles != null,
            onExport = onExportSubtitles,
        )
    }
    if (editOrdinal in 0 until baseCueCount && editField.isNotEmpty()) {
        CueEditDialog(
            editOrdinal, editField, editDraft, cues.getOrNull(displayOrdinals.indexOf(editOrdinal)),
            trackDurationMs, sharedGeneratedEdits, onChange = { editDraft = it }, onSaveCueEdit = onSaveCueEdit,
            onDismiss = { editOrdinal = -1; editField = ""; editDraft = "" },
        )
    }
    if (unmatchedDialog) {
        UnmatchedEditsDialog(unmatchedEdits, trackDurationMs, onDeleteUnmatchedEdit) { unmatchedDialog = false }
    }
    lineActionIndex?.takeIf { it in cues.indices }?.let { idx ->
        val cue = cues[idx]
        val ordinal = ordinalAt(idx)
        val rowEdited = ordinal in editedOrdinals
        val cueStartMs = cue.startMs.coerceAtLeast(0L)
        val resolvedEndMs = resolveCueEndMs(cue.endMs, cueStartMs, trackDurationMs)
        AlertDialog(
            onDismissRequest = { lineActionIndex = null },
            title = { Text(stringResource(R.string.subtitle_line_action_title)) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = cue.line(effectiveMode),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (sharedGeneratedEdits) {
                        Text(
                            text = stringResource(R.string.subtitle_edit_generated_shared_notice),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    AppTonalButton(
                        text = stringResource(R.string.subtitle_line_edit_original),
                        enabled = editScopeKey != null,
                        onClick = { openCueEdit(idx, original = true) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    AppOutlinedButton(
                        text = stringResource(R.string.subtitle_line_edit_translation),
                        enabled = editScopeKey != null,
                        onClick = { openCueEdit(idx, original = false) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (rowEdited) {
                        AppOutlinedButton(
                            text = stringResource(R.string.subtitle_line_restore),
                            onClick = {
                                lineActionIndex = null
                                onResetCueEdit(ordinal)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics { contentDescription = resetEditDesc },
                        )
                    }
                    AppTonalButton(
                        text = stringResource(R.string.subtitle_line_bookmark),
                        onClick = {
                            lineActionIndex = null
                            if (resolvedEndMs != null) {
                                onBookmarkClip(listOf(cue), "")
                            } else {
                                onBookmarkCue(cue)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    AppOutlinedButton(
                        text = stringResource(R.string.subtitle_line_ab_loop),
                        enabled = resolvedEndMs != null,
                        onClick = {
                            lineActionIndex = null
                            if (resolvedEndMs != null) {
                                onAbLoopRange(cueStartMs, resolvedEndMs)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    AppOutlinedButton(
                        text = stringResource(R.string.subtitle_line_select_clip),
                        onClick = {
                            lineActionIndex = null
                            searchExpanded = false
                            offsetBarExpanded = false
                            clipAnchorIndex = idx
                            clipEndIndex = idx
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (unmatchedEdits.isNotEmpty()) {
                        AppOutlinedButton(
                            text = stringResource(R.string.subtitle_unmatched_entry, unmatchedEdits.size),
                            onClick = {
                                lineActionIndex = null
                                unmatchedDialog = true
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics { contentDescription = unmatchedEntryDesc },
                        )
                    }
                }
            },
            confirmButton = {
                AppTextButton(
                    text = stringResource(R.string.common_cancel),
                    onClick = { lineActionIndex = null },
                )
            },
        )
    }
    pendingClipBookmark?.let { clipCues ->
        BookmarkEditDialog(
            initialNote = "",
            title = stringResource(R.string.subtitle_clip_bookmark),
            onSave = { note ->
                onBookmarkClip(clipCues, note)
                pendingClipBookmark = null
                clipAnchorIndex = null
                clipEndIndex = null
            },
            onDismiss = { pendingClipBookmark = null },
        )
    }
    if (compactEmbedded && offsetBarExpanded && canAdjustOffset) {
        AlertDialog(
            onDismissRequest = { offsetBarExpanded = false },
            confirmButton = {
                AppPrimaryButton(
                    text = stringResource(R.string.common_done),
                    onClick = { offsetBarExpanded = false },
                )
            },
            text = {
                SubtitleOffsetInlineBar(
                    offsetMs = subtitleOffsetMs,
                    onAdjust = onAdjustOffset,
                    onReset = onResetOffset,
                    onClose = { offsetBarExpanded = false },
                    compact = false,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        )
    }
    Column(Modifier.fillMaxSize()) {
        if (embedded) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = if (compactEmbedded) 0.dp else 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.Default.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.a11y_show_cover),
                    )
                }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(MaterialTheme.shapes.small)
                        .clickable(onClickLabel = stringResource(R.string.a11y_show_cover), onClick = onBack)
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CoverImage(
                        coverUri,
                        size = 40.dp,
                        shape = MaterialTheme.shapes.small,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = trackTitle.ifBlank { stringResource(R.string.player_subtitles) },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (cues.isNotEmpty() && !compactEmbedded) {
                    IconButton(onClick = ::toggleSearchBar) {
                        Icon(
                            Icons.Default.Search,
                            contentDescription = stringResource(R.string.a11y_subtitle_search_open),
                            tint = if (searchExpanded) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
                if (canAdjustOffset && !compactEmbedded) {
                    IconButton(onClick = ::toggleOffsetBar) {
                        Icon(
                            Icons.Default.Tune,
                            contentDescription = stringResource(R.string.a11y_subtitle_offset_toggle),
                            tint = if (offsetBarExpanded || subtitleOffsetMs != 0L) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
                SubtitleActionCluster(
                    polishing = polishing,
                    translating = translating,
                    whisperActive = whisperJob != null || autoTranslating,
                    hasTranslation = hasTranslation,
                    canStartTranslation = cues.isNotEmpty() && canTranslate,
                    onStopPolish = onStopPolish,
                    onStop = onStop,
                    onStopWhisper = onStopWhisper,
                    onPolish = onPolish,
                    onTranslate = onTranslate,
                    hasMenu = hasMenu,
                    menuExpanded = menu,
                    onOpenMenu = { menu = true },
                    onDismissMenu = { menu = false },
                    canSelectSubtitle = canSelectSubtitle,
                    canAdjustOffset = canAdjustOffset,
                    showSearchOption = cues.isNotEmpty(),
                    showStyleOption = cues.isNotEmpty() || hasEmbeddedLyrics,
                    hasManageActions = hasManageActions,
                    onSelectSubtitle = onSelectSubtitle,
                    onToggleSearch = ::toggleSearchBar,
                    onToggleOffsetBar = ::toggleOffsetBar,
                    onOpenStyleDialog = { styleDialog = true },
                    onOpenManageDialog = { manageDialog = true },
                    showExportOption = onExportSubtitles != null,
                    onExportSubtitles = { onExportSubtitles?.invoke() },
                    showEmbeddedLyricsOption = hasEmbeddedLyrics,
                    onOpenEmbeddedLyrics = { embeddedLyricsDialog = true },
                    languageOption = if (languageInMenu) {
                        {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.player_subtitle_display_mode, currentModeLabel)) },
                                onClick = {
                                    menu = false
                                    onDisplayMode(nextMode)
                                },
                            )
                        }
                    } else null,
                )
            }
        } else {
            AppTopBar(
                title = stringResource(R.string.player_subtitles),
                onBack = onBack,
                actions = {
                    if (cues.isNotEmpty()) {
                        IconButton(onClick = ::toggleSearchBar) {
                            Icon(
                                Icons.Default.Search,
                                contentDescription = stringResource(R.string.a11y_subtitle_search_open),
                                tint = if (searchExpanded) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                    if (canAdjustOffset) {
                        IconButton(onClick = ::toggleOffsetBar) {
                            Icon(
                                Icons.Default.Tune,
                                contentDescription = stringResource(R.string.a11y_subtitle_offset_toggle),
                                tint = if (offsetBarExpanded || subtitleOffsetMs != 0L) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                    SubtitleActionCluster(
                        polishing = polishing,
                        translating = translating,
                        whisperActive = whisperJob != null || autoTranslating,
                        hasTranslation = hasTranslation,
                        canStartTranslation = cues.isNotEmpty() && canTranslate,
                        onStopPolish = onStopPolish,
                        onStop = onStop,
                        onStopWhisper = onStopWhisper,
                        onPolish = onPolish,
                        onTranslate = onTranslate,
                        hasMenu = hasMenu,
                        menuExpanded = menu,
                        onOpenMenu = { menu = true },
                        onDismissMenu = { menu = false },
                        canSelectSubtitle = canSelectSubtitle,
                        canAdjustOffset = canAdjustOffset,
                        showSearchOption = cues.isNotEmpty(),
                        showStyleOption = cues.isNotEmpty() || hasEmbeddedLyrics,
                        hasManageActions = hasManageActions,
                        onSelectSubtitle = onSelectSubtitle,
                        onToggleSearch = ::toggleSearchBar,
                        onToggleOffsetBar = ::toggleOffsetBar,
                        onOpenStyleDialog = { styleDialog = true },
                        onOpenManageDialog = { manageDialog = true },
                        showExportOption = onExportSubtitles != null,
                        onExportSubtitles = { onExportSubtitles?.invoke() },
                        showEmbeddedLyricsOption = hasEmbeddedLyrics,
                        onOpenEmbeddedLyrics = { embeddedLyricsDialog = true },
                    )
                },
            )
        }
        if (unmatchedEdits.isNotEmpty()) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (compactEmbedded) 8.dp else 16.dp, vertical = 4.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Default.Warning,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.subtitle_unmatched_entry, unmatchedEdits.size),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    AppTextButton(
                        text = stringResource(R.string.subtitle_unmatched_view),
                        onClick = { unmatchedDialog = true },
                        modifier = Modifier.semantics {
                            contentDescription = unmatchedEntryDesc
                        },
                    )
                }
            }
        }
        if (hasTranslation && !languageInMenu) {
            SegmentedTabBar(
                options = listOf(
                    SubtitleDisplayMode.ORIGINAL,
                    SubtitleDisplayMode.TRANSLATED,
                    SubtitleDisplayMode.BILINGUAL,
                ),
                selected = effectiveMode,
                label = { mode ->
                    when (mode) {
                        SubtitleDisplayMode.ORIGINAL -> originalLabel
                        SubtitleDisplayMode.TRANSLATED -> chineseLabel
                        SubtitleDisplayMode.BILINGUAL -> bilingualLabel
                    }
                },
                onSelect = onDisplayMode,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        AnimatedVisibility(
            visible = !compactEmbedded && offsetBarExpanded && canAdjustOffset,
            enter = if (reduce) EnterTransition.None else expandVertically() + fadeIn(),
            exit = if (reduce) ExitTransition.None else shrinkVertically() + fadeOut(),
        ) {
            SubtitleOffsetInlineBar(
                offsetMs = subtitleOffsetMs,
                onAdjust = onAdjustOffset,
                onReset = onResetOffset,
                onClose = { offsetBarExpanded = false },
                compact = compactEmbedded,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (compactEmbedded) 8.dp else 16.dp, vertical = if (compactEmbedded) 2.dp else 4.dp),
            )
        }
        AnimatedVisibility(
            visible = searchExpanded && cues.isNotEmpty(),
            enter = if (reduce) EnterTransition.None else expandVertically() + fadeIn(),
            exit = if (reduce) ExitTransition.None else shrinkVertically() + fadeOut(),
        ) {
            SubtitleInlineSearchBar(
                query = searchQuery,
                onQueryChange = {
                    searchQuery = it
                    matchCursor = 0
                },
                matchCount = searchMatches.size,
                currentIndex = safeMatchCursor,
                onPrev = {
                    if (searchMatches.isNotEmpty()) {
                        matchCursor = (safeMatchCursor - 1 + searchMatches.size) % searchMatches.size
                    }
                },
                onNext = {
                    if (searchMatches.isNotEmpty()) {
                        matchCursor = (safeMatchCursor + 1) % searchMatches.size
                    }
                },
                onOpenLibrarySearch = onOpenLibrarySearch?.let { open -> { open(searchQuery.trim()) } },
                onClose = { searchExpanded = false },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (compactEmbedded) 8.dp else 16.dp, vertical = 4.dp),
            )
        }
        AnimatedVisibility(
            visible = clipRange != null,
            enter = if (reduce) EnterTransition.None else expandVertically() + fadeIn(),
            exit = if (reduce) ExitTransition.None else shrinkVertically() + fadeOut(),
        ) {
            clipRange?.let { range ->
                val selectedCues = cues.subList(range.first, range.last + 1)
                val startMs = selectedCues.first().startMs.coerceAtLeast(0L)
                val rawEndMs = selectedCues.maxOf { it.endMs }
                val resolvedEndMs = resolveCueEndMs(rawEndMs, startMs, trackDurationMs)
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = if (compactEmbedded) 8.dp else 16.dp, vertical = 4.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = if (resolvedEndMs != null) {
                                stringResource(
                                    R.string.subtitle_clip_selected_count,
                                    selectedCues.size,
                                    formatDuration(startMs),
                                    formatDuration(resolvedEndMs),
                                )
                            } else {
                                stringResource(
                                    R.string.subtitle_clip_selected_count_start_only,
                                    selectedCues.size,
                                    formatDuration(startMs),
                                )
                            },
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            AppOutlinedButton(
                                text = stringResource(R.string.subtitle_clip_bookmark),
                                onClick = {
                                    pendingClipBookmark = selectedCues.toList()
                                },
                                compact = true,
                            )
                            AppOutlinedButton(
                                text = stringResource(R.string.subtitle_clip_ab_loop),
                                enabled = resolvedEndMs != null,
                                onClick = {
                                    if (resolvedEndMs != null) {
                                        onAbLoopRange(startMs, resolvedEndMs)
                                    }
                                    clipAnchorIndex = null
                                    clipEndIndex = null
                                },
                                compact = true,
                            )
                            AppOutlinedButton(
                                text = stringResource(R.string.common_cancel),
                                onClick = {
                                    clipAnchorIndex = null
                                    clipEndIndex = null
                                },
                                compact = true,
                            )
                        }
                    }
                }
            }
        }
        if (cues.isEmpty()) {
            if (whisperJob != null) {
                Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    WhisperProgress(
                        job = whisperJob,
                        progress = whisperProgress,
                        onStop = onStopWhisper,
                    )
                }
            } else if (disabledByUser) {
                EmptyState(
                    title = stringResource(R.string.player_subtitles),
                    message = stringResource(R.string.player_subtitle_disabled_notice),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            } else if (subtitleLoading) {
                Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    LoadingState()
                }
            } else if (generatedEmpty) {
                EmptyState(
                    title = stringResource(R.string.player_subtitle_empty_title),
                    message = stringResource(R.string.player_no_voice),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            } else if (!canGenerate && !canSelectSubtitle) {
                EmptyState(
                    title = stringResource(R.string.player_subtitle_empty_title),
                    message = emptyErrorNotice ?: emptyNotice ?: stringResource(R.string.player_subtitle_empty_message),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            } else {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = if (compactEmbedded) 12.dp else 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (!compactEmbedded) {
                        Icon(
                            Icons.Outlined.Subtitles,
                            contentDescription = null,
                            modifier = Modifier.size(48.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = stringResource(R.string.player_subtitle_empty_title),
                        style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = if (compactEmbedded) 0.dp else 12.dp),
                    )
                    val messageText = emptyErrorNotice ?: emptyNotice ?: stringResource(R.string.player_subtitle_empty_message)
                    val messageColor = if (emptyErrorNotice != null) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Text(
                        text = messageText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = messageColor,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (canGenerate) {
                            AppTonalButton(
                                text = stringResource(R.string.player_generate_subtitle_translate),
                                onClick = onGenerateTranslate,
                            )
                            AppOutlinedButton(
                                text = stringResource(R.string.player_generate_subtitle),
                                onClick = onGenerateOriginal,
                            )
                        }
                        if (canSelectSubtitle) {
                            AppOutlinedButton(
                                text = stringResource(R.string.player_choose_subtitle),
                                onClick = onSelectSubtitle,
                            )
                        }
                    }
                }
            }
        } else {
            val featherModifier = if (embedded) {
                Modifier
                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                    .drawWithContent {
                        drawContent()
                        val edgePx = 24.dp.toPx().coerceAtMost(size.height / 4f)
                        if (edgePx > 0f && size.height > edgePx * 2f) {
                            drawRect(
                                brush = Brush.verticalGradient(
                                    0f to Color.Transparent,
                                    (edgePx / size.height) to Color.Black,
                                    (1f - edgePx / size.height) to Color.Black,
                                    1f to Color.Transparent,
                                ),
                                blendMode = BlendMode.DstIn,
                            )
                        }
                    }
            } else {
                Modifier
            }
            val scaledStyle = SubtitleReader.copy(
                fontSize = SubtitleReader.fontSize * readerFontScale.coerceIn(0.75f, 2f),
                lineHeight = SubtitleReader.lineHeight * readerFontScale.coerceIn(0.75f, 2f) * readerLineSpacing.coerceIn(0.75f, 2f),
            )
            val secondaryStyle = scaledStyle.copy(
                fontSize = scaledStyle.fontSize * 0.88f,
                lineHeight = scaledStyle.lineHeight * 0.92f,
            )
            val lineActionsLabel = stringResource(R.string.a11y_subtitle_line_actions)
            val highlightStyle = SpanStyle(
                background = MaterialTheme.colorScheme.primaryContainer,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                fontWeight = FontWeight.SemiBold,
            )
            val activeSearchQuery = if (searchExpanded) searchQuery.trim() else ""
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .then(featherModifier)
                        .nestedScroll(scrolling),
                    contentPadding = PaddingValues(
                        top = if (embedded && !compactEmbedded) 24.dp else 8.dp,
                        bottom = if (compactEmbedded) 48.dp else 72.dp,
                    ),
                ) {
                    itemsIndexed(cues, key = { index, cue -> "$index-${cue.startMs}" }) { index, cue ->
                        val current = index == active
                        val isClipSelected = clipRange != null && index in clipRange
                        val isFocusedMatch = focusedMatchCueIndex == index
                        val rowOrdinal = ordinalAt(index)
                        val rowEdited = rowOrdinal in editedOrdinals
                        val color by animateColorAsState(
                            targetValue = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                            animationSpec = if (reduce) snap() else tween(Motion.medium, easing = Motion.enter),
                            label = "cueColor",
                        )
                        val rowBackground = when {
                            isClipSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
                            isFocusedMatch -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.35f)
                            else -> Color.Transparent
                        }
                        val trimmedOriginal = cue.text.trim()
                        val trimmedTranslation = cue.translation?.trim().orEmpty()
                        val showBilingualPair = effectiveMode == SubtitleDisplayMode.BILINGUAL &&
                            trimmedTranslation.isNotEmpty() &&
                            trimmedOriginal.isNotEmpty() &&
                            trimmedTranslation != trimmedOriginal
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .background(rowBackground)
                                .combinedClickable(
                                    onClick = {
                                        if (clipSelectionActive) {
                                            clipEndIndex = index
                                        } else {
                                            onSeek(cue.startMs)
                                        }
                                    },
                                    onLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        searchExpanded = false
                                        offsetBarExpanded = false
                                        lineActionIndex = index
                                    },
                                    onLongClickLabel = lineActionsLabel,
                                )
                                .padding(horizontal = 24.dp, vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                        ) {
                            if (rowEdited) {
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.semantics {
                                        contentDescription = editedBadgeDesc
                                    },
                                ) {
                                    Text(
                                        text = stringResource(R.string.subtitle_edit_badge),
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            if (showBilingualPair) {
                                Text(
                                    text = if (activeSearchQuery.isNotEmpty()) {
                                        highlightSubtitleText(trimmedOriginal, activeSearchQuery, highlightStyle)
                                    } else {
                                        androidx.compose.ui.text.AnnotatedString(trimmedOriginal)
                                    },
                                    color = color,
                                    fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                                    style = scaledStyle,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Text(
                                    text = if (activeSearchQuery.isNotEmpty()) {
                                        highlightSubtitleText(trimmedTranslation, activeSearchQuery, highlightStyle)
                                    } else {
                                        androidx.compose.ui.text.AnnotatedString(trimmedTranslation)
                                    },
                                    color = color.copy(alpha = if (current) 0.9f else 0.78f),
                                    fontWeight = FontWeight.Normal,
                                    style = secondaryStyle,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else {
                                val lineText = cue.line(effectiveMode)
                                Text(
                                    text = if (activeSearchQuery.isNotEmpty()) {
                                        highlightSubtitleText(lineText, activeSearchQuery, highlightStyle)
                                    } else {
                                        androidx.compose.ui.text.AnnotatedString(lineText)
                                    },
                                    color = color,
                                    fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                                    style = scaledStyle,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
                if (!follow.following) {
                    AppTonalButton(
                        text = stringResource(R.string.player_back_to_current),
                        onClick = follow::resume,
                        modifier = if (compactEmbedded) {
                            Modifier.align(Alignment.BottomEnd).padding(horizontal = 12.dp)
                        } else {
                            Modifier.align(Alignment.BottomCenter).padding(12.dp)
                        },
                    )
                }
            }
        }
    }
}
