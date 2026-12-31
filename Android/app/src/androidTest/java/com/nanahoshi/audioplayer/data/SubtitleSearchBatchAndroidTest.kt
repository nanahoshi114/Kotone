package com.nanahoshi.audioplayer.data

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nanahoshi.audioplayer.AudioPlayerApplication
import com.nanahoshi.audioplayer.asmr.AsmrClient
import com.nanahoshi.audioplayer.bilibili.BilibiliClient
import com.nanahoshi.audioplayer.data.db.AppDatabase
import com.nanahoshi.audioplayer.data.db.FolderEntity
import com.nanahoshi.audioplayer.data.db.TrackEntity
import com.nanahoshi.audioplayer.data.db.TrackSubtitleBindingEntity
import com.nanahoshi.audioplayer.data.db.TrackSubtitleKind
import com.nanahoshi.audioplayer.playback.SubtitleOffsetKey
import com.nanahoshi.audioplayer.playback.SubtitleSource
import com.nanahoshi.audioplayer.playback.matchesSubtitleText
import com.nanahoshi.audioplayer.playback.searchSubtitleCues
import com.nanahoshi.audioplayer.withIsolatedApp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

private const val BATCH_TRACK_COUNT = 420
private const val BATCH_TIE_START = 16
private const val BATCH_TIE_END = 19
private const val BATCH_TRIGGER_SLOT = 300
private const val BATCH_TAIL_SLOT = 418
private const val BATCH_MISSING_TAIL_SLOT = 419
private const val BATCH_DISABLED_SLOT = 6
private const val BATCH_MISSING_HEAD_SLOT = 7
private const val BATCH_HEAD_QUERY = "shared"
private const val BATCH_TAIL_QUERY = "zend"
private const val BATCH_DATABASE_NAME = "subtitle-search-batch.db"
private const val BATCH_FAULT_TRIGGER = "kotone_batch_test_index_fault"
private const val BATCH_FAULT_MESSAGE = "kotone_batch_test_index_write"

private val batchHiddenFolderSlots = setOf(3, 210, 410)
private val batchHiddenTrackSlots = setOf(5, 250)
private val batchMissingSlots = setOf(BATCH_MISSING_HEAD_SLOT, BATCH_MISSING_TAIL_SLOT)
private val batchZendSlots = batchHiddenFolderSlots + batchHiddenTrackSlots +
    setOf(BATCH_DISABLED_SLOT, BATCH_MISSING_HEAD_SLOT, BATCH_TAIL_SLOT, BATCH_MISSING_TAIL_SLOT)

private fun batchAddedAt(slot: Int): Long {
    val rank = if (slot in BATCH_TIE_START..BATCH_TIE_END) BATCH_TIE_START else slot
    return (BATCH_TRACK_COUNT - rank) * 10_000L
}

private fun batchSubtitleBody(slot: Int): String = buildString {
    val count = if (slot == BATCH_TAIL_SLOT) 6 else 5
    repeat(count) { cue ->
        val marker = if (slot in batchZendSlots) "zend" else ""
        appendLine("[00:${cue.toString().padStart(2, '0')}.00]shared $marker slot-$slot cue-$cue")
    }
}

