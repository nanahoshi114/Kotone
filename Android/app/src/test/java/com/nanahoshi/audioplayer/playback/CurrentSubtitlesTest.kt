package com.nanahoshi.audioplayer.playback

import com.nanahoshi.audioplayer.data.TrackSource
import com.nanahoshi.audioplayer.data.db.QueuedTrack
import com.nanahoshi.audioplayer.data.db.SubtitleCueEditEntity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CurrentSubtitlesTest {
    @Test
    fun slowOldReadCannotDelayOrReplaceNewItem() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val oldReadStarted = CompletableDeferred<Unit>()
        val releaseOldRead = CompletableDeferred<Unit>()
        val oldReadFinished = CompletableDeferred<Unit>()
        val current = CurrentSubtitles(scope, MutableStateFlow(listOf(row(1), row(2))), MutableStateFlow(Unit)) {
            if (it.queueItemId == 1L) {
                withContext(NonCancellable) {
                    oldReadStarted.complete(Unit)
                    releaseOldRead.await()
                    oldReadFinished.complete(Unit)
                }
            }
            loaded(it.title)
        }
        val reader = launch { current.state.collect {} }
        try {
            withTimeout(5_000) {
                current.select(1)
                oldReadStarted.await()
                current.showChinese(1, false)
                current.select(2)
                current.showChinese(1, false)
                val next = current.state.first { it.forItem(2) != null }
                assertEquals("曲目 2", next.forItem(2)?.cues?.textAt(0))
                assertNull(next.forItem(1))
                assertTrue(current.selection.value.chinese)
                releaseOldRead.complete(Unit)
                oldReadFinished.await()
                yield()
                assertEquals(next, current.state.value)
            }
        } finally {
            releaseOldRead.complete(Unit)
            reader.cancel()
            scope.cancel()
        }
    }

    @Test
    fun updatesAndDeletionReloadTheCurrentItem() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val revision = MutableStateFlow(0)
        var result = loaded("原文")
        val current = CurrentSubtitles(scope, MutableStateFlow(listOf(row(1))), revision.map { Unit }) { result }
        val reader = launch { current.state.collect {} }
        try {
            withTimeout(5_000) {
                current.select(1)
                assertEquals("原文", current.state.first { it.forItem(1) != null }.loaded?.cues?.textAt(0, chinese = true))
                result = loaded("原文", "译文")
                revision.value++
                val translated = current.state.first { it.forItem(1) == result }
                assertEquals("译文", translated.loaded?.cues?.textAt(0, chinese = true))
                assertEquals("", translated.loaded?.cues?.textAt(1_000, chinese = true))
                result = LoadedSubtitles(emptyList(), false, false)
                revision.value++
                assertTrue(current.state.first { it.forItem(1) == result }.loaded?.cues.orEmpty().isEmpty())
            }
        } finally {
            reader.cancel()
            scope.cancel()
        }
    }

    @Test fun modeAndOffsetChangesNeverReloadAndResetUsesRawCues() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val key = SubtitleOffsetKey("local:/a", "generated:abc")
        val saved = MutableStateFlow<Long?>(null)
        val writer = com.nanahoshi.audioplayer.ui.components.KeyedSubtitleOffsetWriter<SubtitleOffsetKey>(
            scope, persist = { _, value -> saved.value = value ?: 0L }, debounceMs = 20,
        )
        var loads = 0
        val current = CurrentSubtitles(scope, MutableStateFlow(listOf(row(1))), MutableStateFlow(Unit),
            writer, { saved }) {
            loads++
            loaded("one", "two").copy(offsetKey = key).withOffset(200)
        }
        val reader = launch { current.state.collect {} }
        try {
            withTimeout(3000) {
                current.select(1)
                current.state.first { it.forItem(1) != null }
                current.setDisplayMode(1, SubtitleDisplayMode.BILINGUAL)
                assertEquals(SubtitleDisplayMode.BILINGUAL, current.selection.value.displayMode)
                current.nudgeOffset(1, 100)
                current.nudgeOffset(1, 500)
                val shifted = current.state.first { it.loaded?.appliedOffsetMs == 800L }.loaded!!
                assertEquals(800L, shifted.cues.single().startMs)
                assertEquals(0L, shifted.unshiftedCues.single().startMs)
                saved.first { it == 800L }
                current.resetOffset(1)
                saved.first { it == 0L }
                current.state.first { it.loaded?.cues?.single()?.startMs == 0L }
                assertNull(current.nudgeOffset(2, 100))
                assertEquals(1, loads)
            }
        } finally {
            reader.cancel()
            scope.cancel()
        }
    }

    @Test fun localEditRefreshesImmediatelyWithoutReloadAndCombinesOffsetOnce() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val key = SubtitleOffsetKey("local:/a", "generated:abc")
        val saved = MutableStateFlow<Long?>(null)
        val writer = com.nanahoshi.audioplayer.ui.components.KeyedSubtitleOffsetWriter<SubtitleOffsetKey>(
            scope, persist = { _, value -> saved.value = value ?: 0L }, debounceMs = 20,
        )
        val base = listOf(SubtitleCue(0, 1_000, "base", "trans"))
        val baseLoaded = LoadedSubtitles(
            base, false, false, sourceCues = base, unshiftedCues = base,
            offsetKey = key, editScopeKey = "subtitle:local:/a:fp",
            baseDisplayRevision = cueBaseDisplayRevision(base),
        )
        var loads = 0
        val current = CurrentSubtitles(scope, MutableStateFlow(listOf(row(1))), MutableStateFlow(Unit),
            writer, { saved }) { loads++; baseLoaded }
        val reader = launch { current.state.collect {} }
        try {
            withTimeout(3_000) {
                current.select(1)
                current.state.first { it.forItem(1) != null }
                current.nudgeOffset(1, 250)
                current.state.first { it.loaded?.appliedOffsetMs == 250L }
                saved.first { it == 250L }
                assertEquals(0L, baseLoaded.appliedOffsetMs)

                val record = SubtitleCueEditEntity(
                    id = 1, editScopeKey = "subtitle:local:/a:fp",
                    baseDisplayRevision = baseLoaded.baseDisplayRevision, cueOrdinal = 0,
                    origStartMs = 0, origEndMs = 1_000, origTextDigest = cueTextDigest("base"),
                    editedText = "edited", editedTranslation = null, updatedAtMs = 5,
                )
                current.applyLocalEdit(1, baseLoaded.withCueEditRecords(listOf(record)))
                val edited = current.state.first { it.loaded?.editedCues?.single()?.text == "edited" }.loaded!!
                assertEquals("base", edited.unshiftedCues.single().text)
                assertEquals("base", edited.baseDisplayCues.single().text)
                assertEquals("trans", edited.editedCues.single().translation)
                assertEquals(setOf(0), edited.editedOrdinals)
                assertEquals(0L, edited.editedCues.single().startMs)
                assertEquals(250L, edited.cues.single().startMs)
                assertEquals(250L, edited.appliedOffsetMs)
                assertEquals(1, loads)

                val beforeIgnored = current.state.value.loaded
                current.applyLocalEdit(2, baseLoaded.withCueEditRecords(emptyList()))
                yield()
                assertEquals(beforeIgnored, current.state.value.loaded)
                assertEquals(1, loads)
            }
        } finally {
            reader.cancel()
            scope.cancel()
        }
    }

    @Test fun localEditOverrideDoesNotMatchOtherRevisionOrResurrectAfterReload() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val scopeKey = "subtitle:local:/a:fp"
        val baseA = listOf(SubtitleCue(0, 1_000, "base"))
        val baseB = listOf(SubtitleCue(0, 1_000, "other"))
        fun loadedOf(cues: List<SubtitleCue>) = LoadedSubtitles(
            cues, false, false, sourceCues = cues, unshiftedCues = cues, editScopeKey = scopeKey,
        )
        val loadedA = loadedOf(baseA)
        val loadedB = loadedOf(baseB)
        val record = SubtitleCueEditEntity(
            id = 2, editScopeKey = scopeKey, baseDisplayRevision = loadedA.baseDisplayRevision,
            cueOrdinal = 0, origStartMs = 0, origEndMs = 1_000, origTextDigest = cueTextDigest("base"),
            editedText = "edited", editedTranslation = null, updatedAtMs = 5,
        )
        var result = loadedA
        var loads = 0
        val revision = MutableStateFlow(0)
        val current = CurrentSubtitles(scope, MutableStateFlow(listOf(row(1))), revision.map { Unit }) {
            loads++; result
        }
        val reader = launch { current.state.collect {} }
        try {
            withTimeout(3_000) {
                current.select(1)
                current.state.first { it.forItem(1)?.editedCues?.single()?.text == "base" }
                current.applyLocalEdit(1, loadedA.withCueEditRecords(listOf(record)))
                current.state.first { it.loaded?.editedCues?.single()?.text == "edited" }
                assertEquals(1, loads)

                result = loadedB
                revision.value++
                val fresh = current.state.first { it.loaded?.editedCues?.single()?.text == "other" }
                assertEquals(emptySet<Int>(), fresh.loaded?.editedOrdinals)
                assertEquals(2, loads)

                result = loadedA
                revision.value++
                val reloaded = current.state.first { it.loaded === loadedA }
                assertEquals(emptySet<Int>(), reloaded.loaded?.editedOrdinals)
                assertEquals("base", reloaded.loaded?.editedCues?.single()?.text)
                assertEquals(3, loads)
            }
        } finally {
            reader.cancel()
            scope.cancel()
        }
    }

    @Test fun localEditDoesNotApplyToUnscopedOrMismatchedScopeBase() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val base = listOf(SubtitleCue(0, 1_000, "base"))
        val unscoped = LoadedSubtitles(base, false, false)
        val scoped = unscoped.copy(editScopeKey = "subtitle:local:/a:fp")
        val editRecord = SubtitleCueEditEntity(
            id = 3, editScopeKey = "subtitle:local:/a:fp",
            baseDisplayRevision = scoped.baseDisplayRevision, cueOrdinal = 0,
            origStartMs = 0, origEndMs = 1_000, origTextDigest = cueTextDigest("base"),
            editedText = "edited", editedTranslation = null, updatedAtMs = 5,
        )
        var result = unscoped
        val current = CurrentSubtitles(scope, MutableStateFlow(listOf(row(1))), MutableStateFlow(Unit)) { result }
        val reader = launch { current.state.collect {} }
        try {
            withTimeout(3_000) {
                current.select(1)
                current.state.first { it.forItem(1) != null }
                current.applyLocalEdit(1, scoped.withCueEditRecords(listOf(editRecord)))
                yield()
                assertEquals("base", current.state.value.loaded?.editedCues?.single()?.text)
                assertEquals(emptySet<Int>(), current.state.value.loaded?.editedOrdinals)
                assertEquals("base", current.state.value.loaded?.cues?.single()?.text)
            }
        } finally {
            reader.cancel()
            scope.cancel()
        }
    }

    private fun loaded(text: String, translation: String? = null) =
        LoadedSubtitles(listOf(SubtitleCue(0, 1_000, text, translation)), false, false)

    private fun row(id: Long) = QueuedTrack(
        queueItemId = id, position = 0, trackId = id, source = TrackSource.LOCAL, title = "曲目 $id",
        artist = null, durationMs = 2_000, coverUri = null, localUri = null, bvid = null, cid = null,
        page = null, remoteUrl = null, referer = null, workno = null, fileKey = null,
    )
}
