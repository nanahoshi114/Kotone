package com.nanahoshi.audioplayer.ui.library

import com.nanahoshi.audioplayer.data.ContentIdentity
import com.nanahoshi.audioplayer.data.HiddenEntries
import com.nanahoshi.audioplayer.data.LibraryRepository
import com.nanahoshi.audioplayer.data.WorkEntryIndex
import com.nanahoshi.audioplayer.data.entryWorkKey
import com.nanahoshi.audioplayer.data.isVisibleWorkChild
import com.nanahoshi.audioplayer.data.preferredProgress
import com.nanahoshi.audioplayer.data.workEntryIndex
import com.nanahoshi.audioplayer.data.db.ListeningProgressEntity
import com.nanahoshi.audioplayer.data.db.WorkListeningPrefEntity
import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.foundation.lazy.LazyListState
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nanahoshi.audioplayer.AppGraph
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.asmr.AsmrErrorKind
import com.nanahoshi.audioplayer.asmr.AsmrException
import com.nanahoshi.audioplayer.asmr.AsmrPreview
import com.nanahoshi.audioplayer.asmr.WorkFacts
import com.nanahoshi.audioplayer.bilibili.BilibiliException
import com.nanahoshi.audioplayer.data.BatchExternalPair
import com.nanahoshi.audioplayer.data.BindExternalResult
import com.nanahoshi.audioplayer.data.CacheCandidate
import com.nanahoshi.audioplayer.data.DeleteResult
import com.nanahoshi.audioplayer.data.DlsiteDownloadMode
import com.nanahoshi.audioplayer.data.FormatConflict
import com.nanahoshi.audioplayer.data.LibrarySort
import com.nanahoshi.audioplayer.data.LocalAudio
import com.nanahoshi.audioplayer.data.LocalRemoval
import com.nanahoshi.audioplayer.data.LocalRemovalPlan
import com.nanahoshi.audioplayer.data.TrackSource
import com.nanahoshi.audioplayer.data.WorkIds
import com.nanahoshi.audioplayer.data.WorkFill
import com.nanahoshi.audioplayer.data.canonicalPath
import com.nanahoshi.audioplayer.data.db.FolderEntity
import com.nanahoshi.audioplayer.data.db.LibraryFileEntity
import com.nanahoshi.audioplayer.data.db.TrackEntity
import com.nanahoshi.audioplayer.data.db.TrackSubtitleBindingEntity
import com.nanahoshi.audioplayer.data.findFormatConflicts
import com.nanahoshi.audioplayer.data.idsToDrop
import com.nanahoshi.audioplayer.data.isSubtitleFile
import com.nanahoshi.audioplayer.data.loadWorkSubtitleCatalog
import com.nanahoshi.audioplayer.data.localRemoval
import com.nanahoshi.audioplayer.data.resolveLibraryFileSource
import com.nanahoshi.audioplayer.data.sortedForLibrary
import com.nanahoshi.audioplayer.graph
import com.nanahoshi.audioplayer.playback.SubtitleCandidateEntry
import com.nanahoshi.audioplayer.playback.WorkSubtitleCandidate
import com.nanahoshi.audioplayer.playback.nearestSubtitleWorkRoot
import com.nanahoshi.audioplayer.playback.pickSubtitleName
import com.nanahoshi.audioplayer.text.TextRef
import com.nanahoshi.audioplayer.text.UserFacingException
import com.nanahoshi.audioplayer.text.resolveNoUrl
import com.nanahoshi.audioplayer.text.resolveUserError
import com.nanahoshi.audioplayer.ui.components.SelectionState
import com.nanahoshi.audioplayer.ui.components.SubtitlePickerActions
import com.nanahoshi.audioplayer.ui.components.subtitlePickerActions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class LibraryRequest(
    val listKey: LibraryListKey,
    val query: String,
    val sort: LibrarySort,
    val workSource: TrackSource?,
)

internal data class LibraryListKey(
    val folderId: Long?,
    val filter: LibrarySourceFilter,
    val isSearching: Boolean,
    val offlineOnly: Boolean = false,
    val withSubtitlesOnly: Boolean = false,
)