@RunWith(AndroidJUnit4::class)
class SubtitleSearchBatchAndroidTest {
    // Correctness oracle for lazy LOCAL identity resolution. Hits contain subtitle text and
    // content keys, so failures report only the case label, size, or hit index.
    @Test fun lazyIdentityBatchingPreservesLibrarySnapshotAndLimits() = runBlocking {
        withIsolatedApp(durable = true) { app ->
            val db = Room.databaseBuilder(app, AppDatabase::class.java, BATCH_DATABASE_NAME).build()
            try {
                val rootId = db.folders().insert(
                    FolderEntity(
                        name = "Batch Work", position = 0,
                        asmrWorkId = 123456L, asmrSourceId = "RJ01234567",
                    ),
                )
                val hiddenParentId = db.folders().insert(
                    FolderEntity(parentId = rootId, name = "Archive", position = 0),
                )
                val hiddenLeafId = db.folders().insert(
                    FolderEntity(parentId = hiddenParentId, name = "Disc", position = 0),
                )
                val fixtureDir = File(app.filesDir, "batch-fixture")
                val audioDir = File(fixtureDir, "audio").apply { check(mkdirs() || isDirectory) }
                val subtitleDir = File(fixtureDir, "subtitles").apply { check(mkdirs() || isDirectory) }
                for (slot in 0 until BATCH_TRACK_COUNT) {
                    if (slot !in batchMissingSlots) {
                        File(audioDir, "$slot.wav").writeBytes(byteArrayOf(1))
                    }
                    File(subtitleDir, "$slot.lrc").writeText(batchSubtitleBody(slot))
                }
                val slotIds = LongArray(BATCH_TRACK_COUNT)
                db.withTransaction {
                    // Insert in reverse library order so row IDs are not the display order.
                    for (slot in BATCH_TRACK_COUNT - 1 downTo 0) {
                        val audio = if (slot in batchMissingSlots) null else File(audioDir, "$slot.wav").path
                        val id = db.tracks().insert(
                            TrackEntity(
                                source = if (slot == 1) TrackSource.BILIBILI else TrackSource.LOCAL,
                                title = "batch-$slot",
                                artist = null,
                                durationMs = 40_000L,
                                coverUri = null,
                                localUri = audio,
                                bvid = if (slot == 1) "BV1TEST" else null,
                                cid = if (slot == 1) 42L else null,
                                page = null,
                                addedAt = batchAddedAt(slot),
                                folderId = if (slot in batchHiddenFolderSlots) hiddenLeafId else rootId,
                            ),
                        )
                        slotIds[slot] = id
                        db.trackSubtitles().upsert(
                            TrackSubtitleBindingEntity(
                                trackId = id,
                                kind = if (slot == BATCH_DISABLED_SLOT) TrackSubtitleKind.NONE else TrackSubtitleKind.APP_FILE,
                                uri = File(subtitleDir, "$slot.lrc").path,
                                updatedAt = 1L,
                            ),
                        )
                    }
                }

                val identity = ContentIdentityResolver(app, db)
                val source = SubtitleSource(app, db, BilibiliClient(CredentialStore(app)), AsmrClient())
                val hidden = HiddenWorkEntriesRepository(db, identity)
                assertTrue("hidden parent", hidden.setHidden(rootId, WorkEntryKind.FOLDER, hiddenParentId, true))
                for (slot in batchHiddenTrackSlots) {
                    assertTrue("hidden track $slot", hidden.setHidden(rootId, WorkEntryKind.TRACK, slotIds[slot], true))
                }
                val host = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AudioPlayerApplication
                var pendingInjection: (() -> Unit)? = null
                val repo = SubtitleSearchRepository(
                    db, source, identity, host.graph.player, hidden,
                    pendingOffsets = {
                        val action = pendingInjection
                        pendingInjection = null
                        action?.invoke()
                        emptyMap<SubtitleOffsetKey, Long>()
                    },
                )
                val dao = db.subtitleSearch()
                val sql = db.openHelper.writableDatabase

                suspend fun linear(
                    query: String,
                    perTrack: Int,
                    total: Int,
                    snapshot: List<TrackEntity>? = null,
                ): List<SubtitleLibraryHit> {
                    val tracks = snapshot ?: db.tracks().observeAll().first()
                    val folders = db.folders().all().associateBy { it.id }
                    val identities = identity.resolveTracks(tracks)
                    val hiddenIds = hidden.snapshot(rootId).tracks
                    val expected = mutableListOf<SubtitleLibraryHit>()
                    for (track in tracks) {
                        if (expected.size >= total) break
                        val who = identities[track.id] ?: continue
                        if (track.id in hiddenIds) continue
                        val loaded = source.loadLocalProjection(track) ?: continue
                        val matches = searchSubtitleCues(loaded.cues, query).take(minOf(perTrack, total - expected.size))
                        for (match in matches) {
                            val cue = match.cue
                            val translated = !matchesSubtitleText(cue.text, query)
                            expected += SubtitleLibraryHit(
                                contentKey = who.contentKey,
                                workKey = who.workKey,
                                trackId = track.id,
                                trackTitle = track.title,
                                workTitle = folders.lineage(track.folderId).workTitle(),
                                startMs = cue.startMs,
                                endMs = cue.endMs,
                                matchedText = if (translated) cue.translation.orEmpty() else cue.text,
                                secondaryText = if (translated) cue.text else cue.translation,
                                ordinal = loaded.displayOrdinals[match.cueIndex],
                                revision = loaded.baseDisplayRevision,
                                editScopeKey = loaded.editScopeKey,
                                matchedTranslation = translated,
                            )
                        }
                    }
                    return expected
                }

                suspend fun verify(
                    label: String,
                    query: String,
                    perTrack: Int = 5,
                    total: Int = 80,
                    expectFallback: Boolean = false,
                    scope: Long? = null,
                    snapshot: List<TrackEntity>? = null,
                ): List<SubtitleLibraryHit> {
                    val profile = SubtitleSearchProfile()
                    val actual = withContext(profile) {
                        repo.search(query, workFolderId = scope, maxPerTrack = perTrack, maxTotal = total)
                    }
                    assertEquals("$label: fallback", expectFallback, profile.fallback)
                    val expected = linear(query, perTrack, total, snapshot)
                    assertEquals("$label: size", expected.size, actual.size)
                    for (index in expected.indices) {
                        assertTrue("$label: hit=$index", expected[index] == actual[index])
                    }
                    return actual
                }

                val snapshot = db.tracks().observeAll().first()
                assertEquals("fixture size", BATCH_TRACK_COUNT, snapshot.size)
                assertTrue("fixture order is not ID order", snapshot.first().id > snapshot[1].id)
                val ties = snapshot.subList(BATCH_TIE_START, BATCH_TIE_END + 1)
                assertEquals("fixture ties", 1, ties.map { it.addedAt }.distinct().size)
                assertTrue(
                    "fixture tie boundary",
                    snapshot[BATCH_TIE_START - 1].addedAt > ties.first().addedAt &&
                        snapshot[BATCH_TIE_END + 1].addedAt < ties.first().addedAt,
                )

                // Dense head: missing identity, closed subtitles, and hidden rows are skipped.
                // The tied addedAt block crosses the first-batch boundary and fills the total cap;
                // its order must be the full track snapshot's order, not ID or tie-group order.
                val head = verify("head", BATCH_HEAD_QUERY)
                assertEquals("head: total cap", 80, head.size)
                val headOrder = head.map { it.trackId }.distinct()
                assertEquals("head: full tracks", 16, headOrder.size)
                assertEquals("head: tied library order", ties.map { it.id }, headOrder.filter { it in ties.map { tie -> tie.id } })
                assertTrue("head: next neighbor included", snapshot[19].id in headOrder)
                assertTrue("head: later tail truncated", snapshot[20].id !in headOrder)
                for (slot in listOf(
                    batchHiddenFolderSlots.first(), batchHiddenTrackSlots.first(),
                    BATCH_DISABLED_SLOT, BATCH_MISSING_HEAD_SLOT,
                )) {
                    assertTrue("head: excluded slot=$slot", slotIds[slot] !in headOrder)
                }

                assertEquals("mixed local and non-local identities", slotIds[1], headOrder[1])
                val workTracks = db.tracks().inFolders(listOf(rootId, hiddenParentId, hiddenLeafId))
                verify("work", BATCH_HEAD_QUERY, scope = rootId, snapshot = workTracks)

                // Tighter per-track and total limits skip a disabled subtitle inside the prefix
                // and take the final hit from the following batch.
                val bounded = verify("limits", BATCH_HEAD_QUERY, perTrack = 2, total = 9)
                assertEquals("limits: total", 9, bounded.size)
                assertEquals("limits: per track", 2, bounded.groupBy { it.trackId }.values.maxOf { it.size })
                assertEquals("limits: tracks", 5, bounded.map { it.trackId }.distinct().size)
                assertEquals("limits: next valid after disabled", slotIds[8], bounded.last().trackId)
                assertFalse("limits: disabled excluded", bounded.any { it.trackId == slotIds[BATCH_DISABLED_SLOT] })

                // Force a derived write failure at a second-batch track. Fallback must still read
                // the still-unresolved third-batch tail, but never missing identities or hidden rows.
                val triggerId = slotIds[BATCH_TRIGGER_SLOT]
                val tailId = slotIds[BATCH_TAIL_SLOT]
                sql.execSQL(
                    "CREATE TRIGGER $BATCH_FAULT_TRIGGER BEFORE INSERT ON subtitle_search_tracks " +
                        "WHEN NEW.trackId = $triggerId BEGIN SELECT RAISE(ABORT, '$BATCH_FAULT_MESSAGE'); END",
                )
                try {
                    dao.deleteCues(triggerId)
                    dao.deleteTrack(triggerId)
                    val fault = verify("index-fault", BATCH_TAIL_QUERY, expectFallback = true)
                    assertEquals("index-fault: tail per-track cap", 5, fault.size)
                    assertTrue("index-fault: only visible tail", fault.all { it.trackId == tailId })
                    assertFalse("index-fault: missing tail excluded", fault.any { it.trackId == slotIds[BATCH_MISSING_TAIL_SLOT] })
                } finally {
                    sql.execSQL("DROP TRIGGER IF EXISTS $BATCH_FAULT_TRIGGER")
                }
                val recovered = verify("recovered-tail", BATCH_TAIL_QUERY)
                assertTrue("recovered-tail: visible only", recovered.all { it.trackId == tailId })
                assertEquals("recovered-tail: index rebuilt", 5, dao.cueCount(triggerId))

                // The offset hook runs during a search. Persisting a new library order there must
                // not change this search's track snapshot, while the next search sees the new order.
                val movedId = slotIds[BATCH_TAIL_SLOT]
                val before = db.tracks().observeAll().first()
                var injected = false
                pendingInjection = {
                    injected = true
                    sql.execSQL(
                        "UPDATE tracks SET addedAt = ${(BATCH_TRACK_COUNT + 100L) * 10_000L} WHERE id = $movedId",
                    )
                }
                val beforeMove = verify("snapshot-before-reorder", BATCH_HEAD_QUERY, snapshot = before)
                assertTrue("pending hook not invoked", injected)
                assertEquals("snapshot-before-reorder: first", before.first().id, beforeMove.first().trackId)
                assertFalse("snapshot-before-reorder: tail outside cap", beforeMove.any { it.trackId == movedId })
                val after = db.tracks().observeAll().first()
                assertEquals("reorder committed", movedId, after.first().id)
                assertEquals("reorder preserved tracks", BATCH_TRACK_COUNT, after.size)
                val afterMove = verify("reordered-next-query", BATCH_HEAD_QUERY, snapshot = after)
                assertEquals("reordered-next-query: new first", movedId, afterMove.first().trackId)
                assertEquals("reordered-next-query: per-track cap", 5, afterMove.count { it.trackId == movedId })

                val local = snapshot.subList(20, 40)
                checkBatchCancellation(SubtitleSearchCache(db, source) { emptyMap() }, local,
                    db.folders().all().associateBy { it.id }, identity.resolveTracks(local))
            } finally {
                db.close()
            }
        }
    }

