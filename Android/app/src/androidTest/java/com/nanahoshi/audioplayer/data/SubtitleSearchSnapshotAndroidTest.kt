package com.nanahoshi.audioplayer.data

import android.os.Build
import android.system.Os
import android.system.OsConstants
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nanahoshi.audioplayer.asmr.AsmrClient
import com.nanahoshi.audioplayer.bilibili.BilibiliClient
import com.nanahoshi.audioplayer.data.db.AppDatabase
import com.nanahoshi.audioplayer.data.db.FileKind
import com.nanahoshi.audioplayer.data.db.LibraryFileEntity
import com.nanahoshi.audioplayer.data.db.TrackEntity
import com.nanahoshi.audioplayer.data.db.TrackSubtitleBindingEntity
import com.nanahoshi.audioplayer.data.db.TrackSubtitleKind
import com.nanahoshi.audioplayer.playback.SubtitleSource
import com.nanahoshi.audioplayer.withIsolatedApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SubtitleSearchSnapshotAndroidTest {
    @Test fun stampsMatchLegacyAcrossTracksAndFileSnapshotRefreshes() = runBlocking {
        withIsolatedApp(durable = true) { app ->
            val db = Room.databaseBuilder(app, AppDatabase::class.java, "snapshot.db").build()
            try {
                val files = db.files()
                val dir = File(app.filesDir, "snapshot").apply { mkdirs() }
                val ids = (1..2).map { i ->
                    val subtitle = File(dir, "字幕$i.lrc").apply { writeText("[00:01.00]sample $i") }
                    val fileId = files.insert(
                        LibraryFileEntity(
                            folderId = null, name = subtitle.name, kind = FileKind.TEXT, remoteUrl = "",
                            addedAt = 1L, asmrWorkId = 1L, fileHash = "file$i", localUri = subtitle.path,
                        ),
                    )
                    val audio = File(app.filesDir, "$i.wav").apply { writeBytes(byteArrayOf(1)) }
                    val id = db.tracks().insert(
                        TrackEntity(0, TrackSource.LOCAL, "track$i", null, 5000L, null, audio.path, null, null, null, 1L),
                    )
                    db.trackSubtitles().upsert(
                        TrackSubtitleBindingEntity(
                            trackId = id, kind = TrackSubtitleKind.LIBRARY_FILE, fileId = fileId, updatedAt = 1L,
                        ),
                    )
                    id
                }
                val tracks = ids.map { requireNotNull(db.tracks().getById(it)) }
                val identities = ContentIdentityResolver(app, db).resolveTracks(tracks)
                val source = SubtitleSource(app, db, BilibiliClient(CredentialStore(app)), AsmrClient())
                val cache = SubtitleSearchCache(db, source) { emptyMap() }
                suspend fun search(): List<String> {
                    val profile = SubtitleSearchProfile()
                    val hits = withContext(profile) {
                        cache.matches(tracks, emptyMap(), identities, "sample", limit = 5, total = 80)
                    }
                    assertFalse(profile.fallback)
                    return ids.flatMap { id -> hits[id].orEmpty().map { it.cue.text } }
                }

                assertEquals(listOf("sample 1", "sample 2"), search())
                val bindings = db.trackSubtitles().getForTracks(ids).associateBy { it.trackId }
                for (track in tracks) {
                    val binding = bindings.getValue(track.id)
                    val file = requireNotNull(files.get(requireNotNull(binding.fileId)))
                    val expected = sha256Hex(buildString {
                        append("1|").append(identities[track.id]).append(track).append(binding).append("[]")
                        append(File(requireNotNull(file.localUri)).legacyStamp())
                    })
                    assertEquals(expected, db.subtitleSearch().track(track.id)?.localState)
                }

                val old = files.observeAll().first().single { it.name == "字幕1.lrc" }
                val replacement = File(dir, "new.lrc").apply { writeText("[00:01.00]sample new") }
                val updated = old.copy(localUri = replacement.path)
                files.update(updated)
                assertEquals(updated, files.observeAll().first().single { it.id == old.id })
                assertEquals(listOf("sample new", "sample 2"), search())
                files.delete(old.id)
                assertFalse(files.observeAll().first().any { it.id == old.id })
                assertEquals(listOf("sample 2"), search())
            } finally {
                db.close()
            }
        }
    }

    // Legacy APP_FILE / LIBRARY_FILE signature, calculated independently for readable files.
    private fun File.legacyStamp(): String {
        val stat = Os.stat(path)
        return buildString {
            append(path).append(':').append(OsConstants.S_ISREG(stat.st_mode) && canRead())
            append(':').append(stat.st_dev).append(':').append(stat.st_ino).append(':').append(stat.st_size)
            if (Build.VERSION.SDK_INT >= 27) {
                append(':').append(stat.st_mtim.tv_sec).append(':').append(stat.st_mtim.tv_nsec)
                append(':').append(stat.st_ctim.tv_sec).append(':').append(stat.st_ctim.tv_nsec)
            } else {
                append(':').append(lastModified()).append(':').append(stat.st_ctime)
            }
        }
    }
}
