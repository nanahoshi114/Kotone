package com.nanahoshi.audioplayer.data

import kotlinx.serialization.Serializable

@Serializable
enum class ThinkingProtocol { STANDARD, TYPE, ADAPTIVE_SPLIT }

@Serializable
internal enum class TimestampMode { SENTENCE, FIXED_WORDS }

@Serializable
internal data class PlatformDefaults(
    val translation: String,
    val whisper: String? = null,
    val thinking: Boolean,
    val effort: String,
    val efforts: List<String>,
    val minOutputTokens: Int,
    val minWhisperTokens: Int? = null,
    val minReasoningTokens: Int,
    val aliases: Map<String, String> = emptyMap(),
    val geminiThinking: GeminiThinkingPolicy? = null,
)

@Serializable
data class GeminiThinkingPolicy(
    val budgetPrefixes: Map<String, Int>,
    val budgets: Map<String, Int>,
    val offLevel: String,
) {
    fun offBudget(model: String): Int? = budgetPrefixes.entries
        .filter { model.startsWith(it.key, ignoreCase = true) }.maxByOrNull { it.key.length }?.value
}

@Serializable
data class GeminiLimits(
    val targetMs: Long,
    val bilingualMs: Long,
    val maxFileBytes: Long,
    val directMaxBytes: Long,
    val windowMs: Long,
    val tailMs: Long,
) {
    init {
        require(windowMs in 1_000..30_000 && tailMs in 0..60_000)
        require(targetMs in 180_000..1_800_000 && bilingualMs in 180_000..1_800_000)
        require(maxFileBytes in 1..GEMINI_WHISPER_MAX_BYTES)
        require(directMaxBytes in 0..minOf(maxFileBytes, 16L * 1024 * 1024))
    }

    fun target(bilingual: Boolean) = if (bilingual) bilingualMs else targetMs
}

@Serializable
internal data class ChunkPolicy(
    val maxMs: Long,
    val targetMs: Long,
    val bilingualMs: Long? = null,
    val maxRequestBytes: Long,
    val windowMs: Long,
    val tailMs: Long,
) {
    fun limits(bilingual: Boolean) = QwenChunkLimits(
        maxMs, if (bilingual) bilingualMs ?: targetMs else targetMs, windowMs, tailMs, maxRequestBytes,
    )

    fun validate(omni: Boolean) {
        require(omni || bilingualMs == null)
        require(windowMs in 1_000..30_000 && tailMs in 0..60_000)
        limits(false)
        limits(true)
    }
}

@Serializable
internal data class AudioDefaults(
    val fileMaxBytes: Long,
    val gemini: GeminiLimits,
    val short: ChunkPolicy,
    val omni: ChunkPolicy,
) {
    init {
        require(fileMaxBytes in 1..QWEN_TEMP_BYTES)
        short.validate(false)
        omni.validate(true)
    }
}

// The meaning of untagged queue entries and old checkpoint fields is immutable.
@Serializable
internal data class LegacyModels(
    val googleAliases: Map<String, String>,
    val file: String,
    val context: String,
    val fixedWords: String,
    val routes: Map<AudioProtocol, List<String>>,
    val thinking: Map<String, QwenOmniThinking>,
) {
    fun protocol(id: String?) = routes.entries.firstOrNull { id in it.value }?.key

    fun validate() {
        val ids = routes.values.flatten()
        require(AudioProtocol.GEMINI !in routes && ids.distinct() == ids)
        require(ids.all { validCatalogId(ModelService.QWEN, it) })
        require(protocol(file) == AudioProtocol.FILE && protocol(context) == AudioProtocol.SHORT)
        require(protocol(fixedWords) == AudioProtocol.SHORT)
        require(thinking.keys.all { protocol(it) == AudioProtocol.OMNI })
    }
}

internal fun ModelRule.validatePolicy() {
    require(audio == AudioProtocol.SHORT || (!contextAsr && timestampMode == TimestampMode.SENTENCE))
    require(maxFileBytes == null || audio == AudioProtocol.FILE && maxFileBytes in 1..QWEN_TEMP_BYTES)
    require(geminiLimits == null || audio == AudioProtocol.GEMINI)
    if (chunkLimits != null) {
        require(audio == AudioProtocol.SHORT || audio == AudioProtocol.OMNI)
        chunkLimits.validate(audio == AudioProtocol.OMNI)
    }
    require(minOutputTokens == null || (language || audio == AudioProtocol.OMNI) && minOutputTokens in TOKEN_RANGE)
    require(minWhisperTokens == null || audio in setOf(AudioProtocol.GEMINI, AudioProtocol.OMNI) &&
        minWhisperTokens in TOKEN_RANGE)
    require(minReasoningTokens == null || !disabled && minReasoningTokens in TOKEN_RANGE)
    with(controls) {
        require(defaultThinking == null || thinking == ThinkingMode.SWITCH)
        require(defaultEffort == null || defaultEffort in efforts)
        require(thinkingProtocol == ThinkingProtocol.STANDARD ||
            service == ModelService.QWEN && language && thinking == ThinkingMode.SWITCH)
    }
}

private val TOKEN_RANGE = 1..1_048_576

internal fun RuleFile.validateDefaults(entries: Map<Pair<ModelService, String>, ModelRule>) {
    legacy.validate()
    for ((protocol, ids) in legacy.routes) for (id in ids) {
        val rule = entries.getValue(ModelService.QWEN to id)
        require(rule.disabled || rule.audio == protocol)
    }
    for ((service, id) in entries.keys) {
        if (service == ModelService.GOOGLE) require(id.lowercase() !in legacy.googleAliases)
    }
    for ((from, to) in legacy.googleAliases) {
        require(validCatalogId(ModelService.GOOGLE, from) && validCatalogId(ModelService.GOOGLE, to))
        require(to.lowercase() !in legacy.googleAliases)
    }
    require(defaults.keys == setOf(ModelService.GOOGLE, ModelService.QWEN, ModelService.DEEPSEEK))
    for ((service, policy) in defaults) {
        require(entries[service to policy.translation]?.language == true)
        if (service == ModelService.DEEPSEEK) {
            require(policy.whisper == null && policy.minWhisperTokens == null)
        } else {
            require(entries[service to requireNotNull(policy.whisper)]?.audio != null)
        }
        require(policy.efforts.distinct() == policy.efforts && policy.efforts.all { it in knownEfforts })
        require(policy.effort in policy.efforts && !(service == ModelService.GOOGLE && "max" in policy.efforts))
        require(policy.minOutputTokens in TOKEN_RANGE && policy.minReasoningTokens in TOKEN_RANGE)
        require(policy.minWhisperTokens == null || policy.minWhisperTokens in TOKEN_RANGE)
        require(policy.aliases.size <= 128)
        for ((from, to) in policy.aliases) {
            require(validCatalogId(service, from) && from !in policy.aliases.values)
            require(entries[service to from]?.disabled != false && entries[service to to]?.disabled == false)
        }
        require((service == ModelService.GOOGLE) == (policy.geminiThinking != null))
        val google = policy.geminiThinking ?: continue
        require(google.offLevel in knownEfforts && google.offLevel != "max")
        require("medium" in google.budgets && google.budgets.all { (level, count) ->
            level in knownEfforts && level != "max" && count in 1..24_576
        })
        require(google.budgetPrefixes.size <= 32)
        for ((prefix, disabledBudget) in google.budgetPrefixes) {
            require(validCatalogId(service, prefix))
            require(prefix == prefix.lowercase() && disabledBudget in 0..24_576)
        }
    }
}
