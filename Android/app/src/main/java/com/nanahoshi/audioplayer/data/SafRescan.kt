package com.nanahoshi.audioplayer.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract as Docs
import android.provider.DocumentsContract.Document as Doc
import androidx.room.withTransaction
import com.nanahoshi.audioplayer.data.db.AppDatabase
import com.nanahoshi.audioplayer.data.db.FolderEntity
import com.nanahoshi.audioplayer.data.db.TrackEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

// Order: workImportLock (when needed) -> SAF/subtitle mutation -> Room. Never acquire in reverse.
internal val safGrantLock = kotlinx.coroutines.sync.Mutex()

internal suspend fun <T> Context.registerSafGrant(uri: Uri?, register: suspend () -> T): T =
    safGrantLock.withLock {
        if (uri != null && uri.scheme == "content") {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {
                // Ordinary imports can use a session grant; repair/rescan require persistedRead below.
            }
        }
        register()
    }

internal fun Context.persistedRead(uri: Uri) =
    contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }

internal suspend fun AppDatabase.ordinaryParent(parent: Long?): Boolean {
    var id = parent
    val seen = hashSetOf<Long>()
    while (id != null) {
        val folder = folders().get(id) ?: return false
        if (!seen.add(id) || !folder.ordinary()) return false
        id = folder.parentId
    }
    return true
}

private fun FolderEntity.ordinary() = asmrWorkId == null && asmrSourceId == null && biliBvid == null

internal suspend fun Context.scanAudioTree(tree: Uri): AudioNode {
    val root = Docs.getTreeDocumentId(tree)
    val projection = arrayOf(Doc.COLUMN_DOCUMENT_ID, Doc.COLUMN_DISPLAY_NAME, Doc.COLUMN_MIME_TYPE, Doc.COLUMN_SIZE)
    val visited = hashSetOf<String>()
    suspend fun read(id: String, name: String): AudioNode {
        currentCoroutineContext().ensureActive()
        check(visited.add(id))
        val files = mutableListOf<Uri>()
        val details = mutableMapOf<Uri, ScannedAudio>()
        val dirs = mutableListOf<Pair<String, String>>()
        val children = Docs.buildChildDocumentsUriUsingTree(tree, id)
        checkNotNull(contentResolver.query(children, projection, null, null, null)).use { c ->
            val key = c.getColumnIndexOrThrow(Doc.COLUMN_DOCUMENT_ID)
            val label = c.getColumnIndexOrThrow(Doc.COLUMN_DISPLAY_NAME)
            val size = c.getColumnIndex(Doc.COLUMN_SIZE)
            val type = c.getColumnIndexOrThrow(Doc.COLUMN_MIME_TYPE)
            while (c.moveToNext()) {
                currentCoroutineContext().ensureActive()
                val child = checkNotNull(c.getString(key))
                val title = checkNotNull(c.getString(label))
                if (checkNotNull(c.getString(type)) == Doc.MIME_TYPE_DIR) dirs += child to title
                else if (LocalAudio.isAudio(title)) {
                    val uri = Docs.buildDocumentUriUsingTree(tree, child)
                    files += uri
                    details[uri] = ScannedAudio(title, if (size < 0 || c.isNull(size)) null else c.getLong(size))
                }
            }
            check(!c.extras.getBoolean(Docs.EXTRA_LOADING) && !c.extras.containsKey(Docs.EXTRA_ERROR))
        }
        return AudioNode(name, files, dirs.map { read(it.first, it.second) }, id, details)
    }
    return read(root, LocalAudio.displayName(this, Docs.buildDocumentUriUsingTree(tree, root)))
}

// Document IDs can be opaque and a vanished document cannot be queried for its old label.
// Keep only hashes, never a raw grant or filename.
internal fun Context.rememberLabels(node: AudioNode) {
    val edit = getSharedPreferences("saf_labels", Context.MODE_PRIVATE).edit()
    fun visit(current: AudioNode) {
        current.details.forEach { (uri, info) -> edit.putString(sha256Hex(uri.toString()), sha256Hex(info.displayName)) }
        current.children.forEach(::visit)
    }
    visit(node)
    edit.apply()
}

