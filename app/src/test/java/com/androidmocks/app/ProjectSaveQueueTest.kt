package com.androidmocks.app

import java.io.IOException
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private data class Snap(val id: String, val rev: Long, val data: String = "")
class ProjectSaveQueueTest {
@Test fun independentProjectsRetryAndPins() {
    var n = 0
    fun ok(v: Boolean) { check(v); n++ }
    val io = Executors.newSingleThreadScheduledExecutor()
    val written = mutableListOf<Snap>()
    val released = AtomicInteger()
    var fail = false
    val q = ProjectSaveQueue(io,Snap::id,Snap::rev,{ snap: Snap ->
        if (fail) throw IOException("disk full")
        written.add(snap)
    },10_000)
    fun pin() = AutoCloseable { released.incrementAndGet() }
    try {
        q.enqueue(Snap("a",1),pin()); q.enqueue(Snap("b",1),pin()); q.enqueue(Snap("a",2),pin())
        ok(q.flush("a").get(3,TimeUnit.SECONDS).isSuccess)
        ok(written == listOf(Snap("a",2))); ok(released.get()==2)
        ok(q.flush("b").get().isSuccess); ok(written.last()==Snap("b",1)); ok(released.get()==3)
        val errors=AtomicInteger()
        q.enqueue(Snap("a",1),pin()){if(it.isFailure)errors.incrementAndGet()}
        q.enqueue(Snap("a",2,"conflict"),pin()){if(it.isFailure)errors.incrementAndGet()}
        ok(q.flush("a").get().isSuccess); ok(errors.get()==2); ok(written.size==2); ok(released.get()==5)
        io.submit { fail=true }.get()
        q.enqueue(Snap("a",3),pin()){if(it.isFailure)errors.incrementAndGet()}
        ok(q.flush("a").get().isFailure); ok(released.get()==5); ok(errors.get()==3)
        ok(io.submit<Boolean>{runCatching{q.forget("a")}.isFailure}.get())
        io.submit{fail=false}.get()
        q.enqueue(Snap("a",4),pin())
        ok(q.flush("a").get().isSuccess); ok(written.last()==Snap("a",4)); ok(released.get()==7)
        io.submit{q.forget("a")}.get()
        q.enqueue(Snap("a",0),pin()); ok(q.flush("a").get().isSuccess);ok(written.last()==Snap("a",0));ok(released.get()==8)
        check(n == 20)
    } finally { io.shutdownNow() }
}
}
