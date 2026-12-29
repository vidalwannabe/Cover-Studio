package com.vidal.coverstudio.cover

import com.vidal.coverstudio.net.Net
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap

/**
 * Bytes fetched while showing the pick grid (to read each cover's real size),
 * reused when the user picks one so the save starts without a second download.
 * Bounded by a 24 MB LRU budget and deduplicates concurrent fetches for the same URL.
 */
object StaticPrefetch {
    private const val MAX_BYTES = 24 * 1024 * 1024
    private val lock = Any()
    private val cache = LinkedHashMap<String, ByteArray>(16, 0.75f, true)
    private val inFlight = ConcurrentHashMap<String, CompletableFuture<ByteArray?>>()
    private var totalBytes = 0

    fun fetch(url: String, label: String): ByteArray? {
        synchronized(lock) { cache[url] }?.let { return it }
        var created = false
        val future = inFlight.computeIfAbsent(url) {
            created = true
            CompletableFuture()
        }
        if (!created) return runCatching { future.get() }.getOrNull()
        return try {
            Net.getBytes(url, label = label).also { data ->
                if (data != null && data.size <= MAX_BYTES / 2) put(url, data)
                future.complete(data)
            }
        } catch (t: Throwable) {
            future.complete(null)
            throw t
        } finally {
            inFlight.remove(url, future)
        }
    }

    private fun put(url: String, data: ByteArray) = synchronized(lock) {
        cache.put(url, data)?.let { totalBytes -= it.size }
        totalBytes += data.size
        val oldestFirst = cache.values.iterator()
        while (totalBytes > MAX_BYTES && oldestFirst.hasNext()) {
            totalBytes -= oldestFirst.next().size
            oldestFirst.remove()
        }
    }

    fun take(url: String): ByteArray? = synchronized(lock) {
        cache.remove(url)?.also { totalBytes -= it.size }
    }

    fun clear() = synchronized(lock) {
        cache.clear()
        totalBytes = 0
    }
}