internal fun linkedRoot(folders: List<FolderEntity>, uri: String) =
    folders.firstOrNull { it.ordinary() && it.treeUri == uri }

internal fun skipLinkedChild(folder: FolderEntity?) = folder?.treeUri != null

internal fun strongRepair(sameTree: Boolean, sameFolder: Boolean, old: Long, fresh: Long) =
    if (old > 0 && fresh > 0) kotlin.math.abs(fresh - old) <= 2_000L else sameTree && sameFolder

// LOCAL content keys use this same locator, independently of folder or work hints.
internal class LocalClaims(existing: List<TrackEntity>) {
    private val owners = existing.groupBy { it.localUri?.let(::localLocator) }
    private val claimed = hashSetOf<String>()

    fun owner(uri: String) = localLocator(uri)?.let { owners[it]?.singleOrNull() }

    fun claim(uri: String, replacing: Long? = null): Boolean {
        val key = localLocator(uri) ?: return false
        if (key in owners && (replacing == null || owners[key]?.singleOrNull()?.id != replacing)) return false
        return claimed.add(key)
    }
}

internal fun checkContentTargets(before: Map<Long, ContentIdentity>, after: Map<Long, ContentIdentity>) {
    val keys = before.filterKeys { it !in after }.values.mapTo(hashSetOf()) { it.contentKey }
    for (identity in after.values) if (!keys.add(identity.contentKey)) throw BindingConflict()
}

internal class BindingConflict : Exception()
internal data class ScanResult(
    val added: Int, val unchanged: Int = 0,
    val missing: List<TrackEntity> = emptyList(), val repaired: Set<Long> = emptySet(),
)

internal suspend fun ScanResult.refreshRepaired(refresh: suspend (Set<Long>) -> Unit): ScanResult {
    if (repaired.isNotEmpty()) refresh(repaired)
    return this
}

internal fun matchDirectory(children: List<FolderEntity>, name: String, doc: String?): FolderEntity? {
    val matches = children.filter { doc != null && it.treeDocumentId == doc }.ifEmpty { children.filter { it.name == name } }
    if (matches.size > 1) throw BindingConflict()
    return matches.singleOrNull()
}

internal fun checkBindingOwner(id: Long, owner: Long?) {
    if (owner != null && owner != id) throw BindingConflict()
}

internal fun retainLocalWork(old: String, new: String, siblings: Collection<String>) =
    old != new && (old in siblings || new in siblings)

private suspend fun LibraryRepository.rebind(changes: Map<TrackEntity, String>) {
    if (changes.isEmpty()) return
    val resolver = ContentIdentityResolver(context, db)
    val before = resolver.resolveTracks(db.queue().localCandidates())
    val ids = changes.keys.mapTo(hashSetOf()) { it.id }
    val untouched = before.filterKeys { it !in ids }.values.mapTo(hashSetOf()) { it.workKey }
    val after = resolver.resolveTracks(changes.map { (track, uri) -> track.copy(localUri = uri) })
    if (after.keys != ids) throw BindingConflict()
    checkContentTargets(before, after)
    val routes = ids.groupBy { before[it]?.workKey }.mapValues { (_, group) ->
        group.map { after.getValue(it).workKey }.toSet()
    }
    for ((track, uri) in changes) {
        require(track.source == TrackSource.LOCAL)
        checkBindingOwner(track.id, db.tracks().findByLocalUri(uri)?.id)
        db.tracks().updateLocalUri(track.id, uri)
        val old = before[track.id] ?: continue
        val new = after.getValue(track.id)
        val retain = retainLocalWork(old.workKey, new.workKey, untouched) ||
            (old.workKey != new.workKey && routes[old.workKey]?.size != 1)
        db.history().adoptIdentity(
            old, new, track.id, retainWork = retain,
            edits = db.subtitleEdits(), search = db.subtitleSearch(),
        )
    }
}

