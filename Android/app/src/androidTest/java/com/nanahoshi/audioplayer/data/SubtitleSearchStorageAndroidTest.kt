package com.nanahoshi.audioplayer.data

import android.database.sqlite.SQLiteException
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nanahoshi.audioplayer.IsolatedTestApp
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
class SubtitleSearchStorageAndroidTest {
    @Test fun builtIndexIsReusedForUnchangedSource() = runBlocking {
        withSearchFixture { fixture ->
            val buildProfile = SubtitleSearchProfile()
            assertEquals(listOf("alpha original"), fixture.texts("alpha", buildProfile))
            assertFalse("initial search must publish an index instead of falling back", buildProfile.fallback)

            val dao = fixture.db.subtitleSearch()
            val track = requireNotNull(dao.track(fixture.trackId))
            val cues = dao.cuesForTrack(fixture.trackId)
            assertEquals(2, track.cueCount)
            assertEquals(listOf("alpha original", "omega ending"), cues.map { it.originalText })

            // Rebuilds publish through INSERT (REPLACE). Blocking derived inserts proves an unchanged
            // source stays on the persisted index without changing the fixture's source file.
            val sql = fixture.db.openHelper.writableDatabase
            sql.execSQL(
                "CREATE TRIGGER $REUSE_TRACK_TRIGGER BEFORE INSERT ON subtitle_search_tracks " +
                    "WHEN NEW.trackId = ${fixture.trackId} BEGIN SELECT RAISE(ABORT, '$REUSE_GUARD_MESSAGE'); END",
            )
            sql.execSQL(
                "CREATE TRIGGER $REUSE_CUE_TRIGGER BEFORE INSERT ON subtitle_search_cues " +
                    "WHEN NEW.trackId = ${fixture.trackId} BEGIN SELECT RAISE(ABORT, '$REUSE_GUARD_MESSAGE'); END",
            )
            try {
                val reuseProfile = SubtitleSearchProfile()
                assertEquals(listOf("alpha original"), fixture.texts("alpha", reuseProfile))
                assertFalse("unchanged source must reuse the persisted index", reuseProfile.fallback)
                assertEquals(track, dao.track(fixture.trackId))
                assertEquals(cues, dao.cuesForTrack(fixture.trackId))
            } finally {
                sql.execSQL("DROP TRIGGER IF EXISTS $REUSE_TRACK_TRIGGER")
                sql.execSQL("DROP TRIGGER IF EXISTS $REUSE_CUE_TRIGGER")
            }
        }
    }

    @Test fun replacementDeletionAndRestorationNeverServeStaleIndexRows() = runBlocking {
        withSearchFixture { fixture ->
            val dao = fixture.db.subtitleSearch()
            val buildProfile = SubtitleSearchProfile()
            assertEquals(listOf("alpha original"), fixture.texts("alpha", buildProfile))
            assertFalse(buildProfile.fallback)
            val initialTrack = requireNotNull(dao.track(fixture.trackId))
            assertEquals(2, initialTrack.cueCount)
            assertEquals(
                listOf("alpha original", "omega ending"),
                dao.cuesForTrack(fixture.trackId).map { it.originalText },
            )

            fixture.subtitleFile.writeText(REPLACED_SUBTITLES)
            val replaceProfile = SubtitleSearchProfile()
            assertTrue("replaced source must not return old index rows", fixture.texts("alpha", replaceProfile).isEmpty())
            assertFalse(replaceProfile.fallback)
            val replacedTrack = requireNotNull(dao.track(fixture.trackId))
            assertEquals(1, replacedTrack.cueCount)
            assertEquals(
                listOf("fresh replacement only"),
                dao.cuesForTrack(fixture.trackId).map { it.originalText },
            )
            assertEquals(listOf("fresh replacement only"), fixture.texts("fresh"))
            assertTrue(fixture.texts("omega").isEmpty())

            assertTrue(fixture.subtitleFile.delete())
            val missingProfile = SubtitleSearchProfile()
            assertTrue("deleted source must not return stale hits", fixture.texts("fresh", missingProfile).isEmpty())
            assertFalse(missingProfile.fallback)
            val missingTrack = requireNotNull(dao.track(fixture.trackId))
            assertEquals(0, missingTrack.cueCount)
            assertTrue(dao.cuesForTrack(fixture.trackId).isEmpty())
            assertFalse("deleting the source must invalidate the validation state", missingTrack == replacedTrack)

            fixture.subtitleFile.writeText(INITIAL_SUBTITLES)
            val restoreProfile = SubtitleSearchProfile()
            assertEquals(listOf("alpha original"), fixture.texts("alpha", restoreProfile))
            assertFalse(restoreProfile.fallback)
            val restoredTrack = requireNotNull(dao.track(fixture.trackId))
            assertEquals(2, restoredTrack.cueCount)
            assertEquals(
                listOf("alpha original", "omega ending"),
                dao.cuesForTrack(fixture.trackId).map { it.originalText },
            )
            assertTrue(fixture.texts("fresh").isEmpty())
            assertFalse("restoring the source must rebuild its projection", restoredTrack == missingTrack)
        }
    }

