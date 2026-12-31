package com.nanahoshi.audioplayer.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nanahoshi.audioplayer.AudioPlayerApplication
import com.nanahoshi.audioplayer.asmr.AsmrClient
import com.nanahoshi.audioplayer.bilibili.BilibiliClient
import com.nanahoshi.audioplayer.data.db.AppDatabase
import com.nanahoshi.audioplayer.data.db.QueueItemEntity
import com.nanahoshi.audioplayer.data.db.TrackEntity
import com.nanahoshi.audioplayer.data.db.TrackSubtitleBindingEntity
import com.nanahoshi.audioplayer.data.db.TrackSubtitleKind
import com.nanahoshi.audioplayer.playback.CueEditResult
import com.nanahoshi.audioplayer.playback.SubtitleOffsetKey
import com.nanahoshi.audioplayer.playback.SubtitleSource
import com.nanahoshi.audioplayer.playback.findHighlightRanges
import com.nanahoshi.audioplayer.playback.matchesSubtitleText
import com.nanahoshi.audioplayer.playback.saveCueEdit
import com.nanahoshi.audioplayer.playback.searchSubtitleCues
import com.nanahoshi.audioplayer.playback.withOffset
import com.nanahoshi.audioplayer.withIsolatedApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

private data class ParityCase(val query: String, val perTrack: Int = 5, val total: Int = 80)

