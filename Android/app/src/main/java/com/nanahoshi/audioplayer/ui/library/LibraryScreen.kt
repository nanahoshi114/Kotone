package com.nanahoshi.audioplayer.ui.library

import com.nanahoshi.audioplayer.R
import androidx.compose.ui.res.stringResource
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.key
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nanahoshi.audioplayer.playback.playbackProgress
import com.nanahoshi.audioplayer.ui.components.AppOutlinedButton
import com.nanahoshi.audioplayer.ui.components.AppPrimaryButton
import com.nanahoshi.audioplayer.ui.components.AppTextButton
import com.nanahoshi.audioplayer.ui.components.AppTonalIconButton
import com.nanahoshi.audioplayer.ui.components.CoverImage
import com.nanahoshi.audioplayer.ui.components.EmptyState
import com.nanahoshi.audioplayer.ui.components.LoadingState
import com.nanahoshi.audioplayer.ui.components.ModalSheetHeader
import com.nanahoshi.audioplayer.ui.components.SearchField
import com.nanahoshi.audioplayer.ui.components.SelectionTopBar
import com.nanahoshi.audioplayer.ui.components.TopBarOverride
import com.nanahoshi.audioplayer.ui.components.formatDuration
import com.nanahoshi.audioplayer.ui.components.pressScale
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nanahoshi.audioplayer.data.db.LibraryFileEntity
import com.nanahoshi.audioplayer.data.db.TrackEntity
import com.nanahoshi.audioplayer.ui.CollapsingTop
import com.nanahoshi.audioplayer.ui.canCollapseHeader
import com.nanahoshi.audioplayer.ui.rememberNotificationPermissionRequester
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun LibraryScreen(
    topBarOwnerKey: String,
    onOpenPreview: (Long) -> Unit,
    onOpenLibraryWork: (Long) -> Unit,
    onOpenBiliVideo: (Long) -> Unit,
    onImportOnline: () -> Unit,
    onOpenBiliVideoTrack: (Long, Long) -> Unit = { id, _ -> onOpenBiliVideo(id) },
    onVerifyJaDownload: (String) -> Unit = {},
    onLookupOnlineRj: (String) -> Unit = {},
    onManualImport: (String) -> Unit = {},
    viewModel: LibraryViewModel = viewModel(),
) {
    val loaded by viewModel.listing.collectAsStateWithLifecycle()
    val sort by viewModel.sort.collectAsStateWithLifecycle()
    val sourceFilter by viewModel.sourceFilter.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val onlineRjSuggestion by viewModel.onlineRjSuggestion.collectAsStateWithLifecycle()
    val continueListeningWorks by viewModel.continueListeningWorks.collectAsStateWithLifecycle()
    val notificationPermission = rememberNotificationPermissionRequester()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle(emptyList())
    val biliAuthors by viewModel.biliAuthors.collectAsStateWithLifecycle()
    val currentFolder by viewModel.currentFolder.collectAsStateWithLifecycle(null)
    val folderId by viewModel.currentFolderId.collectAsStateWithLifecycle()
    val pendingLibraryFolder by viewModel.pendingLibraryFolder.collectAsStateWithLifecycle()
    LaunchedEffect(pendingLibraryFolder?.token) {
        pendingLibraryFolder?.let(viewModel::consumePendingLibraryFolder)
    }
    val offline by viewModel.offlineOnly.collectAsStateWithLifecycle()
    val subtitlesOnly by viewModel.withSubtitlesOnly.collectAsStateWithLifecycle()
    val completionFilter by viewModel.completionFilter.collectAsStateWithLifecycle()
    val activeFacet by viewModel.activeFacet.collectAsStateWithLifecycle()
    val availableFacets by viewModel.availableFacets.collectAsStateWithLifecycle()
    val listKey = libraryListKey(folderId, sourceFilter, searchQuery).copy(
        offlineOnly = offline, withSubtitlesOnly = subtitlesOnly,
    )
    val result = loaded?.takeIf { it.key == listKey }
    val listing = result?.listing
    val folders = listing?.folders.orEmpty()
    val entries = listing?.entries.orEmpty()
    val isEmpty = listing != null && folders.isEmpty() && entries.isEmpty()
    val cachePrompt by viewModel.cachePrompt.collectAsStateWithLifecycle()
    val pendingAudioDelete by viewModel.pendingAudioDelete.collectAsStateWithLifecycle()
    val selectedTracks by viewModel.selectedTrackIds.collectAsStateWithLifecycle()
    val selectedFolders by viewModel.selectedFolderIds.collectAsStateWithLifecycle()
    val selectedFiles by viewModel.selectedFileIds.collectAsStateWithLifecycle()
    val workFileSource by viewModel.workFileSource.collectAsStateWithLifecycle()
    val selecting = selectedTracks.isNotEmpty() || selectedFolders.isNotEmpty() || selectedFiles.isNotEmpty()
    var selectionPlan by remember { mutableStateOf<LibrarySelectionPlan?>(null) }
    LaunchedEffect(selecting, selectedTracks, selectedFolders, selectedFiles, folderId, sourceFilter, workFileSource) {
        selectionPlan = if (selecting) withContext(Dispatchers.IO) { viewModel.selectionPlan() } else null
    }
    val selectedLocalRemoval by viewModel.selectedLocalRemoval.collectAsStateWithLifecycle()
    val removalSelection = LibraryViewModel.LocalRemovalSelection(selectedTracks, selectedFolders, selectedFiles, workFileSource)
    val removalPlan = selectedLocalRemoval?.takeIf { it.first == removalSelection }?.second
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var expandedWorkHits by remember(searchQuery) { mutableStateOf(emptySet<Long>()) }
    var importSheetOpen by remember { mutableStateOf(false) }
    var filterSheetOpen by rememberSaveable { mutableStateOf(false) }
    var facetSheetOpen by rememberSaveable { mutableStateOf(false) }
    var returnToFilterSheetAfterFacets by rememberSaveable { mutableStateOf(false) }
    var manualImportOpen by rememberSaveable { mutableStateOf(false) }
    var manualImportInput by remember { mutableStateOf("") }
    var pickingPlaylist by remember { mutableStateOf(false) }
    var pendingTree by remember { mutableStateOf<Uri?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmFolderDelete by remember { mutableStateOf<Long?>(null) }
    var recognizeFolder by remember { mutableStateOf<Long?>(null) }
    var recognizeCode by remember { mutableStateOf("") }
    var importKeepStructure by rememberSaveable { mutableStateOf(true) }
    var confirmTrackDelete by remember { mutableStateOf<TrackEntity?>(null) }
    var confirmFileDelete by remember { mutableStateOf<LibraryFileEntity?>(null) }
    var bindingTrack by remember { mutableStateOf<TrackEntity?>(null) }
    var bindingSubtitleFile by remember { mutableStateOf<LibraryFileEntity?>(null) }

    val removalPolicy by viewModel.removalPolicy.collectAsStateWithLifecycle()
    val canRemoveSelection by viewModel.canRemoveSelection.collectAsStateWithLifecycle()
    val listState = viewModel.listState(listKey)
    var importWidth by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current
    val fabExpanded by remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset < 48 }
    }
    var trail by rememberSaveable(stateSaver = LibraryTrailSaver) { mutableStateOf(listOf<LibraryCrumb>()) }
    if (selecting) {
        val selectedCount = selectedTracks.size + selectedFolders.size + selectedFiles.size
        TopBarOverride(topBarOwnerKey) {
            SelectionTopBar(
                count = selectedCount,
                onClose = viewModel::clearSelection,
                actions = buildLibrarySelectionActions(
                    context = context,
                    includeAudioActions = selectionPlan?.includeAudioActions ?: false,
                    removalPlan = removalPlan,
                    canRemoveFromLibrary = canRemoveSelection,
                    onPlayNext = viewModel::playNextSelection,
                    onAppend = viewModel::appendSelection,
                    onDownload = { notificationPermission.run { viewModel.downloadSelection() } },
                    onPickPlaylist = { pickingPlaylist = true },
                    onDeleteDownloaded = { plan -> viewModel.deleteDownloadedSelection(removalSelection, plan) },
                    onRemoveFromLibrary = { confirmDelete = true },
                    selectionPlan = selectionPlan,
                ),
            )
        }
    }
    androidx.compose.runtime.LaunchedEffect(currentFolder?.id, currentFolder?.name) {
        trail = libraryTrail(trail, currentFolder)
    }

    BackHandler(enabled = folderId != null && !selecting) { viewModel.up() }
    BackHandler(enabled = selecting) { viewModel.clearSelection() }

    var repairTarget by rememberSaveable { mutableStateOf<Long?>(null) }
    val repairFile = rememberLauncherForActivityResult(OpenPersistableDocument()) { uri ->
        if (uri != null) repairTarget?.let {
            viewModel.repairTrack(it, uri)
        }
        repairTarget = null
    }
    val scanReport by viewModel.scanReport.collectAsStateWithLifecycle()
    scanReport?.let { report ->
        AlertDialog(
            onDismissRequest = { viewModel.scanReport.value = null },
            title = { Text(stringResource(R.string.library_saf_scan)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.library_saf_result, report.unchanged, report.added,
                        report.repaired.size, report.missing.size))
                    for (track in report.missing) {
                        AppOutlinedButton(
                            text = stringResource(R.string.library_saf_fix_title, track.title),
                            onClick = {
                                repairTarget = track.id
                                viewModel.scanReport.value = null
                                repairFile.launch(arrayOf("audio/*"))
                            },
                        )
                    }
                }
            },
            confirmButton = {
                AppTextButton(text = stringResource(R.string.common_close), onClick = { viewModel.scanReport.value = null })
            },
        )
    }
    val repairFolder = rememberLauncherForActivityResult(OpenPersistableTree()) { uri ->
        if (uri != null) repairTarget?.let {
            viewModel.scanFolder(it, uri)
        }
        repairTarget = null
    }
    val openFile = rememberLauncherForActivityResult(OpenPersistableDocument()) { uri ->
        if (uri != null) {
            viewModel.importFile(uri, play = false)
        }
    }
    val openFolder = rememberLauncherForActivityResult(OpenPersistableTree()) { uri ->
        if (uri != null) {
            pendingTree = uri
        }
    }

    val isRoot = folderId == null
    val activeFilterCount = countActiveLibraryFilters(
        isRoot = isRoot,
        sourceFilter = sourceFilter,
        offlineOnly = offline,
        withSubtitlesOnly = subtitlesOnly,
        completionFilter = completionFilter,
        activeFacet = activeFacet,
    )
    val hasActiveFilters = activeFilterCount > 0
    val clearFiltersAction: () -> Unit = {
        viewModel.clearExtraFilters()
        if (isRoot) {
            viewModel.setSourceFilter(LibrarySourceFilter.ALL)
            viewModel.setCompletionFilter(WorkCompletionFilter.ALL)
            viewModel.setFacetFilter(null)
        }
    }

    Box(Modifier.fillMaxSize()) {
    CollapsingTop(
        resetKey = folderId,
        isEmpty = isEmpty,
        canCollapse = { collapsedPx ->
            listing == null || listState.canCollapseHeader(collapsedPx)
        },
        header = {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SearchField(
                    value = searchQuery,
                    onValueChange = viewModel::updateSearch,
                    placeholder = stringResource(if (isRoot) R.string.library_search_hint_root else R.string.library_search_hint_folder),
                    modifier = Modifier.weight(1f),
                )
                LibraryFilterButton(
                    activeCount = activeFilterCount,
                    onClick = { filterSheetOpen = true },
                )
                LibrarySortMenu(sort, viewModel::setSort)
            }
            if (activeFilterCount > 0) {
                LibraryActiveFiltersRow(
                    isRoot = isRoot,
                    sourceFilter = sourceFilter,
                    offlineOnly = offline,
                    withSubtitlesOnly = subtitlesOnly,
                    completionFilter = completionFilter,
                    activeFacet = activeFacet,
                    activeFilterCount = activeFilterCount,
                    onSelectSource = viewModel::setSourceFilter,
                    onClearOffline = { viewModel.setOfflineOnly(false) },
                    onClearSubtitlesOnly = { viewModel.setWithSubtitlesOnly(false) },
                    onSelectCompletion = viewModel::setCompletionFilter,
                    onClearFacet = { viewModel.setFacetFilter(null) },
                    onClearAll = clearFiltersAction,
                )
            }
        },
        pinned = {
            if (folderId != null && trail.isNotEmpty()) LibraryBreadcrumb(
                trail = trail,
                onRoot = { viewModel.goToFolder(null) },
                onCrumb = { index -> viewModel.goToFolder(trail[index].id) },
            )
        },
    ) { topInset ->
        if (listing == null) {
            Box(topInset.fillMaxSize(), contentAlignment = Alignment.Center) {
                when {
                    result != null -> EmptyState(
                        title = stringResource(R.string.library_filter_failed),
                        actionLabel = stringResource(R.string.common_retry),
                        onAction = viewModel::retryFilter,
                    )
                    offline || subtitlesOnly -> LoadingState(stringResource(R.string.library_filter_loading))
                    else -> LoadingState()
                }
            }
        } else if (isEmpty) {
            if (listKey.isSearching) {
                Column(
                    modifier = topInset
                        .fillMaxSize()
                        .imePadding()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 96.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                ) {
                    EmptyState(
                        title = stringResource(R.string.library_empty_search_title),
                        message = stringResource(R.string.library_empty_search_message),
                        actionLabel = if (hasActiveFilters) stringResource(R.string.library_clear_filters) else null,
                        onAction = if (hasActiveFilters) clearFiltersAction else null,
                    )
                    onlineRjSuggestion?.let { code ->
                        OnlineRjLookupPill(
                            code = code,
                            onClick = { onLookupOnlineRj(code) },
                        )
                    }
                }
            } else {
                BoxWithConstraints(topInset.fillMaxSize(), contentAlignment = Alignment.Center) {
                    // The search bar, bottom navigation and FAB can leave less than one icon's height.
                    val compact = maxHeight < 224.dp
                    val inset = if (compact && !selecting) importWidth else 0.dp
                    val title = when {
                        hasActiveFilters -> R.string.library_empty_filter_title
                        folderId == null -> R.string.library_empty_root_title
                        else -> R.string.library_empty_folder_title
                    }
                    val message = when {
                        hasActiveFilters -> R.string.library_empty_filter_message
                        folderId == null -> R.string.library_empty_root_message
                        else -> R.string.library_empty_folder_message
                    }
                    EmptyState(
                        title = stringResource(title),
                        message = stringResource(message),
                        actionLabel = if (hasActiveFilters) stringResource(R.string.library_clear_filters) else null,
                        onAction = if (hasActiveFilters) clearFiltersAction else null,
                        compact = compact,
                        modifier = Modifier
                            .padding(start = 24.dp, end = 24.dp + inset)
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = if (compact) 4.dp else 24.dp),
                    )
                }
            }
        } else {
            val visibleTracks = remember(entries) { entries.filterIsInstance<LibraryEntry.Audio>().map { it.track } }
            val continueItems = remember(continueListeningWorks) { continueListeningWorks.take(3) }
            key(listKey) {
            LazyColumn(
                topInset.fillMaxSize(),
                state = listState,
                contentPadding = PaddingValues(bottom = 96.dp),
            ) {
                if (folderId == null && !listKey.isSearching && continueItems.isNotEmpty()) {
                    item(key = "continue-listening-section") {
                        Column(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                            Text(
                                text = stringResource(R.string.library_continue_listening),
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 6.dp),
                            )
                            LazyRow(
                                modifier = Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                items(continueItems, key = { it.workKey }) { item ->
                                    ContinueListeningWorkCard(
                                        title = item.title,
                                        coverUri = item.coverUri,
                                        trackTitle = item.trackTitle,
                                        positionMs = item.positionMs,
                                        durationMs = item.durationMs,
                                        onOpen = {
                                            when (item.targetKind.name) {
                                                "WORK" -> onOpenLibraryWork(item.folderId)
                                                "FOLDER" -> viewModel.goToFolder(item.folderId)
                                                "BILIBILI_VIDEO" -> onOpenBiliVideo(item.folderId)
                                                else -> onOpenLibraryWork(item.folderId)
                                            }
                                        },
                                        onResume = { viewModel.resumeContinueListeningWork(item) },
                                    )
                                }
                            }
                        }
                    }
                }
                items(folders, key = { "folder-${it.id}" }) { folder ->
                    val workHit = if (listKey.isSearching) listing.workHits[folder.id] else null
                    Column(modifier = libraryMotionModifier().fillMaxWidth()) {
                        FolderRow(
                            folder = folder,
                            biliArtist = biliAuthors[folder.id],
                            selected = folder.id in selectedFolders,
                            selecting = selecting,
                            onClick = {
                                when {
                                    selecting -> viewModel.toggleFolder(folder.id)
                                    folder.biliBvid != null -> onOpenBiliVideo(folder.id)
                                    !folder.asmrSourceId.isNullOrBlank() -> onOpenLibraryWork(folder.id)
                                    else -> viewModel.openFolder(folder)
                                }
                            },
                            onLongClick = { viewModel.beginSelection(folderId = folder.id) },
                            onCache = if (folder.asmrWorkId != null) {
                                { notificationPermission.run { viewModel.cacheFolder(folder.id) } }
                            } else {
                                null
                            },
                            onScan = if (folder.treeUri != null && folder.asmrWorkId == null && folder.asmrSourceId == null && folder.biliBvid == null)
                                ({ viewModel.scanFolder(folder.id) }) else null,
                            onRepair = if (folder.asmrWorkId == null && folder.asmrSourceId == null && folder.biliBvid == null)
                                ({ repairTarget = folder.id; repairFolder.launch(null) }) else null,
                            onRecognize = if (folder.asmrSourceId == null && folder.asmrWorkId == null && folder.biliBvid == null) {
                                {
                                    recognizeCode = rjHint(folder.name)
                                    recognizeFolder = folder.id
                                }
                            } else {
                                null
                            },
                            onDelete = if (removalPolicy?.canRemoveFolder(folder.id) == true) ({ confirmFolderDelete = folder.id }) else null,
                        )
                        if (workHit != null && workHit.matches.isNotEmpty() && !selecting) {
                            val expanded = folder.id in expandedWorkHits
                            InlineWorkHitsCard(
                                workHit = workHit,
                                expanded = expanded,
                                onToggleExpand = {
                                    expandedWorkHits = if (expanded) expandedWorkHits - folder.id else expandedWorkHits + folder.id
                                },
                                onPlayHit = viewModel::playInlineHit,
                                onLocateHit = { hit ->
                                    coroutineScope.launch {
                                        when (val dest = viewModel.openInlineHitFolder(hit)) {
                                            is InlineHitDestination.Work -> onOpenLibraryWork(dest.workRootId)
                                            is InlineHitDestination.BiliVideo -> onOpenBiliVideoTrack(dest.folderId, dest.trackId)
                                            is InlineHitDestination.Folder -> viewModel.goToFolder(dest.folderId)
                                            null -> viewModel.showMessage(R.string.library_inline_hit_unavailable)
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
                libraryEntries(
                    entries = entries,
                    selectedTracks = selectedTracks,
                    selectedFiles = selectedFiles,
                    selecting = selecting,
                    onTrackClick = { track -> if (selecting) viewModel.toggleTrack(track.id) else viewModel.play(track, listing.playbackCandidates ?: visibleTracks) },
                    onTrackLongClick = { track -> viewModel.beginSelection(trackId = track.id) },
                    onTrackAppend = viewModel::append,
                    onTrackPlayNext = viewModel::playNext,
                    onTrackDownload = { track -> notificationPermission.run { viewModel.downloadTrack(track) } },
                    onTrackDeleteDownloaded = viewModel::deleteDownloadedTrack,
                    onTrackDelete = { confirmTrackDelete = it },
                    onRepairTrack = { repairTarget = it.id; repairFile.launch(arrayOf("audio/*")) },
                    onTrackBindSubtitle = { track -> bindingTrack = track },
                    onFileClick = { file -> if (selecting) viewModel.toggleFile(file.id) else onOpenPreview(file.id) },
                    onFileLongClick = { file -> viewModel.beginSelection(fileId = file.id) },
                    onFileDelete = { confirmFileDelete = it },
                    onFileBindSubtitle = { file -> bindingSubtitleFile = file },
                    onFileDeleteDownloaded = viewModel::deleteDownloadedFile,
                    canRemoveEntry = { targetFolderId -> removalPolicy?.canRemoveEntry(targetFolderId) == true },
                )
                if (listKey.isSearching) {
                    onlineRjSuggestion?.let { code ->
                        item(key = "online-rj-suggestion") {
                            OnlineRjLookupPill(
                                code = code,
                                onClick = { onLookupOnlineRj(code) },
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            )
                        }
                    }
                }
            }
            }
        }
    }
    if (!selecting) {
        val importDescription = stringResource(R.string.a11y_import_library)
        ExtendedFloatingActionButton(
            onClick = { importSheetOpen = true },
            expanded = fabExpanded,
            icon = { Icon(Icons.Default.Add, contentDescription = null) },
            text = { Text(stringResource(R.string.library_import)) },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .onSizeChanged { importWidth = with(density) { it.width.toDp() } }
                .padding(16.dp)
                .then(if (fabExpanded) Modifier else Modifier.semantics { contentDescription = importDescription }),
        )
    }
    }

    if (filterSheetOpen) {
        LibraryFilterBottomSheet(
            isRoot = isRoot,
            sourceFilter = sourceFilter,
            offlineOnly = offline,
            withSubtitlesOnly = subtitlesOnly,
            completionFilter = completionFilter,
            activeFacet = activeFacet,
            availableFacets = availableFacets,
            activeFilterCount = activeFilterCount,
            onSelectSource = viewModel::setSourceFilter,
            onToggleOffline = viewModel::toggleOfflineOnly,
            onToggleSubtitlesOnly = viewModel::toggleWithSubtitlesOnly,
            onSelectCompletion = viewModel::setCompletionFilter,
            onOpenFacets = {
                filterSheetOpen = false
                returnToFilterSheetAfterFacets = true
                facetSheetOpen = true
            },
            onClearFacet = { viewModel.setFacetFilter(null) },
            onClearAll = clearFiltersAction,
            onDismiss = { filterSheetOpen = false },
        )
    }

    if (facetSheetOpen && isRoot) {
        LibraryFacetsBottomSheet(
            availableFacets = availableFacets,
            activeFacet = activeFacet,
            onSelect = { selected ->
                viewModel.setFacetFilter(selected)
                facetSheetOpen = false
                returnToFilterSheetAfterFacets = false
            },
            onDismiss = {
                facetSheetOpen = false
                if (returnToFilterSheetAfterFacets && isRoot) {
                    filterSheetOpen = true
                }
                returnToFilterSheetAfterFacets = false
            },
        )
    }

    if (importSheetOpen) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { importSheetOpen = false },
            sheetState = sheetState,
        ) {
            ModalSheetHeader(
                title = stringResource(R.string.library_import),
                onDismiss = { importSheetOpen = false },
            )
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp),
            ) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.library_import_files)) },
                    supportingContent = { Text(stringResource(R.string.library_import_files_desc)) },
                    leadingContent = { Icon(Icons.AutoMirrored.Filled.InsertDriveFile, contentDescription = null) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clickable {
                            importSheetOpen = false
                            openFile.launch(arrayOf("audio/*"))
                        },
                )
                ListItem(
                    headlineContent = { Text(stringResource(R.string.library_import_folder)) },
                    supportingContent = { Text(stringResource(R.string.library_import_folder_desc)) },
                    leadingContent = { Icon(Icons.Default.CreateNewFolder, contentDescription = null) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clickable {
                            importSheetOpen = false
                            importKeepStructure = true
                            openFolder.launch(null)
                        },
                )
                ListItem(
                    headlineContent = { Text(stringResource(R.string.library_import_online)) },
                    supportingContent = { Text(stringResource(R.string.library_import_online_desc)) },
                    leadingContent = { Icon(Icons.Default.TravelExplore, contentDescription = null) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clickable {
                            importSheetOpen = false
                            onImportOnline()
                        },
                )
                ListItem(
                    headlineContent = { Text(stringResource(R.string.library_import_paste_link)) },
                    supportingContent = { Text(stringResource(R.string.library_import_paste_link_desc)) },
                    leadingContent = { Icon(Icons.Default.ContentPaste, contentDescription = null) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clickable {
                            importSheetOpen = false
                            manualImportInput = ""
                            manualImportOpen = true
                        },
                )
            }
        }
    }

    if (manualImportOpen) {
        AlertDialog(
            onDismissRequest = {
                manualImportOpen = false
                manualImportInput = ""
            },
            title = { Text(stringResource(R.string.library_import_paste_dialog_title)) },
            text = {
                OutlinedTextField(
                    value = manualImportInput,
                    onValueChange = { manualImportInput = it.take(com.nanahoshi.audioplayer.data.MAX_IMPORT_CLIPBOARD_LENGTH) },
                    label = { Text(stringResource(R.string.library_import_paste_dialog_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                AppPrimaryButton(
                    text = stringResource(R.string.library_import_paste_dialog_confirm),
                    onClick = {
                        val raw = manualImportInput.trim()
                        manualImportOpen = false
                        manualImportInput = ""
                        if (raw.isNotEmpty()) onManualImport(raw)
                    },
                    enabled = manualImportInput.isNotBlank(),
                )
            },
            dismissButton = {
                AppTextButton(
                    text = stringResource(R.string.common_cancel),
                    onClick = {
                        manualImportOpen = false
                        manualImportInput = ""
                    },
                )
            },
        )
    }

    LibrarySharedDialogs(
        viewModel = viewModel,
        cachePrompt = cachePrompt,
        pickingPlaylist = pickingPlaylist,
        playlists = playlists,
        pendingAudioDelete = pendingAudioDelete,
        bindingTrack = bindingTrack,
        bindingSubtitleFile = bindingSubtitleFile,
        onDismissPlaylist = { pickingPlaylist = false },
        onDismissBindingTrack = { bindingTrack = null },
        onDismissBindingFile = { bindingSubtitleFile = null },
        onVerifyJaDownload = onVerifyJaDownload,
    )

    recognizeFolder?.let { folderIdToRecognize ->
        AlertDialog(
            onDismissRequest = { recognizeFolder = null },
            title = { Text(stringResource(R.string.library_recognize_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.library_recognize_help))
                    OutlinedTextField(
                        value = recognizeCode,
                        onValueChange = { recognizeCode = it },
                        label = { Text(stringResource(R.string.library_rj_label)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    )
                }
            },
            confirmButton = {
                AppPrimaryButton(
                    text = stringResource(R.string.library_recognize_confirm),
                    onClick = {
                        recognizeFolder = null
                        viewModel.recognizeFolder(folderIdToRecognize, recognizeCode)
                    },
                    enabled = recognizeCode.isNotBlank(),
                )
            },
            dismissButton = {
                AppTextButton(
                    text = stringResource(R.string.common_cancel),
                    onClick = { recognizeFolder = null },
                )
            },
        )
    }

    pendingTree?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingTree = null },
            title = { Text(stringResource(R.string.library_import_folder_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.library_import_folder_help))
                    Column(Modifier.padding(top = 8.dp)) {
                        ImportModeRow(
                            label = stringResource(R.string.library_import_keep_structure),
                            selected = importKeepStructure,
                            onClick = { importKeepStructure = true },
                        )
                        ImportModeRow(
                            label = stringResource(R.string.library_import_audio_only),
                            selected = !importKeepStructure,
                            onClick = { importKeepStructure = false },
                        )
                    }
                }
            },
            confirmButton = {
                AppPrimaryButton(
                    text = stringResource(R.string.library_import),
                    onClick = {
                        pendingTree = null
                        viewModel.importFolder(uri, keepStructure = importKeepStructure)
                    },
                )
            },
            dismissButton = {
                AppTextButton(
                    text = stringResource(R.string.common_cancel),
                    onClick = { pendingTree = null },
                )
            },
        )
    }

    if (confirmDelete) {
        ConfirmRemoveDialog(
            message = stringResource(R.string.library_remove_selection_message, selectedTracks.size + selectedFolders.size + selectedFiles.size),
            onConfirm = {
                confirmDelete = false
                viewModel.deleteSelection()
            },
            onDismiss = { confirmDelete = false },
        )
    }

    confirmFolderDelete?.let { id ->
        ConfirmRemoveDialog(
            message = stringResource(R.string.library_remove_folder_message),
            onConfirm = {
                confirmFolderDelete = null
                viewModel.deleteFolder(id)
            },
            onDismiss = { confirmFolderDelete = null },
        )
    }

    confirmTrackDelete?.let { track ->
        ConfirmRemoveDialog(
            message = stringResource(R.string.library_remove_track_message, track.title),
            onConfirm = {
                confirmTrackDelete = null
                viewModel.deleteTrack(track.id)
            },
            onDismiss = { confirmTrackDelete = null },
        )
    }

    confirmFileDelete?.let { file ->
        ConfirmRemoveDialog(
            message = stringResource(R.string.library_remove_file_message, file.name),
            onConfirm = {
                confirmFileDelete = null
                viewModel.deleteFile(file.id)
            },
            onDismiss = { confirmFileDelete = null },
        )
    }
}