internal data class LoadedLibraryListing(val key: LibraryListKey, val listing: LibraryListing)

internal fun libraryListKey(folderId: Long?, filter: LibrarySourceFilter, query: String): LibraryListKey =
    LibraryListKey(folderId, if (folderId == null) filter else LibrarySourceFilter.ALL, query.isNotBlank())

private val LOCAL_RJ_QUERY = Regex("\\d{1,8}")

internal fun onlineLookupSuggestion(query: String, folderId: Long?): String? =
    if (folderId == null) WorkIds.onlineLookupCode(query) else null

internal fun effectiveLibrarySort(global: LibrarySort, workRootId: Long?): LibrarySort =
    if (workRootId != null) LibrarySort.NAME else global

internal fun searchListing(
    query: String,
    sort: LibrarySort,
    folders: List<FolderEntity>,
    tracks: List<TrackEntity>,
    files: List<LibraryFileEntity>,
    scopeFolderId: Long? = null,
    facts: Map<Long, WorkFacts> = LibraryMetadata().update(folders).facts,
): LibraryListing {
    val byId = folders.associateBy { it.id }
    val scope = if (scopeFolderId == null) null else {
        val ids = mutableSetOf(scopeFolderId)
        var changed: Boolean
        do { changed = false; folders.forEach { if (it.parentId in ids && ids.add(it.id)) changed = true } } while (changed)
        ids
    }
    fun groupRoot(parent: Long?) = workRootOf(parent, byId)?.takeIf {
        scope == null || (it.id in scope && it.id != scopeFolderId)
    }
    val workRoots = LinkedHashMap<Long, FolderEntity>()
    val directFolders = LinkedHashMap<Long, FolderEntity>()

    fun addFolder(folder: FolderEntity) {
        // 作品内部的子文件夹和音频都归到作品根，搜索结果里一个作品只出现一次。
        val root = groupRoot(folder.id)
        if (root != null) {
            workRoots[root.id] = root
        } else {
            directFolders[folder.id] = folder
        }
    }

    val digits = LOCAL_RJ_QUERY.matches(query)
    val prefixed = WorkIds.parts(query)
    for (folder in folders) {
        if (scope != null && (folder.id !in scope || folder.id == scopeFolderId)) continue
        val rjMatch = when {
            digits -> folder.matchesRj(query)
            prefixed != null -> folder.asmrSourceId?.startsWith(prefixed.prefix, ignoreCase = true) == true &&
                folder.matchesRj(prefixed.digits)
            else -> false
        }
        val nameMatch = folder.name.contains(query, ignoreCase = true) || folder.biliBvid?.contains(query, ignoreCase = true) == true
        val tagMatch = folder.asmrSourceId != null &&
            !rjMatch &&
            !nameMatch &&
            facts[folder.id]?.run { (tags + vas + circle + title).any { it.contains(query, true) } } == true
        if (rjMatch || nameMatch || tagMatch) addFolder(folder)
    }

    val matches = mutableMapOf<Long, MutableList<TrackEntity>>()
    val directTracks = mutableListOf<TrackEntity>()
    tracks.forEach { track ->
        if (scope != null && track.folderId !in scope) return@forEach
        if (!track.title.contains(query, true) && track.artist?.contains(query, true) != true) return@forEach
        val root = groupRoot(track.folderId)
        if (root != null) {
            workRoots[root.id] = root
            matches.getOrPut(root.id) { mutableListOf() }.add(track)
        } else directTracks += track
    }

    val directFiles = mutableListOf<LibraryFileEntity>()
    files.forEach { file ->
        if (scope != null && file.folderId !in scope) return@forEach
        if (isSubtitleFile(file.name) || !file.name.contains(query, ignoreCase = true)) return@forEach
        val root = groupRoot(file.folderId)
        if (root != null) workRoots[root.id] = root else directFiles += file
    }

    return LibraryListing(
        folders = (workRoots.values + directFolders.values).sortedForLibrary(sort),
        entries = mixedEntries(directTracks, directFiles, sort, files),
        browsing = false,
        workHits = workRoots.mapValues { (id, work) ->
            WorkSearchHit(work, matches[id].orEmpty().sortedForLibrary(sort).map { InlineTrackHit(it, id) })
        },
    )
}

