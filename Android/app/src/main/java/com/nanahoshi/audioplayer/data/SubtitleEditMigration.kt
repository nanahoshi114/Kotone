package com.nanahoshi.audioplayer.data

import com.nanahoshi.audioplayer.data.db.SubtitleCueEditDao
import com.nanahoshi.audioplayer.data.db.SubtitleSearchDao

internal suspend fun migrateSubtitleIdentityReferences(
    edits: SubtitleCueEditDao?,
    search: SubtitleSearchDao?,
    oldContentKey: String,
    newContentKey: String,
) {
    if (oldContentKey == newContentKey) return
    val oldPrefix = "subtitle:$oldContentKey:"
    val newPrefix = "subtitle:$newContentKey:"
    if (edits != null) {
        val scopes = edits.scopes().filter { it.substringBeforeLast(':') == "subtitle:$oldContentKey" }
        for (oldScope in scopes) {
            val newScope = newPrefix + oldScope.removePrefix(oldPrefix)
            val rows = edits.forScope(oldScope)
            for (record in rows) {
                val existing = edits.find(newScope, record.baseDisplayRevision, record.cueOrdinal)
                val keepOld = existing == null ||
                    record.updatedAtMs > existing.updatedAtMs ||
                    (record.updatedAtMs == existing.updatedAtMs && record.id > existing.id)
                if (keepOld) {
                    edits.upsert(record.copy(id = 0L, editScopeKey = newScope))
                }
                edits.deleteById(record.id)
            }
        }
    }
    if (search != null) {
        search.allTracks().forEach { row ->
            val scope = row.editScopeKey
            val migratedScope = if (scope != null && scope.substringBeforeLast(':') == "subtitle:$oldContentKey") {
                newPrefix + scope.removePrefix(oldPrefix)
            } else scope
            val contentKey = if (row.offsetContentKey == oldContentKey) newContentKey else row.offsetContentKey
            if (migratedScope != scope || contentKey != row.offsetContentKey) {
                search.upsertTrack(row.copy(editScopeKey = migratedScope, offsetContentKey = contentKey))
            }
        }
    }
}
