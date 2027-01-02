package com.nanahoshi.audioplayer.data

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

private const val RULES_RESOURCE = "/kotone/model-rules-v2.json"
internal const val RULES_URL =
    "https://raw.githubusercontent.com/nanahoshi114/Kotone/main/Android/app/src/main/resources$RULES_RESOURCE"
internal const val RULES_PREF = "model_rules_v2"
private const val RULES_MAX_BYTES = 131_072

@Serializable
enum class ThinkingMode { AUTO, NONE, SWITCH, ALWAYS }

/** Only knobs implemented by this client. No headers, custom JSON, prompts or endpoints. */
@Serializable
data class ModelControls(
    val thinking: ThinkingMode = ThinkingMode.AUTO,
    val efforts: List<String> = emptyList(),
    val jsonSchema: Boolean = false,
    val jsonObject: Boolean = false,
    val zeroTemperature: Boolean = false,
    val defaultThinking: Boolean? = null,
    val defaultEffort: String? = null,
    val thinkingProtocol: ThinkingProtocol = ThinkingProtocol.STANDARD,
)

@Serializable
internal data class ModelRule(
    val service: ModelService,
    val ids: List<String>,
    val language: Boolean = false,
    val audio: AudioProtocol? = null,
    val controls: ModelControls = ModelControls(),
    val disabled: Boolean = false,
    val contextAsr: Boolean = false,
    val timestampMode: TimestampMode = TimestampMode.SENTENCE,
    val chunkLimits: ChunkPolicy? = null,
    val maxFileBytes: Long? = null,
    val geminiLimits: GeminiLimits? = null,
    val minOutputTokens: Int? = null,
    val minWhisperTokens: Int? = null,
    val minReasoningTokens: Int? = null,
)

@Serializable
internal data class ModelRecommendations(
    val whisper: List<String> = emptyList(),
    val translation: List<String> = emptyList(),
)

@Serializable
internal data class RuleFile(
    val schema: Int,
    val version: Long,
    val models: List<ModelRule>,
    val defaults: Map<ModelService, PlatformDefaults>,
    val audioDefaults: AudioDefaults,
    val legacy: LegacyModels,
    val recommendations: Map<ModelService, ModelRecommendations> = emptyMap(),
)

private val idSegment = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}")
internal val knownEfforts = setOf("minimal", "low", "medium", "high", "xhigh", "max")

internal fun validCatalogId(service: ModelService, id: String): Boolean {
    if (id.length !in 1..160) return false
    val parts = id.split('/')
    return parts.size <= (if (service.nativeQwen) 2 else 1) && parts.all(idSegment::matches)
}

private val ModelService.ruleService get() = if (nativeQwen) ModelService.QWEN else this

