package com.nanahoshi.audioplayer.data

import android.util.Log
import androidx.room.Room
import androidx.room.withTransaction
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.system.measureNanoTime

// Measurement only. No query, subtitle text, or path is logged.
@RunWith(AndroidJUnit4::class)
class SubtitleSearchSourceStudyAndroidTest {
    @Test fun sourceStudy() = runBlocking {
        val measure = InstrumentationRegistry.getArguments().getString("kotoneSourceStudy") == "true"
        val size = if (measure) 64 else 8
        for (shared in listOf(false, true)) withIsolatedApp(durable = true) { app ->
            check(app.filesDir.path.startsWith(app.root.path + File.separator))
            check(app.getDatabasePath(DB).path.startsWith(app.root.path + File.separator))
            val db = Room.databaseBuilder(app, AppDatabase::class.java, DB).build()
            try {
                val resolver = ContentIdentityResolver(app, db)
                val source = SubtitleSource(app, db, BilibiliClient(CredentialStore(app)), AsmrClient())
                val host = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
                val repo = SubtitleSearchRepository(
                    db, source, resolver, (host as AudioPlayerApplication).graph.player,
                    HiddenWorkEntriesRepository(db, resolver),
                )
                val dir = File(app.filesDir, "source-study").apply { check(mkdirs()) }
                val content = buildString {
                    repeat(40) { n ->
                        val time = "[00:${n.toString().padStart(2, '0')}.00]"
                        appendLine("${time}Kotone ｶﾞ 音声テスト 100%_")
                        appendLine("${time}字幕检索测试 中文")
                    }
                }
                val sharedFile = File(dir, "shared.lrc").apply { if (shared) writeText(content) }
                val ids = db.withTransaction {
                    (0 until size).map { i ->
                        val audio = File(dir, "a$i.wav").apply { writeBytes(byteArrayOf(1)) }
                        val subtitle = if (shared) sharedFile else File(dir, "s$i.lrc").apply { writeText(content) }
                        val id = db.tracks().insert(
                            TrackEntity(0, TrackSource.LOCAL, "t$i", null, 40_000, null,
                                audio.path, null, null, null, (i + 1).toLong()),
                        )
                        db.trackSubtitles().upsert(
                            TrackSubtitleBindingEntity(trackId = id, kind = TrackSubtitleKind.APP_FILE,
                                uri = subtitle.path, updatedAt = 1L),
                        )
                        id
                    }
                }
                val tracks = db.tracks().observeAll().first()
                val bindings = db.trackSubtitles().getForTracks(ids)
                val identities = resolver.resolveTracks(tracks)
                val folders = db.folders().all().associateBy { it.id }
                assertEquals(size, bindings.size)
                assertEquals(if (shared) 1 else size, bindings.mapNotNull { it.uri }.toSet().size)
                assertEquals(size, identities.values.map { it.contentKey }.toSet().size)

                val layout = if (shared) "shared" else "independent"
                val dao = db.subtitleSearch()
                // 0 cold; 1..10 warm-up; 11..110 hot; 111 update; 112 hot after repair.
                var seq = 0
                fun log(first: String, firstNs: Long, second: String, secondNs: Long) {
                    Log.i("KotoneScale", "layout=$layout i=${seq++} $first=$firstNs $second=$secondNs")
                }
                suspend fun search(query: String, p: SubtitleSearchProfile): Pair<Long, List<SubtitleLibraryHit>> {
                    var hits = emptyList<SubtitleLibraryHit>()
                    val ns = measureNanoTime { hits = withContext(p) { repo.search(query) } }
                    return ns to hits
                }
                val miss = "missing"
                val hit = "Kotone"
                val fresh = "updated-only"
                val updated = "[00:01]$fresh"
                val cold = SubtitleSearchProfile()
                val (coldNs, coldHits) = search(miss, cold)
                assertTrue(coldHits.isEmpty())
                assertEquals(size, cold.checkedTracks)
                assertFalse(cold.fallback)
                assertEquals(size, dao.allTracks().size)
                assertTrue(dao.allTracks().all { it.cueCount == 40 })
                if (measure) log("totalNs", coldNs, "validationNs", cold.validationNs)

                val hot = mutableListOf<Pair<Long, Long>>()
                repeat(if (measure) 110 else 0) {
                    val p = SubtitleSearchProfile()
                    val (ns, hits) = search(miss, p)
                    assertTrue(hits.isEmpty())
                    assertEquals(size, p.checkedTracks)
                    assertFalse(p.fallback)
                    hot += ns to p.validationNs
                }
                hot.forEach { (ns, validationNs) -> log("totalNs", ns, "validationNs", validationNs) }

                val cap = SubtitleSearchProfile()
                val (_, capped) = search(hit, cap)
                assertEquals(minOf(size * 5, 80), capped.size)
                assertTrue(capped.groupBy { it.trackId }.values.all { it.size == 5 })
                assertFalse(cap.fallback)

                val changed = tracks.first()
                val target = if (shared) sharedFile else File(requireNotNull(db.trackSubtitles().getForTrack(changed.id)?.uri))
                val before = dao.allTracks().associateBy { it.trackId }
                val writeNs = measureNanoTime { target.writeText(updated) }
                if (shared) {
                    val p = SubtitleSearchProfile()
                    val (ns, hits) = search(miss, p)
                    assertTrue(hits.isEmpty())
                    assertEquals(size, p.checkedTracks)
                    assertFalse(p.fallback)
                    if (measure) log("writeNs", writeNs, "queryNs", ns)
                } else {
                    val p = SubtitleSearchProfile()
                    val cache = SubtitleSearchCache(db, source) { emptyMap() }
                    var matches = emptyMap<Long, List<LocalMatch>>()
                    val singleNs = measureNanoTime {
                        matches = withContext(p) {
                            cache.matches(listOf(changed), folders, mapOf(changed.id to identities.getValue(changed.id)), miss, 5, 80)
                        }
                    }
                    assertTrue(matches.isEmpty())
                    assertEquals(1, p.checkedTracks)
                    assertFalse(p.fallback)
                    if (measure) log("writeNs", writeNs, "rebuildNs", singleNs)
                }
                val rebuilt = dao.allTracks().associateBy { it.trackId }
                assertEquals(size, rebuilt.size)
                for ((id, old) in before) {
                    val now = rebuilt.getValue(id)
                    if (shared || id == changed.id) {
                        assertNotEquals(old.localState, now.localState)
                        assertEquals(1, now.cueCount)
                    } else {
                        assertEquals(old.localState, now.localState)
                        assertEquals(40, now.cueCount)
                    }
                }
                val whole = SubtitleSearchProfile()
                val (wholeNs, hotMiss) = search(miss, whole)
                assertTrue(hotMiss.isEmpty())
                assertEquals(size, whole.checkedTracks)
                assertFalse(whole.fallback)
                assertTrue(rebuilt == dao.allTracks().associateBy { it.trackId })
                if (measure) log("totalNs", wholeNs, "validationNs", whole.validationNs)

                val freshProfile = SubtitleSearchProfile()
                val (_, freshHits) = search(fresh, freshProfile)
                assertEquals(if (shared) size else 1, freshHits.size)
                if (!shared) assertTrue(freshHits.all { it.trackId == changed.id })
                assertFalse(freshProfile.fallback)
                val oldProfile = SubtitleSearchProfile()
                val (_, oldHits) = search(hit, oldProfile)
                assertFalse(oldProfile.fallback)
                if (shared) assertTrue(oldHits.isEmpty()) else {
                    assertTrue(oldHits.none { it.trackId == changed.id })
                    assertEquals(minOf((size - 1) * 5, 80), oldHits.size)
                }
            } finally {
                db.close()
            }
        }
    }

    private companion object {
        const val DB = "source-study.db"
    }
}
