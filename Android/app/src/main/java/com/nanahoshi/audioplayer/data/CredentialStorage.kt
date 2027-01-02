package com.nanahoshi.audioplayer.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 安全偏好与普通偏好的固定名称；改变值会使旧凭证与迁移标记失效。 */
internal object CredentialKeys {
    const val QWEN3_TOKEN_ORIGIN = "qwen3_token_origin"
    const val SECRET_FILE = "bili_secret_prefs"
    const val KEY_COOKIE = "bili_cookie"
    const val KEY_BILI_REFRESH = "bili_refresh_token"
    const val KEY_BILI_PENDING_REVOKE_TOKEN = "bili_pending_revoke_token"
    const val KEY_BILI_REFRESH_CHECKED = "bili_refresh_checked_at"
    const val KEY_BILI_REFRESH_FAILED = "bili_refresh_failed_at"
    const val KEY_DLSITE_COOKIE = "dlsite_cookie"
    const val KEY_WHISPER_BASE = "whisper_base_url"
    const val KEY_WHISPER_TOKEN = "whisper_token"
    const val KEY_WHISPER_MODEL = "whisper_model"
    const val KEY_WHISPER_MIGRATED = "whisper_credentials_migrated"
    const val KEY_WHISPER_MODEL_MIGRATED_V2 = "whisper_model_migrated_v2"

    fun whisperBaseKey(model: String) = "whisper_base_$model"

    // Do not let an interrupted change of origin bind a saved key to another host.
    fun whisperTokenKey(model: String, base: String? = null) =
        if (model == WHISPER_MODEL_QWEN && normalizeWhisperBase(base) == QWEN_BEIJING) "whisper_token_qwen_beijing"
        else "whisper_token_$model"

    fun whisperModelNameKey(model: String) = "whisper_model_name_$model"

    const val KEY_QWEN_PROTOCOL = "whisper_qwen_protocol"
    fun qwenThinkingKey(model: String) = "whisper_qwen_omni_thinking_$model"
    fun qwenEffortKey(model: String) = "whisper_qwen_omni_effort_$model"
    const val KEY_WHISPER_QWEN_BILINGUAL = "whisper_qwen_omni_bilingual"
    const val KEY_WHISPER_GEMINI_BILINGUAL = "whisper_gemini_bilingual"
    const val KEY_WHISPER_GEMINI_THINKING = "whisper_gemini_thinking"
    const val KEY_WHISPER_GEMINI_EFFORT = "whisper_gemini_effort"
    const val KEY_WHISPER_GEMINI_RELAX_SAFETY = "whisper_gemini_relax_safety"
    const val KEY_WHISPER_GEMINI_SIMPLIFY_FILLERS = "whisper_gemini_simplify_fillers"

    const val KEY_TRANSLATE_BASE = "translate_base_url"
    const val KEY_TRANSLATE_TOKEN = "translate_token"
    const val KEY_TRANSLATE_MODEL = "translate_model"
    const val KEY_TRANSLATE_PLATFORM = "translate_platform"
    const val KEY_TRANSLATE_QWEN_SERVICE = "translate_qwen_service"
    const val KEY_TRANSLATE_QWEN_BEIJING_TOKEN = "translate_qwen_beijing_token"
    const val KEY_TRANSLATE_THINKING = "translate_thinking"
    const val KEY_TRANSLATE_AUTO_POLISH = "translate_auto_polish"
    const val KEY_TRANSLATE_AUTO_CORRECT = "translate_auto_correct"
    const val KEY_TRANSLATE_JP_PROOFREAD = "translate_japanese_proofread"
    const val KEY_TRANSLATE_JP_MERGE = "translate_japanese_merge"
    const val KEY_TRANSLATE_SIMPLIFY_FILLERS = "translate_simplify_fillers"
    const val KEY_TRANSLATE_GOOGLE_RELAX_SAFETY = "translate_google_relax_safety"
    const val KEY_TRANSLATE_MIGRATED = "translate_credentials_migrated"

    fun translateTokenKey(platform: TranslatePlatform) = "translate_token_${platform.name}"

    fun translateModelKey(platform: TranslatePlatform) = "translate_model_${platform.name}"

    fun translateEffortKey(platform: TranslatePlatform) = "translate_effort_${platform.name}"
    const val KEY_BUVID = "buvid3"
    const val KEY_BUVID4 = "buvid4"
    const val KEY_TICKET = "bili_ticket"
    const val KEY_TICKET_EXPIRES = "bili_ticket_expires"

    val MANAGED_COOKIE_KEYS = setOf("buvid3", "buvid4", "bili_ticket", "bili_ticket_expires")
}

/** Match the actual OkHttp origin, including the effective port; never bind a key to a partial URL. */
internal fun qwen3Origin(raw: String?): String? {
    val url = raw?.trim()?.toHttpUrlOrNull() ?: return null
    if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null) return null
    return url.newBuilder().encodedPath("/").build().toString()
}

internal fun normalizeWhisperBase(raw: String?): String? {
    val value = raw?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() } ?: return null
    return value
}

internal fun createSecretPreferences(context: Context): SharedPreferences {
    val masterKey = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()
    return EncryptedSharedPreferences.create(
        context,
        CredentialKeys.SECRET_FILE,
        masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )
}