    @Test fun derivedWriteFaultFallsBackLinearlyRollsBackAndRecovers() = runBlocking {
        withSearchFixture { fixture ->
            val dao = fixture.db.subtitleSearch()
            val buildProfile = SubtitleSearchProfile()
            assertEquals(listOf("alpha original"), fixture.texts("alpha", buildProfile))
            assertFalse(buildProfile.fallback)
            val beforeTrack = requireNotNull(dao.track(fixture.trackId))
            val beforeCues = dao.cuesForTrack(fixture.trackId)
            assertEquals(2, beforeCues.size)

            // Test-instance-only fault injection: RAISE(ABORT) rejects derived cue inserts for this
            // fixture track. It does not intercept files, tracks, or real storage exhaustion (ENOSPC).
            val sql = fixture.db.openHelper.writableDatabase
            sql.execSQL(
                "CREATE TRIGGER $FAULT_TRIGGER BEFORE INSERT ON subtitle_search_cues " +
                    "WHEN NEW.trackId = ${fixture.trackId} BEGIN SELECT RAISE(ABORT, '$FAULT_MESSAGE'); END",
            )
            val definition = requireNotNull(fixture.db.triggerSql(FAULT_TRIGGER))
            assertTrue(definition.contains("RAISE(ABORT"))
            assertTrue(definition.contains(FAULT_MESSAGE))

            val triggerError = try {
                sql.execSQL(
                    "INSERT INTO subtitle_search_cues " +
                        "(trackId, cueIndex, startMs, endMs, originalText, normalizedOriginalText) " +
                        "VALUES (?, 99, 0, 1, 'guard', 'guard')",
                    arrayOf<Any>(fixture.trackId),
                )
                null
            } catch (failure: SQLiteException) {
                failure
            }
            assertTrue("private fixture trigger must fire", triggerError != null)
            assertTrue(
                "unexpected SQLite error: ${triggerError?.message}",
                triggerError?.message.orEmpty().contains(FAULT_MESSAGE),
            )
            assertEquals(beforeTrack, dao.track(fixture.trackId))
            assertEquals(beforeCues, dao.cuesForTrack(fixture.trackId))

            fixture.subtitleFile.writeText(REPLACED_SUBTITLES)
            assertEquals("subtitle source writes must remain allowed", REPLACED_SUBTITLES, fixture.subtitleFile.readText())

            val fallbackProfile = SubtitleSearchProfile()
            val fallbackHit = fixture.search("fresh", fallbackProfile)[fixture.trackId].orEmpty().single()
            assertTrue("blocked derived write must take the linear source fallback", fallbackProfile.fallback)
            assertEquals("fresh replacement only", fallbackHit.cue.text)
            assertEquals(2_000L, fallbackHit.cue.startMs)
            assertEquals("failed cache rewrite must roll back its track row", beforeTrack, dao.track(fixture.trackId))
            assertEquals("failed cache rewrite must restore deleted cues", beforeCues, dao.cuesForTrack(fixture.trackId))

            val staleProfile = SubtitleSearchProfile()
            assertTrue("fallback must read the changed source, not old cache rows", fixture.texts("alpha", staleProfile).isEmpty())
            assertTrue(staleProfile.fallback)
            assertEquals(beforeTrack, dao.track(fixture.trackId))
            assertEquals(beforeCues, dao.cuesForTrack(fixture.trackId))

            sql.execSQL("DROP TRIGGER $FAULT_TRIGGER")
            assertTrue("fault trigger must be removed", fixture.db.triggerSql(FAULT_TRIGGER) == null)

            val recoveryProfile = SubtitleSearchProfile()
            assertEquals(listOf("fresh replacement only"), fixture.texts("fresh", recoveryProfile))
            assertFalse("clearing the write fault must rebuild the index", recoveryProfile.fallback)
            val recoveredTrack = requireNotNull(dao.track(fixture.trackId))
            val recoveredCues = dao.cuesForTrack(fixture.trackId)
            assertEquals(1, recoveredTrack.cueCount)
            assertEquals(
                listOf("fresh replacement only"),
                recoveredCues.map { it.normalizedOriginalText },
            )
            assertFalse("recovered projection must replace the old validation state", recoveredTrack == beforeTrack)
            assertFalse("recovered projection must replace old cue rows", recoveredCues == beforeCues)

            val reuseProfile = SubtitleSearchProfile()
            assertEquals(listOf("fresh replacement only"), fixture.texts("fresh", reuseProfile))
            assertFalse("recovered index must serve hits without fallback", reuseProfile.fallback)
            assertEquals(recoveredTrack, dao.track(fixture.trackId))
            assertEquals(recoveredCues, dao.cuesForTrack(fixture.trackId))
            val missingProfile = SubtitleSearchProfile()
            assertTrue(fixture.texts("alpha", missingProfile).isEmpty())
            assertFalse("recovered index must serve misses without fallback", missingProfile.fallback)
        }
    }
}

