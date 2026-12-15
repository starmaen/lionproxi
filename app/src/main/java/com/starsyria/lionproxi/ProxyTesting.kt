package com.starsyria.lionproxi

import kotlinx.coroutines.flow.update
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** Tests many proxies in parallel (free lists can have hundreds) and feeds results to the clean-up logic. */
object ProxyTesting {
    data class Summary(val ok: Int, val failed: Int, val excluded: Int, val deleted: Int)

    fun testAll(list: List<ProxyProfile>, onProgress: (done: Int, total: Int) -> Unit): Summary {
        if (list.isEmpty()) return Summary(0, 0, 0, 0)
        val disabledBefore = Store.profiles.value.count { it.disabled }
        val trashBefore = Store.trash.value.size
        val pool = Executors.newFixedThreadPool(minOf(16, list.size))
        val done = AtomicInteger(0)
        val ok = AtomicInteger(0)
        val failed = AtomicInteger(0)
        val futures = list.map { p ->
            pool.submit {
                val r = try {
                    ProxyTester.test(p)
                } catch (e: Throwable) {
                    ProxyTester.Result(false, e.message ?: "")
                }
                Store.recordTest(p.id, r)
                VpnState.latency.update { it + (p.id to (if (r.ok) r.ms else -1L)) }
                if (r.ok) ok.incrementAndGet() else failed.incrementAndGet()
                onProgress(done.incrementAndGet(), list.size)
            }
        }
        futures.forEach { runCatching { it.get() } }
        pool.shutdown()
        val deleted = (Store.trash.value.size - trashBefore).coerceAtLeast(0)
        val excluded = (Store.profiles.value.count { it.disabled } - disabledBefore).coerceAtLeast(0) + deleted
        return Summary(ok.get(), failed.get(), excluded, deleted)
    }
}
