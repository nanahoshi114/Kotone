package com.nanahoshi.audioplayer.data

import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.playback.SubtitleCue
import java.io.File
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Hard upper bound includes both the VAD search window and merging a short tail. */
@Serializable
internal data class QwenChunkLimits(
    val maxMs: Long,
    val targetMs: Long,
    val windowMs: Long = 12_000,
    val tailMs: Long = 12_000,
    val maxRequestBytes: Long = QWEN_REQUEST_CEILING,
) {
    init {
        require(maxMs in 1..300_000 && targetMs in 1..maxMs && maxRequestBytes in 1..QWEN_REQUEST_CEILING)
        require(windowMs in 1..maxMs && tailMs in 0..maxMs)
        val worst = targetMs + windowMs + tailMs
        require(targetMs > 3 * windowMs + tailMs)
        require(fitsQwenRequest(worst, 44 + worst * 32, 128_000, maxMs, maxRequestBytes))
    }

    companion object {
        fun forModel(
            model: String, bilingual: Boolean, protocol: AudioProtocol? = qwenProtocol(model),
            rules: RuleBook = RuleBook.bundled,
        ): QwenChunkLimits {
            val fallback = when (protocol) {
                AudioProtocol.SHORT -> rules.audioDefaults.short
                AudioProtocol.OMNI -> rules.audioDefaults.omni
                else -> error("Not a chunked model")
            }
            val profile = rules[ModelService.QWEN, model]?.takeIf { it.audio == protocol }
            return (profile?.chunkLimits ?: fallback).limits(bilingual)
        }
    }
}

@Serializable
internal data class QwenRunIdentity(
    val fingerprint: String,
    val endpoint: String,
    val bilingual: Boolean,
    val limits: QwenChunkLimits,
    val version: Int,
    val thinking: QwenOmniThinking = QwenOmniThinking.legacy(qwenRoute(endpoint)?.model),
    val timestampMode: TimestampMode = if (qwenRoute(endpoint)?.model == RuleBook.bundled.legacy.fixedWords)
        TimestampMode.FIXED_WORDS else TimestampMode.SENTENCE,
) {
    // A profile without a supported switch sends no fields, as did pre-control requests.
    // Normalize only for comparison: never inject parameters denied by the directory.
    fun effective(): QwenRunIdentity {
        if (thinking.enabled != null || thinking.effort != null) return this
        val defaults = QwenOmniThinking.legacy(qwenRoute(endpoint)?.model)
        return if (defaults == thinking) this else copy(thinking = defaults)
    }
}

internal fun WhisperCenter.qwenRunIdentity(
    route: QwenRoute, fingerprint: String, skipTranslate: Boolean?,
): QwenRunIdentity {
    val bilingual = skipTranslate != true && credentials.directBilingual(WHISPER_MODEL_QWEN, route.endpoint)
    val rules = credentials.catalog.rules.current()
    val limits = QwenChunkLimits.forModel(route.model, bilingual, route.protocol, rules)
    return QwenRunIdentity(fingerprint, route.endpoint, bilingual, limits, version = 1,
        thinking = credentials.qwenOmniThinking(route),
        timestampMode = rules[ModelService.QWEN, route.model]?.timestampMode ?: TimestampMode.SENTENCE,
    )
}

@Serializable
internal data class CompletedQwenChunk(
    val start: Long,
    val end: Long,
    val audioDigest: String,
    val cues: List<GeminiCueItem>,
)

@Serializable
internal data class QwenCheckpoint(
    val identity: QwenRunIdentity,
    val background: String?,
    val completed: List<CompletedQwenChunk> = emptyList(),
)

internal class QwenCheckpoints(private val root: File) {
    private fun file(id: Long) = File(root, "$id.progress")
    fun exists(id: Long) = file(id).exists()

    fun read(id: Long, expected: QwenRunIdentity): QwenCheckpoint? =
        checked(id) { it.effective() == expected.effective() }

    // Room uses an empty fingerprint to mark a pending download. Only this preflight
    // may defer the digest comparison; actual attachment and session open are strict.
    fun verifyBeforeDownload(id: Long, expected: QwenRunIdentity) {
        checked(id) { saved ->
            saved.fingerprint.isNotBlank() &&
                saved.effective() == expected.effective().copy(fingerprint = expected.fingerprint.ifEmpty { saved.fingerprint })
        }
    }

    private fun checked(id: Long, matches: (QwenRunIdentity) -> Boolean): QwenCheckpoint? {
        val source = file(id)
        if (!source.exists()) return null
        return try {
            val raw = source.readText()
            val json = raw.substringAfter('\n')
            require(sha256Hex(json) == raw.substringBefore('\n'))
            Json.decodeFromString<QwenCheckpoint>(json).also { require(matches(it.identity)) }
        } catch (_: Exception) {
            qwenFail(R.string.qwen_resume_mismatch)
        }
    }

