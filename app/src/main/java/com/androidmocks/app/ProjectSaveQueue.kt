package com.androidmocks.app

import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** Per-project coalescing on the same serial I/O lane as storage. A pin handed to this
 * queue remains owned until the newest corresponding snapshot is committed, or superseded
 * by a successful newer snapshot. Failure retains the latest snapshot and its pins.
 * Callbacks execute on the I/O lane; callers marshal UI work to the main thread.
 */
internal class ProjectSaveQueue<T>(private val io: ScheduledExecutorService,
    private val projectId: (T) -> String, private val revision: (T) -> Long,
    private val write: (T) -> Unit, private val debounceMs: Long = 400L) {
    init { require(debounceMs in 0..10_000) }
    private class Pending<T>(var value: T, val pins: MutableList<AutoCloseable>,
        var completed: (Result<Unit>) -> Unit, var timer: ScheduledFuture<*>? = null)
    // Confined to the single I/O executor. No state is read or written on the UI thread.
    private val pending = mutableMapOf<String, Pending<T>>()
    private val committed = mutableMapOf<String, T>()

    /** Ownership of pin transfers only after executor accepts this operation. */
    fun enqueue(value: T,pin: AutoCloseable? = null,accept: ()->Boolean = { true },
        completed: (Result<Unit>) -> Unit = {}) {
        val id = projectId(value)
        io.execute {
            if (!accept()) {
                runCatching { pin?.close() }
                notify(completed,Result.failure(IllegalStateException("Editor session cannot save this revision")))
                return@execute
            }
            val old = pending[id]
            val latest = old?.value ?: committed[id]
            if (latest != null && (revision(value) < revision(latest) ||
                    revision(value) == revision(latest) && value != latest)) {
                pin?.close()
                notify(completed, Result.failure(IllegalArgumentException("Stale or conflicting queued revision")))
                return@execute
            }
            if (old != null) {
                old.timer?.cancel(false)
                // Previous callback is intentionally superseded, not falsely reported as saved.
                old.value = value
                old.completed = completed
                pin?.let(old.pins::add)
            } else {
                pending[id] = Pending(value, mutableListOf<AutoCloseable>().apply { pin?.let(::add) }, completed)
            }
            val current = requireNotNull(pending[id])
            current.timer = io.schedule({ drain(id) }, debounceMs, TimeUnit.MILLISECONDS)
        }
    }

    /** Non-blocking barrier: use before recreation loads or explicit user save. */
    fun flush(id: String) = io.submit<Result<Unit>> { drain(id) }

    /** Must be called only from the same serial executor. Does not wait on another future. */
    fun drain(id: String): Result<Unit> {
        val entry = pending[id] ?: return Result.success(Unit)
        entry.timer?.cancel(false)
        entry.timer = null
        val result = try { write(entry.value); Result.success(Unit) }
            catch (failure: Exception) { Result.failure(failure) }
        if (result.isSuccess) {
            committed[id] = entry.value
            pending.remove(id)
            entry.pins.forEach { pin -> try { pin.close() } catch (_: Exception) { /* keep committed result */ } }
        }
        val observer = entry.completed
        entry.completed = {}
        notify(observer, result)
        return result
    }

    /** Observe an already accepted edit on the storage lane without forcing publication. */
    fun pendingValue(id:String):T? = pending[id]?.value

    /** Call only on the serial I/O lane. Recovery must not reuse an already issued revision. */
    fun committedValue(id: String): T? = committed[id]
    fun committedRevision(id: String): Long? = committedValue(id)?.let(revision)

    /** Delete must never race a pending save; caller runs this on the serial I/O lane. */
    fun forget(id: String) {
        check(pending[id] == null) { "Flush pending project before deletion" }
        committed.remove(id)
    }

    private fun notify(callback: (Result<Unit>) -> Unit, result: Result<Unit>) {
        try { callback(result) } catch (_: Exception) { /* UI observer cannot corrupt storage */ }
    }
}