internal class RuleBook private constructor(
    val source: String,
    val version: Long,
    private val entries: Map<Pair<ModelService, String>, ModelRule>,
    private val recommendations: Map<ModelService, ModelRecommendations>,
    private val policies: Map<ModelService, PlatformDefaults>,
    val audioDefaults: AudioDefaults,
    val legacy: LegacyModels,
) {
    operator fun get(service: ModelService, id: String): ModelRule? =
        entries[service.ruleService to id]

    fun defaults(service: ModelService) = policies.getValue(service.ruleService)

    val geminiThinking get() = requireNotNull(defaults(ModelService.GOOGLE).geminiThinking)

    fun whisperDefault(service: ModelService) = requireNotNull(defaults(service).whisper)

    fun fileLimit(id: String) = this[ModelService.QWEN, id]?.maxFileBytes ?: audioDefaults.fileMaxBytes

    fun geminiLimits(id: String) = this[ModelService.GOOGLE, id]?.geminiLimits ?: audioDefaults.gemini

    fun recommendedIds(service: ModelService, whisper: Boolean): List<String> {
        val ids = recommendations[service.ruleService] ?: return emptyList()
        return if (whisper) ids.whisper else ids.translation
    }

    companion object {
        val bundled by lazy {
            val text = requireNotNull(RuleBook::class.java.getResourceAsStream(RULES_RESOURCE))
                .bufferedReader().use { it.readText() }
            parse(text)
        }

        fun parse(text: String): RuleBook {
            require(text.length <= RULES_MAX_BYTES && text.toByteArray().size <= RULES_MAX_BYTES)
            val file = Json.decodeFromString<RuleFile>(text)
            require(file.schema == 2 && file.version in 1..Int.MAX_VALUE.toLong() && file.models.size in 1..512)
            val entries = mutableMapOf<Pair<ModelService, String>, ModelRule>()
            for (rule in file.models) {
                val service = rule.service
                require(service in setOf(ModelService.GOOGLE, ModelService.QWEN, ModelService.DEEPSEEK))
                require(rule.ids.size in 1..128)
                require(if (rule.disabled) !rule.language && rule.audio == null else rule.language || rule.audio != null)
                when (rule.audio) {
                    AudioProtocol.GEMINI -> require(service == ModelService.GOOGLE)
                    AudioProtocol.FILE, AudioProtocol.SHORT -> require(service == ModelService.QWEN && !rule.language)
                    AudioProtocol.OMNI -> require(service == ModelService.QWEN)
                    null -> Unit
                }
                rule.validatePolicy()
                val c = rule.controls
                require(!c.jsonSchema || (rule.language && service == ModelService.QWEN))
                require(!c.jsonObject || (rule.audio == AudioProtocol.OMNI && service == ModelService.QWEN))
                require(c.efforts.distinct() == c.efforts && c.efforts.all { it in knownEfforts })
                require(c.efforts.isEmpty() || c.thinking in setOf(ThinkingMode.SWITCH, ThinkingMode.ALWAYS))
                if (service == ModelService.GOOGLE) {
                    require(c.thinking != ThinkingMode.ALWAYS && !c.zeroTemperature && "max" !in c.efforts)
                }
                for (id in rule.ids) {
                    require(validCatalogId(service, id))
                    require(entries.put(service to id, rule) == null)
                }
            }
            require(entries.size <= 2048)
            for ((service, ids) in file.recommendations) {
                require(service == service.ruleService)
                require(ids.whisper.distinct() == ids.whisper && ids.translation.distinct() == ids.translation)
                require(ids.whisper.all { entries[service to it]?.audio != null })
                require(ids.translation.all { entries[service to it]?.language == true })
            }
            file.validateDefaults(entries)
            return RuleBook(text, file.version, entries, file.recommendations, file.defaults, file.audioDefaults, file.legacy)
        }

        // A remote update is a whole release. Missing bundled ids indicate a partial document.
        fun update(text: String): RuleBook {
            val book = parse(text)
            require(book.legacy == bundled.legacy)
            require(book.entries.keys.containsAll(bundled.entries.keys))
            for ((id, prior) in bundled.entries) {
                val next = book.entries.getValue(id)
                if (prior.audio != null && !next.disabled) require(next.audio == prior.audio)
            }
            return book
        }
    }
}

private val ruleClient by lazy {
    diagnosticClient().newBuilder().callTimeout(5, TimeUnit.SECONDS).build()
}

// Deliberately no provider, account, credentials, or arbitrary URL argument.
internal suspend fun downloadRuleBook(client: OkHttpClient = ruleClient): RuleBook = withContext(Dispatchers.IO) {
    val request = Request.Builder().url(RULES_URL).get().build()
    val text = client.newCall(request).awaitDiagnostic { response ->
        if (response.code != 200 || (response.body?.contentLength() ?: -1L) > RULES_MAX_BYTES) throw IOException()
        val bytes = response.peekBody(RULES_MAX_BYTES + 1L).bytes()
        if (bytes.size > RULES_MAX_BYTES) throw IOException()
        bytes.decodeToString(throwOnInvalidSequence = true)
    }
    RuleBook.update(text)
}

internal class ModelRules(
    private val read: () -> String? = { null },
    private val write: (String) -> Unit = {},
    private val download: (suspend () -> RuleBook)? = null,
) {
    private var cachedSource: String? = null
    private var cachedBook: RuleBook? = null

    @Synchronized
    fun current(): RuleBook {
        val raw = read()
        if (raw == cachedSource) return cachedBook ?: RuleBook.bundled
        cachedSource = raw
        cachedBook = raw?.let { runCatching { RuleBook.update(it) }.getOrNull() }
            ?.takeIf { it.version > RuleBook.bundled.version }
        return cachedBook ?: RuleBook.bundled
    }

    suspend fun check(): RuleBook? = try {
        if (download == null) current() else download.invoke()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null // A rules outage must not prevent a first fetch, or discard a directory.
    }

    // Commit only after the complete provider fetch and the settings draft ownership check.
    fun install(candidate: RuleBook?): Boolean = synchronized(installLock) {
        val active = current()
        if (candidate == null || candidate.version < active.version) return false
        if (candidate.version == active.version) return true
        write(candidate.source)
        synchronized(this) {
            cachedSource = candidate.source
            cachedBook = candidate
        }
        true
    }

    companion object { private val installLock = Any() }
}