    fun save(id: Long, state: QwenCheckpoint) {
        val stage = File(root, "$id.tmp")
        try {
            if (!root.isDirectory && !root.mkdirs()) throw IOException()
            val json = Json.encodeToString(state)
            stage.outputStream().use {
                it.write((sha256Hex(json) + "\n" + json).toByteArray())
                it.fd.sync()
            }
            if (!stage.renameTo(file(id))) throw IOException()
        } catch (_: IOException) {
            qwenFail(R.string.qwen_resume_storage)
        } finally {
            stage.delete()
        }
    }

    fun remove(id: Long) {
        file(id).delete()
        File(root, "$id.tmp").delete()
    }

    // Called during recovery, also covers a crash immediately after publication or row deletion.
    suspend fun sweep(keep: suspend (Long) -> Boolean) {
        for (entry in root.listFiles().orEmpty()) {
            val id = entry.nameWithoutExtension.toLongOrNull() ?: continue
            if (entry.extension in setOf("tmp", "progress") && !keep(id)) entry.delete()
        }
    }
}

/** A session belongs to one row only. Recreate segments locally to verify boundaries and bytes,
 * but never call the remote provider for an already committed segment. */
internal class QwenChunkSession private constructor(
    private val store: QwenCheckpoints,
    private val jobId: Long,
    private var state: QwenCheckpoint,
) {
    private var index = 0

    companion object {
        suspend fun open(
            store: QwenCheckpoints,
            jobId: Long,
            identity: QwenRunIdentity,
            background: suspend () -> String?,
        ): QwenChunkSession {
            val state = store.read(jobId, identity) ?: QwenCheckpoint(identity, safeWorkBackground(background())).also {
                store.save(jobId, it)
            }
            return QwenChunkSession(store, jobId, state)
        }
    }

    suspend fun accept(
        chunk: GeminiAudioChunk,
        recognize: suspend (String?, List<GeminiCueItem>) -> List<GeminiCueItem>,
    ) {
        currentCoroutineContext().ensureActive()
        val prior = state.completed.getOrNull(index - 1)
        val duration = chunk.endMs - chunk.startMs
        if (chunk.index != index || duration !in 1..state.identity.limits.maxMs ||
            (prior == null && chunk.startMs != 0L) ||
            (prior != null && (chunk.startMs <= prior.start || chunk.startMs > prior.end || chunk.endMs <= prior.end))
        ) qwenReject(QwenReason.CHUNK_BOUNDARY, R.string.qwen_resume_mismatch)
        val digest = sha256Hex(chunk.file)
        val saved = state.completed.getOrNull(index)
        if (saved != null && (saved.start != chunk.startMs || saved.end != chunk.endMs || saved.audioDigest != digest)) {
            qwenReject(QwenReason.CHUNK_MISMATCH, R.string.qwen_resume_mismatch)
        }
        val cues = saved?.cues ?: if (chunk.digitalSilence) emptyList()
            else recognize(state.background, prior?.cues.orEmpty().takeLast(5))
        for ((i, cue) in cues.withIndex()) {
            val reason = when {
                cue.startMs < 0 -> CueProblem.NEGATIVE_START
                cue.endMs <= cue.startMs -> CueProblem.EMPTY_INTERVAL
                cue.endMs > duration -> CueProblem.END_AFTER_CHUNK
                cue.text.isBlank() -> CueProblem.MISSING_TEXT
                cue.hasPrivateReference() -> CueProblem.PRIVATE_REFERENCE
                i > 0 && cues[i - 1].startMs > cue.startMs -> CueProblem.START_OUT_OF_ORDER
                else -> null
            }
            if (reason != null) rejectCue(CueIssue(reason, i + 1, cue.startMs, cue.endMs, cues.getOrNull(i - 1)?.startMs))
        }
        if (state.identity.bilingual) {
            val missing = cues.indexOfFirst { it.translation.isNullOrBlank() }
            if (missing >= 0) rejectCue(CueIssue(CueProblem.MISSING_TRANSLATION, missing + 1))
        }
        if (saved == null) {
            val next = CompletedQwenChunk(chunk.startMs, chunk.endMs, digest, cues)
            val updated = state.copy(completed = state.completed + next)
            store.save(jobId, updated)
            state = updated
        }
        index++
    }

    fun finish(): GeminiTranscriptResult {
        if (index == 0 || index != state.completed.size) qwenReject(QwenReason.CHUNK_COUNT, R.string.qwen_resume_mismatch)
        var merged = emptyList<GeminiCueItem>()
        state.completed.forEachIndexed { i, chunk ->
            val prior = state.completed.getOrNull(i - 1)
            val absolute = chunk.cues.map {
                it.copy(startMs = it.startMs + chunk.start, endMs = it.endMs + chunk.start)
            }
            merged = if (prior == null) absolute else mergeGeminiChunkCues(
                merged, absolute, prior.start, prior.end, chunk.start, chunk.end,
            )
        }
        return GeminiTranscriptResult(
            merged.map { WhisperCue(it.startMs, it.endMs, it.text) },
            if (state.identity.bilingual) merged.map { SubtitleCue(it.startMs, it.endMs, it.text, it.translation) } else null,
        )
    }
}