private fun rjHint(name: String): String =
    Regex("(?i)(?:RJ|VJ|BJ)\\d+").find(name)?.value?.uppercase().orEmpty()

internal class OpenPersistableDocument : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
}

internal class OpenPersistableTree : ActivityResultContracts.OpenDocumentTree() {
    override fun createIntent(context: Context, input: Uri?): Intent =
        super.createIntent(context, input).addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
}

@Composable
private fun ImportModeRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun ContinueListeningWorkCard(
    title: String,
    coverUri: String?,
    trackTitle: String,
    positionMs: Long,
    durationMs: Long,
    onOpen: () -> Unit,
    onResume: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val itemDesc = stringResource(R.string.a11y_continue_listening_item, title)
    Surface(
        onClick = onOpen,
        interactionSource = interaction,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .width(264.dp)
            .pressScale(interaction)
            .semantics {
                onClick(label = itemDesc) {
                    onOpen()
                    true
                }
            },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CoverImage(coverUri, size = 44.dp, shape = MaterialTheme.shapes.small)
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val progressText = when {
                        durationMs > 0L -> stringResource(
                            R.string.library_continue_listening_progress,
                            formatDuration(positionMs),
                            formatDuration(durationMs),
                        )
                        positionMs > 0L -> formatDuration(positionMs)
                        else -> null
                    }
                    val secondaryLine = listOfNotNull(
                        progressText,
                        trackTitle.takeIf { it.isNotBlank() },
                    ).joinToString(" · ")
                    if (secondaryLine.isNotEmpty()) {
                        Text(
                            text = secondaryLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                AppTonalIconButton(
                    onClick = onResume,
                    icon = Icons.Default.PlayArrow,
                    contentDescription = stringResource(R.string.library_continue_listening_resume),
                )
            }
            if (durationMs > 0L) {
                LinearProgressIndicator(
                    progress = { playbackProgress(positionMs, durationMs) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp)
                        .padding(bottom = 6.dp)
                        .height(2.5.dp)
                        .clip(CircleShape),
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    strokeCap = StrokeCap.Round,
                )
            }
        }
    }
}

