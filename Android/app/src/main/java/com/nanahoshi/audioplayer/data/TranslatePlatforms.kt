package com.nanahoshi.audioplayer.data

import androidx.annotation.StringRes
import com.nanahoshi.audioplayer.R
import java.net.URI

enum class TranslatePlatform(
    @param:StringRes val labelRes: Int,
    val baseUrl: String,
) {
    QWEN(R.string.settings_platform_qwen, "https://maas.qianwenaiapi.com/compatible-mode/v1"),
    DEEPSEEK(R.string.settings_platform_deepseek, "https://api.deepseek.com"),
    GOOGLE_AI_STUDIO(R.string.settings_platform_google_ai_studio, GEMINI_API_BASE);

    private val defaults get() = RuleBook.bundled.defaults(ModelService.translation(this))
    val efforts get() = fallbackOptions(RuleBook.bundled)
    internal fun fallbackOptions(rules: RuleBook) = rules.defaults(ModelService.translation(this)).efforts.map {
        // The original platform-only Qwen picker labels xhigh as High.
        if (this == QWEN && it == "xhigh") TranslateEffort(it, R.string.settings_effort_high) else effortOption(it)
    }
    val defaultModel get() = defaults.translation
    val defaultEffort get() = defaults.effort

    fun effortOrDefault(raw: String?): String =
        efforts.firstOrNull { it.value == raw?.trim() }?.value ?: defaultEffort
}

data class TranslateEffort(val value: String, @param:StringRes val labelRes: Int)

internal fun translatePlatformOf(raw: String?): TranslatePlatform =
    TranslatePlatform.entries.firstOrNull { it.name == raw } ?: TranslatePlatform.QWEN

private fun legacyTranslationHost(base: String?): String? = runCatching {
    val uri = URI(base?.trim().orEmpty())
    if (!uri.scheme.equals("https", ignoreCase = true) || uri.port !in setOf(-1, 443) || uri.userInfo != null) null
    else uri.host?.lowercase()
}.getOrNull()

internal fun legacyTranslationOriginMatches(base: String?, platform: TranslatePlatform): Boolean =
    legacyTranslationHost(base) == URI(platform.baseUrl).host

internal fun platformForLegacyBase(base: String?): TranslatePlatform? {
    val host = legacyTranslationHost(base) ?: return null
    if (host == URI(QWEN_WHISPER_BASE).host) return TranslatePlatform.QWEN
    return TranslatePlatform.entries.firstOrNull { URI(it.baseUrl).host == host }
}

internal fun thinkingFields(
    platform: TranslatePlatform,
    enabled: Boolean,
    effort: String,
): Map<String, Any> {
    val level = platform.effortOrDefault(effort)
    return when (platform) {
        TranslatePlatform.QWEN -> if (enabled) {
            mapOf("enable_thinking" to true, "reasoning_effort" to level)
        } else {
            mapOf("enable_thinking" to false)
        }
        TranslatePlatform.DEEPSEEK -> if (enabled) {
            mapOf(
                "thinking" to mapOf("type" to "enabled"),
                "reasoning_effort" to level,
            )
        } else {
            mapOf("thinking" to mapOf("type" to "disabled"))
        }
        TranslatePlatform.GOOGLE_AI_STUDIO -> emptyMap()
    }
}

internal fun ModelControls.effortOrDefault(
    platform: TranslatePlatform, requested: String?, fallback: String = platform.defaultEffort,
): String =
    requested?.takeIf { it in efforts } ?: defaultEffort?.takeIf { it in efforts }
        ?: fallback.takeIf { it in efforts }
        ?: "high".takeIf { it in efforts } ?: efforts.firstOrNull() ?: fallback

internal fun ModelControls.options(): List<TranslateEffort> = efforts.map(::effortOption)

private fun effortOption(value: String) = TranslateEffort(
    value, when (value) {
        "minimal" -> R.string.settings_effort_minimal
        "low" -> R.string.settings_effort_low
        "medium" -> R.string.settings_effort_medium
        "high" -> R.string.settings_effort_high
        "xhigh" -> R.string.settings_effort_xhigh
        else -> R.string.settings_effort_max
    },
)

internal fun CatalogModel.parameters(service: ModelService): ModelControls {
    // Old directories contained the already filtered profile, not the capability evidence.
    controls?.let { return it }
    val bundled = RuleBook.bundled[service, id]?.controls ?: return ModelControls()
    return if (thinking) bundled.copy(efforts = bundled.efforts.filter { efforts?.contains(it) != false })
        else bundled.copy(thinking = ThinkingMode.NONE, efforts = emptyList())
}

internal fun TranslateConfig.parameters(): ModelControls =
    controls ?: RuleBook.bundled[ModelService.translation(platform), model]?.controls ?: ModelControls()

internal fun translationThinkingFields(config: TranslateConfig): Map<String, Any> {
    val controls = config.parameters()
    if (!config.supportsThinking || controls.thinking in setOf(ThinkingMode.AUTO, ThinkingMode.NONE)) return emptyMap()
    val enabled = config.thinking || controls.thinking == ThinkingMode.ALWAYS
    // These direct deployments use an object, not Qwen's enable_thinking boolean.
    val fields = when {
        controls.thinking == ThinkingMode.ALWAYS -> emptyMap()
        controls.thinkingProtocol == ThinkingProtocol.ADAPTIVE_SPLIT -> buildMap<String, Any> {
            put("thinking", mapOf("type" to if (enabled) "adaptive" else "disabled"))
            // Keep adaptive reasoning out of the subtitle content field.
            if (enabled) put("reasoning_split", true)
        }
        controls.thinkingProtocol == ThinkingProtocol.TYPE ->
            mapOf("thinking" to mapOf("type" to if (enabled) "enabled" else "disabled"))
        else -> thinkingFields(config.platform, enabled, config.effort) - "reasoning_effort"
    }
    if (!enabled || !config.supportsEffort || config.effort !in controls.efforts) return fields
    return fields + ("reasoning_effort" to config.effort)
}
