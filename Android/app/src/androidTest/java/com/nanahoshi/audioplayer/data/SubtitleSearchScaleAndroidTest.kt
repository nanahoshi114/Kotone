package com.nanahoshi.audioplayer.data

import android.os.Debug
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
import com.nanahoshi.audioplayer.playback.SubtitleOffsetKey
import com.nanahoshi.audioplayer.playback.SubtitleSource
import com.nanahoshi.audioplayer.playback.searchSubtitleCues
import com.nanahoshi.audioplayer.withIsolatedApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.system.measureNanoTime

private data class ScaleSample(
    val totalNs: Long,
    val hits: Int,
    val profile: SubtitleSearchProfile,
)

@RunWith(AndroidJUnit4::class)
class SubtitleSearchScaleAndroidTest {
    // Default CI is a small correctness test. Large runs are strictly opt-in.
    @Test fun localProjectionParityAndScale() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val large = args.getString("kotoneScale") == "true"
        val eviction = args.getString("kotoneEviction") == "true"
        val study = args.getString("kotoneStudy") == "true"
        require(!study || large) { "kotoneStudy requires kotoneScale=true" }
        require(!large || !eviction)
        val sizes = when {
            eviction -> listOf(500)
            large -> listOf(100, 500, 1000, 5000)
            else -> listOf(8)
        }
        for (size in sizes) {
            withIsolatedApp(durable = !eviction) { app ->
                if (large || eviction) check(app.cacheDir.usableSpace >= 1024L * 1024 * 1024) {
                    "Scale runs require at least 1 GiB free on the isolated test device"
                }
                val name = "scale.db"
                val db = Room.databaseBuilder(app, AppDatabase::class.java, name).build()
                try {
                    val identity = ContentIdentityResolver(app, db)
                    val source = SubtitleSource(app, db, BilibiliClient(CredentialStore(app)), AsmrClient())
                    val host = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
                    val pending = mutableMapOf<SubtitleOffsetKey, Long>()
                    val repo = SubtitleSearchRepository(
                        db, source, identity, (host as AudioPlayerApplication).graph.player,
                        HiddenWorkEntriesRepository(db, identity), pendingOffsets = { pending },
                    )
                    val dir = File(app.filesDir, "custom-subtitles").apply { mkdirs() }
                    fun file(i: Int) = File(dir, "$i.lrc")
                    for (i in 1..size) file(i).writeText(buildString {
                        repeat(40) { n ->
                            val time = "[00:${n.toString().padStart(2, '0')}.00]"
                            appendLine("${time}Kotone ｶﾞ 音声テスト 100%_ $i-$n")
                            appendLine("${time}字幕检索测试 中文 第$i 轨")
                        }
                    })
                    db.withTransaction {
                        for (i in 1..size) {
                            val audio = File(app.filesDir, "$i.wav").apply { writeBytes(byteArrayOf(1)) }
                            val id = db.tracks().insert(
                                TrackEntity(0, TrackSource.LOCAL, "track$i", null, 40000, null,
                                    audio.path, null, null, null, i.toLong()),
                            )
                            db.trackSubtitles().upsert(
                                TrackSubtitleBindingEntity(
                                    trackId = id, kind = TrackSubtitleKind.APP_FILE,
                                    uri = file(i).path, updatedAt = 1L,
                                ),
                            )
                        }
                    }
                    val queries = listOf("ガ", "kotone", "中文", "%_", "missing", "１-３９", "音声", "テスト", "100%", "第1 ")
                    val denseQuery = "ガ"
                    val tailQuery = "第1 轨"
                    val missQuery = "missing"
                    fun bytes(): Long {
                        db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use {
                            check(it.moveToFirst() && it.getInt(0) == 0) { "Checkpoint busy" }
                        }
                        return app.getDatabasePath(name).length()
                    }
                    fun walBytes(): Long = File(app.getDatabasePath(name).path + "-wal").length()
                    val before = bytes()
                    val walBefore = walBytes()
                    val buildProfile = SubtitleSearchProfile()
                    val buildNs = measureNanoTime {
                        assertTrue(withContext(buildProfile) { repo.search(missQuery) }.isEmpty())
                    }
                    assertTrue(!buildProfile.fallback)
                    val walDelta = walBytes() - walBefore
                    val delta = bytes() - before
                    val buildCues = db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM subtitle_search_cues").use {
                        it.moveToFirst()
                        it.getInt(0)
                    }
                    val tracks = db.tracks().observeAll().first()
                    val referenceQueries = if (study) queries + tailQuery else queries
                    val expected = referenceQueries.associateWith { mutableListOf<Pair<Long, Long>>() }
                    var corpusCues = 0
                    for (track in tracks) {
                        val cues = source.loadLocalCuesForSearch(track)
                        corpusCues += cues.size
                        for ((query, rows) in expected) {
                            rows += searchSubtitleCues(cues, query).take(minOf(5, 80 - rows.size))
                                .map { track.id to it.cue.startMs }
                        }
                    }
                    assertEquals(size * 40, corpusCues)
                    assertEquals(corpusCues, buildCues)
                    assertTrue(expected.getValue("ガ").isNotEmpty())
                    if (eviction) {
                        // Recreate the old cache-backed fixture layout. Only withdraw these synthetic
                        // subtitles, not Room or the audio. This does not simulate the OS trim decision.
                        val reference = expected.getValue("ガ")
                        assertEquals(80, reference.size)
                        suspend fun rows(): List<Pair<Long, Long>> {
                            val profile = SubtitleSearchProfile()
                            val hits = withContext(profile) { repo.search("ガ") }
                            assertTrue(!profile.fallback)
                            return hits.map { it.trackId to it.startMs }
                        }
                        assertEquals(reference, rows())
                        val hidden = File(app.filesDir, "withdrawn")
                        check(dir.renameTo(hidden))
                        try {
                            assertTrue(rows().isEmpty())
                            assertEquals(size, db.subtitleSearch().indexedTrackIds().size)
                            assertTrue(db.subtitleSearch().allTracks().all { it.cueCount == 0 })
                        } finally {
                            check(hidden.renameTo(dir))
                        }
                        assertEquals(reference, rows())
                        Log.i("KotoneScale", "eviction tracks=$size hits=80/0/80 fallback=false")
                        return@withIsolatedApp
                    }
                    val lastTrack = tracks.last()
                    if (study) {
                        assertEquals("track1", lastTrack.title)
                        val tailExpected = expected.getValue(tailQuery)
                        assertEquals(5, tailExpected.size)
                        assertTrue(tailExpected.all { it.first == lastTrack.id })
                        assertEquals(80, expected.getValue(denseQuery).size)
                        assertTrue(expected.getValue(missQuery).isEmpty())
                    }
                    fun peakKb() = File("/proc/self/status").useLines { lines ->
                        lines.firstOrNull { it.startsWith("VmHWM:") }?.filter(Char::isDigit)?.toLongOrNull()
                    }
                    val timings = mutableListOf<Long>()
                    val profiles = mutableListOf<SubtitleSearchProfile>()
                    suspend fun runGroup(group: String, rotation: List<String>) {
                        val samples = mutableListOf<ScaleSample>()
                        repeat(if (large) 110 else 10) { n ->
                            val q = rotation[n % rotation.size]
                            val profile = SubtitleSearchProfile()
                            val start = System.nanoTime()
                            profile.lap() // Exclude profile allocation from dispatch and catalog.
                            val hits = withContext(profile) { repo.search(q) }
                            val elapsed = System.nanoTime() - start
                            check(!profile.fallback) {
                                "Unexpected linear fallback: tracks=$size group=$group iteration=$n"
                            }
                            val actual = hits.map { it.trackId to it.startMs }
                            val reference = expected.getValue(q)
                            if (actual != reference) {
                                check(dir.listFiles()?.size == size) { "Scale fixtures were removed during search" }
                            }
                            assertEquals("tracks=$size group=$group iteration=$n", reference, actual)
                            // All rows in this fixture are visible LOCAL tracks with valid identities.
                            assertEquals(profile.checkedTracks, profile.resolvedTracks)
                            if (study) {
                                when (group) {
                                    "dense" -> {
                                        assertEquals("tracks=$size group=dense iteration=$n", 80, hits.size)
                                        assertEquals("tracks=$size group=dense iteration=$n", 16, profile.checkedTracks)
                                    }
                                    "tail" -> {
                                        assertEquals("tracks=$size group=tail iteration=$n", 5, hits.size)
                                        assertEquals("tracks=$size group=tail iteration=$n", size, profile.checkedTracks)
                                        assertTrue(hits.all { it.trackId == lastTrack.id })
                                    }
                                    "miss" -> {
                                        assertEquals("tracks=$size group=miss iteration=$n", 0, hits.size)
                                        assertEquals("tracks=$size group=miss iteration=$n", size, profile.checkedTracks)
                                    }
                                    "mixed" -> assertTrue(profile.checkedTracks in 1..size)
                                }
                            }
                            if (large && n >= 10) {
                                if (group == "mixed") {
                                    timings += elapsed
                                    profiles += profile
                                }
                                if (study) samples += ScaleSample(elapsed, hits.size, profile)
                            }
                        }
                        // Emit only after timing the entire group; never log the search text.
                        samples.forEachIndexed { i, sample ->
                            val s = sample.profile
                            Log.i("KotoneScale", "kind=sample size=$size group=$group i=$i " +
                                "totalNs=${sample.totalNs} catalogNs=${s.catalogNs} " +
                                "scheduleNs=${s.scheduleNs} foldersNs=${s.foldersNs} tracksNs=${s.tracksNs} " +
                                "identityNs=${s.identityNs} visibilityNs=${s.visibilityNs} " +
                                "metadataNs=${s.metadataNs} validationNs=${s.validationNs} " +
                                "candidatesNs=${s.candidatesNs} assemblyNs=${s.assemblyNs} " +
                                "checkedTracks=${s.checkedTracks} resolvedTracks=${s.resolvedTracks} hits=${sample.hits}")
                        }
                    }
                    runGroup("mixed", queries)
                    if (study) {
                        runGroup("dense", listOf(denseQuery))
                        runGroup("tail", listOf(tailQuery))
                        runGroup("miss", listOf(missQuery))
                    }
                    val first = tracks.first()
                    val indexed = requireNotNull(db.subtitleSearch().track(first.id))
                    assertEquals(40, indexed.cueCount)
                    val key = requireNotNull(source.loadLocalProjection(first)?.offsetKey)
                    pending[key] = -1500L
                    val prefix = SubtitleSearchProfile()
                    val shifted = withContext(prefix) { repo.search("kotone", maxTotal = 5) }
                    assertEquals(1, prefix.checkedTracks)
                    assertEquals(1, prefix.resolvedTracks)
                    assertTrue(!prefix.fallback)
                    assertEquals(listOf(1, 2, 3, 4, 5), shifted.map { it.ordinal })
                    assertEquals(listOf(0L, 500L, 1500L, 2500L, 3500L), shifted.map { it.startMs })
                    assertEquals(indexed, db.subtitleSearch().track(first.id))
                    pending.clear()
                    db.subtitleSearch().deleteCues(first.id)
                    assertEquals(5, repo.search("kotone", maxTotal = 5).count { it.trackId == first.id })
                    assertEquals(40, db.subtitleSearch().cueCount(first.id))
                    file(1).writeText("[00:01]updated-only")
                    val sparse = SubtitleSearchProfile()
                    val updateNs = measureNanoTime {
                        assertEquals(1, withContext(sparse) { repo.search("updated-only") }.size)
                    }
                    assertEquals(size, sparse.checkedTracks)
                    assertEquals(size, sparse.resolvedTracks)
                    assertTrue(!sparse.fallback)
                    assertTrue(file(1).delete())
                    assertTrue(repo.search("updated-only").isEmpty())
                    if (large) {
                        db.withTransaction {
                            db.openHelper.writableDatabase.execSQL("DELETE FROM subtitle_search_cues")
                            db.openHelper.writableDatabase.execSQL("DELETE FROM subtitle_search_tracks")
                        }
                        val rebuildProfile = SubtitleSearchProfile()
                        val rebuildNs = measureNanoTime {
                            assertTrue(withContext(rebuildProfile) { repo.search(missQuery) }.isEmpty())
                        }
                        assertTrue(!rebuildProfile.fallback)
                        assertTrue(db.subtitleSearch().indexedTrackIds().size >= size - 1)
                        fun avg(value: (SubtitleSearchProfile) -> Long) = profiles.sumOf(value) / profiles.size
                        Log.i("KotoneScale", "phases tracks=$size samples=${profiles.size} " +
                            "catalogNs=${avg { it.catalogNs }} scheduleNs=${avg { it.scheduleNs }} " +
                            "foldersNs=${avg { it.foldersNs }} tracksNs=${avg { it.tracksNs }} " +
                            "identityNs=${avg { it.identityNs }} visibilityNs=${avg { it.visibilityNs }} " +
                            "metadataNs=${avg { it.metadataNs }} validationNs=${avg { it.validationNs }} " +
                            "candidatesNs=${avg { it.candidatesNs }} assemblyNs=${avg { it.assemblyNs }} " +
                            "checked=${avg { it.checkedTracks.toLong() }}")
                        timings.sort()
                        Log.i("KotoneScale", "tracks=$size dbDelta=$delta walDelta=$walDelta " +
                            "peakRssKb=${peakKb()} pssKb=${Debug.getPss()} " +
                            "buildNs=$buildNs updateNs=$updateNs rebuildNs=$rebuildNs " +
                            "p50Ns=${timings[49]} p95Ns=${timings[94]} " +
                            "cues=$corpusCues buildCues=$buildCues " +
                            "freeCacheBytes=${app.cacheDir.usableSpace} freeFilesBytes=${app.filesDir.usableSpace}")
                    }
                } finally {
                    db.close()
                }
            }
        }
    }
}
