package com.nanahoshi.audioplayer.data

import android.database.sqlite.SQLiteFullException
import android.util.Log
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nanahoshi.audioplayer.AudioPlayerApplication
import com.nanahoshi.audioplayer.asmr.AsmrClient
import com.nanahoshi.audioplayer.bilibili.BilibiliClient
import com.nanahoshi.audioplayer.data.db.AppDatabase
import com.nanahoshi.audioplayer.data.db.TrackEntity
import com.nanahoshi.audioplayer.data.db.TrackSubtitleBindingEntity
import com.nanahoshi.audioplayer.data.db.TrackSubtitleKind
import com.nanahoshi.audioplayer.playback.SubtitleSource
import com.nanahoshi.audioplayer.withIsolatedApp
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SubtitleSearchFullDiskAndroidTest {
    @Test fun sqliteFullFallsBackToLiveSourceThenRepairsWithoutRebinding() = runBlocking {
        withIsolatedApp(durable = true) { app ->
            // max_page_count is connection-local. Never exhaust shared storage or limit the app database.
            val name = "quota.db"
            val db = Room.databaseBuilder(app, AppDatabase::class.java, name)
                .setJournalMode(RoomDatabase.JournalMode.TRUNCATE).build()
            try {
                val sql = db.openHelper.writableDatabase
                assertEquals(app.getDatabasePath(name).canonicalPath, File(requireNotNull(sql.path)).canonicalPath)
                val identity = ContentIdentityResolver(app, db)
                val host = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
                val repo = SubtitleSearchRepository(
                    db, SubtitleSource(app, db, BilibiliClient(CredentialStore(app)), AsmrClient()),
                    identity, (host as AudioPlayerApplication).graph.player, HiddenWorkEntriesRepository(db, identity),
                )
                val audio = File(app.filesDir, "quota.wav").apply { writeBytes(byteArrayOf(1)) }
                val file = File(app.filesDir, "custom-subtitles/quota.lrc")
                check(file.parentFile!!.mkdirs())
                file.writeText("[00:01.00]alpha")
                val id = db.tracks().insert(
                    TrackEntity(0, TrackSource.LOCAL, "quota", null, 40000, null, audio.path, null, null, null, 1L),
                )
                val input = TrackSubtitleBindingEntity(
                    trackId = id, kind = TrackSubtitleKind.APP_FILE, uri = file.path, updatedAt = 1L,
                )
                db.trackSubtitles().upsert(input)
                val binding = requireNotNull(db.trackSubtitles().getForTrack(id))
                val dao = db.subtitleSearch()
                val initial = SubtitleSearchProfile()
                assertEquals(id, withContext(initial) { repo.search("alpha") }.single().trackId)
                assertFalse(initial.fallback)
                logStorage("quota-setup", app.noBackupFilesDir.usableSpace, initial.fallback, dao.cueCount(id))

                // Atomic replacement with identical path, length and lastModified must invalidate the index.
                val path = file.canonicalPath
                val length = file.length()
                val previous = file.lastModified()
                val replacement = File(file.parentFile, "replacement.tmp")
                replacement.writeText("[00:01.00]bravo")
                assertEquals("replacement must keep byte length", length, replacement.length())
                assertTrue(replacement.setLastModified(previous))
                assertTrue(replacement.renameTo(file))
                assertEquals(path, file.canonicalPath)
                assertEquals(length, file.length())
                assertEquals(previous, file.lastModified())
                assertEquals(id, repo.search("bravo").single().trackId)
                assertTrue(repo.search("alpha").isEmpty())
                val prior = requireNotNull(dao.track(id))
                // Model an interrupted source read that left a complete but empty projection.
                dao.deleteCues(id)
                dao.upsertTrack(prior.copy(cueCount = 0))
                assertEquals(id, repo.search("bravo").single().trackId)
                val beforeQuotaTrack = requireNotNull(dao.track(id))
                val beforeQuotaCues = dao.cuesForTrack(id)
                assertEquals(1, beforeQuotaTrack.cueCount)

                fun pragma(query: String) = sql.query("PRAGMA $query").use {
                    check(it.moveToFirst())
                    it.getLong(0)
                }
                val original = pragma("max_page_count")
                val pages = pragma("page_count")
                val content = buildString {
                    repeat(100) { i -> appendLine("[00:01.${i.toString().padStart(2, '0')}]newest $i ${"z".repeat(256)}") }
                }
                file.writeText(content)
                try {
                    assertEquals(pages, pragma("max_page_count=$pages"))
                    val failure = runCatching {
                        sql.execSQL("CREATE TABLE quota_probe AS SELECT zeroblob(1048576) AS payload")
                    }.exceptionOrNull()
                    assertTrue("Expected SQLITE_FULL, got ${failure?.javaClass}", failure is SQLiteFullException)
                    val profile = SubtitleSearchProfile()
                    val hits = withContext(profile) { repo.search("newest") }
                    assertTrue(profile.fallback)
                    assertEquals(listOf(0, 1, 2, 3, 4), hits.map { it.ordinal })
                    assertTrue(repo.search("bravo").isEmpty())
                    assertEquals(content, file.readText())
                    assertEquals(binding, db.trackSubtitles().getForTrack(id))
                    assertTrue("failed quota rebuild must roll back track row", beforeQuotaTrack == dao.track(id))
                    assertTrue("failed quota rebuild must roll back cue rows", beforeQuotaCues == dao.cuesForTrack(id))
                    logStorage(
                        "quota-fallback",
                        app.noBackupFilesDir.usableSpace,
                        fallback = profile.fallback,
                        cues = dao.cueCount(id),
                        rollback = true,
                    )
                } finally {
                    assertEquals(original, pragma("max_page_count=$original"))
                }
                val restored = SubtitleSearchProfile()
                val hits = withContext(restored) { repo.search("newest") }
                assertFalse(restored.fallback)
                assertEquals(5, hits.size)
                assertEquals(100, dao.cueCount(id))
                assertEquals(100, dao.cuesForTrack(id).size)
                assertTrue(repo.search("bravo").isEmpty())
                assertEquals(binding, db.trackSubtitles().getForTrack(id))
                logStorage("quota-recovered", app.noBackupFilesDir.usableSpace, fallback = restored.fallback, cues = dao.cueCount(id))
            } finally {
                db.close()
            }
        }
    }
}

private fun logStorage(
    stage: String,
    usableBytes: Long,
    fallback: Boolean,
    cues: Int,
    rollback: Boolean? = null,
) {
    Log.i(
        STORAGE_LOG_TAG,
        "stage=$stage pathType=app-file-bound-lrc dbType=isolated-truncate-quota-db " +
            "isolation=durable-no-backup-root usableBytes=$usableBytes fallback=$fallback " +
            "rollback=${rollback ?: "-"} cues=$cues",
    )
}

private const val STORAGE_LOG_TAG = "KotoneStorage"
