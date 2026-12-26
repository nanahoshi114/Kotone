package com.nanahoshi.audioplayer.data

import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nanahoshi.audioplayer.IsolatedTestApp
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.asmr.AsmrClient
import com.nanahoshi.audioplayer.bilibili.BilibiliClient
import com.nanahoshi.audioplayer.data.db.DownloadStatus
import com.nanahoshi.audioplayer.data.db.FileKind
import com.nanahoshi.audioplayer.data.db.FolderEntity
import com.nanahoshi.audioplayer.data.db.LibraryFileEntity
import com.nanahoshi.audioplayer.data.db.QueueItemEntity
import com.nanahoshi.audioplayer.data.db.QueuedTrack
import com.nanahoshi.audioplayer.data.db.SubtitleCueEditEntity
import com.nanahoshi.audioplayer.data.db.SubtitlePublicationEntity
import com.nanahoshi.audioplayer.data.db.SubtitlePublicationMeta
import com.nanahoshi.audioplayer.data.db.TrackEntity
import com.nanahoshi.audioplayer.data.db.TrackSubtitleBindingEntity
import com.nanahoshi.audioplayer.data.db.TrackSubtitleKind
import com.nanahoshi.audioplayer.data.db.WhisperJobEntity
import com.nanahoshi.audioplayer.dlsite.DlsiteClient
import com.nanahoshi.audioplayer.playback.CueEditFailure
import com.nanahoshi.audioplayer.playback.CueEditResult
import com.nanahoshi.audioplayer.playback.LoadedSubtitles
import com.nanahoshi.audioplayer.playback.SubtitleCue
import com.nanahoshi.audioplayer.playback.SubtitleDisplayMode
import com.nanahoshi.audioplayer.playback.SubtitleExportFormat
import com.nanahoshi.audioplayer.playback.SubtitleLanguageDelete
import com.nanahoshi.audioplayer.playback.SubtitleLanguageDeleteResult
import com.nanahoshi.audioplayer.playback.SubtitleOffsetKey
import com.nanahoshi.audioplayer.playback.SubtitleOrigin
import com.nanahoshi.audioplayer.playback.SubtitleSource
import com.nanahoshi.audioplayer.playback.SubtitleSourceKind
import com.nanahoshi.audioplayer.playback.SubtitleTranslationTarget
import com.nanahoshi.audioplayer.playback.buildSubtitleSearchIndex
import com.nanahoshi.audioplayer.playback.cueTextDigest
import com.nanahoshi.audioplayer.playback.deleteUnmatchedCueEdit
import com.nanahoshi.audioplayer.playback.encodeGeneratedCues
import com.nanahoshi.audioplayer.playback.finishPublication
import com.nanahoshi.audioplayer.playback.formatSubtitlesForExport
import com.nanahoshi.audioplayer.playback.generatedEditScopeKey
import com.nanahoshi.audioplayer.playback.overlayFile
import com.nanahoshi.audioplayer.playback.parseGeneratedSubtitles
import com.nanahoshi.audioplayer.playback.removeGenerated
import com.nanahoshi.audioplayer.playback.resetCueEdit
import com.nanahoshi.audioplayer.playback.saveCueEdit
import com.nanahoshi.audioplayer.playback.searchSubtitleCues
import com.nanahoshi.audioplayer.playback.subtitleEditContentKey
import com.nanahoshi.audioplayer.playback.subtitleEditScopeKey
import com.nanahoshi.audioplayer.playback.subtitleSourceFingerprint
import com.nanahoshi.audioplayer.ui.player.exportSnapshot
import com.nanahoshi.audioplayer.withIsolatedApp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class SubtitleCueEditsAndroidTest {
    @Test
    fun cueEditsSaveResetUnmatchedAndFreshness() = runBlocking {
        withIsolatedApp { app ->
            val f = Fixture(app)
            try {
                val audio = f.audio("edit.mp3")
                val track = f.track("edit-track", localUri = audio)
                val row = f.queue(track)
                val originalText = "[00:01.00]orig\n[00:01.00]trans\n[00:02.00]second\n"
                val sub = f.bindAppFile(track, "edit.lrc", originalText)
                val loaded = f.subtitles.load(row)
                assertEquals(2, loaded.unshiftedCues.size)
                assertEquals("orig", loaded.unshiftedCues[0].text)
                assertEquals("trans", loaded.unshiftedCues[0].translation)
                assertEquals(1000L, loaded.unshiftedCues[0].startMs)
                assertEquals(2000L, loaded.unshiftedCues[0].endMs)
                assertEquals("second", loaded.unshiftedCues[1].text)
                val scope = requireNotNull(loaded.editScopeKey)
                val contentKey = subtitleEditContentKey(row)
                assertEquals(subtitleEditScopeKey(contentKey, loaded.sourceCues), scope)
                val revision = loaded.baseDisplayRevision
                f.seedSearch(track.id, loaded)

                val textSaved = f.subtitles.saveCueEdit(row, loaded, 0, "  edited  ", null)
                val textProjected = (textSaved as CueEditResult.Success).loaded
                assertEquals("edited", textProjected.editedCues[0].text)
                assertEquals("trans", textProjected.editedCues[0].translation)
                assertEquals(setOf(0), textProjected.editedOrdinals)
                assertEquals(loaded.unshiftedCues, textProjected.unshiftedCues)
                assertEquals(loaded.baseDisplayCues, textProjected.baseDisplayCues)
                assertEquals(loaded.sourceCues, textProjected.sourceCues)
                assertEquals(revision, textProjected.baseDisplayRevision)
                assertEquals("edited", textProjected.cues[0].text)
                assertEquals(originalText, sub.readText())
                assertNull(f.db.subtitleSearch().track(track.id))
                assertEquals(0, f.db.subtitleSearch().cueCount(track.id))

                val dbRow = f.db.subtitleEdits().forScope(scope).single()
                assertEquals("edited", dbRow.editedText)
                assertNull(dbRow.editedTranslation)
                assertEquals(1000L, dbRow.origStartMs)
                assertEquals(2000L, dbRow.origEndMs)
                assertEquals(cueTextDigest("orig"), dbRow.origTextDigest)
                assertEquals(revision, dbRow.baseDisplayRevision)
                assertEquals(0, dbRow.cueOrdinal)
                assertTrue(dbRow.updatedAtMs > 0)

                val merged = (f.subtitles.saveCueEdit(row, textProjected, 0, null, "  translated ") as CueEditResult.Success).loaded
                assertEquals("edited", merged.editedCues[0].text)
                assertEquals("translated", merged.editedCues[0].translation)
                val mergedRow = f.db.subtitleEdits().forScope(scope).single()
                assertEquals(dbRow.id, mergedRow.id)
                assertEquals("edited", mergedRow.editedText)
                assertEquals("translated", mergedRow.editedTranslation)

                val cleared = (f.subtitles.saveCueEdit(row, merged, 0, null, "  ") as CueEditResult.Success).loaded
                assertEquals("edited", cleared.editedCues[0].text)
                assertNull(cleared.editedCues[0].translation)
                val clearedRow = f.db.subtitleEdits().forScope(scope).single()
                assertEquals("", clearedRow.editedTranslation)

                assertEquals(
                    CueEditResult.Failure(CueEditFailure.EMPTY_ORIGINAL),
                    f.subtitles.saveCueEdit(row, cleared, 0, "   ", null),
                )
                assertEquals(
                    CueEditResult.Failure(CueEditFailure.TARGET_NOT_FOUND),
                    f.subtitles.saveCueEdit(row, cleared, 5, "x", null),
                )
                assertEquals(
                    CueEditResult.Failure(CueEditFailure.TARGET_NOT_FOUND),
                    f.subtitles.saveCueEdit(row, cleared, -1, "x", null),
                )

                sub.writeText("[00:01.00]changed\n[00:02.00]second\n")
                assertEquals(
                    CueEditResult.Failure(CueEditFailure.STALE_SOURCE),
                    f.subtitles.saveCueEdit(row, cleared, 1, "new", null),
                )
                sub.writeText(originalText)
                f.db.queue().delete(row.queueItemId)
                assertEquals(
                    CueEditResult.Failure(CueEditFailure.STALE_SOURCE),
                    f.subtitles.saveCueEdit(row, cleared, 1, "new", null),
                )
                assertEquals(
                    CueEditResult.Failure(CueEditFailure.STALE_SOURCE),
                    f.subtitles.resetCueEdit(row, cleared, 0),
                )

                val row2 = f.queue(track)
                val loaded2 = f.subtitles.load(row2)
                assertEquals("edited", loaded2.editedCues[0].text)
                assertNull(loaded2.editedCues[0].translation)
                f.seedSearch(track.id, loaded2)
                val reset = (f.subtitles.resetCueEdit(row2, loaded2, 0) as CueEditResult.Success).loaded
                assertEquals(loaded2.unshiftedCues, reset.editedCues)
                assertTrue(reset.editedOrdinals.isEmpty())
                assertTrue(f.db.subtitleEdits().forScope(scope).isEmpty())
                assertNull(f.db.subtitleSearch().track(track.id))
                assertEquals(0, f.db.subtitleSearch().cueCount(track.id))

                val orphanId = f.db.subtitleEdits().upsert(
                    SubtitleCueEditEntity(
                        editScopeKey = scope,
                        baseDisplayRevision = "old-revision",
                        cueOrdinal = 0,
                        origStartMs = 1,
                        origEndMs = 2,
                        origTextDigest = cueTextDigest("gone"),
                        editedText = "orphan",
                        updatedAtMs = 5,
                    ),
                )
                val loaded3 = f.subtitles.load(row2)
                assertEquals(listOf(orphanId), loaded3.unmatchedEdits.map { it.id })
                assertEquals(loaded3.unshiftedCues, loaded3.editedCues)
                assertEquals(
                    CueEditResult.Failure(CueEditFailure.TARGET_NOT_FOUND),
                    f.subtitles.deleteUnmatchedCueEdit(row2, loaded3, orphanId + 999),
                )
                val deleted = (f.subtitles.deleteUnmatchedCueEdit(row2, loaded3, orphanId) as CueEditResult.Success).loaded
                assertTrue(deleted.unmatchedEdits.isEmpty())
                assertTrue(f.db.subtitleEdits().forScope(scope).isEmpty())
            } finally {
                f.close()
            }
        }
    }

    @Test
    fun staleDeleteCannotClearAnotherTracksTranslationWithIdenticalSource() = runBlocking {
        withIsolatedApp { app ->
            val f = Fixture(app)
            try {
                suspend fun prepare(name: String): Pair<QueuedTrack, LoadedSubtitles> {
                    val track = f.track(name, localUri = f.audio("$name.mp3"))
                    val row = f.queue(track)
                    f.bindAppFile(track, "$name.lrc", "[00:01.00]orig\n[00:02.00]second\n")
                    val loaded = f.subtitles.load(row)
                    assertTrue(f.subtitles.saveTranslations(
                        row, loaded.baseDisplayCues.map { it.copy(translation = "base") },
                        expected = loaded, targetKind = SubtitleTranslationTarget.OVERLAY,
                    ))
                    val shown = f.subtitles.load(row)
                    val result = f.subtitles.saveCueEdit(row, shown, 0, null, "edited $name")
                    return row to (result as CueEditResult.Success).loaded
                }
                val (a, first) = prepare("first")
                val (b, second) = prepare("second")
                val filename = requireNotNull(first.overlayOutputName)
                assertNotEquals(filename, second.overlayOutputName)
                assertEquals(first.sourceCues, second.sourceCues)
                assertEquals(SubtitleLanguageDeleteResult.NOT_APPLICABLE,
                    f.subtitles.deleteTranslationOverlayByName(filename, b, second))
                assertEquals(SubtitleLanguageDeleteResult.NOT_APPLICABLE,
                    f.subtitles.deleteTranslationOverlayByName(filename, b, first))
                assertEquals("edited first", f.subtitles.load(a).editedCues.first().translation)
                assertEquals(SubtitleLanguageDeleteResult.DELETED,
                    f.subtitles.deleteTranslationOverlayByName(filename, a, first))
                assertNull(f.subtitles.load(a).editedCues.first().translation)
                assertEquals("edited second", f.subtitles.load(b).editedCues.first().translation)
            } finally {
                f.close()
            }
        }
    }

    @Test
    fun deleteLegacyOverlayWithoutFingerprintClearsOnlyItsTranslation() = runBlocking {
        withIsolatedApp { app ->
            val f = Fixture(app)
            try {
                val track = f.track("legacy", localUri = f.audio("legacy.mp3"))
                val row = f.queue(track)
                f.write("audio/legacy.lrc", "[00:01.00]orig\n[00:02.00]second\n")
                val base = f.subtitles.load(row)
                val file = f.subtitles.overlayFile(row)
                f.writeRaw(file, encodeGeneratedCues(base.sourceCues.map { it.copy(translation = "old") }))
                val shown = f.subtitles.load(row)
                assertEquals(file.name, shown.overlayOutputName)
                assertTrue(f.subtitles.saveCueEdit(row, shown, 0, "edited", "translated") is CueEditResult.Success)
                assertEquals(SubtitleLanguageDeleteResult.DELETED,
                    f.subtitles.deleteTranslationOverlayByName(file.name, row, shown))
                assertFalse(file.exists())
                val retained = f.subtitles.load(row).editedCues.first()
                assertEquals("edited", retained.text)
                assertNull(retained.translation)
            } finally {
                f.close()
            }
        }
    }

    @Test
    fun manualTranslationOfOneLineDoesNotPermitDeletingMonolingualSource() = runBlocking {
        withIsolatedApp { app ->
            val f = Fixture(app)
            try {
                val fp = "4".repeat(64)
                val track = f.track("single", localUri = f.audio("single.mp3"))
                val row = f.queue(track)
                f.generatedJob(track, fp)
                val file = f.writeGenerated(fp, listOf(SubtitleCue(0, 900, "A"), SubtitleCue(900, 1800, "B")))
                val before = file.readText()
                val shown = f.subtitles.load(row)
                assertTrue(f.subtitles.saveCueEdit(row, shown, 0, null, "manual") is CueEditResult.Success)
                assertEquals(SubtitleLanguageDeleteResult.NOT_APPLICABLE,
                    f.subtitles.deleteGeneratedLanguage(fp, SubtitleLanguageDelete.ORIGINAL))
                assertEquals(before, file.readText())
                assertEquals("manual", f.subtitles.load(row).editedCues.first().translation)
            } finally {
                f.close()
            }
        }
    }

    @Test
    fun deleteOriginalProtectsUnmatchedManualTranslations() = runBlocking {
        withIsolatedApp { app ->
            val f = Fixture(app)
            try {
                val fp = "3".repeat(64)
                val track = f.track("changed", localUri = f.audio("changed.mp3"))
                val row = f.queue(track)
                f.generatedJob(track, fp)
                val original = listOf(SubtitleCue(0, 1000, "old"))
                f.writeGenerated(fp, original, listOf(original.single().copy(translation = "old translation")))
                val shown = f.subtitles.load(row)
                assertTrue(f.subtitles.saveCueEdit(row, shown, 0, null, "manual") is CueEditResult.Success)
                val file = f.writeGenerated(fp, original, listOf(SubtitleCue(0, 1000, "new", "new translation")))
                val before = file.readText()
                assertEquals(SubtitleLanguageDeleteResult.FAILED,
                    f.subtitles.deleteGeneratedLanguage(fp, SubtitleLanguageDelete.ORIGINAL))
                assertEquals(before, file.readText())
                assertEquals("manual", f.db.subtitleEdits().forScope(generatedEditScopeKey(fp)).single().editedTranslation)
            } finally {
                f.close()
            }
        }
    }

    @Test
    fun generatedEditsShareAndFollowLanguageDeletionAndCleanup() = runBlocking {
        withIsolatedApp { app ->
            val f = Fixture(app)
            try {
                val origin = SubtitleOrigin("test", null)
                val original = listOf(SubtitleCue(0, 1000, "orig"))
                val translated = listOf(SubtitleCue(0, 1000, "orig", "trans"))
                val sharedFp = "a".repeat(64)
                val trackA = f.track("gen-a", localUri = f.audio("gen-a.mp3"))
                val trackB = f.track("gen-b", localUri = f.audio("gen-b.mp3"))
                val rowA = f.queue(trackA)
                val rowB = f.queue(trackB)
                f.generatedJob(trackA, sharedFp)
                val jobA = f.db.whisper().latestDoneForTrack(trackA.id)!!
                f.generatedJob(trackB, sharedFp)
                f.writeGenerated(sharedFp, original, translated)

                val loadedA = f.subtitles.load(rowA)
                val loadedB = f.subtitles.load(rowB)
                assertTrue(loadedA.generated)
                assertEquals("generated:$sharedFp", loadedA.editScopeKey)
                assertEquals("orig", loadedA.unshiftedCues.single().text)
                assertEquals("trans", loadedA.unshiftedCues.single().translation)
                assertEquals(loadedA.editScopeKey, loadedB.editScopeKey)
                assertEquals(loadedA.baseDisplayRevision, loadedB.baseDisplayRevision)

                val saved = (f.subtitles.saveCueEdit(rowA, loadedA, 0, "edited", "new trans") as CueEditResult.Success).loaded
                assertEquals("edited", saved.editedCues.single().text)
                assertEquals("new trans", saved.editedCues.single().translation)
                val sharedScope = generatedEditScopeKey(sharedFp)
                assertEquals("edited", f.db.subtitleEdits().forScope(sharedScope).single().editedText)
                assertEquals("orig", loadedA.sourceCues.single().text)
                assertEquals(loadedA.sourceCues, saved.sourceCues)

                val bAfter = f.subtitles.load(rowB)
                assertEquals("edited", bAfter.editedCues.single().text)
                assertEquals("new trans", bAfter.editedCues.single().translation)
                assertEquals(setOf(0), bAfter.editedOrdinals)
                assertEquals(loadedB.baseDisplayRevision, bAfter.baseDisplayRevision)

                f.seedSearch(trackB.id, bAfter)
                f.subtitles.discardGeneratedOnly(rowA)
                assertTrue(f.subtitles.generatedFile(sharedFp).isFile)
                assertFalse(f.db.subtitleEdits().forScope(sharedScope).isEmpty())
                assertNotNull(f.db.whisper().latestDoneForTrack(trackA.id))

                f.db.whisper().deleteDoneForId(jobA.id)
                f.subtitles.discardGeneratedOnly(rowB)
                assertFalse(f.subtitles.generatedFile(sharedFp).isFile)
                assertTrue(f.db.whisper().forFingerprint(sharedFp).isEmpty())
                assertTrue(f.db.subtitleEdits().forScope(sharedScope).isEmpty())
                assertNull(f.db.subtitleSearch().track(trackB.id))

                val chineseFp = "b".repeat(64)
                val trackC = f.track("gen-c", localUri = f.audio("gen-c.mp3"))
                val rowC = f.queue(trackC)
                f.generatedJob(trackC, chineseFp)
                f.writeGenerated(chineseFp, original, translated)
                val loadedC = f.subtitles.load(rowC)
                val savedC = (f.subtitles.saveCueEdit(rowC, loadedC, 0, "edited", "edited trans") as CueEditResult.Success).loaded
                assertEquals(
                    SubtitleLanguageDeleteResult.DELETED,
                    f.subtitles.deleteGeneratedLanguage(chineseFp, SubtitleLanguageDelete.CHINESE),
                )
                val scopeC = generatedEditScopeKey(chineseFp)
                val rowAfterChinese = f.db.subtitleEdits().forScope(scopeC).single()
                assertEquals("edited", rowAfterChinese.editedText)
                assertNull(rowAfterChinese.editedTranslation)
                val loadC = f.subtitles.load(rowC)
                assertEquals("edited", loadC.editedCues.single().text)
                assertNull(loadC.editedCues.single().translation)
                assertTrue(loadC.unmatchedEdits.isEmpty())
                assertEquals(setOf(0), loadC.editedOrdinals)
                assertTrue(parseGeneratedSubtitles(f.subtitles.generatedFile(chineseFp).readText())!!.displayCues.single().translation == null)

                val originalFp = "c".repeat(64)
                val trackD = f.track("gen-d", localUri = f.audio("gen-d.mp3"))
                val rowD = f.queue(trackD)
                f.generatedJob(trackD, originalFp)
                f.writeGenerated(originalFp, original, translated)
                val loadedD = f.subtitles.load(rowD)
                assertTrue(f.subtitles.saveCueEdit(rowD, loadedD, 0, "edited", "edited trans") is CueEditResult.Success)
                assertEquals(
                    SubtitleLanguageDeleteResult.NOT_APPLICABLE,
                    f.subtitles.deleteGeneratedLanguage(originalFp, SubtitleLanguageDelete.ORIGINAL, "stale"),
                )
                assertEquals("edited trans", f.subtitles.load(rowD).editedCues.single().translation)
                assertEquals(
                    SubtitleLanguageDeleteResult.DELETED,
                    f.subtitles.deleteGeneratedLanguage(originalFp, SubtitleLanguageDelete.ORIGINAL),
                )
                assertTrue(f.db.subtitleEdits().forScope(generatedEditScopeKey(originalFp)).isEmpty())
                val fileD = parseGeneratedSubtitles(f.subtitles.generatedFile(originalFp).readText())!!
                assertEquals("edited trans", fileD.displayCues.single().text)
                assertEquals("zh-Hans", fileD.language)
                assertNull(fileD.revisedCues)
                val loadD = f.subtitles.load(rowD)
                assertEquals("edited trans", loadD.editedCues.single().text)
                assertFalse(loadD.canTranslate)
                assertTrue(loadD.editedOrdinals.isEmpty())
                assertTrue(loadD.unmatchedEdits.isEmpty())

                val cleanFp = "d".repeat(64)
                val trackE = f.track("gen-e", localUri = f.audio("gen-e.mp3"))
                val rowE = f.queue(trackE)
                f.generatedJob(trackE, cleanFp)
                f.writeGenerated(cleanFp, original, translated)
                val loadedE = f.subtitles.load(rowE)
                val savedE = (f.subtitles.saveCueEdit(rowE, loadedE, 0, "edited", null) as CueEditResult.Success).loaded
                f.seedSearch(trackE.id, savedE)
                val cleaned = f.subtitles.generatedWriteLock.withLock {
                    f.subtitles.discardGeneratedFileLocked(f.subtitles.generatedFile(cleanFp))
                }
                assertTrue(cleaned)
                assertFalse(f.subtitles.generatedFile(cleanFp).isFile)
                assertTrue(f.db.whisper().forFingerprint(cleanFp).isEmpty())
                assertTrue(f.db.subtitleEdits().forScope(generatedEditScopeKey(cleanFp)).isEmpty())
                assertNull(f.db.subtitleSearch().track(trackE.id))

                val pendingFp = "e".repeat(64)
                val trackF = f.track("gen-f", localUri = f.audio("gen-f.mp3"))
                val rowF = f.queue(trackF)
                val jobF = f.generatedJob(trackF, pendingFp)
                f.writeGenerated(pendingFp, original, translated)
                val loadedF = f.subtitles.load(rowF)
                val savedF = (f.subtitles.saveCueEdit(rowF, loadedF, 0, "edited", null) as CueEditResult.Success).loaded
                f.seedSearch(trackF.id, savedF)
                val fileF = f.subtitles.generatedFile(pendingFp)
                val pendingPayload = fileF.readText()
                f.db.translations().stagePublication(
                    SubtitlePublicationEntity(fileF.name, pendingPayload, jobF, null, 1),
                )
                f.subtitles.removeGenerated(rowF)
                assertTrue(fileF.isFile)
                assertFalse(f.db.subtitleEdits().forScope(generatedEditScopeKey(pendingFp)).isEmpty())
                assertNotNull(f.db.subtitleSearch().track(trackF.id))
                assertNotNull(f.db.whisper().latestDoneForTrack(trackF.id))

                f.db.translations().clearPublication(fileF.name)
                val failed = f.subtitles.finishPublication(
                    SubtitlePublicationMeta(fileF.name, null, null, 42, 1),
                    preloadedPayload = null,
                    recovering = false,
                )
                assertFalse(failed)
                assertEquals(pendingPayload, fileF.readText())
                assertFalse(f.db.subtitleEdits().forScope(generatedEditScopeKey(pendingFp)).isEmpty())
                assertNotNull(f.db.subtitleSearch().track(trackF.id))
                assertEquals(origin, loadedF.origin)
            } finally {
                f.close()
            }
        }
    }

    @Test
    fun editQueuedBehindPublicationRejectsStaleBaseWithoutLosingPriorEdit() = runBlocking {
        withIsolatedApp { app ->
            val f = Fixture(app)
            try {
                val fp = "b".repeat(64)
                val track = f.track("race", localUri = f.audio("race.mp3"))
                val row = f.queue(track)
                f.generatedJob(track, fp)
                val original = listOf(SubtitleCue(0, 1000, "source"))
                f.writeGenerated(fp, original, listOf(SubtitleCue(0, 1000, "source", "old")))
                val shown = f.subtitles.load(row)
                val saved = f.subtitles.saveCueEdit(row, shown, 0, "local", null) as CueEditResult.Success
                val payload = encodeGeneratedCues(
                    original, SubtitleOrigin("test", null),
                    revisedCues = listOf(SubtitleCue(0, 1000, "source", "new")),
                )
                val file = f.subtitles.generatedFile(fp)
                val result = withContext(Dispatchers.IO) {
                    // Queue the edit while the publisher owns the real write lock. No timing sleeps.
                    val pending = f.subtitles.generatedWriteLock.withLock {
                        val edit = async(start = CoroutineStart.UNDISPATCHED) {
                            f.subtitles.saveCueEdit(row, saved.loaded, 0, null, "stale")
                        }
                        assertFalse(edit.isCompleted)
                        assertTrue(f.subtitles.finishPublication(
                            SubtitlePublicationMeta(file.name, null, null, 77, payload.length),
                            preloadedPayload = payload,
                        ))
                        edit
                    }
                    pending.await()
                }
                assertEquals(CueEditResult.Failure(CueEditFailure.STALE_SOURCE), result)
                val refreshed = f.subtitles.load(row).editedCues.single()
                assertEquals("local", refreshed.text)
                assertEquals("new", refreshed.translation)
                assertEquals(payload, file.readText())
            } finally {
                f.close()
            }
        }
    }

    @Test
    fun publicationAndTranslationPreserveBothLocalFields() = runBlocking {
        withIsolatedApp { app ->
            val f = Fixture(app)
            try {
                val origin = SubtitleOrigin("test", null)
                val original = listOf(SubtitleCue(0, 1000, "orig"))
                val translated = listOf(SubtitleCue(0, 1000, "orig", "trans"))

                val publishFp = "f".repeat(64)
                val trackG = f.track("gen-g", localUri = f.audio("gen-g.mp3"))
                val rowG = f.queue(trackG)
                f.generatedJob(trackG, publishFp)
                f.writeGenerated(publishFp, original, translated)
                val loadedG = f.subtitles.load(rowG)
                f.subtitles.saveCueEdit(rowG, loadedG, 0, "edited", "edited trans")
                val fileG = f.subtitles.generatedFile(publishFp)
                val publishedPayload = encodeGeneratedCues(
                    original, origin, revisedCues = listOf(SubtitleCue(0, 1000, "orig", "pub trans")),
                )
                assertTrue(
                    f.subtitles.finishPublication(
                        SubtitlePublicationMeta(fileG.name, null, null, 77, publishedPayload.length),
                        preloadedPayload = publishedPayload,
                        recovering = false,
                    ),
                )
                assertEquals(publishedPayload, fileG.readText())
                val scopeG = generatedEditScopeKey(publishFp)
                val rowGEdit = f.db.subtitleEdits().forScope(scopeG).single()
                assertEquals("edited", rowGEdit.editedText)
                assertEquals("edited trans", rowGEdit.editedTranslation)
                assertTrue(rowGEdit.updatedAtMs > 77L)
                val loadG = f.subtitles.load(rowG)
                assertEquals("edited", loadG.editedCues.single().text)
                assertEquals("edited trans", loadG.editedCues.single().translation)
                assertTrue(loadG.unmatchedEdits.isEmpty())

                val saveFp = "1".repeat(64)
                val trackH = f.track("gen-h", localUri = f.audio("gen-h.mp3"))
                val rowH = f.queue(trackH)
                f.generatedJob(trackH, saveFp)
                f.writeGenerated(saveFp, original, translated)
                val loadedH = f.subtitles.load(rowH)
                val savedH = (f.subtitles.saveCueEdit(rowH, loadedH, 0, "edited", "edited trans") as CueEditResult.Success).loaded
                val newCues = loadedH.sourceCues.map { it.copy(translation = "saved trans") }
                assertTrue(
                    f.subtitles.saveTranslations(
                        rowH,
                        newCues,
                        expected = savedH,
                        generatedFingerprint = saveFp,
                        targetKind = SubtitleTranslationTarget.GENERATED,
                    ),
                )
                val scopeH = generatedEditScopeKey(saveFp)
                val rowHEdit = f.db.subtitleEdits().forScope(scopeH).single()
                assertEquals("edited", rowHEdit.editedText)
                assertEquals("edited trans", rowHEdit.editedTranslation)
                assertEquals("saved trans", parseGeneratedSubtitles(f.subtitles.generatedFile(saveFp).readText())!!.displayCues.single().translation)
                val loadH = f.subtitles.load(rowH)
                assertEquals("edited", loadH.editedCues.single().text)
                assertEquals("edited trans", loadH.editedCues.single().translation)
                assertTrue(loadH.unmatchedEdits.isEmpty())

                val beforeFail = f.db.subtitleEdits().forScope(scopeH)
                val fileBeforeFail = f.subtitles.generatedFile(saveFp).readText()
                val wrong = savedH.copy(unshiftedCues = listOf(SubtitleCue(0, 1000, "orig", "wrong")))
                assertFalse(
                    f.subtitles.saveTranslations(
                        rowH,
                        newCues,
                        expected = wrong,
                        generatedFingerprint = saveFp,
                        targetKind = SubtitleTranslationTarget.GENERATED,
                    ),
                )
                assertEquals(beforeFail, f.db.subtitleEdits().forScope(scopeH))
                assertEquals(fileBeforeFail, f.subtitles.generatedFile(saveFp).readText())

                val audioI = f.audio("overlay-i.mp3")
                val trackI = f.track("overlay-i", localUri = audioI)
                val rowI = f.queue(trackI)
                f.bindAppFile(trackI, "overlay-i.lrc", "[00:01.00]orig\n[00:01.00]trans\n[00:02.00]second\n")
                val loadedI = f.subtitles.load(rowI)
                val savedI = (f.subtitles.saveCueEdit(rowI, loadedI, 0, "edited", "edited trans") as CueEditResult.Success).loaded
                val polished = loadedI.baseDisplayCues.mapIndexed { index, cue ->
                    if (index == 0) cue.copy(translation = "polished trans") else cue
                }
                assertTrue(
                    f.subtitles.saveTranslations(
                        rowI,
                        polished,
                        expected = loadedI,
                        targetKind = SubtitleTranslationTarget.OVERLAY,
                    ),
                )
                val scopeI = requireNotNull(loadedI.editScopeKey)
                val rowIEdit = f.db.subtitleEdits().forScope(scopeI).single()
                assertEquals("edited", rowIEdit.editedText)
                assertEquals("edited trans", rowIEdit.editedTranslation)
                val loadI = f.subtitles.load(rowI)
                assertEquals("edited", loadI.editedCues[0].text)
                assertEquals("edited trans", loadI.editedCues[0].translation)
                assertEquals("second", loadI.editedCues[1].text)
                assertTrue(loadI.unmatchedEdits.isEmpty())

                val otherScope = scopeI.substringBeforeLast(':') + ":another-attachment"
                f.db.subtitleEdits().upsert(rowIEdit.copy(id = 0, editScopeKey = otherScope))
                assertEquals(
                    SubtitleLanguageDeleteResult.DELETED,
                    f.subtitles.deleteTranslationOverlayByName(requireNotNull(loadI.overlayOutputName), rowI, loadI),
                )
                assertNull(f.db.subtitleEdits().forScope(scopeI).single().editedTranslation)
                assertEquals("edited trans", f.db.subtitleEdits().forScope(otherScope).single().editedTranslation)
            } finally {
                f.close()
            }
        }
    }

    @Test
    fun localSearchProjectionBackupAndExportUseEditedCues() = runBlocking {
        withIsolatedApp { app ->
            val f = Fixture(app)
            try {
                val track = f.track("search-export", localUri = f.audio("search-export.mp3"))
                val row = f.queue(track)
                f.bindAppFile(
                    track,
                    "search-export.lrc",
                    "[00:01.00]orig\n[00:01.00]trans\n[00:02.00]second\n",
                    offsetMs = 300,
                )
                val loaded = f.subtitles.load(row)
                assertEquals(300L, loaded.appliedOffsetMs)
                val saved = (
                    f.subtitles.saveCueEdit(row, loaded, 0, "  ＥＤＩＴＥＤ  ", "  translated  ")
                        as CueEditResult.Success
                    ).loaded
                assertEquals("ＥＤＩＴＥＤ", saved.editedCues[0].text)
                assertEquals("translated", saved.editedCues[0].translation)
                assertEquals("orig", saved.sourceCues[0].text)

                val localCues = f.subtitles.loadLocalCuesForSearch(track)
                assertEquals(2, localCues.size)
                assertEquals(1300L, localCues[0].startMs)
                assertEquals(2300L, localCues[0].endMs)
                assertEquals("ＥＤＩＴＥＤ", localCues[0].text)
                assertEquals("translated", localCues[0].translation)
                assertEquals(0, searchSubtitleCues(localCues, "edited").single().cueIndex)

                val index = buildSubtitleSearchIndex(
                    trackId = track.id,
                    sourceRevision = saved.baseDisplayRevision,
                    editScopeKey = saved.editScopeKey,
                    offsetKey = saved.offsetKey,
                    localState = "READY",
                    cues = saved.editedCues,
                    indexedAtMs = 123L,
                )
                assertEquals("READY", index.track.localState)
                assertEquals(2, index.track.cueCount)
                assertEquals(saved.editScopeKey, index.track.editScopeKey)
                assertEquals(subtitleEditContentKey(row), index.track.offsetContentKey)
                assertEquals(saved.offsetKey?.subtitleSourceKey, index.track.offsetSourceKey)
                assertEquals("ＥＤＩＴＥＤ", index.cues[0].originalText)
                assertEquals("translated", index.cues[0].translationText)
                assertEquals("edited", index.cues[0].normalizedOriginalText)
                assertEquals("translated", index.cues[0].normalizedTranslationText)
                assertEquals(1000L, index.cues[0].startMs)
                f.db.subtitleSearch().upsertTrack(index.track)
                f.db.subtitleSearch().upsertCues(index.cues)
                val hits = f.db.subtitleSearch().candidates(listOf(track.id), "edited", 10, 0)
                assertEquals(1, hits.size)
                assertEquals("ＥＤＩＴＥＤ", hits.single().originalText)
                assertEquals("translated", hits.single().translationText)
                assertEquals(1000L, hits.single().startMs)

                val backup = PortableBackupRepository(app, f.db, ContentIdentityResolver(app, f.db)).exportJson(true)
                assertFalse(backup.contains("ＥＤＩＴＥＤ"))
                assertFalse(backup.contains("translated"))
                assertFalse(backup.contains("subtitle_cue_edits"))
                assertFalse(backup.contains("subtitle_search_tracks"))
                assertFalse(backup.contains("subtitle_search_cues"))

                val snapshot = requireNotNull(saved.exportSnapshot(track.title, 4000))
                assertEquals(saved.editedCues, snapshot.unshiftedCues)
                assertEquals(300L, snapshot.appliedOffsetMs)
                assertEquals(
                    "[00:01.00]ＥＤＩＴＥＤ\n[00:01.00]translated\n[00:02.00]second\n",
                    formatSubtitlesForExport(snapshot, SubtitleExportFormat.LRC, SubtitleDisplayMode.BILINGUAL, false),
                )
                assertEquals(
                    "[00:01.30]ＥＤＩＴＥＤ\n[00:01.30]translated\n[00:02.30]second\n",
                    formatSubtitlesForExport(snapshot, SubtitleExportFormat.LRC, SubtitleDisplayMode.BILINGUAL, true),
                )

                val reset = (f.subtitles.resetCueEdit(row, saved, 0) as CueEditResult.Success).loaded
                assertEquals("orig", reset.editedCues[0].text)
                assertEquals("trans", reset.editedCues[0].translation)
                val afterReset = f.subtitles.loadLocalCuesForSearch(track)
                assertEquals("orig", afterReset[0].text)
                assertEquals("trans", afterReset[0].translation)
                assertEquals(1300L, afterReset[0].startMs)
                assertNull(f.db.subtitleSearch().track(track.id))
                assertEquals(0, f.db.subtitleSearch().cueCount(track.id))
            } finally {
                f.close()
            }
        }
    }

    @Test
    fun searchRespectsNoneCorruptAndBindingPriorityWithoutNetwork() = runBlocking {
        withIsolatedApp { app ->
            val f = Fixture(app)
            try {
                val calls = AtomicInteger()
                val offline = SubtitleSource(
                    app,
                    f.db,
                    BilibiliClient(CredentialStore(app)),
                    AsmrClient(
                        root = OkHttpClient.Builder().addInterceptor {
                            calls.incrementAndGet()
                            throw SocketTimeoutException()
                        }.build(),
                    ),
                    DlsiteClient(CredentialStore(app)),
                )
                val validOriginal = listOf(SubtitleCue(0, 1000, "generated valid"))
                val validTranslated = listOf(SubtitleCue(0, 1000, "generated valid", "生成"))
                val validFp = "2".repeat(64)
                val corruptFp = "3".repeat(64)

                val noneTrack = f.track("none-bound", localUri = f.audio("none-bound.mp3"))
                f.generatedJob(noneTrack, validFp)
                f.writeGenerated(validFp, validOriginal, validTranslated)
                f.bind(noneTrack, TrackSubtitleKind.NONE)
                assertEquals(emptyList<SubtitleCue>(), offline.loadLocalCuesForSearch(noneTrack))
                val noneRow = f.queue(noneTrack)
                val noneLoaded = offline.load(noneRow)
                assertTrue(noneLoaded.disabledByUser)
                assertTrue(noneLoaded.cues.isEmpty())

                val corruptTrack = f.track("corrupt-only", localUri = f.audio("corrupt-only.mp3"))
                f.generatedJob(corruptTrack, corruptFp)
                f.writeRaw(f.subtitles.generatedFile(corruptFp), "{")
                assertEquals(emptyList<SubtitleCue>(), offline.loadLocalCuesForSearch(corruptTrack))
                val corruptLoaded = offline.load(f.queue(corruptTrack))
                assertTrue(corruptLoaded.cues.isEmpty())
                assertEquals(app.getString(R.string.player_error_generated_subtitles_corrupt), corruptLoaded.notice)

                val corruptBoundTrack = f.track("corrupt-bound", localUri = f.audio("corrupt-bound.mp3"))
                f.generatedJob(corruptBoundTrack, corruptFp)
                f.bindAppFile(corruptBoundTrack, "corrupt-bound.lrc", "[00:01.00]manual corrupt\n")
                assertEquals(
                    listOf("manual corrupt"),
                    offline.loadLocalCuesForSearch(corruptBoundTrack).map { it.text },
                )
                val corruptBoundLoaded = offline.load(f.queue(corruptBoundTrack))
                assertEquals(SubtitleSourceKind.APP_FILE, corruptBoundLoaded.sourceKind)
                assertEquals("manual corrupt", corruptBoundLoaded.cues.single().text)

                val validBoundTrack = f.track("valid-bound", localUri = f.audio("valid-bound.mp3"))
                f.generatedJob(validBoundTrack, validFp)
                f.bindAppFile(validBoundTrack, "valid-bound.lrc", "[00:01.00]manual wins\n")
                assertEquals(
                    listOf("manual wins"),
                    offline.loadLocalCuesForSearch(validBoundTrack).map { it.text },
                )
                val validBoundLoaded = offline.load(f.queue(validBoundTrack))
                assertEquals(SubtitleSourceKind.APP_FILE, validBoundLoaded.sourceKind)
                assertTrue(validBoundLoaded.hasManualBinding)
                assertEquals("manual wins", validBoundLoaded.cues.single().text)

                val generatedTrack = f.track("generated-only", localUri = f.audio("generated-only.mp3"))
                f.generatedJob(generatedTrack, validFp)
                assertEquals(
                    listOf("generated valid"),
                    offline.loadLocalCuesForSearch(generatedTrack).map { it.text },
                )
                val generatedLoaded = offline.load(f.queue(generatedTrack))
                assertEquals(SubtitleSourceKind.GENERATED, generatedLoaded.sourceKind)
                assertEquals("generated valid", generatedLoaded.cues.single().text)
                assertEquals("生成", generatedLoaded.cues.single().translation)
                assertEquals(0, calls.get())
            } finally {
                f.close()
            }
        }
    }

    @Test
    fun safAndAdoptionMigrateSubtitleEditsAndSearchReferences() = runBlocking {
        withIsolatedApp { app ->
            val f = Fixture(app)
            try {
                val migTrack = f.track("migrate-a")
                val migTrack2 = f.track("migrate-b")
                val oldKey = "local:/old/audio.mp3"
                val newKey = "local:/new/audio.mp3"
                val oldScope = "subtitle:$oldKey:revA"
                val newScope = "subtitle:$newKey:revA"
                f.insertEdit(oldScope, "revA", 0, "old-conflict", 100)
                f.insertEdit(oldScope, "revA", 1, "old-unique", 110)
                f.insertEdit(oldScope, "revC", 0, "old-wins", 300)
                f.insertEdit(newScope, "revA", 0, "new-wins", 200)
                f.insertEdit(newScope, "revC", 0, "new-loses", 200)
                f.insertEdit("subtitle:$oldKey:other:revA", "revA", 0, "unrelated", 400)
                f.insertEdit("generated:abc", "revA", 0, "generated-keeps", 1)
                val searchOld = buildSubtitleSearchIndex(
                    trackId = migTrack.id,
                    sourceRevision = "revA",
                    editScopeKey = oldScope,
                    offsetKey = SubtitleOffsetKey(oldKey, "APP_FILE:x"),
                    localState = "READY",
                    cues = listOf(SubtitleCue(0, 1000, "old")),
                    indexedAtMs = 1,
                )
                f.db.subtitleSearch().upsertTrack(searchOld.track)
                f.db.subtitleSearch().upsertCues(searchOld.cues)
                val searchGenerated = searchOld.track.copy(
                    trackId = migTrack2.id,
                    editScopeKey = "generated:abc",
                    offsetContentKey = oldKey,
                    offsetSourceKey = "generated:abc",
                )
                f.db.subtitleSearch().upsertTrack(searchGenerated)

                val oldIdentity = ContentIdentity(oldKey, oldKey, TrackSource.LOCAL)
                val newIdentity = ContentIdentity(newKey, newKey, TrackSource.LOCAL)
                f.db.withTransaction {
                    f.db.history().adoptIdentity(
                        oldIdentity,
                        newIdentity,
                        migTrack.id,
                        edits = f.db.subtitleEdits(),
                        search = f.db.subtitleSearch(),
                    )
                }

                assertTrue(f.db.subtitleEdits().forScope(oldScope).isEmpty())
                assertEquals("unrelated", f.db.subtitleEdits().forScope("subtitle:$oldKey:other:revA").single().editedText)
                val migrated = f.db.subtitleEdits().forScope(newScope)
                assertEquals("new-wins", migrated.single { it.baseDisplayRevision == "revA" && it.cueOrdinal == 0 }.editedText)
                assertEquals("old-unique", migrated.single { it.baseDisplayRevision == "revA" && it.cueOrdinal == 1 }.editedText)
                assertEquals("old-wins", migrated.single { it.baseDisplayRevision == "revC" }.editedText)
                assertEquals(300L, migrated.single { it.baseDisplayRevision == "revC" }.updatedAtMs)
                assertEquals("generated-keeps", f.db.subtitleEdits().forScope("generated:abc").single().editedText)
                val migratedSearch = requireNotNull(f.db.subtitleSearch().track(migTrack.id))
                assertEquals(newScope, migratedSearch.editScopeKey)
                assertEquals(newKey, migratedSearch.offsetContentKey)
                val generatedSearch = requireNotNull(f.db.subtitleSearch().track(migTrack2.id))
                assertEquals("generated:abc", generatedSearch.editScopeKey)
                assertEquals(newKey, generatedSearch.offsetContentKey)

                val tieOldKey = "local:/tie-old"
                val tieNewKey = "local:/tie-new"
                val tieOldScope = "subtitle:$tieOldKey:tie"
                val tieNewScope = "subtitle:$tieNewKey:tie"
                f.insertEdit(tieNewScope, "tieSame", 0, "existing-new", 500)
                f.insertEdit(tieOldScope, "tieSame", 0, "old-tie-wins", 500)
                f.insertEdit(tieNewScope, "tieLose", 0, "existing-newer", 700)
                f.insertEdit(tieOldScope, "tieLose", 0, "old-older", 600)
                migrateSubtitleIdentityReferences(f.db.subtitleEdits(), null, tieOldKey, tieNewKey)
                assertTrue(f.db.subtitleEdits().forScope(tieOldScope).isEmpty())
                val tieRows = f.db.subtitleEdits().forScope(tieNewScope)
                assertEquals("old-tie-wins", tieRows.single { it.baseDisplayRevision == "tieSame" }.editedText)
                assertEquals("existing-newer", tieRows.single { it.baseDisplayRevision == "tieLose" }.editedText)

                val folder = f.db.folders().insert(FolderEntity(name = "local-folder", position = 0))
                val audioFile = File(f.audio("local-one.wav"))
                val originalTrack = f.track("local-one", localUri = audioFile.absolutePath, folderId = folder)
                val srtFile = f.write("subs/local-one.srt", "1\n00:00:01,000 --> 00:00:02,000\nhello\n")
                val fileId = f.db.files().insert(
                    LibraryFileEntity(
                        folderId = folder,
                        name = "local-one.srt",
                        kind = FileKind.TEXT,
                        remoteUrl = "",
                        addedAt = 0,
                        asmrWorkId = 123456,
                        fileHash = "asmr:local-one.srt",
                        localUri = srtFile.absolutePath,
                    ),
                )
                f.db.trackSubtitles().upsert(
                    TrackSubtitleBindingEntity(
                        trackId = originalTrack.id,
                        kind = TrackSubtitleKind.LIBRARY_FILE,
                        fileId = fileId,
                        updatedAt = 10,
                    ),
                )
                val originalRow = f.queue(originalTrack)
                val loadedOriginal = f.subtitles.load(originalRow)
                assertEquals(SubtitleSourceKind.LIBRARY_FILE, loadedOriginal.sourceKind)
                val oldContentKey = subtitleEditContentKey(originalRow)
                val oldLocalScope = requireNotNull(loadedOriginal.editScopeKey)
                val edited = (f.subtitles.saveCueEdit(originalRow, loadedOriginal, 0, "edited-matcher", null) as CueEditResult.Success).loaded
                assertEquals("edited-matcher", edited.editedCues.single().text)
                f.seedSearch(originalTrack.id, edited)
                val matcher = LibraryLocalTreeMatcher(LibraryRepository(app, f.db, f.bili, f.asmr, f.dlsite))
                val expected = matcher.localLevel(folder)
                val remote = WorkLevel(
                    listOf(
                        WorkFile("local-one.wav", "a", null, true),
                        WorkFile("local-one.srt", "local-one.srt", null, false),
                    ),
                    emptyList(),
                )
                val fit = fitLocalFolder(expected, remote) as FolderFit.Ready
                matcher.adoptLocalWork(
                    requireNotNull(f.db.folders().get(folder)),
                    LibraryLocalTreeMatcher.AdoptedWork(TrackSource.ASMR, "RJ01234567", "title", "artist", null, 1234567, "{}"),
                    fit.assignment,
                    expected,
                )
                val adoptedRow = f.db.queue().snapshot().single { it.queueItemId == originalRow.queueItemId }
                val newContentKey = subtitleEditContentKey(adoptedRow)
                assertNotEquals(oldContentKey, newContentKey)
                val newLocalScope = "subtitle:$newContentKey:" + oldLocalScope.removePrefix("subtitle:$oldContentKey:")
                assertTrue(f.db.subtitleEdits().forScope(oldLocalScope).isEmpty())
                assertEquals("edited-matcher", f.db.subtitleEdits().forScope(newLocalScope).single().editedText)
                val adoptedSearch = requireNotNull(f.db.subtitleSearch().track(originalTrack.id))
                assertEquals(newLocalScope, adoptedSearch.editScopeKey)
                assertEquals(newContentKey, adoptedSearch.offsetContentKey)
                val adoptedLoaded = f.subtitles.load(adoptedRow)
                assertEquals("edited-matcher", adoptedLoaded.editedCues.single().text)
                assertTrue(adoptedLoaded.unmatchedEdits.isEmpty())
            } finally {
                f.close()
            }
        }
    }

    private class Fixture(val app: IsolatedTestApp) : AutoCloseable {
        val db = app.inMemoryDatabase()
        val credentials = CredentialStore(app)
        val bili = BilibiliClient(credentials)
        val asmr = AsmrClient()
        val dlsite = DlsiteClient(credentials)
        val subtitles = SubtitleSource(app, db, bili, asmr, dlsite)
        private var nextPosition = 0

        fun write(path: String, text: String): File =
            File(app.filesDir, path).apply { parentFile?.mkdirs(); writeText(text) }

        fun writeRaw(file: File, text: String): File =
            file.apply { parentFile?.mkdirs(); writeText(text) }

        fun audio(name: String): String = write("audio/$name", "audio").absolutePath

        suspend fun track(
            title: String,
            source: TrackSource = TrackSource.LOCAL,
            localUri: String? = null,
            folderId: Long? = null,
        ): TrackEntity {
            val row = TrackEntity(
                source = source,
                title = title,
                artist = null,
                durationMs = 4000,
                coverUri = null,
                localUri = localUri,
                bvid = null,
                cid = null,
                page = null,
                addedAt = 0,
                folderId = folderId,
            )
            return row.copy(id = db.tracks().insert(row))
        }

        suspend fun queue(track: TrackEntity): QueuedTrack {
            val id = db.queue().insert(
                QueueItemEntity(
                    trackId = track.id,
                    position = nextPosition++,
                    source = track.source.name,
                    title = track.title,
                ),
            )
            return db.queue().snapshot().single { it.queueItemId == id }
        }

        suspend fun bind(
            track: TrackEntity,
            kind: String,
            path: String? = null,
            offsetMs: Long? = null,
            displayName: String? = null,
        ): TrackSubtitleBindingEntity {
            db.trackSubtitles().upsert(
                TrackSubtitleBindingEntity(
                    trackId = track.id,
                    kind = kind,
                    uri = path,
                    displayName = displayName,
                    offsetMs = offsetMs,
                    updatedAt = 100,
                ),
            )
            return requireNotNull(db.trackSubtitles().getForTrack(track.id))
        }

        suspend fun bindAppFile(
            track: TrackEntity,
            name: String,
            text: String,
            offsetMs: Long? = null,
        ): File {
            val file = write("subs/$name", text)
            bind(track, TrackSubtitleKind.APP_FILE, file.absolutePath, offsetMs, name)
            return file
        }

        suspend fun generatedJob(track: TrackEntity, fingerprint: String): Long =
            db.whisper().insert(
                WhisperJobEntity(
                    title = track.title,
                    fingerprint = fingerprint,
                    trackId = track.id,
                    localPath = track.localUri,
                    remoteJobId = null,
                    status = DownloadStatus.DONE,
                    progress = 1f,
                    error = null,
                    awaitRemoteUrl = null,
                    endpoint = null,
                    model = "test",
                    skipTranslate = true,
                ),
            )

        fun writeGenerated(
            fingerprint: String,
            original: List<SubtitleCue>,
            revised: List<SubtitleCue>? = null,
        ): File {
            val file = subtitles.generatedFile(fingerprint)
            file.parentFile?.mkdirs()
            file.writeText(encodeGeneratedCues(original, SubtitleOrigin("test", null), revisedCues = revised))
            return file
        }

        suspend fun seedSearch(trackId: Long, loaded: LoadedSubtitles) {
            val index = buildSubtitleSearchIndex(
                trackId = trackId,
                sourceRevision = loaded.baseDisplayRevision,
                editScopeKey = loaded.editScopeKey,
                offsetKey = loaded.offsetKey,
                localState = "READY",
                cues = loaded.editedCues,
                indexedAtMs = 1,
            )
            db.subtitleSearch().upsertTrack(index.track)
            db.subtitleSearch().upsertCues(index.cues)
        }

        suspend fun insertEdit(
            scope: String,
            revision: String,
            ordinal: Int,
            text: String,
            updatedAtMs: Long,
            startMs: Long = 0,
            endMs: Long = 1000,
            baseText: String = "base",
        ): Long = db.subtitleEdits().upsert(
            SubtitleCueEditEntity(
                editScopeKey = scope,
                baseDisplayRevision = revision,
                cueOrdinal = ordinal,
                origStartMs = startMs,
                origEndMs = endMs,
                origTextDigest = cueTextDigest(baseText),
                editedText = text,
                editedTranslation = null,
                updatedAtMs = updatedAtMs,
            ),
        )

        override fun close() {
            db.close()
        }
    }
}
