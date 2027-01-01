package com.nanahoshi.audioplayer.data

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test

class ServiceDiagnosticsTest {
    @Test fun modelsUseVersionOnceAndRejectPublicCleartext() {
        val root = "http://192.168.0.2:8080/asr"
        for (base in listOf(root, "$root/", "$root/v1/")) {
            assertEquals("$root/v1/models", diagnosticModelsUrl(whisperTranscriptionBase(base)))
        }
        assertNull(diagnosticModelsUrl("http://example.invalid/v1"))
        assertNull(diagnosticModelsUrl("https://example.invalid/v1?extra=1"))
        assertEquals("https://example.invalid/v1/models", diagnosticModelsUrl("https://example.invalid/v1"))
    }

    @Test fun firstResultDoesNotWaitForOrStartOtherProbes() = runBlocking {
        val seen = mutableListOf<DiagnosticTarget>()
        val results = diagnosticFlow { target ->
            seen += target
            measureProbe(target) { DiagnosticStatus.REACHABLE }
        }
        assertTrue(seen.isEmpty())
        assertEquals(DiagnosticTarget.ASMR_ONE, results.first().target)
        assertEquals(listOf(DiagnosticTarget.ASMR_ONE), seen)
    }

    @Test fun cancellationCancelsEnqueuedCall() = runBlocking {
        val delegate = diagnosticClient().newCall(Request.Builder().url("https://example.invalid/").build())
        var enqueued = false
        val call = object : Call by delegate {
            override fun enqueue(responseCallback: Callback) { enqueued = true }
        }
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            call.awaitDiagnostic { error("no response") }
        }
        assertTrue(enqueued)
        job.cancelAndJoin()
        assertTrue(delegate.isCanceled())
    }

    @Test fun failuresNeverEchoInputs() = runBlocking {
        val entry = measureProbe(DiagnosticTarget.ASR_LAN) {
            error("https://example.invalid/path?key=test Cookie: SESSDATA=fake refresh_token=fake")
        }
        assertEquals(DiagnosticStatus.ERROR, entry.status)
        assertEquals(DiagnosticCategory.ASR, entry.category)
        assertNull(entry.detail)
        for (status in DiagnosticStatus.entries) {
            assertEquals(status, measureProbe(DiagnosticTarget.ASMR_ONE) { status }.status)
        }
    }

    @Test fun noAmbientCredentialsOrRedirects() {
        val client = diagnosticClient()
        assertSame(CookieJar.NO_COOKIES, client.cookieJar)
        assertFalse(client.followRedirects)
        assertFalse(client.followSslRedirects)
        assertTrue(client.interceptors.isEmpty())
    }

    @Test fun lanStopsBeforeNetwork() {
        assertEquals(DiagnosticStatus.PERMISSION_REQUIRED, lanGate("http://192.168.0.2", 37) { false })
        assertEquals(DiagnosticStatus.PERMISSION_REQUIRED, lanGate("http://host.local", 37) { false })
        assertEquals(DiagnosticStatus.UNCONFIGURED, lanGate("", 37) { error("unexpected") })
        assertNull(lanGate("https://example.com", 37) { error("unexpected") })
        assertNull(lanGate("http://192.168.0.2", 36) { error("unexpected") })
    }

    @Test fun solverMustProduceCorrectOutput() {
        assertFalse(solverReady("""{"type":"result","responses":[]}"""))
        assertTrue(solverReady("""{"type":"result","responses":[{"type":"result","data":{"abc":"cba"}}]}"""))
    }

    @Test fun directoryProbeCannotDiscloseCredentialOnProtocolFailure() = runBlocking {
        val entry = measureProbe(DiagnosticTarget.ASR_CLOUD) {
            fetchDirectory(ModelService.BEIJING, "fixture") { request ->
                assertNull(request.body)
                assertFalse(request.url.toString().contains("fixture"))
                throw DirectoryAuthFailure()
            }
            DiagnosticStatus.AUTHENTICATED
        }
        assertEquals(DiagnosticStatus.ERROR, entry.status)
        assertNull(entry.detail)
    }
}