@RunWith(AndroidJUnit4::class)
class SubtitleSearchParityAndroidTest {
    @Test fun localSubtitleSearchMatchesLinearReference() = runBlocking {
        withIsolatedApp(durable = true) { app ->
            val db = Room.databaseBuilder(app, AppDatabase::class.java, "parity.db").build()
            try {
                val source = SubtitleSource(app, db, BilibiliClient(CredentialStore(app)), AsmrClient())
                val identity = ContentIdentityResolver(app, db)
                val host = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
                val pending = mutableMapOf<SubtitleOffsetKey, Long>()
                val repo = SubtitleSearchRepository(
                    db, source, identity, (host as AudioPlayerApplication).graph.player,
                    HiddenWorkEntriesRepository(db, identity), pendingOffsets = { pending },
                )
                val dir = File(app.filesDir, "custom-subtitles").apply { mkdirs() }
                // Same addedAt for ids 2/3; ids are not in library order. The test always uses
                // observeAll().first() order below instead of assuming tie ordering.
                val corpus = listOf(
                    // id 1, addedAt 10 (last in library order)
                    listOf(
                        "shared 100%_ Ａb" to "shared 译文 甲",
                        "shared original Alpha" to "shared 译文 beta",
                        "shared 100%_ tail" to "shared 译文 乙",
                    ),
                    // id 2, addedAt 20
                    listOf(
                        "shared か\u3099 100%_ ＡＢＣ" to "shared 译文 大小写 abc",
                        "shared 100%_ only" to "shared 译文 丙",
                        "shared literal tail" to "shared 不存在",
                    ),
                    // id 3, addedAt 20
                    listOf(
                        "shared ｶﾞ 100%_ Ａb" to "shared 译文 丁",
                        "shared か\u3099 mixed" to "shared 译文 戊",
                        "shared 100%_ end" to "shared 译文 己",
                    ),
                    // id 4, addedAt 30 (first in library order)
                    listOf(
                        "shared 100%_ end" to "shared 译文 庚",
                        "shared case Alpha" to "shared 译文 辛",
                        "shared only" to "shared 译文 命中词",
                    ),
                )
                val addedAt = listOf(10L, 20L, 20L, 30L)
                val ids = mutableListOf<Long>()
                for ((index, cues) in corpus.withIndex()) {
                    val i = index + 1
                    val file = File(dir, "$i.lrc")
                    file.writeText(buildString {
                        cues.forEachIndexed { n, (original, translation) ->
                            val stamp = "[00:${(n * 5).toString().padStart(2, '0')}.00]"
                            appendLine("$stamp$original")
                            appendLine("$stamp$translation")
                        }
                    })
                    val audio = File(app.filesDir, "$i.wav").apply { writeBytes(byteArrayOf(1)) }
                    val id = db.tracks().insert(
                        TrackEntity(
                            0, TrackSource.LOCAL, "t$i", null, 40000, null,
                            audio.path, null, null, null, addedAt[index],
                        ),
                    )
                    db.trackSubtitles().upsert(
                        TrackSubtitleBindingEntity(
                            trackId = id, kind = TrackSubtitleKind.APP_FILE,
                            uri = file.path, updatedAt = 1L,
                        ),
                    )
                    ids += id
                }
                val tracks = db.tracks().observeAll().first()
                assertEquals(4, tracks.size)
                assertEquals(ids[3], tracks.first().id)
                assertEquals(ids[0], tracks.last().id)
                assertTrue(tracks.groupBy { it.addedAt }.values.any { it.size > 1 })

                val identities = identity.resolveTracks(tracks)
                suspend fun linear(query: String, perTrack: Int, total: Int): List<SubtitleLibraryHit> {
                    val hits = mutableListOf<SubtitleLibraryHit>()
                    for (track in tracks) {
                        if (hits.size >= total) break
                        val who = identities.getValue(track.id)
                        val loaded = requireNotNull(source.loadLocalProjection(track))
                        val offset = pending[requireNotNull(loaded.offsetKey)]
                        val view = if (offset == null) loaded else loaded.withOffset(offset)
                        val matches = searchSubtitleCues(view.cues, query)
                            .take(minOf(perTrack, total - hits.size))
                        for (match in matches) {
                            val cue = match.cue
                            val translated = !matchesSubtitleText(cue.text, query)
                            hits += SubtitleLibraryHit(
                                contentKey = who.contentKey,
                                workKey = who.workKey,
                                trackId = track.id,
                                trackTitle = track.title,
                                workTitle = null,
                                startMs = cue.startMs,
                                endMs = cue.endMs,
                                matchedText = if (translated) cue.translation.orEmpty() else cue.text,
                                secondaryText = if (translated) cue.text else cue.translation,
                                ordinal = view.displayOrdinals[match.cueIndex],
                                revision = view.baseDisplayRevision,
                                editScopeKey = view.editScopeKey,
                                matchedTranslation = translated,
                            )
                        }
                    }
                    return hits
                }

                suspend fun verify(case: ParityCase, index: Int): List<SubtitleLibraryHit> {
                    val profile = SubtitleSearchProfile()
                    val actual = withContext(profile) {
                        repo.search(case.query, maxPerTrack = case.perTrack, maxTotal = case.total)
                    }
                    assertTrue(!profile.fallback)
                    val expected = linear(case.query, case.perTrack, case.total)
                    // Hit objects contain text and content keys. Never dump them on failure.
                    assertEquals("case=$index", expected.size, actual.size)
                    actual.forEachIndexed { i, hit ->
                        assertTrue("case=$index hit=$i", expected[i] == hit)
                        assertTrue(findHighlightRanges(hit.matchedText, case.query).isNotEmpty())
                    }
                    return actual
                }

                val cases = listOf(
                    ParityCase("shared", 2, 5),
                    ParityCase("ガ"),
                    ParityCase("が"),
                    ParityCase("ab"),
                    ParityCase("%_"),
                    ParityCase("beta"),
                    ParityCase("命中词"),
                )
                val results = mutableMapOf<String, List<SubtitleLibraryHit>>()
                cases.forEachIndexed { index, case ->
                    results[case.query] = verify(case, index).also { assertTrue(it.isNotEmpty()) }
                }
                val all = results.values.flatten()
                assertTrue(all.any { it.matchedTranslation })
                assertTrue(all.any { !it.matchedTranslation })
                val truncated = results.getValue("shared")
                assertEquals(5, truncated.size)
                assertEquals(2, truncated.groupBy { it.trackId }.values.maxOf { it.size })

                fun hit(query: String, trackId: Long, ordinal: Int) =
                    results.getValue(query).single { it.trackId == trackId && it.ordinal == ordinal }
                assertEquals(listOf(13..14), findHighlightRanges(hit("ab", ids[0], 0).matchedText, "ab"))
                assertEquals(listOf(7..8), findHighlightRanges(hit("ガ", ids[2], 0).matchedText, "ガ"))
                assertEquals(listOf(7..8), findHighlightRanges(hit("が", ids[1], 0).matchedText, "が"))
                assertEquals(listOf(10..11), findHighlightRanges(hit("%_", ids[0], 2).matchedText, "%_"))

                val track = tracks.last()
                val loaded = requireNotNull(source.loadLocalProjection(track))
                pending[requireNotNull(loaded.offsetKey)] = -6000L
                val shifted = verify(ParityCase("shared"), 7).filter { it.trackId == track.id }
                assertEquals(listOf(1, 2), shifted.map { it.ordinal })
                assertEquals(listOf(0L, 4000L), shifted.map { it.startMs })

                // Saving an edit validates an actual queue occurrence, not the projection's synthetic row.
                db.queue().insert(
                    QueueItemEntity(trackId = track.id, position = 0, source = track.source.name, title = track.title),
                )
                val row = db.queue().snapshot().single()
                val edit = source.saveCueEdit(row, loaded, 1, "edited", "revised")
                assertTrue("edit failed: ${(edit as? CueEditResult.Failure)?.reason}", edit is CueEditResult.Success)
                assertTrue(verify(ParityCase("beta"), 8).isEmpty())
                val edited = verify(ParityCase("revised"), 9).single()
                assertTrue(edited.matchedTranslation)
                assertEquals(1, edited.ordinal)
                assertEquals(0L, edited.startMs)
                assertTrue(!repo.jumpToHit(shifted.first()))
            } finally {
                db.close()
            }
        }
    }
}
