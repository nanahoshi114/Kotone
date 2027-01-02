package com.nanahoshi.audioplayer.data

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

internal const val QWEN_BEIJING = "https://cn-beijing.maas.qianwenaiapi.com"
internal val QWEN_CONTEXT_ASR get() = RuleBook.bundled.legacy.context

internal enum class AudioProtocol { GEMINI, FILE, SHORT, OMNI }

// Only used to decode old, untagged route identities. New IDs carry a protocol tag.
internal fun qwenProtocol(id: String?): AudioProtocol? = RuleBook.bundled.legacy.protocol(id)

internal enum class ModelService(val origin: String) {
    GOOGLE(GEMINI_API_BASE),
    DEEPSEEK(TranslatePlatform.DEEPSEEK.baseUrl),
    QWEN(TranslatePlatform.QWEN.baseUrl.removeSuffix("/compatible-mode/v1")),
    BEIJING(QWEN_BEIJING),
    DASHSCOPE(QWEN_WHISPER_BASE);

    val nativeQwen get() = this != GOOGLE && this != DEEPSEEK

    fun scope(token: String) = sha256Hex("$name|$origin|${token.trim()}")

    companion object {
        fun translation(platform: TranslatePlatform) = when (platform) {
            TranslatePlatform.GOOGLE_AI_STUDIO -> GOOGLE
            TranslatePlatform.DEEPSEEK -> DEEPSEEK
            TranslatePlatform.QWEN -> QWEN
        }

        fun whisper(engine: String, base: String?) = when (engine) {
            WHISPER_MODEL_GEMINI -> GOOGLE
            WHISPER_MODEL_QWEN -> if (normalizeWhisperBase(base) == QWEN_BEIJING) BEIJING else DASHSCOPE
            else -> null
        }
    }
}

@Serializable
internal data class CatalogModel(
    val id: String,
    val audio: AudioProtocol?,
    val language: Boolean,
    val outputLimit: Int? = null,
    val efforts: List<String>? = null,
    val thinking: Boolean = true,
    val controls: ModelControls? = null,
)

@Serializable
internal data class ModelDirectory(
    val models: List<CatalogModel>,
    val service: ModelService? = null,
    val evidence: List<ModelFacts>? = null,
) {
    fun resolved(rules: RuleBook): ModelDirectory {
        if (service == null) return this
        if (evidence == null) {
            // A legacy row proves only the uses it already had. Apply current vetoes
            // without inventing capabilities or rewriting the old account cache.
            val policy = rules.defaults(service)
            return copy(models = models.mapNotNull { row ->
                val rule = rules[service, row.id]
                if (rule?.disabled == true || row.id in policy.aliases) return@mapNotNull null
                val limit = row.outputLimit ?: Int.MAX_VALUE
                val minimum = rule?.minOutputTokens ?: policy.minOutputTokens
                val language = row.language && rule?.language != false && limit >= minimum
                val audio = row.audio?.takeIf { protocol ->
                    (rule == null || rule.audio == protocol) &&
                        (protocol == AudioProtocol.FILE || protocol == AudioProtocol.SHORT ||
                            limit >= (rule?.minWhisperTokens ?: policy.minWhisperTokens ?: minimum))
                }
                if (!language && audio == null) null else row.copy(language = language, audio = audio)
            })
        }
        return copy(models = evidence.mapNotNull { it.classify(service, rules) }.sortedBy { it.id })
    }

    fun eligible(whisper: Boolean) = models.filter { if (whisper) it.audio != null else it.language }

    fun options(whisper: Boolean) = eligible(whisper).map { it.id }
}

internal class DirectoryAuthFailure : IOException()
internal class DirectoryFormatFailure : IOException()
private fun checkFormat(value: Boolean) { if (!value) throw DirectoryFormatFailure() }

private fun JsonObject.valuesFor(field: String): List<String>? {
    val value = get(field)?.takeUnless { it == JsonNull } ?: return null
    val values = value as? JsonArray ?: throw DirectoryFormatFailure()
    return values.map {
        val item = it as? JsonPrimitive ?: throw DirectoryFormatFailure()
        checkFormat(item.isString && item.content.isNotBlank())
        item.content.lowercase()
    }
}

private fun JsonObject.modelId(service: ModelService): String {
    val field = when (service) {
        ModelService.GOOGLE -> "name"
        ModelService.DEEPSEEK -> "id"
        else -> "model"
    }
    val value = get(field) as? JsonPrimitive ?: throw DirectoryFormatFailure()
    checkFormat(value.isString && value.content.isNotBlank())
    return if (service == ModelService.GOOGLE) value.content.removePrefix("models/") else value.content
}

