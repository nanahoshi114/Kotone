package com.nanahoshi.audioplayer.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nanahoshi.audioplayer.asmr.AsmrClient
import com.nanahoshi.audioplayer.bilibili.BilibiliClient
import com.nanahoshi.audioplayer.data.CredentialStore
import com.nanahoshi.audioplayer.data.LibraryRepository
import com.nanahoshi.audioplayer.data.TrackSource
import com.nanahoshi.audioplayer.data.db.TrackEntity
import com.nanahoshi.audioplayer.dlsite.DlsiteClient
import com.nanahoshi.audioplayer.withIsolatedApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaylistCreationTransactionTest {
    @Test fun singleTrackAppendIsOrderedAndRejectsInvalidTargets() = runBlocking {
        withIsolatedApp { app ->
            val db = app.inMemoryDatabase()
            try {
                val credentials = CredentialStore(app)
                val library = LibraryRepository(app, db, BilibiliClient(credentials), AsmrClient(), DlsiteClient(credentials))
                val track = TrackEntity(
                    source = TrackSource.LOCAL, title = "A", artist = null, durationMs = 60000,
                    coverUri = null, localUri = "/fixture/a", bvid = null, cid = null, page = null, addedAt = 1,
                )
                val a = db.tracks().insert(track)
                val b = db.tracks().insert(track.copy(title = "B", localUri = "/fixture/b"))
                val list = library.createPlaylistAndAdd("first", listOf(a))
                val other = library.createPlaylist("second")
                check(library.addTrackToPlaylist(other, b))
                check(library.addTrackToPlaylist(list, b))
                db.playlists().touch(list, 42L)
                check(!library.addTrackToPlaylist(list, a))
                assertEquals(42L, library.observePlaylist(list).first()!!.updatedAt)
                assertEquals(listOf(a, b), db.playlists().items(list).map { it.trackId })
                val online = library.createPlaylist("online")
                db.collections().insert(com.nanahoshi.audioplayer.data.db.BiliCollectionEntity(online, "SERIES", 1L, "{}"))
                check(library.observePlaylists().first().none { it.id == online })
                check(runCatching { library.addTrackToPlaylist(online, a) }.isFailure)
                check(db.playlists().items(online).isEmpty())
                check(runCatching { library.addTrackToPlaylist(list, 999L) }.isFailure)
                library.deletePlaylist(other)
                check(runCatching { library.addTrackToPlaylist(other, a) }.isFailure)
                assertEquals(listOf(a, b), db.playlists().items(list).map { it.trackId })
                Unit
            } finally {
                db.close()
            }
        }
    }

    @Test fun distinctValidTracksAndReadOnlyTargets() = runBlocking {
        withIsolatedApp { app ->
            val db = app.inMemoryDatabase()
            try {
                val credentials = CredentialStore(app)
                val library = LibraryRepository(app, db, BilibiliClient(credentials), AsmrClient(), DlsiteClient(credentials))
                val track = TrackEntity(
                    source = TrackSource.LOCAL, title = "A", artist = null, durationMs = 60000,
                    coverUri = null, localUri = "/fixture/a", bvid = null, cid = null, page = null, addedAt = 1,
                )
                val id = db.tracks().insert(track)
                val created = library.createPlaylistAndAdd(" set ", listOf(id, id, 999))
                assertEquals(listOf(id), db.playlists().trackIds(created))
                val empty = library.createPlaylist("empty")
                library.addToPlaylist(empty, listOf(id))
                assertEquals(listOf(id), db.playlists().trackIds(empty))
                val online = library.createPlaylist("online")
                db.collections().insert(com.nanahoshi.audioplayer.data.db.BiliCollectionEntity(online, "SERIES", 1L, "{}"))
                check(runCatching { library.addToPlaylist(online, listOf(id)) }.isFailure)
                check(db.playlists().trackIds(online).isEmpty())
                check(runCatching { library.createPlaylistAndAdd("invalid", listOf(999)) }.isFailure)
                db.openHelper.writableDatabase.execSQL("""
                    CREATE TRIGGER fail_append BEFORE INSERT ON playlist_items
                    BEGIN SELECT RAISE(ABORT, 'fixture'); END
                """.trimIndent())
                check(runCatching { library.createPlaylistAndAdd("rollback", listOf(id)) }.isFailure)
                assertEquals(3, db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM playlists").use {
                    it.moveToFirst()
                    it.getInt(0)
                })
            } finally {
                db.close()
            }
        }
    }
}