private class SearchFixture(
    app: IsolatedTestApp,
    val db: AppDatabase,
    val cache: SubtitleSearchCache,
    val trackId: Long,
    val subtitleFile: File,
) {
    private val resolver = ContentIdentityResolver(app, db)

    suspend fun search(query: String, profile: SubtitleSearchProfile? = null): Map<Long, List<LocalMatch>> {
        val track = requireNotNull(db.tracks().getById(trackId))
        val folders = db.folders().all().associateBy { it.id }
        val identities = resolver.resolveTracks(listOf(track))
        return if (profile == null) {
            cache.matches(listOf(track), folders, identities, query, limit = 5, total = 80)
        } else {
            withContext(profile) {
                cache.matches(listOf(track), folders, identities, query, limit = 5, total = 80)
            }
        }
    }

    suspend fun texts(query: String, profile: SubtitleSearchProfile? = null): List<String> =
        search(query, profile)[trackId].orEmpty().map { it.cue.text }
}

private suspend fun withSearchFixture(block: suspend (SearchFixture) -> Unit) {
    withIsolatedApp(durable = true) { app ->
        val databaseFile = app.getDatabasePath(DATABASE_NAME)
        check(databaseFile.path.startsWith(app.root.path + File.separator)) {
            "Room fixture must stay under the isolated test root"
        }
        val db = Room.databaseBuilder(app, AppDatabase::class.java, DATABASE_NAME).build()
        try {
            val directory = File(app.filesDir, "storage-fixture").apply {
                check(mkdirs() || isDirectory)
            }
            val subtitleFile = File(directory, "bound.lrc").apply { writeText(INITIAL_SUBTITLES) }
            val audioFile = File(directory, "bound.wav").apply { writeBytes(byteArrayOf(0)) }
            val trackId = db.tracks().insert(
                TrackEntity(
                    source = TrackSource.LOCAL,
                    title = "storage fixture",
                    artist = null,
                    durationMs = 10_000L,
                    coverUri = null,
                    localUri = audioFile.path,
                    bvid = null,
                    cid = null,
                    page = null,
                    addedAt = 1L,
                ),
            )
            db.trackSubtitles().upsert(
                TrackSubtitleBindingEntity(
                    trackId = trackId,
                    kind = TrackSubtitleKind.APP_FILE,
                    uri = subtitleFile.path,
                    updatedAt = 1L,
                ),
            )
            val source = SubtitleSource(app, db, BilibiliClient(CredentialStore(app)), AsmrClient())
            val cache = SubtitleSearchCache(db, source, pending = { emptyMap() })
            block(SearchFixture(app, db, cache, trackId, subtitleFile))
        } finally {
            db.close()
        }
    }
}

private fun AppDatabase.triggerSql(name: String): String? =
    openHelper.readableDatabase.query(
        "SELECT sql FROM sqlite_master WHERE type = 'trigger' AND name = ?",
        arrayOf(name),
    ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }

private const val DATABASE_NAME = "subtitle-search-storage.db"
private const val INITIAL_SUBTITLES = "[00:01.00]alpha original\n[00:03.00]omega ending\n"
private const val REPLACED_SUBTITLES = "[00:02.00]fresh replacement only\n"
private const val REUSE_TRACK_TRIGGER = "kotone_storage_test_reuse_track_guard"
private const val REUSE_CUE_TRIGGER = "kotone_storage_test_reuse_cue_guard"
private const val REUSE_GUARD_MESSAGE = "kotone_storage_test_reuse_write"
private const val FAULT_TRIGGER = "kotone_storage_test_derived_cue_fault"
private const val FAULT_MESSAGE = "kotone_storage_test_derived_cue_write"
