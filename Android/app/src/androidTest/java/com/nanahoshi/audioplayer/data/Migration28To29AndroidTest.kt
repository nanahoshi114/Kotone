package com.nanahoshi.audioplayer.data

import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nanahoshi.audioplayer.assertSchemaMatchesFresh
import com.nanahoshi.audioplayer.data.db.AppDatabase
import com.nanahoshi.audioplayer.data.db.SubtitleCueEditEntity
import com.nanahoshi.audioplayer.data.db.SubtitleSearchCueEntity
import com.nanahoshi.audioplayer.data.db.SubtitleSearchTrackEntity
import com.nanahoshi.audioplayer.withIsolatedApp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Migration28To29AndroidTest {
    @Test
    fun migratesV28WithDataAndMatchesFreshSchema() = runBlocking {
        withIsolatedApp { app ->
            val name = "upgrade-28-29.db"
            Room.databaseBuilder(app, AppDatabase::class.java, name).build().use {
                assertEquals(29, it.openHelper.writableDatabase.version)
            }
            SQLiteDatabase.openDatabase(app.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { old ->
                old.removeV29SchemaChanges()
                old.execSQL("PRAGMA foreign_keys=ON")
                old.execSQL("INSERT INTO folders(id,parentId,name,position) VALUES(1,NULL,'Music',0),(2,1,'Disc',0)")
                old.execSQL(
                    "INSERT INTO tracks(id,folderId,source,title,durationMs,localUri,addedAt) " +
                        "VALUES(3,2,'LOCAL','Intro',1234,'content://media/3',42)",
                )
                old.execSQL("INSERT INTO track_subtitles(trackId,kind,uri,offsetMs,updatedAt) VALUES(3,'EXTERNAL_URI','content://media/4',500,43)")
                old.execSQL("INSERT INTO subtitle_offset_prefs(contentKey,subtitleSourceKey,offsetMs,updatedAtMs) VALUES('local:/audio/3','manual:abc',500,44)")
                old.version = 28
            }
            Room.databaseBuilder(app, AppDatabase::class.java, name)
                .addMigrations(AppDatabase.MIGRATION_28_29).build().use { db ->
                    val sql = db.openHelper.writableDatabase
                    assertEquals(29, sql.version)
                    assertSchemaMatchesFresh(db, app)
                    assertEquals("Disc", db.folders().get(2)?.name)
                    assertEquals(2L, db.tracks().getById(3)?.folderId)
                    sql.query("SELECT offsetMs FROM track_subtitles WHERE trackId=3").use {
                        assertTrue(it.moveToFirst())
                        assertEquals(500, it.getInt(0))
                    }
                    sql.query("SELECT offsetMs FROM subtitle_offset_prefs WHERE contentKey='local:/audio/3'").use {
                        assertTrue(it.moveToFirst())
                        assertEquals(500, it.getInt(0))
                    }
                    for (table in listOf("subtitle_cue_edits", "subtitle_search_tracks", "subtitle_search_cues")) {
                        sql.query("SELECT COUNT(*) FROM $table").use { rows ->
                            assertTrue(rows.moveToFirst())
                            assertEquals(0, rows.getInt(0))
                        }
                    }
                    sql.query("PRAGMA foreign_key_check").use { assertTrue(!it.moveToFirst()) }

                    val edit = SubtitleCueEditEntity(
                        editScopeKey = "generated:audio-fp",
                        baseDisplayRevision = "rev-1",
                        cueOrdinal = 0,
                        origStartMs = 0,
                        origEndMs = 1000,
                        origTextDigest = "digest",
                        editedText = "edited",
                        editedTranslation = "",
                        updatedAtMs = 100,
                    )
                    val editId = db.subtitleEdits().upsert(edit)
                    assertTrue(editId > 0)
                    assertEquals("edited", db.subtitleEdits().forScope("generated:audio-fp").single().editedText)
                    try {
                        sql.execSQL(
                            "INSERT INTO subtitle_cue_edits(editScopeKey,baseDisplayRevision,cueOrdinal,origStartMs,origEndMs,origTextDigest,updatedAtMs) " +
                                "VALUES('generated:audio-fp','rev-1',0,0,1000,'digest',200)",
                        )
                        fail("unique (scope, revision, ordinal) index must reject duplicates")
                    } catch (_: SQLiteConstraintException) {
                    }
                    // Edits are intentionally independent of tracks and have no foreign key.
                    db.subtitleEdits().upsert(edit.copy(
                        editScopeKey = "subtitle:missing-content:source", cueOrdinal = 88,
                    ))

                    db.subtitleSearch().upsertTrack(
                        SubtitleSearchTrackEntity(
                            trackId = 3,
                            sourceRevision = "rev",
                            editScopeKey = "generated:audio-fp",
                            offsetContentKey = "local:/audio/3",
                            offsetSourceKey = "generated:audio-fp",
                            localState = "READY",
                            cueCount = 2,
                            indexedAtMs = 500,
                        ),
                    )
                    db.subtitleSearch().upsertCues(
                        listOf(
                            SubtitleSearchCueEntity(
                                trackId = 3, cueIndex = 0, startMs = 0, endMs = 1000,
                                originalText = "こんにちは", translationText = "你好",
                                normalizedOriginalText = "こんにちは", normalizedTranslationText = "你好",
                            ),
                            SubtitleSearchCueEntity(
                                trackId = 3, cueIndex = 1, startMs = 1000, endMs = 2000,
                                originalText = "さようなら", translationText = null,
                                normalizedOriginalText = "さようなら", normalizedTranslationText = null,
                            ),
                        ),
                    )
                    assertEquals(2, db.subtitleSearch().cueCount(3))
                    assertEquals(2, db.subtitleSearch().cuesForTrack(3).size)
                    assertEquals(1, db.subtitleSearch().cuesPage(3, 0, 10).size)
                    assertEquals(1, db.subtitleSearch().candidates(listOf(3L), "你好", 10, 0).size)
                    assertEquals(3L, db.subtitleSearch().indexedTrackIds().single())

                    sql.execSQL("DELETE FROM tracks WHERE id=3")
                    assertNull(db.subtitleSearch().track(3))
                    assertEquals(0, db.subtitleSearch().cueCount(3))
                    assertEquals(1, db.subtitleEdits().forScope("generated:audio-fp").size)
                    assertNotNull(db.subtitleEdits().forScope("subtitle:missing-content:source").single())
                    sql.query("PRAGMA foreign_key_check").use { assertTrue(!it.moveToFirst()) }
                }
        }
    }
}

private inline fun AppDatabase.use(block: (AppDatabase) -> Unit) {
    try { block(this) } finally { close() }
}