/** 向上找最近的作品根；普通文件夹返回 null。 */
internal fun workRootOf(folderId: Long?, byId: Map<Long, FolderEntity>): FolderEntity? {
    var current = folderId?.let(byId::get)
    val seen = mutableSetOf<Long>()
    while (current != null && seen.add(current.id)) {
        if (!current.asmrSourceId.isNullOrBlank() || current.biliBvid != null) return current
        current = current.parentId?.let(byId::get)
    }
    return null
}

internal fun FolderEntity.isOrdinaryFolder(): Boolean =
    asmrSourceId.isNullOrBlank() && asmrWorkId == null && biliBvid == null

internal fun applySearchSourceFilter(found: LibraryListing, filter: LibrarySourceFilter): LibraryListing =
    filterSearch(found, filter).let { result ->
        val ids = result.folders.mapTo(hashSetOf()) { it.id }
        result.copy(workHits = result.workHits.filterKeys { it in ids })
    }

private fun filterSearch(found: LibraryListing, filter: LibrarySourceFilter): LibraryListing = when (filter) {
    LibrarySourceFilter.ALL -> found
    LibrarySourceFilter.ASMR -> found.copy(
        folders = found.folders.filter { !it.asmrSourceId.isNullOrBlank() },
        entries = emptyList(),
    )
    LibrarySourceFilter.BILIBILI -> found.copy(
        folders = found.folders.filter { it.biliBvid != null },
        entries = found.entries.filter { it is LibraryEntry.Audio && it.track.source == TrackSource.BILIBILI },
    )
    LibrarySourceFilter.YOUTUBE -> found.copy(
        folders = emptyList(),
        entries = found.entries.filter { it is LibraryEntry.Audio && it.track.source == TrackSource.YOUTUBE },
    )
    LibrarySourceFilter.LOCAL -> found.copy(
        folders = found.folders.filter { it.isOrdinaryFolder() },
        entries = found.entries.filter { it is LibraryEntry.File || (it is LibraryEntry.Audio && it.track.source == TrackSource.LOCAL) },
    )
}

internal fun filteredListing(
    filter: LibrarySourceFilter,
    sort: LibrarySort,
    folders: List<FolderEntity>,
    tracks: List<TrackEntity>,
): LibraryListing = when (filter) {
    LibrarySourceFilter.BILIBILI -> {
        val byId = folders.associateBy { it.id }
        LibraryListing(
            folders = folders.filter { it.biliBvid != null }.sortedForLibrary(sort),
            entries = mixedEntries(
                tracks.filter {
                    it.source == TrackSource.BILIBILI &&
                        workRootOf(it.folderId, byId)?.biliBvid == null
                },
                emptyList(),
                sort,
            ),
            browsing = false,
        )
    }
    LibrarySourceFilter.YOUTUBE -> LibraryListing(
        folders = emptyList(),
        entries = mixedEntries(tracks.filter { it.source == TrackSource.YOUTUBE }, emptyList(), sort),
        browsing = false,
    )
    LibrarySourceFilter.ASMR -> LibraryListing(
        folders = folders.filter { it.asmrSourceId != null }.sortedForLibrary(sort),
        entries = emptyList(),
        browsing = false,
    )
    LibrarySourceFilter.LOCAL,
    LibrarySourceFilter.ALL,
    -> LibraryListing(emptyList(), emptyList(), browsing = false)
}

internal fun mixedEntries(
    tracks: List<TrackEntity>,
    files: List<LibraryFileEntity>,
    sort: LibrarySort,
    subtitlePool: List<LibraryFileEntity> = files,
    showSubtitleFiles: Boolean = false,
    subtitleTrackIds: Set<Long>? = null,
): List<LibraryEntry> {
    val visibleFiles = if (showSubtitleFiles) files else files.filter { !isSubtitleFile(it.name) }
    val subtitleNamesByFolder = if (subtitleTrackIds == null) {
        subtitlePool.groupBy({ it.folderId }, { it.name })
    } else {
        emptyMap()
    }
    val rows = buildList {
        tracks.forEach { track ->
            val hasSubtitle = subtitleTrackIds?.contains(track.id)
                ?: (pickSubtitleName(track.title, subtitleNamesByFolder[track.folderId].orEmpty()) != null)
            add(LibraryEntry.Audio(track, hasSubtitle))
        }
        visibleFiles.forEach { add(LibraryEntry.File(it)) }
    }
    return when (sort) {
        LibrarySort.NAME -> rows.sortedBy { it.name.lowercase() }
        else -> rows.sortedByDescending { it.addedAt }
    }
}