private fun JsonObject.limit(field: String): Int? {
    if (this[field] == null || this[field] == JsonNull) return null
    return jsonInt(field) ?: throw DirectoryFormatFailure()
}

// Persist only normalized evidence, including ids which are not yet supported. No raw JSON,
// free-form descriptions, pricing, request URLs, credentials or unbounded provider fields.
@Serializable
internal data class ModelFacts(
    val id: String,
    val textIn: Boolean? = null,
    val audioIn: Boolean? = null,
    val textOut: Boolean? = null,
    val generate: Boolean? = null,
    val asr: Boolean? = null,
    val omni: Boolean? = null,
    val stream: Boolean? = null,
    val structured: Boolean? = null,
    val reasoning: Boolean? = null,
    val budget: Int? = null,
    val reasoningBudget: Int? = null,
    val efforts: List<String>? = null,
) {
    fun classify(service: ModelService, rules: RuleBook): CatalogModel? {
        val rule = rules[service, id]
        if (rule?.disabled == true || textOut == false) return null
        val policy = rules.defaults(service)
        if (id in policy.aliases || service == ModelService.GOOGLE && resolveGeminiModel(id) != id) return null
        val minTokens = rule?.minOutputTokens ?: policy.minOutputTokens
        val minWhisper = rule?.minWhisperTokens ?: policy.minWhisperTokens ?: minTokens
        val minReasoning = rule?.minReasoningTokens ?: policy.minReasoningTokens
        val canThink = reasoning != false && (reasoningBudget == null || reasoningBudget >= minReasoning)
        val outputLimit = listOfNotNull(budget, reasoningBudget?.takeIf { it >= minReasoning }).minOrNull()
        val limit = outputLimit ?: Int.MAX_VALUE
        val explicitText = textIn == true && textOut == true
        val audioText = textIn != false && limit >= minWhisper
        val language = textIn != false && limit >= minTokens && generate != false && when (service) {
            ModelService.GOOGLE -> generate == true && (rule?.language ?: explicitText)
            ModelService.DEEPSEEK -> rule?.language ?: explicitText
            else -> rule?.language ?: (explicitText && generate == true && asr != true)
        }
        val protocol = if (audioIn == false) null else when (service) {
            ModelService.GOOGLE -> {
                val verified = rule?.audio == AudioProtocol.GEMINI ||
                    (rule == null && explicitText && audioIn == true && stream == true && structured == true)
                AudioProtocol.GEMINI.takeIf {
                    verified && audioText && generate == true && stream != false && structured != false
                }
            }
            ModelService.DEEPSEEK -> null
            else -> when (rule?.audio) {
                AudioProtocol.FILE, AudioProtocol.SHORT -> rule.audio.takeIf { asr != false }
                AudioProtocol.OMNI -> AudioProtocol.OMNI.takeIf { audioText && stream != false && (omni != false || generate == true) }
                else -> AudioProtocol.OMNI.takeIf {
                    rule == null && explicitText && audioIn == true && omni == true && stream != false && audioText
                }
            }
        }
        if (!language && protocol == null) return null
        val defaults = rule?.controls ?: ModelControls()
        val mode = when {
            // Absence of a reasoning tag does not prove that an unfamiliar model never thinks.
            defaults.thinking == ThinkingMode.AUTO -> ThinkingMode.AUTO
            defaults.thinking == ThinkingMode.ALWAYS -> ThinkingMode.ALWAYS
            !canThink -> ThinkingMode.NONE
            else -> defaults.thinking
        }
        val options = defaults.efforts.filter { efforts == null || it in efforts }
        val controls = defaults.copy(
            thinking = mode,
            efforts = if (mode == ThinkingMode.NONE || !canThink) emptyList() else options,
            jsonSchema = defaults.jsonSchema && structured != false,
            jsonObject = defaults.jsonObject && structured != false,
        )
        return CatalogModel(id, protocol, language, outputLimit, controls.efforts,
            mode == ThinkingMode.SWITCH || mode == ThinkingMode.ALWAYS, controls)
    }
}

private val specializedId = Regex(
    "(?:^|[._/-])(?:mt|translation|translate|translator|embedding|embeddings|rerank|reranker|tts|realtime|live|moderation|transcription)(?:[._/-]|$)",
    RegexOption.IGNORE_CASE,
)

