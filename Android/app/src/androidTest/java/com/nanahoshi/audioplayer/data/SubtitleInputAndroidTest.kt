package com.nanahoshi.audioplayer.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.asmr.AsmrClient
import com.nanahoshi.audioplayer.bilibili.BilibiliClient
import com.nanahoshi.audioplayer.data.db.QueuedTrack
import com.nanahoshi.audioplayer.dlsite.DlsiteClient
import com.nanahoshi.audioplayer.text.TextRef
import com.nanahoshi.audioplayer.text.UserFacingException
import com.nanahoshi.audioplayer.withIsolatedApp
import com.nanahoshi.audioplayer.youtube.YouTubeClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class SubtitleInputAndroidTest {
    private val row = QueuedTrack(1, 0, null, TrackSource.YOUTUBE, "sample", null, 0,
        null, null, null, null, null, null, null, "abcdefghijk", "audio")

    @Test fun pointWordRetainsSentencePunctuation() {
        val json = """{"text":"はい、そう。","sentences":[{"text":"はい、そう。","sentence_end":true,
            "begin_time":0,"end_time":900,"words":[{"text":"はい","begin_time":0,"end_time":400},
            {"text":"そう","begin_time":400,"end_time":400}]}]}"""
        val cues = parseQwenAsr(json.reader().buffered(), stream = false, duration = 1000)
        assertEquals(listOf(GeminiCueItem(0, 900, "はい、そう。")), cues)
    }

    @Test fun preflightAccountsForLivePartial() = runBlocking {
        withIsolatedApp { app ->
            val mib = 1024L * 1024
            val ready = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val store = TempMediaStore(app.cacheDir, { 150 * mib }, {}, {}) { _, file, _, _ ->
                RandomAccessFile(file, "rw").use {
                    it.setLength(100 * mib)
                    ready.complete(Unit)
                    finish.await()
                    it.setLength(130 * mib)
                }
            }
            withTimeout(15_000) {
                store.withLease(store.entryDir("yt:abcdefghijk")) {
                    val transfer = async { store.prepareTempAudio(row) }
                    try {
                        ready.await()
                        val available = store.availableBytes("yt:other")
                        assertEquals(50 * mib, available)
                        assertTrue(TempMediaCapacity(60 * mib, available).exceeded)
                        assertFalse(TempMediaCapacity(50 * mib, available).exceeded)
                    } finally {
                        finish.complete(Unit)
                        transfer.await()
                    }
                    assertEquals(20 * mib, store.availableBytes("yt:other"))
                }
                assertEquals(150 * mib, store.availableBytes("yt:other"))
            }
        }
    }

    @Test fun youtubeOversizeStopsAtFirstRangeWithSpecificReason() = runBlocking {
        withIsolatedApp { app ->
            val calls = AtomicInteger()
            val http = OkHttpClient.Builder().addInterceptor { chain ->
                calls.incrementAndGet()
                check(chain.request().header("Range") == "bytes=0-1048575")
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(206).message("Partial Content").header("Content-Range", "bytes 0-1048575/209715200")
                    .body(ByteArray(1024 * 1024).toResponseBody()).build()
            }.build()
            val youtube = YouTubeClient({ null }, { _, _, _ -> error("no script expected") }, http) { request ->
                if (request.method == "GET") """{"VISITOR_DATA":"test","STS":1}"""
                else """{"playabilityStatus":{"status":"OK"},"videoDetails":{"videoId":"abcdefghijk"},
                    "streamingData":{"adaptiveFormats":[{"mimeType":"audio/mp4; codecs=mp4a.40.2",
                    "bitrate":128000,"url":"https://example.googlevideo.com/videoplayback"}]}}"""
            }
            val credentials = CredentialStore(app)
            val store = TempMediaStore(app, CacheStore(app) { error("no image load") }, http,
                youtube, BilibiliClient(credentials), AsmrClient(), DlsiteClient(credentials))
            val error = runCatching { store.prepareTempAudio(row) }.exceptionOrNull() as? UserFacingException
            val specific = error?.userText == TextRef.Res(R.string.temp_media_over_limit)
            assertEquals(1 to true, calls.get() to specific)
            assertEquals(0L, store.usageBytes())
        }
    }
}
