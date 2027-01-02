package com.nanahoshi.audioplayer.data

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class HttpSupportTest {
    @Test
    fun releasesTicketsWithoutInvalidatingLaterAttempts() = runBlocking {
        val calls = InflightCalls()
        val http = OkHttpClient()
        val request = Request.Builder().url("http://127.0.0.1/").build()
        val old = calls.prepare("same")
        val newer = calls.prepare("same")
        val stale = http.newCall(request)
        assertFalse(calls.begin(old, stale))
        assertTrue(stale.isCanceled())
        calls.cancelWithCoroutine(newer) {
            repeat(2) {
                val call = http.newCall(request)
                assertTrue(calls.begin(newer, call))
                calls.finish(old)
                assertFalse(call.isCanceled())
                calls.end(newer, call)
            }
        }
        val next = calls.prepare("same")
        assertFalse(calls.begin(newer, http.newCall(request)))
        val active = http.newCall(request)
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            calls.cancelWithCoroutine(next) {
                assertTrue(calls.begin(next, active))
                kotlinx.coroutines.awaitCancellation()
            }
        }
        job.cancel()
        job.join()
        assertTrue(active.isCanceled())
        repeat(1000) {
            calls.cancel("absent-$it")
            calls.cancelWithCoroutine(calls.prepare("task-$it")) {}
            calls.execute("shared-$it") { Unit }
        }
        assertTrue(runCatching { calls.execute<Unit>("failed") { error("fixture") } }.isFailure)
        val slots = InflightCalls::class.java.getDeclaredField("slots").also { it.isAccessible = true }
        assertTrue((slots.get(calls) as Map<*, *>).isEmpty())
    }

    @Test
    fun copiesWholeStreamAndReportsMonotonicProgress() = runBlocking {
        val output = ByteArrayOutputStream()
        val progress = mutableListOf<Long>()
        val copied = copyStreamToFile(
            ByteArrayInputStream(ByteArray(700 * 1024)),
            output,
            total = 700L * 1024,
        ) { done, _ -> progress += done }

        assertEquals(700L * 1024, copied)
        assertEquals(700 * 1024, output.size())
        assertEquals(progress.sorted(), progress)
        assertEquals(700L * 1024, progress.last())
    }

    @Test
    fun rejectsAStreamLongerThanTheLimit() = runBlocking {
        val failure = runCatching {
            copyStreamToFile(ByteArrayInputStream(ByteArray(10)), ByteArrayOutputStream(), total = null, maxBytes = 5)
        }
        assertTrue(failure.exceptionOrNull() is StreamCopyLimitExceededException)
    }

    @Test
    fun rejectsTruncatedOrEmptyStreams() = runBlocking {
        val truncated = runCatching {
            copyStreamToFile(ByteArrayInputStream(byteArrayOf(1)), ByteArrayOutputStream(), total = 5)
        }
        assertTrue(truncated.exceptionOrNull() is StreamCopyIncompleteException)

        val empty = runCatching {
            copyStreamToFile(ByteArrayInputStream(ByteArray(0)), ByteArrayOutputStream(), total = null)
        }
        assertTrue(empty.exceptionOrNull() is StreamCopyIncompleteException)
    }

    @Test
    fun concurrentIdenticalFetchesShareOneExecution() = runBlocking {
        val calls = InflightCalls()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var executions = 0
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            calls.execute("same") { executions += 1; started.complete(Unit); release.await(); "value" }
        }
        started.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            calls.execute("same") { executions += 1; "other" }
        }
        yield()
        assertFalse(second.isCompleted)
        release.complete(Unit)
        assertEquals("value", first.await())
        assertEquals("value", second.await())
        assertEquals(1, executions)

        assertEquals("later", calls.execute("same") { executions += 1; "later" })
        assertEquals(2, executions)
    }

    @Test
    fun cancelledOwnerCancelsWaiters() = runBlocking {
        val calls = InflightCalls()
        val started = CompletableDeferred<Unit>()
        val owner = launch(start = CoroutineStart.UNDISPATCHED) {
            calls.execute("shared-failure") { started.complete(Unit); kotlinx.coroutines.awaitCancellation() }
        }
        started.await()
        val waiter = async { calls.execute("shared-failure") { "unused" } }
        owner.cancel()
        waiter.join()
        assertTrue(runCatching { waiter.await() }.isFailure)
    }
}