private fun JsonObject.evidence(service: ModelService, id: String, token: String): ModelFacts? {
    if (!validCatalogId(service, id) || specializedId.containsMatchIn(id) || id == token ||
        (token.length >= 8 && id.contains(token)) || jsonBool("deprecated") == true || jsonBool("available") == false
    ) return null
    val rawMetadata = this["inference_metadata"]
    if (rawMetadata != null && rawMetadata != JsonNull && rawMetadata !is JsonObject) {
        if (RuleBook.bundled[service, id] != null) throw DirectoryFormatFailure()
        return null
    }
    val metadata = rawMetadata as? JsonObject
    val info = this["model_info"]?.takeUnless { it == JsonNull }?.jsonObject
    val inputs = listOfNotNull(valuesFor("input_modalities"), valuesFor("inputModalities"), metadata?.valuesFor("request_modality"))
    val outputs = listOfNotNull(valuesFor("output_modalities"), valuesFor("outputModalities"), metadata?.valuesFor("response_modality"))
    val capabilities = valuesFor("capabilities")
    if (capabilities?.any { it in setOf("mt", "translation", "machine-translation", "realtime-asr", "realtime-omni") } == true ||
        jsonBool("translation_only") == true || jsonBool("stream_only") == true ||
        jsonString("model_type")?.lowercase() in setOf("translation", "machine_translation", "embedding", "rerank", "tts")
    ) return null
    val reasoningBudget = info?.limit("reasoning_max_output_tokens")
    val limit = listOfNotNull(
        limit("outputTokenLimit"), limit("max_output_tokens"),
        info?.limit("max_output_tokens"),
    ).minOrNull()
    val levels = (this["effort"] as? JsonObject)?.valuesFor("supported_levels")
        ?.filter { it in setOf("minimal", "low", "medium", "high", "xhigh", "max") }?.distinct()
    val generate = when (service) {
        ModelService.GOOGLE -> valuesFor("supportedGenerationMethods")?.contains("generatecontent") == true
        ModelService.DEEPSEEK -> null
        else -> capabilities?.contains("tg")
    }
    // Qwen omits Reasoning even on documented Omni and TG models. Absence is
    // unknown, not a veto. Only an exact rule may opt an unknown row into controls.
    val canThink = when {
        jsonBool("thinking") == false || levels?.isEmpty() == true -> false
        service.nativeQwen && capabilities != null && "reasoning" !in capabilities -> null
        else -> true
    }
    return ModelFacts(
        id = id,
        textIn = inputs.takeIf { it.isNotEmpty() }?.all { "text" in it },
        audioIn = inputs.takeIf { it.isNotEmpty() }?.all { "audio" in it },
        textOut = outputs.takeIf { it.isNotEmpty() }?.all { "text" in it },
        generate = generate, asr = capabilities?.contains("asr"), omni = capabilities?.contains("multimodal-omni"),
        stream = jsonBool("supportsStreaming"),
        structured = jsonBool("supportsStructuredOutput") ?: valuesFor("features")?.contains("structured-outputs"),
        reasoning = canThink, budget = limit, reasoningBudget = reasoningBudget, efforts = levels,
    )
}

private suspend fun readDirectoryPage(request: Request): String {
    return directoryHttp.newCall(request).awaitDiagnostic { response ->
        if (response.code == 401 || response.code == 403) throw DirectoryAuthFailure()
        if (!response.isSuccessful) throw IOException()
        val bytes = response.peekBody(4_194_305L).bytes()
        checkFormat(bytes.size <= 4_194_304)
        bytes.decodeToString(throwOnInvalidSequence = true)
    }
}

private val directoryHttp by lazy { diagnosticClient() }

