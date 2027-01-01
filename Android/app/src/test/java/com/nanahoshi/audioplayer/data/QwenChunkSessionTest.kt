package com.nanahoshi.audioplayer.data

import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class QwenChunkSessionTest {
    @get:Rule val temp = TemporaryFolder()
    private val identity = QwenRunIdentity("source", QwenRoute(QWEN_BEIJING, QWEN_CONTEXT_ASR).endpoint,
        false, QwenChunkLimits.forModel(QWEN_CONTEXT_ASR, false), 1)
    private fun chunk(i: Int, silent: Boolean = false): GeminiAudioChunk {
        val file = File(temp.root, "$i.wav").apply { writeBytes(byteArrayOf(i.toByte())) }
        return GeminiAudioChunk(i, file, "audio/wav", i * 1000L, (i + 1) * 1000L, silent)
    }

    @Test fun fifteenthPartPublicationMatchesUninterruptedAndSkipsFirstElevenAfterRestart() = runBlocking {
        val folder = temp.newFolder()
        val calls = IntArray(15)
        var publications = 0
        suspend fun execute(id: Long): GeminiTranscriptResult {
            val session = QwenChunkSession.open(QwenCheckpoints(folder), id, identity) { "work" }
            for (i in 0..14) session.accept(chunk(i)) { work, tail ->
                assertEquals("work", work)
                if (i == 0) assertTrue(tail.isEmpty()) else assertEquals("line-$i", tail.single().text)
                if (id == 1L) {
                    calls[i]++
                    if (i == 11 && calls[i] == 1) throw IOException()
                }
                listOf(GeminiCueItem(10, 900, "line-${i + 1}"))
            }
            return session.finish().also { if (id == 1L) publications++ }
        }
        assertTrue(runCatching { execute(1L) }.exceptionOrNull() is IOException)
        assertEquals(0, publications)
        assertEquals(11, QwenCheckpoints(folder).read(1, identity)!!.completed.size)
        val resumed = execute(1L)
        assertEquals(execute(2L), resumed)
        assertEquals(14010L, resumed.cues.last().startMs)
        assertEquals(List(15) { if (it == 11) 2 else 1 }, calls.toList())
        assertEquals(1, publications)
        QwenCheckpoints(folder).remove(1)
        assertFalse(QwenCheckpoints(folder).exists(1))
        QwenCheckpoints(folder).sweep { false }
        assertTrue(folder.listFiles()!!.isEmpty())
        assertTrue(File(temp.root, "0.wav").exists())
    }

    @Test fun legacyOmniCheckpointsKeepServiceDefaultsAndChangingTheEffectiveEffortCannotMixChunks() = runBlocking {
        val store = QwenCheckpoints(temp.root)
        val model = "qwen3.8-omni-flash"
        val base = QwenRunIdentity("source", QwenRoute(QWEN_BEIJING, model).endpoint, false,
            QwenChunkLimits.forModel(model, false), 1)
        // The v1 JSON on disk had no thinking field. Decode it rather than writing it with today's serializer.
        val raw = """{"identity":{"fingerprint":"source","endpoint":"${base.endpoint}","bilingual":false,"limits":{"maxMs":300000,"targetMs":195000},"version":1},"background":null}"""
        File(temp.root, "1.progress").writeText(sha256Hex(raw) + "\n" + raw)
        assertEquals(QwenOmniThinking(true, "xhigh"), store.read(1, base)?.identity?.thinking)
        // A pre-update cached profile may still omit both fields. That is the same wire behavior as v1.
        val implicit = base.copy(thinking = QwenOmniThinking())
        assertNotNull(store.read(1, implicit))
        store.verifyBeforeDownload(1, implicit.copy(fingerprint = ""))
        store.save(3, QwenCheckpoint(implicit, null))
        assertNotNull(store.read(3, base))
        val low = base.copy(thinking = QwenOmniThinking(true, "low"))
        assertThrows(WhisperException::class.java) { store.read(1, low) }
        QwenChunkSession.open(store, 2, low) { null }.accept(chunk(0)) { _, _ ->
            listOf(GeminiCueItem(0, 100, "line"))
        }
        for (other in listOf(base, implicit, low.copy(thinking = QwenOmniThinking(false)))) {
            assertThrows(WhisperException::class.java) { store.read(2, other) }
            assertThrows(WhisperException::class.java) { store.verifyBeforeDownload(2, other.copy(fingerprint = "")) }
        }
        val resumed = QwenChunkSession.open(store, 2, low) { error("new session") }
        resumed.accept(chunk(0)) { _, _ -> error("replayed") }
        assertEquals("line", resumed.finish().cues.single().text)
    }

    @Test fun onlyDownloadPreflightMayDeferAMissingFingerprint() {
        val store = QwenCheckpoints(temp.root)
        val state = QwenCheckpoint(identity, "background")
        store.save(1, state)
        val waiting = identity.copy(fingerprint = "")
        store.verifyBeforeDownload(1, waiting)
        for (other in listOf(identity.copy(fingerprint = "wrong"), waiting.copy(bilingual = true),
            waiting.copy(endpoint = "another"), waiting.copy(version = 2),
            waiting.copy(limits = identity.limits.copy(targetMs = 120_000)))) {
            assertThrows(WhisperException::class.java) { store.verifyBeforeDownload(1, other) }
        }
        assertThrows(WhisperException::class.java) { store.read(1, waiting) }
        assertEquals(state, store.read(1, identity))
        File(temp.root, "1.progress").appendText("broken")
        assertThrows(WhisperException::class.java) { store.verifyBeforeDownload(1, waiting) }
    }

    @Test fun noNetworkOnCorruptOrIncompatibleRecords() = runBlocking {
        val store = QwenCheckpoints(temp.root)
        val session = QwenChunkSession.open(store, 1, identity) { "work" }
        session.accept(chunk(0)) { _, _ -> listOf(GeminiCueItem(20, 30, "a")) }
        for (changed in listOf(
            identity.copy(fingerprint = "other"), identity.copy(bilingual = true),
            identity.copy(endpoint = QwenRoute(QWEN_WHISPER_BASE, QWEN_CONTEXT_ASR).endpoint),
            identity.copy(endpoint = QwenRoute(QWEN_BEIJING, "qwen-audio-3.1-asr-flash").endpoint),
            identity.copy(version = 2), identity.copy(limits = identity.limits.copy(targetMs = 190_000)),
        )) {
            assertThrows(WhisperException::class.java) { store.read(1, changed) }
        }
        val restored = QwenChunkSession.open(store, 1, identity) { error("no new work data") }
        val changed = chunk(0).also { it.file.writeText("changed") }
        val failure = runCatching { restored.accept(changed) { _, _ -> error("no requests") } }
        assertTrue(failure.exceptionOrNull() is WhisperException)
        File(temp.root, "1.progress").appendText("damage")
        assertThrows(WhisperException::class.java) { store.read(1, identity) }
        Unit
    }

    @Test fun cannotAdvanceOnMissingTranslationOrWriteFailure() = runBlocking {
        val store = QwenCheckpoints(temp.root)
        val config = identity.copy(endpoint = QwenRoute(QWEN_BEIJING, "qwen3.8-omni-flash").endpoint, bilingual = true)
        val session = QwenChunkSession.open(store, 3, config) { null }
        assertTrue(runCatching {
            session.accept(chunk(0)) { _, _ -> listOf(GeminiCueItem(20, 30, "a")) }
        }.exceptionOrNull() is WhisperException)
        assertEquals(0, store.read(3, config)!!.completed.size)
        assertTrue(runCatching {
            session.accept(chunk(0)) { _, _ ->
                File(temp.root, "3.tmp").mkdir()
                listOf(GeminiCueItem(20, 30, "a", "b"))
            }
        }.exceptionOrNull() is WhisperException)
        assertEquals(0, store.read(3, config)!!.completed.size)
    }

    @Test fun silenceClearsImmediateTailAndJobsNeverShareContext() = runBlocking {
        val store = QwenCheckpoints(temp.root)
        val session = QwenChunkSession.open(store, 1, identity) { "work" }
        session.accept(chunk(0)) { _, _ -> listOf(GeminiCueItem(20, 30, "line")) }
        session.accept(chunk(1, true)) { _, _ -> error("must not upload") }
        val restored = QwenChunkSession.open(store, 1, identity) { error("retained") }
        for (i in 0..1) restored.accept(chunk(i, i == 1)) { _, _ -> error("not replayed") }
        restored.accept(chunk(2)) { work, previous ->
            assertEquals("work", work)
            assertTrue(previous.isEmpty())
            emptyList()
        }
        assertEquals(1, restored.finish().cues.size)
        val second = QwenChunkSession.open(store, 2, identity) { null }
        second.accept(chunk(0)) { work, previous ->
            assertNull(work)
            assertTrue(previous.isEmpty())
            emptyList()
        }
        assertTrue(second.finish().cues.isEmpty())
    }
}
