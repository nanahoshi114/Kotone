package com.nanahoshi.audioplayer.ui.library

import com.nanahoshi.audioplayer.data.ContentIdentityResolver
import com.nanahoshi.audioplayer.data.HiddenEntries
import com.nanahoshi.audioplayer.data.HiddenWorkEntriesRepository
import com.nanahoshi.audioplayer.data.entryWorkKey
import com.nanahoshi.audioplayer.data.LibraryRepository
import com.nanahoshi.audioplayer.data.LocalAudio
import com.nanahoshi.audioplayer.data.SubtitleBindingStore
import com.nanahoshi.audioplayer.data.TrackSource
import com.nanahoshi.audioplayer.data.db.FolderEntity
import com.nanahoshi.audioplayer.data.db.LibraryFileEntity
import com.nanahoshi.audioplayer.data.db.TrackEntity
import com.nanahoshi.audioplayer.data.loadWorkSubtitleCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.onStart

internal data class MatchScope(val rootId: Long?, val source: TrackSource?)

// Folder visits replace only the cheap listing. Source, work, filter and retry changes replace both flows.
@OptIn(ExperimentalCoroutinesApi::class)
internal fun filteredWorkListings(
    requests: Flow<WorkFolderRequest?>,
    flags: Flow<Pair<Boolean, Boolean>>,
    retry: Flow<Int>,
    folder: (WorkFolderRequest, Boolean) -> Flow<LibraryListing>,
    matches: (Boolean, Boolean, MatchScope) -> Flow<LibraryMatches?>,
): Flow<FilteredWorkFolder?> {
    val scopes = requests.map { it?.matchScope }.distinctUntilChanged()
    return combine(scopes, flags, retry) { scope, filters, _ -> scope to filters }
        .flatMapLatest { (scope, filters) ->
            if (scope == null) return@flatMapLatest flowOf(null)
            val (offline, subtitles) = filters
            val folders = requests.flatMapLatest visit@{ request ->
                if (request == null || request.matchScope != scope) return@visit emptyFlow()
                folder(request, subtitles).map { request to it }
            }
            val results: Flow<FilteredWorkFolder?> = folders.combine(matches(offline, subtitles, scope)) { (request, list), result ->
                FilteredWorkFolder(request, offline, subtitles, result?.apply(list))
            }
            results.onStart { emit(null) }
        }
}

private data class MatchInput(
    val folders: Map<Long, FolderEntity>,
    val tracks: List<TrackEntity>,
    val files: List<LibraryFileEntity>,
)

@OptIn(ExperimentalCoroutinesApi::class)
private fun LibraryRepository.matchInput(scope: MatchScope, subtitlesOnly: Boolean): Flow<MatchInput> {
    // Cover and facts backfill must not invalidate a scan. Names participate in fallback identity.
    val tree = observeAllFolders().map { all ->
        all.associate { it.id to it.copy(coverUri = null, workMeta = null) }
    }.distinctUntilChanged()
    val root = scope.rootId
    if (root == null) {
        return combine(
            tree, observeTracks(),
            if (subtitlesOnly) observeAllFiles() else flowOf(emptyList()),
        ) { folders, tracks, files -> MatchInput(folders, tracks, files) }
    }
    return combine(
        tree, db.invalidationTracker.createFlow("tracks", "library_files", "dlsite_original_entries", "japaneseasmr_download_entries"),
    ) { folders, _ -> folders }.mapLatest { folders ->
        val catalog = loadWorkSubtitleCatalog(db, root, folders)
        MatchInput(folders, catalog?.tracks.orEmpty(), catalog?.files.orEmpty())
    }
}

private suspend fun LibraryRepository.visibleMatches(input: MatchInput, showHidden: Boolean): List<TrackEntity> {
    val originals = originalContentsByFolder()
    val hidden: Set<String> = if (showHidden) emptySet() else db.history().allHiddenEntries().mapTo(hashSetOf()) { it.workKey }
    if (originals.isEmpty() && hidden.isEmpty()) return input.tracks
    val entries = HiddenWorkEntriesRepository(db, ContentIdentityResolver(context, db))
    return input.tracks.groupBy { workRootOf(it.folderId, input.folders) }.flatMap { (root, rows) ->
        if (root == null) return@flatMap rows
        val excluded = if (root.entryWorkKey() in hidden) entries.snapshot(root.id) else HiddenEntries()
        visibleMatchTracks(rows, excluded, originals[root.id])
    }
}

internal fun LibraryMatches.withParents(
    tracks: List<TrackEntity>, folders: Map<Long, FolderEntity>,
): LibraryMatches {
    val parents = hashSetOf<Long>()
    for (track in tracks) {
        if (!accepts(track.id)) continue
        var id = track.folderId
        while (id != null && parents.add(id)) id = folders[id]?.parentId
    }
    return copy(parents = parents)
}

@OptIn(ExperimentalCoroutinesApi::class)
internal fun LibraryRepository.libraryMatches(
    bindings: SubtitleBindingStore, revision: Flow<Long>, offline: Boolean, subtitlesOnly: Boolean, scope: MatchScope,
    showHidden: Flow<Boolean> = flowOf(false),
): Flow<LibraryMatches?> {
    if (!offline && !subtitlesOnly) return flowOf(LibraryMatches(null, null))
    val changes = if (!subtitlesOnly) flowOf(Unit) else combine(
        db.invalidationTracker.createFlow(
            "track_subtitles", "subtitle_publications", "japaneseasmr_media",
            "japaneseasmr_chapter_splits", "dlsite_original_entries", "japaneseasmr_download_entries",
        ),
        revision,
        db.whisper().observeDoneSubtitleKeys().distinctUntilChanged(),
        db.downloads().observeSubtitlePaths().distinctUntilChanged(),
    ) { _, _, _, _ -> Unit }
    val visibility = db.invalidationTracker.createFlow(
        "hidden_work_entries", "dlsite_original_works", "dlsite_original_entries",
        "japaneseasmr_posts", "japaneseasmr_chapter_splits", "japaneseasmr_media",
    )
    val inputs = combine(matchInput(scope, subtitlesOnly).distinctUntilChanged(), visibility, showHidden) { input, _, show ->
        input.copy(tracks = visibleMatches(input, show))
    }.distinctUntilChanged()
    return combine(inputs, changes) { input, _ -> input }
        .mapLatest<MatchInput, LibraryMatches?> { input ->
            val tracks = input.tracks.filter { scope.source == null || it.source == scope.source }
            val stored = if (!offline) null else tracks.filter { track ->
                currentCoroutineContext().ensureActive()
                LocalAudio.hasStoredCopy(context, track.localUri)
            }.mapTo(hashSetOf()) { it.id }
            val badges = if (!subtitlesOnly) null else bindings.verifiedBadgeIds(tracks, input.files)
            LibraryMatches(stored, badges).withParents(tracks, input.folders)
        }.catch { failure ->
            if (failure is CancellationException || failure !is Exception) throw failure
            emit(null)
        }.flowOn(Dispatchers.IO)
}