private fun FolderEntity.matchesRj(digits: String): Boolean {
    val sourceId = asmrSourceId ?: return false
    return rjNumber(sourceId) == rjNumber(digits)
}

private fun rjNumber(raw: String): String =
    raw.uppercase().removePrefix("RJ").removePrefix("VJ").filter { it.isDigit() }.trimStart('0').ifEmpty { "0" }

internal data class LibraryMatches(
    val offline: Set<Long>?,
    val subtitles: Set<Long>?,
    val parents: Set<Long> = emptySet(),
) {
    fun accepts(id: Long) = (offline == null || id in offline) && (subtitles == null || id in subtitles)

    fun apply(list: LibraryListing): LibraryListing {
        if (offline == null && subtitles == null) return list
        val candidates = list.entries.filterIsInstance<LibraryEntry.Audio>()
            .filter { subtitles == null || it.track.id in subtitles }
        return list.copy(
            folders = list.folders.filter { it.id in parents },
            entries = candidates.filter { accepts(it.track.id) }.map {
                if (subtitles != null) it.copy(hasSubtitle = true) else it
            },
            playbackCandidates = candidates.map { it.track },
            workHits = list.workHits.filterKeys { it in parents }.mapValues { (_, hit) ->
                hit.copy(matches = hit.matches.filter { accepts(it.track.id) })
            },
        )
    }
}

internal fun readableSubtitleNames(files: List<LibraryFileEntity>, readable: (String) -> Boolean) =
    files.filter { isSubtitleFile(it.name) && (it.localUri?.let(readable) ?: it.remoteUrl.isNotBlank()) }
        .groupBy({ it.folderId }, { it.name })

internal fun AppGraph.libraryMatches(context: Context, offline: Boolean, subtitlesOnly: Boolean, source: TrackSource?) =
    if (!offline && !subtitlesOnly) flowOf(LibraryMatches(null, null))
    else combine(
        library.observeAllFolders(), library.observeTracks(), library.observeAllFiles(),
        db.invalidationTracker.createFlow("track_subtitles", "whisper_jobs", "subtitle_publications"),
        subtitles.revision,
    ) { folders, all, files, _, _ ->
        val tracks = all.filter { source == null || it.source == source }
        val stored = if (!offline) null else tracks.filter { track ->
            LocalAudio.hasStoredCopy(context, track.localUri)
        }.mapTo(hashSetOf()) { it.id }
        val badges = if (!subtitlesOnly) null else {
            val ids = subtitleBindings.verifiedBadgeIds(tracks).toMutableSet()
            val names = readableSubtitleNames(files) { uri -> LocalAudio.hasStoredCopy(context, uri) }
            val boundIds = tracks.chunked(500).flatMap { group ->
                db.trackSubtitles().getForTracks(group.map { it.id })
            }.mapTo(hashSetOf()) { it.trackId }
            tracks.forEach {
                if (it.id !in boundIds && pickSubtitleName(it.title, names[it.folderId].orEmpty()) != null) ids.add(it.id)
            }
            ids
        }
        val matches = LibraryMatches(stored, badges)
        val byId = folders.associateBy { it.id }
        val parents = hashSetOf<Long>()
        tracks.filter { matches.accepts(it.id) }.forEach {
            var id = it.folderId
            while (id != null && parents.add(id)) id = byId[id]?.parentId
        }
        matches.copy(parents = parents)
    }.flowOn(Dispatchers.IO)

internal data class OfflineQueue<T>(val items: List<T>, val skipped: Int, val startIndex: Int) {
    val notice get() = when {
        items.isEmpty() -> R.string.offline_none
        skipped > 0 -> R.string.offline_skipped
        else -> null
    }
}

