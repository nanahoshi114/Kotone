package com.nanahoshi.audioplayer.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nanahoshi.audioplayer.IsolatedTestApp
import com.nanahoshi.audioplayer.asmr.AsmrClient
import com.nanahoshi.audioplayer.bilibili.BilibiliClient
import com.nanahoshi.audioplayer.data.db.FileKind
import com.nanahoshi.audioplayer.data.db.FolderEntity
import com.nanahoshi.audioplayer.data.db.LibraryFileEntity
import com.nanahoshi.audioplayer.data.db.QueueItemEntity
import com.nanahoshi.audioplayer.data.db.QueuedTrack
import com.nanahoshi.audioplayer.data.db.SubtitleCueEditEntity
import com.nanahoshi.audioplayer.data.db.SubtitlePublicationMeta
import com.nanahoshi.audioplayer.data.db.TrackEntity
import com.nanahoshi.audioplayer.data.db.TrackSubtitleBindingEntity
import com.nanahoshi.audioplayer.data.db.TrackSubtitleKind
import com.nanahoshi.audioplayer.dlsite.DlsiteClient
import com.nanahoshi.audioplayer.playback.CueEditFailure
import com.nanahoshi.audioplayer.playback.CueEditResult
import com.nanahoshi.audioplayer.playback.LoadedSubtitles
import com.nanahoshi.audioplayer.playback.SubtitleCue
import com.nanahoshi.audioplayer.playback.SubtitleLanguageDeleteResult
import com.nanahoshi.audioplayer.playback.SubtitleSource
import com.nanahoshi.audioplayer.playback.SubtitleSourceKind
import com.nanahoshi.audioplayer.playback.TrackSubtitles
import com.nanahoshi.audioplayer.playback.cueTextDigest
import com.nanahoshi.audioplayer.playback.deleteUnmatchedCueEdit
import com.nanahoshi.audioplayer.playback.encodeGeneratedCues
import com.nanahoshi.audioplayer.playback.finishPublication
import com.nanahoshi.audioplayer.playback.loadedAttachment
import com.nanahoshi.audioplayer.playback.overlayFile
import com.nanahoshi.audioplayer.playback.resetCueEdit
import com.nanahoshi.audioplayer.playback.saveCueEdit
import com.nanahoshi.audioplayer.playback.subtitleSourceFingerprint
import com.nanahoshi.audioplayer.withIsolatedApp
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RemoteSubtitleEditAndroidTest {
    @Test
    fun manualRemoteLibraryRechecksOverlayForSaveResetAndUnmatchedDelete() = runBlocking<Unit> {
        withIsolatedApp { app ->
            val f = Fixture(app)
            try {
                val track = f.track("manual.wav", "asmr:manual.wav", "https://example.invalid/manual")
                val file = f.libraryFile(track.folderId!!, "manual.srt", "asmr:manual.srt")
                val binding = f.bind(track, file)
                val row = f.queue(track)
                val src = listOf(SubtitleCue(1000, 2000, "original"))
                val attachment = TrackSubtitles(src, sourceKind = SubtitleSourceKind.LIBRARY_FILE, sourceLabel = file.name)
                val shown = f.offline.loadedAttachment(row, attachment, binding)
                assertEquals(SubtitleSourceKind.LIBRARY_FILE, shown.sourceKind)
                assertEquals(src, shown.sourceCues)
                assertEquals(src, shown.baseDisplayCues)
                val scope = requireNotNull(shown.editScopeKey)

                val saved = f.offline.saveCueEdit(row, shown, 0, "edited", "手動訳").success()
                assertEquals("edited", saved.editedCues.single().text)
                assertEquals("手動訳", saved.editedCues.single().translation)
                val before = f.db.subtitleEdits().forScope(scope).single()

                val target = f.offline.expectedOverlayFile(row, src)
                f.publish(target, src.map { it.copy(translation = "新訳") })
                assertEquals(CueEditFailure.STALE_SOURCE, f.offline.saveCueEdit(row, shown, 0, "stale", "stale").failure())
                assertEquals(CueEditFailure.STALE_SOURCE, f.offline.resetCueEdit(row, shown, 0).failure())
                assertEquals(before, f.db.subtitleEdits().forScope(scope).single())

                val orphanId = f.db.subtitleEdits().upsert(
                    SubtitleCueEditEntity(
                        editScopeKey = scope, baseDisplayRevision = "orphan-revision", cueOrdinal = 0,
                        origStartMs = 0, origEndMs = 1, origTextDigest = cueTextDigest("missing"),
                        editedText = "orphan", editedTranslation = null, updatedAtMs = 1,
                    ),
                )
                val orphan = requireNotNull(f.db.subtitleEdits().get(orphanId))
                assertEquals(
                    CueEditFailure.TARGET_NOT_FOUND,
                    f.offline.deleteUnmatchedCueEdit(row, shown.copy(unmatchedEdits = listOf(orphan)), orphanId).failure(),
                )
                assertNotNull(f.db.subtitleEdits().get(orphanId))

                val fresh = f.offline.loadedAttachment(row, attachment, binding)
                assertEquals("新訳", fresh.baseDisplayCues.single().translation)
                assertEquals("edited", fresh.editedCues.single().text)
                assertEquals("手動訳", fresh.editedCues.single().translation)
                val freshSaved = f.offline.saveCueEdit(row, fresh, 0, "fresh", "保持").success()
                val overlayName = requireNotNull(freshSaved.overlayOutputName)
                assertEquals(SubtitleLanguageDeleteResult.DELETED, f.offline.deleteTranslationOverlayByName(overlayName, row, freshSaved))
                assertFalse(target.exists())
                assertEquals(CueEditFailure.STALE_SOURCE, f.offline.saveCueEdit(row, freshSaved, 0, "stale", null).failure())
                assertTrue(f.db.subtitleEdits().forScope(scope).all { it.editedTranslation == null })

                val restored = f.offline.loadedAttachment(row, attachment, binding)
                assertEquals(src, restored.baseDisplayCues)
                assertEquals("fresh", restored.editedCues.single().text)
                assertNull(restored.editedCues.single().translation)
                f.offline.saveCueEdit(row, restored, 0, null, "再訳").success()
            } finally {
                f.close()
            }
        }
    }

    @Test
    fun automaticRemoteLibraryRechecksFingerprintOverlayAndKeepsOnlyHistoricalLegacyEligibility() = runBlocking<Unit> {
        withIsolatedApp { app ->
            val f = Fixture(app)
            try {
                val first = f.track("01.wav", "asmr:01.wav", "https://example.invalid/01")
                f.libraryFile(first.folderId!!, "01.srt", "asmr:01.srt")
                val firstRow = f.queue(first)
                val firstSrc = listOf(SubtitleCue(1000, 2000, "native"))
                val automatic = TrackSubtitles(
                    firstSrc, sourceKind = SubtitleSourceKind.LIBRARY_FILE, sourceLabel = "01.srt", allowLegacyOverlay = true,
                )
                val firstTarget = f.offline.expectedOverlayFile(firstRow, firstSrc)
                f.publish(firstTarget, firstSrc.map { it.copy(translation = "旧訳") })
                val shown = f.offline.loadedAttachment(firstRow, automatic, null)
                assertEquals("旧訳", shown.baseDisplayCues.single().translation)
                assertEquals(firstTarget.name, shown.overlayOutputName)
                f.offline.saveCueEdit(firstRow, shown, 0, "edited", null).success()

                f.publish(firstTarget, firstSrc.map { it.copy(translation = "新訳") })
                assertEquals(CueEditFailure.STALE_SOURCE, f.offline.saveCueEdit(firstRow, shown, 0, "stale", null).failure())
                val fresh = f.offline.loadedAttachment(firstRow, automatic, null)
                assertEquals("新訳", fresh.baseDisplayCues.single().translation)
                assertEquals("edited", fresh.editedCues.single().text)
                assertEquals(SubtitleLanguageDeleteResult.DELETED, f.offline.deleteTranslationOverlayByName(firstTarget.name, firstRow, fresh))
                assertFalse(firstTarget.exists())
                assertEquals(CueEditFailure.STALE_SOURCE, f.offline.saveCueEdit(firstRow, fresh, 0, "stale", null).failure())
                assertEquals(CueEditFailure.STALE_SOURCE, f.offline.saveCueEdit(firstRow, shown, 0, "stale", null).failure())
                val afterDelete = f.offline.loadedAttachment(firstRow, automatic, null)
                assertEquals(firstSrc, afterDelete.baseDisplayCues)
                f.offline.saveCueEdit(firstRow, afterDelete, 0, null, "再訳").success()

                val second = f.track("02.wav", "asmr:02.wav", "https://example.invalid/02")
                f.libraryFile(second.folderId!!, "02.srt", "asmr:02.srt")
                val secondRow = f.queue(second)
                val legacySrc = listOf(SubtitleCue(1000, 2000, "legacy"))
                val legacy = f.overlayFile(secondRow, legacySrc.map { it.copy(translation = "旧訳") })
                val secondAuto = TrackSubtitles(
                    legacySrc, sourceKind = SubtitleSourceKind.LIBRARY_FILE, sourceLabel = "02.srt", allowLegacyOverlay = true,
                )
                val legacyShown = f.offline.loadedAttachment(secondRow, secondAuto, null)
                assertEquals("旧訳", legacyShown.baseDisplayCues.single().translation)
                assertEquals(legacy.name, legacyShown.overlayOutputName)
                val legacySaved = f.offline.saveCueEdit(secondRow, legacyShown, 0, "local", null).success()
                assertEquals(SubtitleLanguageDeleteResult.DELETED, f.offline.deleteTranslationOverlayByName(legacy.name, secondRow, legacySaved))
                assertFalse(legacy.exists())
                assertEquals(CueEditFailure.STALE_SOURCE, f.offline.saveCueEdit(secondRow, legacyShown, 0, "stale", null).failure())
                val secondFresh = f.offline.loadedAttachment(secondRow, secondAuto, null)
                assertEquals(legacySrc, secondFresh.baseDisplayCues)
                f.offline.saveCueEdit(secondRow, secondFresh, 0, null, "新訳").success()

                val borrowed = f.track("03.wav", "asmr:03.wav", "https://example.invalid/03")
                f.libraryFile(borrowed.folderId!!, "03.srt", "dlsite:remote-borrowed")
                val borrowedRow = f.queue(borrowed)
                val borrowedSrc = listOf(SubtitleCue(1000, 2000, "borrowed"))
                val oldBorrowed = f.overlayFile(borrowedRow, borrowedSrc.map { it.copy(translation = "旧訳") })
                val crossSource = TrackSubtitles(
                    borrowedSrc, sourceKind = SubtitleSourceKind.LIBRARY_FILE, sourceLabel = "03.srt", allowLegacyOverlay = true,
                )
                val wrong = f.offline.loadedAttachment(borrowedRow, crossSource, null)
                assertEquals("旧訳", wrong.baseDisplayCues.single().translation)
                assertEquals(CueEditFailure.STALE_SOURCE, f.offline.saveCueEdit(borrowedRow, wrong, 0, "stale", null).failure())
                assertTrue(oldBorrowed.exists())
                val raw = f.offline.loadedAttachment(
                    borrowedRow, TrackSubtitles(borrowedSrc, sourceKind = SubtitleSourceKind.LIBRARY_FILE, sourceLabel = "03.srt"), null,
                )
                assertEquals(borrowedSrc, raw.baseDisplayCues)
                f.offline.saveCueEdit(borrowedRow, raw, 0, "local", null).success()
            } finally {
                f.close()
            }
        }
    }

    @Test
    fun uncachedBilibiliRechecksLegacyPublicationAndDeletionWithoutNetwork() = runBlocking<Unit> {
        withIsolatedApp { app ->
            val f = Fixture(app)
            try {
                val track = f.biliTrack(41L)
                val row = f.queue(track)
                val src = listOf(SubtitleCue(0, 1000, "発言"))
                val attachment = TrackSubtitles(src, sourceKind = SubtitleSourceKind.BILIBILI, allowLegacyOverlay = true)
                f.overlayFile(row, src.map { it.copy(translation = "旧訳") })
                val shown = f.offline.loadedAttachment(row, attachment, null)
                assertEquals(SubtitleSourceKind.BILIBILI, shown.sourceKind)
                assertEquals("旧訳", shown.baseDisplayCues.single().translation)
                f.offline.saveCueEdit(row, shown, 0, "edited", "手動訳").success()
                val scope = requireNotNull(shown.editScopeKey)
                val before = f.db.subtitleEdits().forScope(scope).single()

                val target = f.offline.expectedOverlayFile(row, src)
                f.publish(target, src.map { it.copy(translation = "新訳") })
                assertEquals(CueEditFailure.STALE_SOURCE, f.offline.saveCueEdit(row, shown, 0, "stale", "stale").failure())
                assertEquals(CueEditFailure.STALE_SOURCE, f.offline.resetCueEdit(row, shown, 0).failure())
                assertEquals(before, f.db.subtitleEdits().forScope(scope).single())
                val orphanId = f.db.subtitleEdits().upsert(
                    SubtitleCueEditEntity(
                        editScopeKey = scope, baseDisplayRevision = "orphan-revision", cueOrdinal = 0,
                        origStartMs = 0, origEndMs = 1, origTextDigest = cueTextDigest("missing"),
                        editedText = "orphan", editedTranslation = null, updatedAtMs = 1,
                    ),
                )
                val orphan = requireNotNull(f.db.subtitleEdits().get(orphanId))
                assertEquals(
                    CueEditFailure.TARGET_NOT_FOUND,
                    f.offline.deleteUnmatchedCueEdit(row, shown.copy(unmatchedEdits = listOf(orphan)), orphanId).failure(),
                )
                assertNotNull(f.db.subtitleEdits().get(orphanId))

                val fresh = f.offline.loadedAttachment(row, attachment, null)
                assertEquals("新訳", fresh.baseDisplayCues.single().translation)
                assertEquals("edited", fresh.editedCues.single().text)
                assertEquals("手動訳", fresh.editedCues.single().translation)
                val freshSaved = f.offline.saveCueEdit(row, fresh, 0, "fresh", "保持").success()
                assertEquals(SubtitleLanguageDeleteResult.DELETED, f.offline.deleteTranslationOverlayByName(target.name, row, freshSaved))
                assertFalse(target.exists())
                assertEquals(CueEditFailure.STALE_SOURCE, f.offline.saveCueEdit(row, freshSaved, 0, "stale", null).failure())

                val second = f.biliTrack(42L)
                val secondRow = f.queue(second)
                val oldLegacy = f.overlayFile(secondRow, src.map { it.copy(translation = "旧訳") })
                val secondShown = f.offline.loadedAttachment(secondRow, attachment, null)
                f.offline.saveCueEdit(secondRow, secondShown, 0, "edited", null).success()
                assertEquals(SubtitleLanguageDeleteResult.DELETED, f.offline.deleteTranslationOverlayByName(oldLegacy.name, secondRow, secondShown))
                assertFalse(oldLegacy.exists())
                assertEquals(CueEditFailure.STALE_SOURCE, f.offline.saveCueEdit(secondRow, secondShown, 0, "stale", null).failure())
                val secondFresh = f.offline.loadedAttachment(secondRow, attachment, null)
                assertEquals(src, secondFresh.baseDisplayCues)
                assertEquals("edited", secondFresh.editedCues.single().text)
                f.offline.saveCueEdit(secondRow, secondFresh, 0, null, "新訳").success()
            } finally {
                f.close()
            }
        }
    }

    private class Fixture(val app: IsolatedTestApp) : AutoCloseable {
        val db = app.inMemoryDatabase()
        private val credentials = CredentialStore(app)
        private val blocked = OkHttpClient.Builder().addInterceptor {
            throw AssertionError("Remote edit freshness validation must be network-free")
        }.build()
        val offline = SubtitleSource(
            app, db, BilibiliClient(credentials, blocked), AsmrClient(root = blocked), DlsiteClient(credentials),
        )
        private val folder = runBlocking {
            db.folders().insert(FolderEntity(name = "work", position = 0, asmrWorkId = 123456, asmrSourceId = "RJ01234567"))
        }
        private var nextPosition = 0

        suspend fun track(title: String, hash: String, remoteUrl: String): TrackEntity {
            val id = db.tracks().insert(
                TrackEntity(
                    source = TrackSource.ASMR, title = title, artist = null, durationMs = 4000, coverUri = null,
                    localUri = null, bvid = null, cid = null, page = null, addedAt = 0, folderId = folder,
                    remoteUrl = remoteUrl, asmrWorkId = 123456, fileHash = hash,
                ),
            )
            return requireNotNull(db.tracks().getById(id))
        }

        suspend fun libraryFile(folderId: Long, name: String, hash: String): LibraryFileEntity {
            val id = db.files().insert(
                LibraryFileEntity(
                    folderId = folderId, name = name, kind = FileKind.TEXT, remoteUrl = "https://example.invalid/$name",
                    addedAt = 0, asmrWorkId = 123456, fileHash = hash, localUri = null,
                ),
            )
            return requireNotNull(db.files().get(id))
        }

        suspend fun bind(track: TrackEntity, file: LibraryFileEntity): TrackSubtitleBindingEntity {
            db.trackSubtitles().upsert(
                TrackSubtitleBindingEntity(
                    trackId = track.id, kind = TrackSubtitleKind.LIBRARY_FILE, fileId = file.id, updatedAt = 10,
                ),
            )
            return requireNotNull(db.trackSubtitles().getForTrack(track.id))
        }

        suspend fun biliTrack(cid: Long): TrackEntity =
            db.tracks().getById(
                db.tracks().insert(
                    TrackEntity(
                        source = TrackSource.BILIBILI, title = "bili-$cid", artist = null, durationMs = 4000,
                        coverUri = null, localUri = null, bvid = "BV1fixture01", cid = cid, page = 1, addedAt = 0,
                        remoteUrl = "https://example.invalid/bili",
                    ),
                ),
            )!!

        suspend fun queue(track: TrackEntity): QueuedTrack {
            val id = db.queue().insert(
                QueueItemEntity(trackId = track.id, position = nextPosition++, source = track.source.name, title = track.title),
            )
            return db.queue().snapshot().single { it.queueItemId == id }
        }

        fun overlayFile(row: QueuedTrack, cues: List<SubtitleCue>): java.io.File =
            offline.overlayFile(row).also {
                it.parentFile?.mkdirs()
                it.writeText(encodeGeneratedCues(cues))
            }

        suspend fun publish(target: java.io.File, cues: List<SubtitleCue>) {
            val payload = encodeGeneratedCues(
                cues, null,
                sourceFingerprint = subtitleSourceFingerprint(cues.map { it.copy(translation = null) }, includeTranslation = true),
            )
            assertTrue(
                offline.finishPublication(
                    SubtitlePublicationMeta(target.name, null, null, 1, payload.length),
                    preloadedPayload = payload,
                ),
            )
            assertEquals(payload, target.readText())
        }

        override fun close() {
            db.close()
        }
    }

    private fun CueEditResult.success(): LoadedSubtitles = (this as? CueEditResult.Success)?.loaded
        ?: throw AssertionError("Expected edit success, got $this")

    private fun CueEditResult.failure(): CueEditFailure = (this as? CueEditResult.Failure)?.reason
        ?: throw AssertionError("Expected edit failure")
}
