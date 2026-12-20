package com.nanahoshi.audioplayer.ui.library

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

class MetadataPrefetchTest {
    @Test fun boundsDistinctWorkAndRejectsDuplicatesEvenWhileQueued() = runBlocking {
        val requests = MetadataPrefetch(this)
        val gate = CompletableDeferred<Unit>()
        var active = 0
        var peak = 0
        var calls = 0
        repeat(2) {
            for (id in 1L..30L) requests.enqueue(id) {
                calls++
                active++
                peak = maxOf(active, peak)
                try { gate.await() } finally { active-- }
            }
        }
        val parent = checkNotNull(coroutineContext[Job])
        yield()
        assertEquals(3, active)
        assertEquals(30, parent.children.count())
        gate.complete(Unit)
        parent.children.toList().joinAll()
        assertEquals(30, calls)
        assertEquals(3, peak)
        repeat(6) { requests.enqueue(it.toLong()) { kotlinx.coroutines.awaitCancellation() } }
        yield()
        val jobs = parent.children.toList()
        parent.cancelChildren()
        jobs.joinAll()
        repeat(6) { requests.enqueue(it.toLong()) { calls++ } }
        parent.children.toList().joinAll()
        assertEquals(36, calls)
    }
}