internal fun <T> offlineQueue(items: List<T>, selected: Int, playable: (T) -> Boolean): OfflineQueue<T> {
    val kept = items.withIndex().filter { playable(it.value) }
    return OfflineQueue(kept.map { it.value }, items.size - kept.size, kept.indexOfFirst { it.index == selected })
}

enum class LibraryFacetKind { VA, CIRCLE, TAG }
data class LibraryFacet(val kind: LibraryFacetKind, val name: String, val workCount: Int)
data class LibraryFacetFilter(val kind: LibraryFacetKind, val name: String)
enum class WorkCompletionStatus { UNSTARTED, IN_PROGRESS, COMPLETED }
enum class WorkCompletionFilter { ALL, UNSTARTED, IN_PROGRESS, COMPLETED }

internal fun WorkFacts.names(kind: LibraryFacetKind) = when (kind) {
    LibraryFacetKind.VA -> vas
    LibraryFacetKind.CIRCLE -> listOf(circle)
    LibraryFacetKind.TAG -> tags
}.map(String::trim).filter(String::isNotEmpty).distinctBy { it.lowercase() }

internal data class LibraryMetadata(
    val folders: List<FolderEntity> = emptyList(),
    val facts: Map<Long, WorkFacts> = emptyMap(),
) {
    fun update(next: List<FolderEntity>): LibraryMetadata {
        val old = folders.associateBy { it.id }
        return LibraryMetadata(next, buildMap {
            for (folder in next) {
                if (folder.asmrSourceId == null || folder.workMeta == null) continue
                val value = if (old[folder.id]?.asmrSourceId != null && old[folder.id]?.workMeta == folder.workMeta) facts[folder.id]
                    else WorkFacts.fromJson(folder.workMeta)
                if (value != null) put(folder.id, value)
            }
        })
    }

    fun facets() = LibraryFacetKind.entries.associateWith { kind ->
        facts.values.flatMap { it.names(kind) }.groupBy { it.lowercase() }.values
            .map { LibraryFacet(kind, it.first(), it.size) }
            .sortedWith(compareByDescending<LibraryFacet> { it.workCount }.thenBy { it.name.lowercase() })
    }
}

internal data class WorkActivity(val status: WorkCompletionStatus, val recent: Long?)

internal fun LibraryListing.project(
    sort: LibrarySort, metadata: LibraryMetadata, activity: Map<Long, WorkActivity>,
    facet: LibraryFacetFilter?, completion: WorkCompletionFilter,
): LibraryListing {
    val filtered = facet != null || completion != WorkCompletionFilter.ALL
    val candidates = if (!filtered) folders else folders.filter { folder ->
        (facet == null || metadata.facts[folder.id]?.names(facet.kind)?.any { it.equals(facet.name, true) } == true) &&
            (completion == WorkCompletionFilter.ALL || activity[folder.id]?.status?.name == completion.name)
    }
    val order = when (sort) {
        LibrarySort.NAME -> compareBy<FolderEntity> { it.name.lowercase() }
        LibrarySort.ADDED -> compareByDescending { it.addedAt }
        LibrarySort.RECENT_PLAYED -> compareByDescending { activity[it.id]?.recent }
        LibrarySort.RELEASE_DATE -> compareByDescending { metadata.facts[it.id]?.release?.takeIf(isoRelease::matches) }
    }
    val ids = candidates.mapTo(hashSetOf()) { it.id }
    return copy(
        folders = candidates.sortedWith(order.thenByDescending { it.addedAt }.thenBy { it.id }),
        entries = if (filtered) emptyList() else entries,
        workHits = workHits.filterKeys { it in ids },
        playbackCandidates = if (filtered) emptyList() else playbackCandidates,
    )
}

private val isoRelease = Regex("""\d{4}-\d{2}-\d{2}""")

