package com.nanahoshi.audioplayer.data

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.nanahoshi.audioplayer.asmr.AsmrClient
import com.nanahoshi.audioplayer.data.DiagnosticStatus.*
import com.nanahoshi.audioplayer.data.DiagnosticTarget.*
import com.nanahoshi.audioplayer.dlsite.DlsiteCookieJar
import com.nanahoshi.audioplayer.dlsite.DlsiteCookieStore
import com.nanahoshi.audioplayer.japaneseasmr.JapaneseAsmrClient.Companion.isChallenge
import com.nanahoshi.audioplayer.youtube.WebViewYouTubeSolver
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.*
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

enum class DiagnosticCategory { SOURCE, ASR, TRANSLATE }
enum class DiagnosticTarget {
    ASMR_ONE, DLSITE_PUBLIC, DLSITE_ACCOUNT, JAPANESE_ASMR, BILIBILI_PUBLIC, BILIBILI_ACCOUNT,
    YOUTUBE_PUBLIC, YOUTUBE_ACCOUNT, YOUTUBE_SOLVER, ASR_LOCAL, ASR_LAN, ASR_CLOUD, TRANSLATE_PLATFORM,
}
enum class DiagnosticStatus {
    REACHABLE, AUTHENTICATED, UNSUPPORTED, CHALLENGE, PERMISSION_REQUIRED, UNCONFIGURED, ERROR,
}
data class DiagnosticEntry(
    val target: DiagnosticTarget, val category: DiagnosticCategory, val status: DiagnosticStatus,
    val latencyMs: Long? = null, val detail: String? = null,
)

internal fun diagnosticClient() = OkHttpClient.Builder().cookieJar(CookieJar.NO_COOKIES)
    .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
    .callTimeout(12, TimeUnit.SECONDS).build()

internal fun lanGate(base: String?, sdk: Int, granted: () -> Boolean): DiagnosticStatus? = when {
    base.isNullOrBlank() -> UNCONFIGURED
    sdk >= 37 && isLocalNetworkAddress(base) && !granted() -> PERMISSION_REQUIRED
    else -> null
}

// Never serialize exceptions, response text or request parameters into diagnostic output.
internal suspend fun measureProbe(target: DiagnosticTarget, probe: suspend () -> DiagnosticStatus): DiagnosticEntry {
    val category = when (target) {
        ASR_LOCAL, ASR_LAN, ASR_CLOUD -> DiagnosticCategory.ASR
        TRANSLATE_PLATFORM -> DiagnosticCategory.TRANSLATE
        else -> DiagnosticCategory.SOURCE
    }
    val start = System.nanoTime()
    val status = try {
        probe()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        ERROR
    }
    return DiagnosticEntry(target, category, status, (System.nanoTime() - start) / 1_000_000)
}

private const val GEMINI_MODELS = "https://generativelanguage.googleapis.com/v1beta/models"
private const val PLAY_COUNT = "https://play.dlsite.com/api/v3/content/count?last=0"

// AsmrClient's private mirror list cannot be shared outside its package API.
private val mirrorHosts = listOf("api.asmr-200.com", "api.asmr.one", "api.asmr-100.com", "api.asmr-300.com")

internal const val SOLVER_VECTOR = """(function(){
    function probe(a,k,s){
        var x=Object.create({solve:function(){this.s=this.s.split("").reverse().join("")}});
        x.set=function(k,v){this[k]=v}; x.get=function(k){return this[k]};
        x.set("alr","yes"); x.set(k,s); return x;
    }
}).call(this)"""

internal fun solverReady(output: String): Boolean {
    val root = Json.parseToJsonElement(output).jsonObject
    val response = root["responses"]?.jsonArray?.singleOrNull()?.jsonObject ?: return false
    return root["type"] == JsonPrimitive("result") && response["type"] == JsonPrimitive("result") &&
        response["data"]?.jsonObject?.get("abc") == JsonPrimitive("cba")
}