    // Enter the second batch with the cache mutex held. Queue a second caller inline,
    // then cancel both without sleeps or polling. A third call must still work.
    private suspend fun checkBatchCancellation(
        cache: SubtitleSearchCache,
        tracks: List<TrackEntity>,
        folders: Map<Long, FolderEntity>,
        identities: Map<Long, ContentIdentity>,
    ) = withTimeout(10_000L) {
        val ownerProfile = SubtitleSearchProfile()
        val waiterProfile = SubtitleSearchProfile()
        var waiter: Job? = null
        val owner = launch(ownerProfile) {
            val active = coroutineContext.job
            cache.matches(tracks, folders, identities, BATCH_TAIL_QUERY, 5, 80) {
                if (ownerProfile.checkedTracks == 16 && waiter == null) {
                    waiter = this@withTimeout.launch(waiterProfile, start = CoroutineStart.UNDISPATCHED) {
                        cache.matches(tracks, folders, identities, BATCH_HEAD_QUERY, 5, 80)
                        error("cancelled waiter returned")
                    }
                    requireNotNull(waiter).cancel()
                    active.cancel()
                }
                true
            }
            error("cancelled batch returned")
        }
        owner.join()
        requireNotNull(waiter).cancelAndJoin()
        assertTrue(owner.isCancelled && waiter?.isCancelled == true)
        assertEquals(16, ownerProfile.checkedTracks)
        assertEquals(0, waiterProfile.checkedTracks)
        assertFalse(ownerProfile.fallback || waiterProfile.fallback)
        val next = SubtitleSearchProfile()
        val matches = withContext(next) { cache.matches(tracks, folders, identities, BATCH_HEAD_QUERY, 5, 80) }
        assertEquals(80, matches.values.sumOf { it.size })
        assertFalse(next.fallback)
    }
}
