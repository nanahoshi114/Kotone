package com.nanahoshi.audioplayer.data

import com.nanahoshi.audioplayer.youtube.normalizeYouTubeCookie

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

// Settings, diagnostics and task workers may open separate handles to the same preferences.
private val whisperLock = Any()

class CredentialStore(context: Context) {
    private val appContext = context.applicationContext
    internal val plainPrefs: SharedPreferences =
        appContext.getSharedPreferences("player_prefs", Context.MODE_PRIVATE)

    internal val secretPrefs: SharedPreferences by lazy { createSecretPreferences(appContext) }
    private val catalogPrefs by lazy { appContext.getSharedPreferences("model_directory_v1", Context.MODE_PRIVATE) }
    internal val catalog = ModelCatalog(
        // Keep v1 evidence readable on upgrade, never overwrite it with v2-only fields.
        read = { scope -> catalogPrefs.getString("v2:$scope", null) ?: catalogPrefs.getString(scope, null) },
        write = { scope, data -> catalogPrefs.edit { putString("v2:$scope", data) } },
        rules = ModelRules(
            read = { catalogPrefs.getString(RULES_PREF, null) },
            write = { source -> catalogPrefs.edit { putString(RULES_PREF, source) } },
            download = { downloadRuleBook() },
        ),
    )
    private val biliLock = Any()
    private val translateLock = Any()

    val biliSession = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val youtubeSession = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val biliRefreshFailure = kotlinx.coroutines.flow.MutableStateFlow(
        plainPrefs.getLong(CredentialKeys.KEY_BILI_REFRESH_FAILED, 0L) > 0L,
    )

    fun youtubeCookie(): String? = secretPrefs.getString("youtube_cookie", null)?.takeIf { it.isNotBlank() }

    fun saveYouTubeCookie(raw: String) {
        val value = normalizeYouTubeCookie(raw)
        if (value == youtubeCookie().orEmpty()) return
        secretPrefs.edit().apply {
            if (value.isBlank()) remove("youtube_cookie") else putString("youtube_cookie", value)
        }.apply()
        youtubeSession.value += 1
    }

    fun cookie(): String? = secretPrefs.getString(CredentialKeys.KEY_COOKIE, null)?.takeIf { it.isNotBlank() }

    fun saveCookie(raw: String) {
        synchronized(biliLock) {
            val value = raw.trim()
            if (value.isEmpty()) {
                clearCookie()
                return
            }
            val changed = value != cookie()
            val edit = secretPrefs.edit().putString(CredentialKeys.KEY_COOKIE, value)
            if (changed) {
                edit.remove(CredentialKeys.KEY_BILI_REFRESH)
                edit.remove(CredentialKeys.KEY_BILI_PENDING_REVOKE_TOKEN)
            }
            edit.apply()
            if (changed) {
                plainPrefs.edit().remove(CredentialKeys.KEY_BILI_REFRESH_CHECKED).remove(CredentialKeys.KEY_BILI_REFRESH_FAILED).apply()
                biliRefreshFailure.value = false
                biliSession.value += 1
            }
        }
    }

    fun saveBiliSession(cookie: String, refreshToken: String) {
        synchronized(biliLock) {
            val value = cookie.trim()
            if (value.isEmpty()) {
                clearCookie()
                return
            }
            val edit = secretPrefs.edit()
                .putString(CredentialKeys.KEY_COOKIE, value)
                .remove(CredentialKeys.KEY_BILI_PENDING_REVOKE_TOKEN)
            val token = refreshToken.trim()
            if (token.isEmpty()) edit.remove(CredentialKeys.KEY_BILI_REFRESH) else edit.putString(CredentialKeys.KEY_BILI_REFRESH, token)
            edit.apply()
            plainPrefs.edit().remove(CredentialKeys.KEY_BILI_REFRESH_CHECKED).remove(CredentialKeys.KEY_BILI_REFRESH_FAILED).apply()
            biliRefreshFailure.value = false
            biliSession.value += 1
        }
    }

    fun clearCookie() {
        synchronized(biliLock) {
            val changed = cookie() != null || biliRefreshToken() != null || pendingBiliRevokeToken() != null
            secretPrefs.edit()
                .remove(CredentialKeys.KEY_COOKIE)
                .remove(CredentialKeys.KEY_BILI_REFRESH)
                .remove(CredentialKeys.KEY_BILI_PENDING_REVOKE_TOKEN)
                .apply()
            plainPrefs.edit().remove(CredentialKeys.KEY_BILI_REFRESH_CHECKED).remove(CredentialKeys.KEY_BILI_REFRESH_FAILED).apply()
            biliRefreshFailure.value = false
            if (changed) biliSession.value += 1
        }
    }