internal fun diagnosticModelsUrl(base: String): String? = base.toHttpUrl().run {
    if (username.isNotEmpty() || password.isNotEmpty() || query != null || fragment != null) return null
    val url = newBuilder().addPathSegment("models").build().toString()
    url.takeIf { isHttps || isLocalNetworkAddress(it) }
}

internal suspend fun <T> Call.awaitDiagnostic(read: (Response) -> T): T =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWith(Result.failure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                continuation.resumeWith(runCatching { response.use(read) })
            }
        })
    }

internal fun diagnosticFlow(probe: suspend (DiagnosticTarget) -> DiagnosticEntry): Flow<DiagnosticEntry> = flow {
    for (target in DiagnosticTarget.entries) emit(probe(target))
}

class ServiceDiagnostics internal constructor(
    private val app: Context,
    private val credentials: CredentialStore,
    @Suppress("UNUSED_PARAMETER") asmr: AsmrClient,
    private val offline: Map<OfflineWhisperModel, OfflineWhisperModelManager>,
) {
    fun runAllFlow(): Flow<DiagnosticEntry> = diagnosticFlow(::probe)

    suspend fun probe(target: DiagnosticTarget): DiagnosticEntry = withContext(Dispatchers.IO) {
        measureProbe(target) { checkTarget(target) }
    }

    private fun asset(path: String) = try {
        app.assets.open(path).use { it.read() >= 0 }
    } catch (_: IOException) {
        false
    }

    private suspend fun get(
        url: String, header: Pair<String, String>? = null, challenge: Boolean = false,
        validate: ((String) -> Boolean)? = null,
    ): DiagnosticStatus {
        val request = Request.Builder().url(url).apply {
            if (header != null) header(header.first, header.second)
        }.build()
        return diagnosticClient().newCall(request).awaitDiagnostic { response ->
            when {
                challenge && response.isChallenge(response.peekBody(262144).string()) -> CHALLENGE
                !response.isSuccessful -> ERROR
                validate == null -> REACHABLE
                validate(response.peekBody(4_194_304).string()) -> AUTHENTICATED
                else -> ERROR
            }
        }
    }

    private suspend fun models(base: String, token: String?, gemini: Boolean = false): DiagnosticStatus {
        if (token.isNullOrBlank()) return UNCONFIGURED
        val url = if (gemini) GEMINI_MODELS else diagnosticModelsUrl(base) ?: return ERROR
        val header = if (gemini) "x-goog-api-key" to token else "Authorization" to "Bearer $token"
        return get(url, header) { body ->
            Json.parseToJsonElement(body).jsonObject[if (gemini) "models" else "data"] is JsonArray
        }
    }

    private suspend fun qwenDirectoryProbe(origin: String, key: String?): DiagnosticStatus {
        if (key.isNullOrBlank()) return UNCONFIGURED
        return get("$origin/api/v1/models?page_no=1&page_size=1", "Authorization" to "Bearer $key") {
            parseJsonObjectOrNull(it)?.jsonObject("output")?.jsonArray("models") != null
        }
    }

    // CredentialStore's ordinary model getters perform migrations. Read only the selected keys instead.
    private fun plain(key: String) = credentials.plainPrefs.getString(key, null)
    private fun token(model: String) = credentials.secretPrefs.getString(CredentialKeys.whisperTokenKey(model), null)

    private suspend fun checkTarget(target: DiagnosticTarget): DiagnosticStatus {
        return when (target) {
            ASMR_ONE -> if (mirrorHosts.any { host ->
                try { get("https://$host/api/workInfo/RJ01000000") == REACHABLE } catch (_: IOException) { false }
            }) REACHABLE else ERROR
            DLSITE_PUBLIC -> get("https://www.dlsite.com/maniax/api/=/product.json?workno=RJ01000000&locale=zh_CN")
            DLSITE_ACCOUNT -> {
                val store = DlsiteCookieStore.deserialize(credentials.dlsiteCookie())
                if (!store.isNotEmpty()) return UNCONFIGURED
                val cookie = DlsiteCookieJar(store).headerFor(PLAY_COUNT.toHttpUrl())
                if (cookie.isBlank()) return UNCONFIGURED
                get(PLAY_COUNT, "Cookie" to cookie) {
                    val user = Json.parseToJsonElement(it).jsonObject["user"]?.jsonPrimitive
                    user != null && !user.isString && (user.longOrNull ?: -1) >= 0
                }
            }
            JAPANESE_ASMR -> get("https://japaneseasmr.com/", challenge = true)
            BILIBILI_PUBLIC -> get("https://api.bilibili.com/x/frontend/finger/spi")
            BILIBILI_ACCOUNT -> {
                val cookie = credentials.cookie() ?: return UNCONFIGURED
                get("https://api.bilibili.com/x/web-interface/nav", "Cookie" to cookie) {
                    val root = Json.parseToJsonElement(it).jsonObject
                    val data = root["data"]?.jsonObject ?: return@get false
                    val wbi = data["wbi_img"]?.jsonObject ?: return@get false
                    root["code"]?.jsonPrimitive?.intOrNull == 0 && (data["mid"]?.jsonPrimitive?.longOrNull ?: 0) > 0 &&
                        listOf("img_url", "sub_url").all { key -> !wbi[key]?.jsonPrimitive?.contentOrNull.isNullOrBlank() }
                }
            }
            YOUTUBE_PUBLIC -> get("https://www.youtube.com/oembed?url=https://www.youtube.com/watch?v=dQw4w9WgXcQ&format=json")
            YOUTUBE_ACCOUNT -> {
                val cookie = credentials.youtubeCookie() ?: return UNCONFIGURED
                get("https://www.youtube.com/", "Cookie" to cookie) {
                    Regex(""""LOGGED_IN"\s*:\s*true""").containsMatchIn(it)
                }
            }
            YOUTUBE_SOLVER -> {
                if (!asset("youtube/yt-solver.cjs")) return UNSUPPORTED
                val result = WebViewYouTubeSolver(app).solve(SOLVER_VECTOR, listOf("abc"), emptyList())
                if (solverReady(result)) REACHABLE else ERROR
            }
            ASR_LOCAL -> {
                val selected = OfflineWhisperModel.fromId(plain(CredentialKeys.KEY_WHISPER_MODEL))
                if (offline[selected]?.isReady() != true) UNCONFIGURED
                else if (asset("silero_vad.onnx")) REACHABLE else ERROR
            }
            ASR_LAN -> {
                if (plain(CredentialKeys.KEY_WHISPER_MODEL) != WHISPER_MODEL_QWEN3) return UNCONFIGURED
                val (base, key) = credentials.qwen3Snapshot()
                if (key.isNullOrBlank()) return UNCONFIGURED
                lanGate(base, Build.VERSION.SDK_INT) {
                    app.checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") == PackageManager.PERMISSION_GRANTED
                } ?: models(whisperTranscriptionBase(requireNotNull(base)), key)
            }
            ASR_CLOUD -> {
                val model = plain(CredentialKeys.KEY_WHISPER_MODEL)
                if (model == WHISPER_MODEL_GEMINI) models(GEMINI_MODELS, token(model), true)
                else if (model != WHISPER_MODEL_QWEN) UNCONFIGURED
                else {
                    val (base, key) = credentials.qwenCatalogSnapshot()
                    qwenDirectoryProbe(base, key)
                }
            }
            TRANSLATE_PLATFORM -> {
                val platform = translatePlatformOf(plain(CredentialKeys.KEY_TRANSLATE_PLATFORM))
                val (service, key) = credentials.translationAuthSnapshot(platform)
                if (platform == TranslatePlatform.QWEN) qwenDirectoryProbe(service.origin, key)
                else models(platform.baseUrl, key, platform == TranslatePlatform.GOOGLE_AI_STUDIO)
            }
        }
    }
}
