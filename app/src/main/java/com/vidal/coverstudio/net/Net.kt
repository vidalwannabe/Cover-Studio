package com.vidal.coverstudio.net

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

class HttpStatusException(val code: Int, message: String) : IOException(message)

internal fun JSONObject.optNonBlank(k: String): String? =
    if (isNull(k)) null else optString(k).takeIf { it.isNotBlank() }

/**
 * Lightweight HTTP client with explicit 301/302/303/307/308 redirect following
 * (required for coverartarchive.org -> archive.org 307 redirects) and cancellation checks.
 */
object Net {
    private const val USER_AGENT = "CoverStudio/0.1 (https://github.com/vidalwannabe)"

    /** Keeps calls at least [intervalMs] apart; safe to share between threads. */
    fun pacer(intervalMs: Long): (() -> Boolean) -> Unit {
        val lock = Any()
        var last = System.nanoTime() - intervalMs * 1_000_000
        return { isCancelled ->
            synchronized(lock) {
                while (true) {
                    if (isCancelled()) throw IOException("Cancelled")
                    val wait = intervalMs - (System.nanoTime() - last) / 1_000_000
                    if (wait <= 0L) break
                    Thread.sleep(minOf(wait, 100L))
                }
                last = System.nanoTime()
            }
        }
    }

    private fun openFollowingRedirects(
        startUrl: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        isCancelled: () -> Boolean,
        headers: Map<String, String> = emptyMap(),
    ): HttpURLConnection {
        var current = startUrl
        for (hop in 0 until 6) {
            if (isCancelled()) throw IOException("Cancelled")
            val con = URL(current).openConnection() as HttpURLConnection
            try {
                con.instanceFollowRedirects = false
                con.setRequestProperty("User-Agent", USER_AGENT)
                con.connectTimeout = connectTimeoutMs
                con.readTimeout = readTimeoutMs
                for ((k, v) in headers) con.setRequestProperty(k, v)
                val code = con.responseCode
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    val loc = con.getHeaderField("Location")
                    con.disconnect()
                    if (loc.isNullOrBlank()) throw HttpStatusException(code, "Redirect without Location")
                    current = URL(URL(current), loc).toString()
                    continue
                }
                return con
            } catch (t: Throwable) {
                runCatching { con.disconnect() }
                throw t
            }
        }
        throw IOException("Too many redirects for $startUrl")
    }

    fun getBytes(
        url: String,
        label: String = "HTTP",
        pace: (() -> Boolean) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): ByteArray? {
        pace(isCancelled)
        val con = openFollowingRedirects(url, 20_000, 30_000, isCancelled)
        try {
            return when (val code = con.responseCode) {
                200 -> con.inputStream.use { it.readBytes() }
                404 -> null
                else -> throw HttpStatusException(code, "$label returned HTTP $code")
            }
        } finally {
            runCatching { con.disconnect() }
        }
    }

    /**
     * Reads at most [maxBytes] from the start of [url], enough for an image's width and height.
     * Asks for a byte range; a server that ignores it sends the whole file and gets cut off.
     * Returns null on 404.
     */
    fun getHead(
        url: String,
        maxBytes: Int,
        label: String = "HTTP",
        isCancelled: () -> Boolean = { false },
    ): ByteArray? {
        val con = openFollowingRedirects(
            url, 15_000, 20_000, isCancelled,
            headers = mapOf("Range" to "bytes=0-${maxBytes - 1}"),
        )
        try {
            return when (val code = con.responseCode) {
                200, 206 -> con.inputStream.use { input ->
                    val buf = ByteArray(maxBytes)
                    var n = 0
                    while (n < maxBytes) {
                        if (isCancelled()) throw IOException("Cancelled")
                        val r = input.read(buf, n, maxBytes - n)
                        if (r <= 0) break
                        n += r
                    }
                    buf.copyOf(n)
                }
                404 -> null
                else -> throw HttpStatusException(code, "$label returned HTTP $code")
            }
        } finally {
            runCatching { con.disconnect() }
        }
    }

    fun getText(
        url: String,
        label: String = "HTTP",
        pace: (() -> Boolean) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): String? = getBytes(url, label, pace, isCancelled)?.toString(Charsets.UTF_8)

    /** Downloads [url] into [destFile]; [onProgress] gets 0..1, and nothing when the size is unknown. */
    fun downloadToFile(
        url: String,
        destFile: File,
        label: String,
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ) {
        destFile.parentFile?.mkdirs()
        destFile.outputStream().use { appendTo(it, url, label, onProgress, isCancelled) }
    }

    /** Copies the body of [url] to the end of [out], without closing it. */
    fun appendTo(
        out: OutputStream,
        url: String,
        label: String,
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ) {
        val con = openFollowingRedirects(url, 25_000, 60_000, isCancelled)
        try {
            val code = con.responseCode
            if (code != 200) throw HttpStatusException(code, "$label returned HTTP $code")
            val total = con.contentLengthLong
            val buf = ByteArray(16 * 1024)
            var written = 0L
            con.inputStream.use { input ->
                while (true) {
                    if (isCancelled()) throw IOException("Cancelled")
                    val n = input.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    written += n
                    if (total > 0) onProgress((written.toFloat() / total).coerceIn(0f, 1f))
                }
            }
            if (total > 0 && written != total) throw IOException("$label download was cut short")
        } finally {
            runCatching { con.disconnect() }
        }
    }
}