internal suspend fun LibraryRepository.repairLocal(id: Long, uri: Uri) = withContext(Dispatchers.IO) {
    workImportLock.withLock {
        context.registerSafGrant(uri) {
            if (!context.persistedRead(uri)) throw SecurityException()
            check(LocalAudio.contentUriReadable(context, uri))
            db.withTransaction { rebind(mapOf(checkNotNull(db.tracks().getById(id)) to uri.toString())) }
        }
    }
}

internal data class TreeDiff(val unchanged: Set<String>, val added: Set<String>, val missing: Set<String>)

internal fun diffTree(old: Set<String>, scanned: Set<String>) =
    TreeDiff(old intersect scanned, scanned - old, old - scanned)

internal fun <T> uniqueMove(old: List<T>, fresh: List<*>): T? =
    if (fresh.size == 1) old.singleOrNull() else null

internal suspend fun LibraryRepository.rescan(id: Long, replacement: Uri?) = withContext(Dispatchers.IO) {
    workImportLock.withLock { context.registerSafGrant(replacement) { rescanLocked(id, replacement) } }
}

internal suspend fun LibraryRepository.rescanLocked(id: Long, replacement: Uri?, scanned: AudioNode? = null): ScanResult {
    val root = checkNotNull(db.folders().get(id))
    val tree = replacement ?: Uri.parse(checkNotNull(root.treeUri))
    if (!context.persistedRead(tree)) throw SecurityException()
    val scan = scanned ?: context.scanAudioTree(tree)
    val all = scan.allFiles().distinct()
    val known = db.queue().localCandidates().mapNotNull { it.localUri }.toSet()
    val metadata = all.filterNot { it.toString() in known }.associateWith {
        currentCoroutineContext().ensureActive()
        LocalAudio.readMetadata(context, it)
    }
    val result = db.withTransaction {
        if (!context.persistedRead(tree)) throw SecurityException()
        check(db.folders().get(id) == root && db.ordinaryParent(id))
        val foldersById = db.folders().all().associateBy { it.id }
        val folders = foldersById.values.groupBy { it.parentId }
        val scope = mutableListOf<Long>()
        fun collect(key: Long) {
            scope += key
            folders[key].orEmpty().filter { it.ordinary() && it.treeUri == null }.forEach { collect(it.id) }
        }
        collect(id)
        val originalTree = root.treeUri
        val tracks = scope.chunked(500).flatMap { db.tracks().inFolders(it) }
            .filter { it.source == TrackSource.LOCAL && it.localUri != null }
        // Direct OpenDocument grants and tree grants can address the same document.
        val direct = tracks.filter { track ->
            val uri = Uri.parse(track.localUri)
            uri.authority == tree.authority && "document" in uri.pathSegments
        }.groupBy { Docs.getDocumentId(Uri.parse(it.localUri)) }
        val byDocument = scope.filter { it != id }.mapNotNull { key ->
            foldersById[key]?.takeIf { it.treeDocumentId != null }
        }.groupBy { it.treeDocumentId }
        val claimed = hashSetOf<Long>()
        val created = mutableListOf<Long>()
        val labels = mutableMapOf<Uri, String>()
        val destinations = linkedMapOf<Uri, Long>()
        suspend fun visit(node: AudioNode, folder: FolderEntity) {
            currentCoroutineContext().ensureActive()
            val updated = folder.copy(treeDocumentId = node.documentId, treeUri = if (folder.id == id) tree.toString() else null)
            if (updated != folder) db.folders().update(updated)
            node.details.forEach { (uri, info) -> labels[uri] = sha256Hex(info.displayName) }
            node.files.forEach { destinations[it] = folder.id }
            val children = folders[folder.id].orEmpty()
            val names = hashSetOf<String>()
            for (child in node.children) {
                if (!names.add(child.name)) throw BindingConflict()
                val stable = if (tree.toString() == originalTree)
                    byDocument[child.documentId]?.singleOrNull() else null
                val match = stable ?: matchDirectory(children, child.name, child.documentId)
                if (skipLinkedChild(match)) continue
                if (match != null && children.any { it.id != match.id && it.name == child.name }) {
                    throw BindingConflict()
                }
                val target = match ?: FolderEntity(parentId = folder.id, name = child.name,
                    position = db.folders().maxPosition(folder.id) + 1, addedAt = System.currentTimeMillis())
                    .let { it.copy(id = db.folders().insert(it)) }
                if (match == null) created += target.id
                if (!claimed.add(target.id) || !target.ordinary()) throw BindingConflict()
                val moved = target.copy(parentId = folder.id, name = child.name)
                if (moved != target) db.folders().update(moved)
                visit(child, moved)
            }
        }
        visit(scan, root)
        val present = destinations.keys.map { it.toString() }.toSet()
        val diff = diffTree(tracks.mapNotNull { it.localUri }.toSet(), present)
        val missing = tracks.filter {
            val path = it.localUri.orEmpty()
            path in diff.missing && (originalTree == null || "/tree/" in path)
        }.toMutableList()
        val unchanged = tracks.filter { it.localUri in diff.unchanged }.associateBy { it.localUri }
        for ((uri, folder) in destinations) {
            val existing = unchanged[uri.toString()] ?: continue
            if (existing.folderId != folder) db.tracks().setFolder(existing.id, folder)
        }
        val claims = LocalClaims(db.queue().localCandidates())
        val fresh = destinations.keys.filter {
            it.toString() in diff.added && db.tracks().findByLocalUri(it.toString()) == null &&
                claims.claim(it.toString(), direct[Docs.getDocumentId(it)]?.singleOrNull()?.id)
        }
        val saved = context.getSharedPreferences("saf_labels", Context.MODE_PRIVATE)
        val oldNames = missing.mapNotNull { track ->
            val raw = checkNotNull(track.localUri)
            val name = saved.getString(sha256Hex(raw), null) ?: runCatching {
                context.contentResolver.query(Uri.parse(raw), arrayOf(Doc.COLUMN_DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0)?.let(::sha256Hex) else null }
            }.getOrNull()
            name?.let { it to track }
        }.groupBy({ it.first }, { it.second })
        val newNames = fresh.groupBy { labels.getValue(it) }
        val exact = fresh.associateWith { direct[Docs.getDocumentId(it)]?.singleOrNull() }
        val reserved = exact.values.filterNotNull().toSet()
        val repaired = linkedMapOf<TrackEntity, String>()
        var added = 0
        for (uri in fresh) {
            currentCoroutineContext().ensureActive()
            val folder = destinations.getValue(uri)
            val name = labels.getValue(uri)
            val candidates = oldNames[name].orEmpty()
            val siblings = candidates.filter { it.folderId == folder }
            val sameFolder = newNames.getValue(name).filter { destinations[it] == folder }
            val sameTree = tree.toString() == originalTree
            val meta = metadata.getValue(uri)
            val candidate = uniqueMove(siblings, sameFolder)?.takeIf { sameTree }
                ?: uniqueMove(candidates, newNames.getValue(name))
            val old = exact[uri] ?: candidate?.takeIf {
                val sameGrant = sameTree && it.localUri?.startsWith("$originalTree/document/") == true
                it !in reserved && strongRepair(sameGrant, it.folderId == folder, it.durationMs, meta.durationMs)
            }
            if (old != null) {
                repaired[old] = uri.toString()
                db.tracks().setFolder(old.id, folder)
                missing.remove(old)
            } else {
                // Leave weak matches unclaimed so explicit repair can still bind the URI.
                if (candidate != null && candidate !in reserved) continue
                db.tracks().insert(TrackEntity(source = TrackSource.LOCAL, title = meta.title, artist = meta.artist,
                    durationMs = meta.durationMs, coverUri = meta.coverPath, localUri = uri.toString(),
                    bvid = null, cid = null, page = null, addedAt = System.currentTimeMillis(), folderId = folder))
                added++
            }
        }
        rebind(repaired)
        // A new branch can contain only aliases or unclaimed replacements.
        for (folder in created.asReversed()) {
            if (db.folders().childrenOf(folder).isEmpty() && db.tracks().inFolder(folder).isEmpty()) {
                db.folders().delete(folder)
            }
        }
        ScanResult(added, diff.unchanged.size, missing, repaired.keys.mapTo(hashSetOf()) { it.id })
    }
    context.rememberLabels(scan)
    return result
}