    fun biliSessionSnapshot(): BiliSessionSnapshot = synchronized(biliLock) {
        BiliSessionSnapshot(
            generation = biliSession.value,
            cookie = cookie().orEmpty(),
            refreshToken = biliRefreshToken().orEmpty(),
            pendingRevokeToken = pendingBiliRevokeToken(),
        )
    }

    fun commitRefreshedBiliSession(
        expectedGeneration: Long,
        newCookie: String,
        newRefreshToken: String,
        oldRefreshToken: String,
    ): Boolean = synchronized(biliLock) {
        if (biliSession.value != expectedGeneration) return false
        val value = newCookie.trim()
        val token = newRefreshToken.trim()
        if (value.isEmpty() || token.isEmpty()) return false
        val edit = secretPrefs.edit()
            .putString(CredentialKeys.KEY_COOKIE, value)
            .putString(CredentialKeys.KEY_BILI_REFRESH, token)
        val pending = oldRefreshToken.trim()
        if (pending.isNotEmpty() && pending != token) {
            edit.putString(CredentialKeys.KEY_BILI_PENDING_REVOKE_TOKEN, pending)
        }
        edit.apply()
        true
    }

    fun pendingBiliRevokeToken(): String? = synchronized(biliLock) {
        secretPrefs.getString(CredentialKeys.KEY_BILI_PENDING_REVOKE_TOKEN, null)?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun clearPendingBiliRevocation(expectedGeneration: Long, revokedToken: String): Boolean = synchronized(biliLock) {
        if (biliSession.value != expectedGeneration) return false
        val current = pendingBiliRevokeToken() ?: return true
        if (current != revokedToken.trim()) return false
        secretPrefs.edit().remove(CredentialKeys.KEY_BILI_PENDING_REVOKE_TOKEN).apply()
        true
    }

    fun biliRefreshToken(): String? = secretPrefs.getString(CredentialKeys.KEY_BILI_REFRESH, null)?.takeIf { it.isNotBlank() }

    fun hasBiliRefresh(): Boolean = biliRefreshToken() != null

    fun biliRefreshDue(): Boolean = biliRefreshDueAt(
        plainPrefs.getLong(CredentialKeys.KEY_BILI_REFRESH_CHECKED, 0L),
        plainPrefs.getLong(CredentialKeys.KEY_BILI_REFRESH_FAILED, 0L),
        System.currentTimeMillis(),
    )

    fun markBiliRefreshChecked(expectedGeneration: Long? = null) {
        synchronized(biliLock) {
            if (expectedGeneration != null && biliSession.value != expectedGeneration) return
            plainPrefs.edit()
                .putLong(CredentialKeys.KEY_BILI_REFRESH_CHECKED, System.currentTimeMillis())
                .remove(CredentialKeys.KEY_BILI_REFRESH_FAILED)
                .apply()
            biliRefreshFailure.value = false
        }
    }

    fun markBiliRefreshFailed(expectedGeneration: Long? = null) {
        synchronized(biliLock) {
            if (expectedGeneration != null && biliSession.value != expectedGeneration) return
            plainPrefs.edit().putLong(CredentialKeys.KEY_BILI_REFRESH_FAILED, System.currentTimeMillis()).apply()
            biliRefreshFailure.value = true
        }
    }

    fun biliRefreshFailed(): Boolean = plainPrefs.getLong(CredentialKeys.KEY_BILI_REFRESH_FAILED, 0L) > 0L

    fun hasCookie(): Boolean = cookie() != null

    fun dlsiteCookie(): String? = secretPrefs.getString(CredentialKeys.KEY_DLSITE_COOKIE, null)?.takeIf { it.isNotBlank() }

    fun saveDlsiteCookie(raw: String) {
        val value = raw.trim()
        if (value.isEmpty()) {
            clearDlsiteCookie()
        } else {
            secretPrefs.edit().putString(CredentialKeys.KEY_DLSITE_COOKIE, value).apply()
        }
    }

    fun clearDlsiteCookie() {
        secretPrefs.edit().remove(CredentialKeys.KEY_DLSITE_COOKIE).apply()
    }

    internal fun qwenCatalogSnapshot(): Pair<String, String?> = synchronized(whisperLock) {
        val base = plainPrefs.getString(CredentialKeys.whisperBaseKey(WHISPER_MODEL_QWEN), null)
        val token = secretPrefs.getString(CredentialKeys.whisperTokenKey(WHISPER_MODEL_QWEN, base), null)
        requireNotNull(ModelService.whisper(WHISPER_MODEL_QWEN, base)).origin to token
    }

    internal fun qwen3Snapshot(): Pair<String?, String?> = synchronized(whisperLock) {
        val base = plainPrefs.getString(CredentialKeys.whisperBaseKey(WHISPER_MODEL_QWEN3), null)
        normalizeWhisperBase(base) to boundQwen3Token(base)
    }

    // Missing legacy bindings and interrupted writes must fail closed, never infer a new origin.
    private fun boundQwen3Token(base: String?): String? {
        val origin = qwen3Origin(base) ?: return null
        if (secretPrefs.getString(CredentialKeys.QWEN3_TOKEN_ORIGIN, null) != origin) return null
        return secretPrefs.getString(CredentialKeys.whisperTokenKey(WHISPER_MODEL_QWEN3), null)
            ?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun whisperBaseUrl(model: String? = null): String? {
        synchronized(whisperLock) {
            migrateWhisper()
            val id = knownWhisperModel(model) ?: resolvedWhisperModel()
            if (id == WHISPER_MODEL_GEMINI) return null
            return normalizeWhisperBase(plainPrefs.getString(CredentialKeys.whisperBaseKey(id), null))
        }
    }

    fun whisperToken(model: String? = null): String? {
        synchronized(whisperLock) {
            migrateWhisper()
            val id = knownWhisperModel(model) ?: resolvedWhisperModel()
            val base = plainPrefs.getString(CredentialKeys.whisperBaseKey(id), null)
            if (id == WHISPER_MODEL_QWEN3) return boundQwen3Token(base)
            return secretPrefs.getString(CredentialKeys.whisperTokenKey(id, base), null)?.trim()?.takeIf { it.isNotEmpty() }
        }
    }

    fun whisperCredentials(model: String? = null): Pair<String?, String?> = synchronized(whisperLock) {
        migrateWhisper()
        val id = knownWhisperModel(model) ?: resolvedWhisperModel()
        val configured = canonicalWhisperEndpoint(whisperEndpoint(id), id)
        configured to whisperToken(id)
    }

    internal fun whisperService(id: String): ModelService? = synchronized(whisperLock) {
        val saved = whisperBaseUrl(id)
        // Keys saved before model selection were always issued against DashScope.
        val base = if (id == WHISPER_MODEL_QWEN && saved == null && whisperToken(id) == null) QWEN_BEIJING else saved
        ModelService.whisper(id, base)
    }

    internal fun whisperEndpoint(id: String): String? = synchronized(whisperLock) {
        when (id) {
            WHISPER_MODEL_QWEN -> {
                val name = whisperModelName(id)
                val base = requireNotNull(whisperService(id)).origin
                val rule = catalog.rules.current()[ModelService.QWEN, name]
                val pinned = if (qwenProtocol(name) == null) {
                    val saved = plainPrefs.getString(CredentialKeys.KEY_QWEN_PROTOCOL, null)
                    AudioProtocol.entries.firstOrNull { it.name == saved }
                        ?: rule?.audio?.takeIf { whisperModelNameInput(id).isBlank() } ?: return null
                } else null
                val route = QwenRoute(base, name, pinned, rule?.contextAsr == true)
                qwenRoute(route.endpoint)?.endpoint
            }
            WHISPER_MODEL_GEMINI -> geminiWhisperEndpoint(whisperModelName(id))
            else -> effectiveWhisperBase(id, whisperBaseUrl(id))
        }
    }

    internal fun whisperProfile(id: String): CatalogModel? = synchronized(whisperLock) {
        val service = whisperService(id) ?: return null
        val name = whisperModelName(id)
        catalog.find(service, whisperToken(id), if (id == WHISPER_MODEL_GEMINI) name.removePrefix("models/") else name)
    }

    fun hasWhisper(model: String? = null): Boolean = synchronized(whisperLock) {
        val id = knownWhisperModel(model) ?: resolvedWhisperModel()
        if (whisperToken(id) == null) return false
        val endpoint = whisperEndpoint(id) ?: return false
        when (id) {
            WHISPER_MODEL_QWEN -> whisperProfile(id)?.audio?.let { it == qwenRoute(endpoint)?.protocol } == true
            WHISPER_MODEL_GEMINI -> whisperProfile(id)?.audio == AudioProtocol.GEMINI
            else -> true
        }
    }

    fun whisperQwenBilingual(): Boolean = whisperBoolean(CredentialKeys.KEY_WHISPER_QWEN_BILINGUAL, true)

    fun saveWhisperQwenBilingual(enabled: Boolean) =
        saveWhisperBoolean(CredentialKeys.KEY_WHISPER_QWEN_BILINGUAL, enabled)

    private fun qwenOmniControls(route: QwenRoute): ModelControls? {
        if (route.protocol != AudioProtocol.OMNI) return null
        // Pinned jobs need the queued model and origin, not today's selection.
        val service = requireNotNull(ModelService.whisper(WHISPER_MODEL_QWEN, route.base))
        val profile = catalog.find(service, whisperToken(WHISPER_MODEL_QWEN), route.model)
        return profile?.parameters(service)
            ?: catalog.rules.current()[service, route.model]?.takeIf { it.audio == AudioProtocol.OMNI }?.controls
    }

    internal fun qwenOmniThinking(route: QwenRoute): QwenOmniThinking = synchronized(whisperLock) {
        val controls = qwenOmniControls(route) ?: return QwenOmniThinking()
        qwenOmniThinking(route.model, controls)
    }

    internal fun qwenOmniJsonObject(route: QwenRoute): Boolean = synchronized(whisperLock) {
        qwenOmniControls(route)?.jsonObject == true
    }

    internal fun qwenOmniThinking(model: String, controls: ModelControls): QwenOmniThinking = synchronized(whisperLock) {
        val key = CredentialKeys.qwenThinkingKey(model)
        val enabled = if (plainPrefs.contains(key)) plainPrefs.getBoolean(key, false) else null
        QwenOmniThinking.resolve(model, controls, enabled,
            plainPrefs.getString(CredentialKeys.qwenEffortKey(model), null), catalog.rules.current())
    }

    internal fun saveQwenOmniThinking(model: String, enabled: Boolean) =
        saveWhisperBoolean(CredentialKeys.qwenThinkingKey(model), enabled)

    internal fun saveQwenOmniEffort(model: String, effort: String) = synchronized(whisperLock) {
        plainPrefs.edit { putString(CredentialKeys.qwenEffortKey(model), effort) }
    }

    internal fun directBilingual(id: String, endpoint: String?): Boolean =
        directTranslationEnabled(id, endpoint, whisperGeminiBilingual(), whisperQwenBilingual())

    fun whisperModel(): String? {
        synchronized(whisperLock) {
            migrateWhisper()
            return knownWhisperModel(plainPrefs.getString(CredentialKeys.KEY_WHISPER_MODEL, null))
        }
    }

    fun resolvedWhisperModel(): String {
        synchronized(whisperLock) {
            migrateWhisper()
            return whisperModel() ?: WHISPER_MODEL_QWEN
        }
    }

    fun whisperModelNameInput(model: String? = null): String = synchronized(whisperLock) {
        migrateWhisper()
        val id = knownWhisperModel(model) ?: resolvedWhisperModel()
        plainPrefs.getString(CredentialKeys.whisperModelNameKey(id), null)?.trim().orEmpty()
    }

    fun whisperModelName(model: String? = null): String = synchronized(whisperLock) {
        migrateWhisper()
        val id = knownWhisperModel(model) ?: resolvedWhisperModel()
        val input = whisperModelNameInput(id)
        when (id) {
            WHISPER_MODEL_GEMINI -> input.ifBlank { catalog.rules.current().whisperDefault(ModelService.GOOGLE) }
            WHISPER_MODEL_QWEN -> input.ifBlank { catalog.rules.current().whisperDefault(ModelService.QWEN) }
            else -> input
        }
    }

    fun whisperGeminiBilingual(): Boolean = whisperBoolean(CredentialKeys.KEY_WHISPER_GEMINI_BILINGUAL, true)

    fun whisperGeminiThinking(controls: ModelControls? = whisperProfile(WHISPER_MODEL_GEMINI)?.controls): Boolean =
        whisperBoolean(CredentialKeys.KEY_WHISPER_GEMINI_THINKING,
            controls?.defaultThinking ?: catalog.rules.current().defaults(ModelService.GOOGLE).thinking)

    fun whisperGeminiEffort(controls: ModelControls? = whisperProfile(WHISPER_MODEL_GEMINI)?.controls): String =
        synchronized(whisperLock) {
            migrateWhisper()
            val saved = plainPrefs.getString(CredentialKeys.KEY_WHISPER_GEMINI_EFFORT, null)
            val fallback = catalog.rules.current().defaults(ModelService.GOOGLE).effort
            controls?.effortOrDefault(TranslatePlatform.GOOGLE_AI_STUDIO, saved, fallback)
                ?: saved?.takeIf { it in knownEfforts && it != "max" } ?: fallback
        }

    fun whisperGeminiRelaxSafety(): Boolean = whisperBoolean(CredentialKeys.KEY_WHISPER_GEMINI_RELAX_SAFETY, false)

    fun whisperGeminiSimplifyFillers(): Boolean =
        whisperBoolean(CredentialKeys.KEY_WHISPER_GEMINI_SIMPLIFY_FILLERS, true)

    fun geminiWhisperConfig(queuedModel: String? = null): GeminiWhisperConfig = synchronized(whisperLock) {
        migrateWhisper()
        // A queued job keeps its model even when the current settings selection changes.
        val token = whisperToken(WHISPER_MODEL_GEMINI)
        val model = queuedModel ?: whisperModelName(WHISPER_MODEL_GEMINI)
        val id = model.removePrefix("models/")
        val profile = catalog.find(ModelService.GOOGLE, token, id)
        val rules = catalog.rules.current()
        val controls = profile?.parameters(ModelService.GOOGLE) ?: rules[ModelService.GOOGLE, id]
            ?.takeIf { it.audio == AudioProtocol.GEMINI }?.controls
        GeminiWhisperConfig(
            token = token,
            model = model,
            bilingual = whisperGeminiBilingual(),
            thinking = whisperGeminiThinking(controls) && controls?.thinking == ThinkingMode.SWITCH,
            effort = whisperGeminiEffort(controls),
            limits = rules.geminiLimits(id),
            thinkingPolicy = rules.geminiThinking,
            relaxSafetyFilter = whisperGeminiRelaxSafety(),
            simplifyFillers = whisperGeminiSimplifyFillers(),
            outputLimit = profile?.outputLimit,
            supportsThinking = controls?.thinking == ThinkingMode.SWITCH && controls.efforts.isNotEmpty(),
        )
    }

    private fun whisperBoolean(key: String, default: Boolean): Boolean = synchronized(whisperLock) {
        migrateWhisper()
        plainPrefs.getBoolean(key, default)
    }

    fun saveWhisper(baseUrl: String, token: String, model: String, modelName: String = "") {
        synchronized(whisperLock) {
            migrateWhisper()
            val known = knownWhisperModel(model) ?: return
            val edit = plainPrefs.edit().putString(CredentialKeys.KEY_WHISPER_MODEL, known)
            if (isOnDeviceWhisperModel(known)) {
                edit.apply()
                return
            }
            val base = when (known) {
                WHISPER_MODEL_GEMINI -> null
                WHISPER_MODEL_QWEN -> ModelService.whisper(known, baseUrl)?.origin
                else -> normalizeWhisperBase(baseUrl)
            }
            if (known == WHISPER_MODEL_QWEN) {
                val service = requireNotNull(ModelService.whisper(known, base))
                val protocol = catalog.find(service, token, modelName.trim())?.audio
                edit.putString(CredentialKeys.KEY_QWEN_PROTOCOL, protocol?.name)
            }
            val origin = if (known == WHISPER_MODEL_QWEN3) qwen3Origin(base) ?: return else null
            edit.putString(CredentialKeys.whisperBaseKey(known), base)
            if (isCloudWhisperModel(known)) {
                edit.putString(CredentialKeys.whisperModelNameKey(known), modelName.trim().takeIf { it.isNotEmpty() })
            }
            edit.apply()
            secretPrefs.edit {
                if (known == WHISPER_MODEL_QWEN) {
                    val other = if (base == QWEN_BEIJING) QWEN_WHISPER_BASE else QWEN_BEIJING
                    remove(CredentialKeys.whisperTokenKey(known, other))
                }
                if (known == WHISPER_MODEL_QWEN3) {
                    // Store both halves of the binding in one encrypted preferences edit.
                    putString(CredentialKeys.QWEN3_TOKEN_ORIGIN, origin?.takeIf { token.isNotBlank() })
                }
                val key = CredentialKeys.whisperTokenKey(known, base)
                if (token.isBlank()) remove(key) else putString(key, token.trim())
            }
        }
    }

    fun clearWhisper(model: String? = null) {
        synchronized(whisperLock) {
            migrateWhisper()
            val id = knownWhisperModel(model) ?: resolvedWhisperModel()
            plainPrefs.edit {
                remove(CredentialKeys.whisperBaseKey(id))
                remove(CredentialKeys.whisperModelNameKey(id))
                if (id == WHISPER_MODEL_QWEN) remove(CredentialKeys.KEY_QWEN_PROTOCOL)
            }
            secretPrefs.edit {
                remove(CredentialKeys.whisperTokenKey(id))
                if (id == WHISPER_MODEL_QWEN3) remove(CredentialKeys.QWEN3_TOKEN_ORIGIN)
                if (id == WHISPER_MODEL_QWEN) remove(CredentialKeys.whisperTokenKey(id, QWEN_BEIJING))
            }
        }
    }

    fun saveWhisperGeminiBilingual(enabled: Boolean) =
        saveWhisperBoolean(CredentialKeys.KEY_WHISPER_GEMINI_BILINGUAL, enabled)

    fun saveWhisperGeminiThinking(enabled: Boolean) =
        saveWhisperBoolean(CredentialKeys.KEY_WHISPER_GEMINI_THINKING, enabled)

    fun saveWhisperGeminiEffort(effort: String) {
        synchronized(whisperLock) {
            migrateWhisper()
            val value = effort.takeIf { it in knownEfforts && it != "max" }
                ?: catalog.rules.current().defaults(ModelService.GOOGLE).effort
            plainPrefs.edit().putString(CredentialKeys.KEY_WHISPER_GEMINI_EFFORT, value).apply()
        }
    }

    fun saveWhisperGeminiRelaxSafety(enabled: Boolean) =
        saveWhisperBoolean(CredentialKeys.KEY_WHISPER_GEMINI_RELAX_SAFETY, enabled)

    fun saveWhisperGeminiSimplifyFillers(enabled: Boolean) =
        saveWhisperBoolean(CredentialKeys.KEY_WHISPER_GEMINI_SIMPLIFY_FILLERS, enabled)

    private fun saveWhisperBoolean(key: String, value: Boolean) {
        synchronized(whisperLock) {
            migrateWhisper()
            plainPrefs.edit().putBoolean(key, value).apply()
        }
    }

    fun translatePlatform(): TranslatePlatform {
        migrateTranslate()
        return translatePlatformOf(plainPrefs.getString(CredentialKeys.KEY_TRANSLATE_PLATFORM, null))
    }

    internal fun translationService(platform: TranslatePlatform): ModelService {
        if (platform == TranslatePlatform.QWEN &&
            plainPrefs.getString(CredentialKeys.KEY_TRANSLATE_QWEN_SERVICE, null) == ModelService.BEIJING.name
        ) return ModelService.BEIJING
        return ModelService.translation(platform)
    }

    private fun translationKey(platform: TranslatePlatform, service: ModelService) =
        if (platform == TranslatePlatform.QWEN && service == ModelService.BEIJING)
            CredentialKeys.KEY_TRANSLATE_QWEN_BEIJING_TOKEN else CredentialKeys.translateTokenKey(platform)

    // Read-only, including when called by diagnostics before legacy preferences are migrated.
    internal fun translationAuthSnapshot(platform: TranslatePlatform): Pair<ModelService, String?> = synchronized(translateLock) {
        val service = translationService(platform)
        val key = secretPrefs.getString(translationKey(platform, service), null)?.trim()?.takeIf { it.isNotEmpty() }
        service to key
    }

    fun translateBaseUrl(): String {
        val platform = translatePlatform()
        return translationBase(platform, translationService(platform))
    }

    private fun translationBase(platform: TranslatePlatform, service: ModelService) =
        if (service == ModelService.BEIJING) "$QWEN_BEIJING/compatible-mode/v1" else platform.baseUrl

    fun translateToken(platform: TranslatePlatform = translatePlatform()): String? {
        migrateTranslate()
        return translationAuthSnapshot(platform).second
    }

    fun translateModelInput(platform: TranslatePlatform = translatePlatform()): String {
        migrateTranslate()
        return plainPrefs.getString(CredentialKeys.translateModelKey(platform), null)?.trim().orEmpty()
    }

    fun translateModel(platform: TranslatePlatform = translatePlatform()): String {
        val saved = translateModelInput(platform)
        return saved.ifEmpty { catalog.rules.current().defaults(ModelService.translation(platform)).translation }
    }

    internal fun translationProfile(platform: TranslatePlatform): CatalogModel? {
        val name = translateModel(platform)
        val (service, token) = translationAuthSnapshot(platform)
        return translationProfile(service, token, name)
    }

    private fun translationProfile(service: ModelService, token: String?, name: String): CatalogModel? =
        catalog.find(service, token, if (service == ModelService.GOOGLE) name.removePrefix("models/") else name)
            ?.takeIf { it.language }

    fun hasTranslate(): Boolean = synchronized(translateLock) { translationProfile(translatePlatform()) != null }

    fun translateThinking(): Boolean {
        val platform = translatePlatform()
        val service = ModelService.translation(platform)
        return translateThinking(translationProfile(platform)?.parameters(service), service)
    }

    private fun translateThinking(controls: ModelControls?, service: ModelService) =
        plainPrefs.getBoolean(CredentialKeys.KEY_TRANSLATE_THINKING,
            controls?.defaultThinking ?: catalog.rules.current().defaults(service).thinking)

    fun translateEffort(platform: TranslatePlatform = translatePlatform()): String {
        migrateTranslate()
        val raw = plainPrefs.getString(CredentialKeys.translateEffortKey(platform), null)
        val service = ModelService.translation(platform)
        val defaults = catalog.rules.current().defaults(service)
        return translationProfile(platform)?.parameters(service)?.effortOrDefault(platform, raw, defaults.effort)
            ?: raw?.takeIf { it in defaults.efforts } ?: defaults.effort
    }

    fun translateAutoPolish(): Boolean {
        migrateTranslate()
        return plainPrefs.getBoolean(CredentialKeys.KEY_TRANSLATE_AUTO_POLISH, false)
    }

    fun translateAutoCorrect(): Boolean {
        migrateTranslate()
        return plainPrefs.getBoolean(CredentialKeys.KEY_TRANSLATE_AUTO_CORRECT, false)
    }

    fun translateJapaneseProofread(): Boolean {
        migrateTranslate()
        return plainPrefs.getBoolean(CredentialKeys.KEY_TRANSLATE_JP_PROOFREAD, false)
    }

    fun translateJapaneseMerge(): Boolean {
        migrateTranslate()
        return plainPrefs.getBoolean(CredentialKeys.KEY_TRANSLATE_JP_MERGE, false)
    }

    fun translateGoogleRelaxSafety(): Boolean {
        migrateTranslate()
        return plainPrefs.getBoolean(CredentialKeys.KEY_TRANSLATE_GOOGLE_RELAX_SAFETY, false)
    }

    fun translateSimplifyFillers(): Boolean {
        migrateTranslate()
        return plainPrefs.getBoolean(CredentialKeys.KEY_TRANSLATE_SIMPLIFY_FILLERS, false)
    }

    fun translateConfig(): TranslateConfig = synchronized(translateLock) {
        migrateTranslate()
        val platform = translatePlatform()
        val (service, token) = translationAuthSnapshot(platform)
        val name = translateModel(platform)
        val profile = translationProfile(service, token, name)
        val controls = profile?.parameters(service) ?: ModelControls()
        val defaults = catalog.rules.current().defaults(service)
        val effort = controls.effortOrDefault(platform,
            plainPrefs.getString(CredentialKeys.translateEffortKey(platform), null), defaults.effort)
        TranslateConfig(
            platform = platform,
            baseUrl = translationBase(platform, service),
            token = token.takeIf { profile != null },
            model = profile?.id ?: name,
            thinking = controls.thinking == ThinkingMode.ALWAYS ||
                (controls.thinking == ThinkingMode.SWITCH && translateThinking(controls, service)),
            geminiThinking = defaults.geminiThinking,
            effort = effort,
            supportsEffort = effort in controls.efforts,
            outputLimit = profile?.outputLimit,
            supportsThinking = controls.thinking in setOf(ThinkingMode.SWITCH, ThinkingMode.ALWAYS) &&
                (platform != TranslatePlatform.GOOGLE_AI_STUDIO || controls.efforts.isNotEmpty()),
            controls = controls,
            relaxSafetyFilter = platform == TranslatePlatform.GOOGLE_AI_STUDIO && translateGoogleRelaxSafety(),
        )
    }

    fun saveTranslate(platform: TranslatePlatform, token: String, model: String) =
        saveTranslate(platform, token, model, translationService(platform))

    internal fun saveTranslate(platform: TranslatePlatform, token: String, model: String, service: ModelService) {
        require(service == ModelService.translation(platform) ||
            (platform == TranslatePlatform.QWEN && service == ModelService.BEIJING))
        synchronized(translateLock) {
            migrateTranslate()
            plainPrefs.edit {
                putString(CredentialKeys.KEY_TRANSLATE_PLATFORM, platform.name)
                if (platform == TranslatePlatform.QWEN) putString(CredentialKeys.KEY_TRANSLATE_QWEN_SERVICE, service.name)
                val name = CredentialKeys.translateModelKey(platform)
                if (model.isBlank()) remove(name) else putString(name, model.trim())
            }
            secretPrefs.edit {
                if (platform == TranslatePlatform.QWEN) {
                    val other = if (service == ModelService.BEIJING) ModelService.QWEN else ModelService.BEIJING
                    remove(translationKey(platform, other))
                }
                val key = translationKey(platform, service)
                if (token.isBlank()) remove(key) else putString(key, token.trim())
            }
        }
    }

    fun clearTranslate(platform: TranslatePlatform = translatePlatform()) {
        synchronized(translateLock) {
            migrateTranslate()
            plainPrefs.edit { remove(CredentialKeys.translateModelKey(platform)) }
            secretPrefs.edit {
                remove(CredentialKeys.translateTokenKey(platform))
                if (platform == TranslatePlatform.QWEN) remove(CredentialKeys.KEY_TRANSLATE_QWEN_BEIJING_TOKEN)
            }
        }
    }

    fun saveTranslateThinking(enabled: Boolean) {
        synchronized(translateLock) {
            migrateTranslate()
            plainPrefs.edit().putBoolean(CredentialKeys.KEY_TRANSLATE_THINKING, enabled).apply()
        }
    }

    fun saveTranslateEffort(platform: TranslatePlatform, effort: String) {
        synchronized(translateLock) {
            migrateTranslate()
            val controls = translationProfile(platform)?.parameters(ModelService.translation(platform))
            val defaults = catalog.rules.current().defaults(ModelService.translation(platform))
            val level = controls?.effortOrDefault(platform, effort, defaults.effort)
                ?: effort.takeIf { it in defaults.efforts } ?: defaults.effort
            plainPrefs.edit { putString(CredentialKeys.translateEffortKey(platform), level) }
        }
    }

    fun saveTranslateAutoPolish(enabled: Boolean) {
        migrateTranslate()
        plainPrefs.edit().putBoolean(CredentialKeys.KEY_TRANSLATE_AUTO_POLISH, enabled).apply()
    }

    fun saveTranslateAutoCorrect(enabled: Boolean) {
        migrateTranslate()
        plainPrefs.edit().putBoolean(CredentialKeys.KEY_TRANSLATE_AUTO_CORRECT, enabled).apply()
    }

    fun saveTranslateJapaneseProofread(enabled: Boolean) {
        migrateTranslate()
        plainPrefs.edit().putBoolean(CredentialKeys.KEY_TRANSLATE_JP_PROOFREAD, enabled).apply()
    }

    fun saveTranslateJapaneseMerge(enabled: Boolean) {
        migrateTranslate()
        plainPrefs.edit().putBoolean(CredentialKeys.KEY_TRANSLATE_JP_MERGE, enabled).apply()
    }

    fun saveTranslateGoogleRelaxSafety(enabled: Boolean) {
        synchronized(translateLock) {
            migrateTranslate()
            plainPrefs.edit().putBoolean(CredentialKeys.KEY_TRANSLATE_GOOGLE_RELAX_SAFETY, enabled).apply()
        }
    }

    fun saveTranslateSimplifyFillers(enabled: Boolean) {
        synchronized(translateLock) {
            migrateTranslate()
            plainPrefs.edit().putBoolean(CredentialKeys.KEY_TRANSLATE_SIMPLIFY_FILLERS, enabled).apply()
        }
    }

    fun buvid3(): String = plainPrefs.getString(CredentialKeys.KEY_BUVID, null).orEmpty()

    fun buvid4(): String = plainPrefs.getString(CredentialKeys.KEY_BUVID4, null).orEmpty()

    fun needsSpiBuvid(): Boolean {
        val current = buvid3()
        return current.isBlank() || !current.contains("-")
    }

    fun saveSpiBuvid(buvid3: String, buvid4: String) {
        plainPrefs.edit()
            .putString(CredentialKeys.KEY_BUVID, buvid3)
            .putString(CredentialKeys.KEY_BUVID4, buvid4)
            .apply()
    }

    fun ticket(): String? = plainPrefs.getString(CredentialKeys.KEY_TICKET, null)?.takeIf { it.isNotBlank() }

    fun ticketExpiresAt(): Long = plainPrefs.getLong(CredentialKeys.KEY_TICKET_EXPIRES, 0L)

    fun hasFreshTicket(): Boolean = ticketIsFresh(ticketExpiresAt(), System.currentTimeMillis() / 1000)

    fun saveTicket(ticket: String, expiresAtEpochSec: Long) {
        plainPrefs.edit()
            .putString(CredentialKeys.KEY_TICKET, ticket)
            .putLong(CredentialKeys.KEY_TICKET_EXPIRES, expiresAtEpochSec)
            .apply()
    }

    fun clearTicket() {
        plainPrefs.edit().remove(CredentialKeys.KEY_TICKET).putLong(CredentialKeys.KEY_TICKET_EXPIRES, 0L).apply()
    }

    fun guestCookieHeader(): String = buildList {
        val buvid3 = buvid3()
        if (buvid3.contains("-")) add("buvid3=$buvid3")
        val buvid4 = buvid4()
        if (buvid4.isNotBlank()) add("buvid4=$buvid4")
    }.joinToString("; ")

    fun cookieHeader(userCookie: String? = cookie()): String {
        val user = userCookie?.replace("\r", "")?.replace("\n", "")?.trim()
        val parts = mutableListOf<String>()
        val buvid3 = buvid3()
        if (buvid3.contains("-")) parts += "buvid3=$buvid3"
        if (buvid4().isNotBlank()) parts += "buvid4=${buvid4()}"
        if (hasFreshTicket()) {
            ticket()?.let { parts += "bili_ticket=$it" }
            parts += "bili_ticket_expires=${ticketExpiresAt()}"
        }
        if (!user.isNullOrBlank()) {
            parts += if (user.contains("=")) stripManagedCookies(user) else "SESSDATA=$user"
        }
        return parts.filter { it.isNotBlank() }.joinToString("; ")
    }

    private fun stripManagedCookies(header: String): String =
        header.split(';')
            .map { it.trim() }
            .filter { part ->
                val key = part.substringBefore('=').trim()
                key.isNotBlank() && key !in CredentialKeys.MANAGED_COOKIE_KEYS
            }
            .joinToString("; ")
}