internal suspend fun fetchDirectory(
    service: ModelService,
    token: String,
    get: suspend (Request) -> String = ::readDirectoryPage,
): ModelDirectory = withContext(Dispatchers.IO) {
    if (!token.isValidHttpHeaderValue()) throw DirectoryAuthFailure()
    val result = linkedMapOf<String, ModelFacts?>()
    val cursors = mutableSetOf<String>()
    val pages = mutableSetOf<List<String>>()
    var cursor: String? = null
    var total: Int? = null
    var pageSize: Int? = null
    var seen = 0
    var page = 0
    do {
        currentCoroutineContext().ensureActive()
        checkFormat(++page <= 200)
        val url = service.origin.toHttpUrl().newBuilder().apply {
            when (service) {
                ModelService.GOOGLE -> {
                    addPathSegments("v1beta/models").addQueryParameter("pageSize", "100")
                    cursor?.let { addQueryParameter("pageToken", it) }
                }
                ModelService.DEEPSEEK -> addPathSegment("models")
                else -> addPathSegments("api/v1/models").addQueryParameter("page_no", page.toString())
                    .addQueryParameter("page_size", "100")
            }
        }.build()
        val request = Request.Builder().url(url).apply {
            if (service == ModelService.GOOGLE) header("x-goog-api-key", token)
            else header("Authorization", "Bearer $token")
        }.build()
        val body = get(request)
        currentCoroutineContext().ensureActive()
        try {
            val root = Json.parseToJsonElement(body).jsonObject
            checkFormat("error" !in root && root.jsonString("code").isNullOrEmpty() &&
                ("success" !in root || root.jsonBool("success") == true))
            val data = if (service.nativeQwen) root.getValue("output").jsonObject else root
            val rows = data.getValue(if (service == ModelService.DEEPSEEK) "data" else "models").jsonArray
            val ids = rows.map { it.jsonObject.modelId(service) }
            if (service.nativeQwen) checkFormat(pages.add(ids))
            for ((index, item) in rows.withIndex()) {
                val row = item.jsonObject
                val id = ids[index]
                val profile = row.evidence(service, id, token)
                // Conflicting snapshots of the same id cannot widen access.
                result[id] = if (id in result && result[id] != profile) null else profile
            }
            seen += rows.size
            checkFormat(seen <= 20_000)
            cursor = when (service) {
                ModelService.GOOGLE -> {
                    val value = root["nextPageToken"]?.jsonPrimitive
                    checkFormat(value == null || value.isString)
                    value?.content?.takeIf { it.isNotEmpty() }?.also {
                        checkFormat(it.isNotBlank() && rows.isNotEmpty() && cursors.add(it))
                    }
                }
                ModelService.DEEPSEEK -> {
                    checkFormat(root.jsonBool("has_more") != true && root.jsonString("next").isNullOrEmpty())
                    null
                }
                else -> {
                    val count = data.jsonInt("total") ?: throw DirectoryFormatFailure()
                    val size = data.jsonInt("page_size") ?: throw DirectoryFormatFailure()
                    checkFormat(data.jsonInt("page_no") == page && size in 1..100 && count in 0..20_000 &&
                        (pageSize == null || size == pageSize) && (total == null || total == count) && seen <= count &&
                        rows.size == minOf(size, count - (page - 1) * size))
                    pageSize = size
                    total = count
                    if (seen < count) page.toString() else null
                }
            }
        } catch (_: Exception) {
            throw DirectoryFormatFailure()
        }
    } while (cursor != null)
    ModelDirectory(emptyList(), service, result.values.filterNotNull()).resolved(RuleBook.bundled)
}

/** Recompute from the local evidence after an app or rules update, without another provider request. */
internal class ModelCatalog(
    private val read: (String) -> String?,
    private val write: (String, String) -> Unit,
    val rules: ModelRules = ModelRules(),
) {
    private data class Entry(val raw: String, val version: Long, val directory: ModelDirectory)
    private val memo = LinkedHashMap<String, Entry>()

    @Synchronized
    fun stored(scope: String, service: ModelService): ModelDirectory? {
        val raw = read(scope) ?: return null
        val active = rules.current()
        memo[scope]?.takeIf { it.raw == raw && it.version == active.version && it.directory.service == service }?.let { return it.directory }
        val directory = runCatching {
            val saved = Json.decodeFromString<ModelDirectory>(raw)
            require(saved.service == null || saved.service == service)
            saved.copy(service = service).resolved(active)
        }.getOrNull() ?: return null
        if (memo.size >= 6) memo.remove(memo.keys.first())
        memo[scope] = Entry(raw, active.version, directory)
        return directory
    }

    @Synchronized
    fun publish(scope: String, directory: ModelDirectory) {
        val data = if (directory.evidence == null) directory else directory.copy(models = emptyList())
        write(scope, Json.encodeToString(data))
        memo.remove(scope)
    }

    fun find(service: ModelService, key: String?, id: String): CatalogModel? =
        key?.takeIf { it.isNotBlank() }?.let { stored(service.scope(it), service) }?.models?.find { it.id == id }
}
