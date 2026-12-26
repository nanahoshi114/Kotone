package com.nanahoshi.audioplayer.playback

import android.content.Context
import com.nanahoshi.audioplayer.data.TrackSource
import com.nanahoshi.audioplayer.data.db.AppDatabase
import com.nanahoshi.audioplayer.data.db.QueuedTrack
import com.nanahoshi.audioplayer.japaneseasmr.JaChapter
import com.nanahoshi.audioplayer.japaneseasmr.JaChapterResolver
import com.nanahoshi.audioplayer.japaneseasmr.JapaneseAsmrClient

internal class ChapterResolver(
    db: AppDatabase,
    japaneseAsmr: JapaneseAsmrClient,
    private val context: Context,
) {
    private val ja = JaChapterResolver(db, japaneseAsmr, context)

    suspend fun resolve(row: QueuedTrack?): List<JaChapter> {
        if (row == null) return emptyList()
        if (row.source == TrackSource.JAPANESE_ASMR) return ja.resolve(row)
        return normalizeChapters(EmbeddedTags.load(context, row.embeddedPath(context), row.durationMs).chapters, row.durationMs)
    }
}

internal suspend fun QueuedTrack.embeddedPath(context: Context): String? {
    localUri?.let { return it }
    remoteUrl?.takeIf { it.startsWith("/") || it.startsWith("file:") || it.startsWith("content:") }
        ?.let { return it }
    // Unsaved queue rows may play a previously downloaded work via its content identity.
    if (trackId == null && (source == TrackSource.ASMR || source == TrackSource.DLSITE)) {
        return playbackTarget(context).local?.toString()
    }
    return null
}
