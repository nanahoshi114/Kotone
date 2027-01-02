package com.nanahoshi.audioplayer.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import okhttp3.Call

class InflightCalls {
    class Ticket internal constructor(val key: String, val progress: TaskReporter? = null)

    private class Slot(val ticket: Ticket) {
        var call: Call? = null
    }

    private val slots = HashMap<String, Slot>()
    private val shared = HashMap<String, CompletableDeferred<Any?>>()

    /**
     * 同一 [key] 的并发请求只执行一次，其余调用者等待同一结果。
     * 先到者持有取消票据；它被取消时所有等待者一同收到取消。
     */
    suspend fun <T : Any> execute(
        key: String,
        progress: TaskReporter? = null,
        block: suspend (Ticket) -> T,
    ): T {
        val deferred: CompletableDeferred<Any?>
        val owner: Boolean
        synchronized(slots) {
            val existing = shared[key]
            if (existing != null) {
                deferred = existing
                owner = false
            } else {
                deferred = CompletableDeferred()
                shared[key] = deferred
                owner = true
            }
        }
        if (!owner) {
            @Suppress("UNCHECKED_CAST")
            return deferred.await() as T
        }
        val ticket = prepare(key, progress)
        try {
            val value = block(ticket)
            deferred.complete(value)
            return value
        } catch (error: Throwable) {
            deferred.completeExceptionally(error)
            throw error
        } finally {
            finish(ticket)
            synchronized(slots) { if (shared[key] === deferred) shared.remove(key) }
        }
    }

    fun prepare(key: String, progress: TaskReporter? = null): Ticket {
        val ticket = Ticket(key, progress)
        val previous = synchronized(slots) { slots.put(key, Slot(ticket))?.call }
        previous?.cancel()
        return ticket
    }

    fun begin(ticket: Ticket, call: Call): Boolean {
        val accepted = synchronized(slots) {
            val slot = slots[ticket.key]
            if (slot == null || slot.ticket !== ticket) {
                false
            } else {
                slot.call = call
                true
            }
        }
        if (!accepted) call.cancel()
        return accepted
    }

    fun end(ticket: Ticket, call: Call) {
        synchronized(slots) {
            val slot = slots[ticket.key] ?: return
            if (slot.ticket === ticket && slot.call === call) slot.call = null
        }
    }

    fun cancel(key: String) {
        synchronized(slots) { slots.remove(key)?.call }?.cancel()
    }

    // Release the whole operation, not each HTTP exchange. A retry may already own this key.
    internal fun finish(ticket: Ticket) {
        val doomed = synchronized(slots) {
            if (slots[ticket.key]?.ticket !== ticket) return
            slots.remove(ticket.key)?.call
        }
        doomed?.cancel()
    }

    /** 阻塞的 HTTP 请求也要响应任务取消，且不能取消同一任务重试时换发的请求。 */
    suspend fun <T> cancelWithCoroutine(ticket: Ticket, block: suspend () -> T): T = coroutineScope {
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                finish(ticket)
            }
        }
        try {
            block()
        } finally {
            watcher.cancel()
        }
    }
}