@Composable
private fun OnlineRjLookupPill(
    code: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        AppOutlinedButton(
            text = stringResource(R.string.library_lookup_online_rj, code),
            onClick = onClick,
            leadingIcon = Icons.Default.TravelExplore,
        )
    }
}

@Composable
private fun InlineWorkHitsCard(
    workHit: WorkSearchHit,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onPlayHit: (InlineTrackHit) -> Unit,
    onLocateHit: (InlineTrackHit) -> Unit,
) {
    val shown = workHit.tracks(expanded)
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 16.dp, bottom = 8.dp),
    ) {
        Column(Modifier.fillMaxWidth()) {
            shown.forEachIndexed { index, hit ->
                if (index > 0) {
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 12.dp))
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { onPlayHit(hit) }
                        .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = hit.track.title,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (hit.track.durationMs > 0L) {
                            Text(
                                text = formatDuration(hit.track.durationMs),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    IconButton(onClick = { onLocateHit(hit) }) {
                        Icon(
                            imageVector = Icons.Default.FolderOpen,
                            contentDescription = stringResource(R.string.a11y_locate_folder),
                        )
                    }
                }
            }
            if (workHit.totalCount > workHit.preview.size) {
                HorizontalDivider(modifier = Modifier.padding(horizontal = 12.dp))
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    AppTextButton(
                        text = if (expanded) {
                            stringResource(R.string.library_inline_hits_collapse)
                        } else {
                            stringResource(R.string.library_inline_hits_expand, workHit.totalCount)
                        },
                        onClick = onToggleExpand,
                        trailingIcon = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    )
                }
            }
        }
    }
}
