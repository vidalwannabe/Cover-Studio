package com.vidal.coverstudio.net

import java.io.File
import java.io.FileOutputStream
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
    const val USER_AGENT = "CoverStudio/0.1 (https://github.com/vidalwannabe)"

    fun pacer(intervalMs: Long): (() -> Boolean) -> Unit {
        val lock = Any()
        var last = 0L
        return { isCancelled ->
            synchronized(lock) {
                while (true) {
                    if (isCancelled()) throw IOException("Cancelled")
                    val wait = intervalMs - (System.currentTimeMillis() - last)
                    if (wait <= 0L) break
                    Thread.sleep(minOf(wait, 100L))
                }
                last = System.currentTimeMillis()
            }
        }
    }

    private fun openFollowingRedirects(
        startUrl: String,
        userAgent: String,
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
                con.setRequestProperty("User-Agent", userAgent)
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
        userAgent: String = USER_AGENT,
        label: String = "HTTP",
        pace: (() -> Boolean) -> Unit = {},
        connectTimeoutMs: Int = 20_000,
        readTimeoutMs: Int = 30_000,
        isCancelled: () -> Boolean = { false },
    ): ByteArray? {
        pace(isCancelled)
        val con = openFollowingRedirects(url, userAgent, connectTimeoutMs, readTimeoutMs, isCancelled)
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
        userAgent: String = USER_AGENT,
        connectTimeoutMs: Int = 15_000,
        readTimeoutMs: Int = 20_000,
        isCancelled: () -> Boolean = { false },
    ): ByteArray? {
        val con = openFollowingRedirects(
            url, userAgent, connectTimeoutMs, readTimeoutMs, isCancelled,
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
        userAgent: String = USER_AGENT,
        label: String = "HTTP",
        pace: (() -> Boolean) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): String? = getBytes(url, userAgent, label, pace, isCancelled = isCancelled)?.toString(Charsets.UTF_8)

    fun downloadToFile(
        url: String,
        destFile: File,
        userAgent: String = USER_AGENT,
        label: String = "Download",
        onProgress: (Long, Long) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false },
    ) {
        destFile.parentFile?.mkdirs()
        FileOutputStream(destFile).use { out ->
            streamUrl(url, out, userAgent, label, onProgress, isCancelled)
        }
    }

    fun appendUrlToStream(
        url: String,
        out: OutputStream,
        userAgent: String = USER_AGENT,
        label: String = "Segment",
        isCancelled: () -> Boolean = { false },
    ): Long = streamUrl(url, out, userAgent, label, { _, _ -> }, isCancelled)

    private fun streamUrl(
        url: String,
        out: OutputStream,
        userAgent: String,
        label: String,
        onProgress: (Long, Long) -> Unit,
        isCancelled: () -> Boolean,
    ): Long {
        val con = openFollowingRedirects(url, userAgent, 25_000, 60_000, isCancelled)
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
                    onProgress(written, total)
                }
            }
            return written
        } finally {
            runCatching { con.disconnect() }
        }
    }
}