internal fun visibleWorkTracks(
    tree: WorkEntryIndex, tracks: List<TrackEntity>, hidden: HiddenEntries,
    pref: WorkListeningPrefEntity?, original: LibraryRepository.OriginalContents?,
): List<TrackEntity> {
    val default = tree.defaultPath(pref, null, hidden)
        .takeIf { path -> path.drop(1).all { it.isVisibleWorkChild(null, original?.folders) } }
        ?.last()
    return tracks.filter { track ->
        track.id !in hidden.tracks &&
            (track.source != TrackSource.DLSITE || original == null || track.id in original.tracks) &&
            (default == null || tree.paths[track.folderId]?.any { it.id == default.id } == true)
    }
}

private fun ContentIdentity.legacyKey(): String? {
    if (source != TrackSource.ASMR && source != TrackSource.DLSITE) return null
    val code = workKey.substringAfterLast(':')
    val old = WorkIds.canonical(code)
    if (old == code) return null
    val key = contentKey.replaceFirst(":$code:", ":$old:")
    return key.takeIf { acceptsLegacy(ContentIdentity(key, workKey.removeSuffix(code) + old, source)) }
}

internal fun activityFor(
    identities: List<ContentIdentity?>, progress: Map<String, ListeningProgressEntity>, recent: Map<String, Long>,
): WorkActivity {
    var completed = 0
    var started = false
    var latest: Long? = null
    for (identity in identities.filterNotNull()) {
        val key = identity.contentKey
        val alias = identity.legacyKey()
        val legacy = progress[alias]
        val row = progress[key]?.let { preferredProgress(it, legacy) } ?: legacy
        if (row?.completed == true) completed++
        if (row != null && (row.completed || row.positionMs > 0)) started = true
        latest = listOfNotNull(latest, row?.lastPlayedAtMs, recent[key], recent[alias]).maxOrNull()
    }
    val status = when {
        !started -> WorkCompletionStatus.UNSTARTED
        completed == identities.size -> WorkCompletionStatus.COMPLETED
        else -> WorkCompletionStatus.IN_PROGRESS
    }
    return WorkActivity(status, latest)
}

internal fun AppGraph.workActivity() = combine(
    library.observeAllFolders(), library.observeTracks(),
    db.invalidationTracker.createFlow("hidden_work_entries", "work_listening_prefs", "dlsite_original_works",
        "dlsite_original_entries", "japaneseasmr_download_entries", "japaneseasmr_posts", "japaneseasmr_chapter_splits", "japaneseasmr_media"),
) { folders, tracks, _ ->
    val byId = folders.associateBy { it.id }
    val groups = folders.groupBy { workRootOf(it.id, byId)?.id }
    val audio = tracks.groupBy { workRootOf(it.folderId, byId)?.id }
    val identities = contentResolver.resolveTracks(audio.filterKeys { it != null }.values.flatten())
    val prefs = db.history().allWorkPrefs().associateBy { it.workKey }
    val hidden = db.history().allHiddenEntries().groupBy { it.workKey }
    val originals = library.originalContentsByFolder()
    groups.keys.filterNotNull().associateWith { id ->
        val root = byId.getValue(id)
        val rows = audio[id].orEmpty()
        val key = root.entryWorkKey()
        val needsAnchors = prefs[key]?.defaultFolderKey != null || hidden[key].orEmpty().any { it.targetKind == "FOLDER" }
        val tree = workEntryIndex(root, groups.getValue(id), rows,
            rows.mapNotNull { t -> identities[t.id]?.let { t.id to it } }.toMap(),
            if (needsAnchors && root.asmrSourceId != null) hiddenEntries.anchors(root) else emptyMap())
        visibleWorkTracks(tree, rows, tree.hidden(hidden[tree.workKey].orEmpty()), prefs[tree.workKey], originals[id])
            .map { identities[it.id] }
    }
}.combine(combine(
    db.invalidationTracker.createFlow("listening_progress", "recent_playback"),
    privacyPreferences.resumeProgressEnabled, privacyPreferences.recentHistoryEnabled,
) { _, resume, history ->
    val progress = if (resume) db.history().allProgress().associateBy { it.contentKey } else emptyMap()
    val recent = if (history) db.history().allRecent().associate { it.contentKey to it.playedAtMs } else emptyMap()
    progress to recent
}) { works, (progress, recent) ->
    works.mapValues { activityFor(it.value, progress, recent) }
}.flowOn(Dispatchers.IO)
