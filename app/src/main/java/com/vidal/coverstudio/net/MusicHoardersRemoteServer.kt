package com.vidal.coverstudio.net

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLEncoder
import java.util.Collections
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject

data class PickedAnimatedCover(
    val url: String,
    val width: Int = 0,
    val height: Int = 0,
    val title: String? = null,
    val artist: String? = null,
) {
    val dimensionsLabel: String?
        get() = if (width > 0 && height > 0) "${width}×${height}" else null
}

internal sealed class PickValidation {
    data class Valid(val pick: PickedAnimatedCover) : PickValidation()
    data class Rejected(val message: String) : PickValidation()
}

/**
 * Loopback HTTP server implementing the official `covers.musichoarders.xyz` remote protocol
 * (`GET /lifeline`, `POST /remote/pick`, and CORS/Private-Network `OPTIONS` preflight).
 */
class MusicHoardersRemoteServer(
    private val onPick: (PickedAnimatedCover) -> Unit,
    private val timeoutMs: Long = 10 * 60_000L,
) {
    private val serverSocket: ServerSocket = bindLoopbackSocket()
    val port: Int = serverSocket.localPort

    private val stopped = AtomicBoolean(false)
    private val picked = AtomicBoolean(false)
    private val closeLatch = CountDownLatch(1)
    private val openSockets = Collections.synchronizedSet(HashSet<Socket>())
    private val workerPool = Executors.newCachedThreadPool(ThreadFactory { r ->
        Thread(r, "mh-remote-client").apply { isDaemon = true }
    })
    private val scheduler = Executors.newSingleThreadScheduledExecutor(ThreadFactory { r ->
        Thread(r, "mh-remote-timer").apply { isDaemon = true }
    })

    init {
        scheduler.schedule({ stop() }, timeoutMs, TimeUnit.MILLISECONDS)
        Thread({ acceptLoop() }, "mh-remote-accept").apply {
            isDaemon = true
            start()
        }
    }

    private fun acceptLoop() {
        while (!stopped.get() && !serverSocket.isClosed) {
            val client = try {
                serverSocket.accept()
            } catch (_: Throwable) {
                break
            }
            if (stopped.get()) {
                runCatching { client.close() }
                break
            }
            openSockets.add(client)
            workerPool.execute { handleClient(client) }
        }
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = 15_000
            val input = BufferedInputStream(socket.getInputStream())
            val out = socket.getOutputStream()
            val req = readHttpRequest(input) ?: return
            val origin = req.headers["origin"]

            when {
                req.method == "OPTIONS" -> {
                    writeResponse(
                        out = out,
                        status = "204 No Content",
                        origin = origin,
                        extraHeaders = listOf(
                            "Access-Control-Allow-Methods: GET, POST, OPTIONS",
                            "Access-Control-Allow-Headers: Content-Type",
                            "Access-Control-Max-Age: 600",
                        ),
                        body = ByteArray(0),
                    )
                }
                req.method == "GET" && req.path == "/lifeline" -> {
                    // /lifeline stays open until stop() or timeout; closing it signals the page to close.
                    socket.soTimeout = 0
                    val headers = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        appendCorsHeaders(origin)
                        append("Content-Type: text/plain; charset=utf-8\r\n")
                        append("Cache-Control: no-store\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    out.write(headers.toByteArray(Charsets.ISO_8859_1))
                    out.flush()
                    closeLatch.await(timeoutMs, TimeUnit.MILLISECONDS)
                    runCatching {
                        out.write("bye".toByteArray(Charsets.UTF_8))
                        out.flush()
                    }
                }
                req.method == "POST" && req.path == "/remote/pick" -> {
                    when (val validation = parseAnimatedPick(req.body)) {
                        is PickValidation.Rejected -> {
                            writeResponse(
                                out = out,
                                status = "400 Bad Request",
                                origin = origin,
                                contentType = "text/plain; charset=utf-8",
                                body = validation.message.toByteArray(Charsets.UTF_8),
                            )
                        }
                        is PickValidation.Valid -> {
                            writeResponse(
                                out = out,
                                status = "200 OK",
                                origin = origin,
                                contentType = "text/plain; charset=utf-8",
                                body = "ok".toByteArray(Charsets.UTF_8),
                            )
                            runCatching { socket.close() }
                            if (picked.compareAndSet(false, true)) {
                                runCatching { onPick(validation.pick) }
                                runCatching {
                                    scheduler.schedule({ stop() }, 150L, TimeUnit.MILLISECONDS)
                                }
                            }
                        }
                    }
                }
                else -> {
                    writeResponse(
                        out = out,
                        status = "404 Not Found",
                        origin = origin,
                        contentType = "text/plain; charset=utf-8",
                        body = "Not Found".toByteArray(Charsets.UTF_8),
                    )
                }
            }
        } catch (_: Throwable) {
        } finally {
            openSockets.remove(socket)
            runCatching { socket.close() }
        }
    }

    fun stop() {
        if (!stopped.compareAndSet(false, true)) return
        closeLatch.countDown()
        runCatching { serverSocket.close() }
        val snapshot = synchronized(openSockets) { openSockets.toList() }
        for (s in snapshot) {
            runCatching { s.close() }
        }
        runCatching { scheduler.shutdownNow() }
        runCatching { workerPool.shutdownNow() }
    }

    private data class HttpRequest(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: String,
    )

    private fun readHttpRequest(input: BufferedInputStream): HttpRequest? {
        val headerBuf = ByteArrayOutputStream()
        var matched = 0
        while (headerBuf.size() < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b < 0) return null
            headerBuf.write(b)
            matched = when (matched) {
                0 -> if (b == '\r'.code) 1 else 0
                1 -> if (b == '\n'.code) 2 else if (b == '\r'.code) 1 else 0
                2 -> if (b == '\r'.code) 3 else 0
                3 -> if (b == '\n'.code) 4 else if (b == '\r'.code) 1 else 0
                else -> 0
            }
            if (matched == 4) break
        }
        if (matched != 4) return null

        val headerText = headerBuf.toByteArray().toString(Charsets.ISO_8859_1)
        val lines = headerText.split("\r\n")
        val requestLine = lines.firstOrNull()?.trim().orEmpty()
        val parts = requestLine.split(' ')
        if (parts.size < 2) return null
        val method = parts[0].uppercase(Locale.ROOT)
        val path = parts[1].substringBefore('?')

        val headers = HashMap<String, String>()
        for (i in 1 until lines.size) {
            val line = lines[i]
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) {
                headers[line.substring(0, colon).trim().lowercase(Locale.ROOT)] =
                    line.substring(colon + 1).trim()
            }
        }

        val body = if (method == "POST") {
            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            if (contentLength < 0 || contentLength > MAX_BODY_BYTES) return null
            if (contentLength == 0) {
                ""
            } else {
                val buf = ByteArray(contentLength)
                var read = 0
                while (read < contentLength) {
                    val n = input.read(buf, read, contentLength - read)
                    if (n <= 0) return null
                    read += n
                }
                buf.toString(Charsets.UTF_8)
            }
        } else {
            ""
        }

        return HttpRequest(method, path, headers, body)
    }

    private fun StringBuilder.appendCorsHeaders(origin: String?) {
        val allowOrigin = origin?.takeIf { it == ALLOWED_ORIGIN } ?: "*"
        append("Access-Control-Allow-Origin: ").append(allowOrigin).append("\r\n")
        append("Access-Control-Allow-Private-Network: true\r\n")
        append("Vary: Origin\r\n")
    }

    private fun writeResponse(
        out: OutputStream,
        status: String,
        origin: String?,
        contentType: String? = null,
        extraHeaders: List<String> = emptyList(),
        body: ByteArray,
    ) {
        val head = buildString {
            append("HTTP/1.1 ").append(status).append("\r\n")
            appendCorsHeaders(origin)
            if (contentType != null) append("Content-Type: ").append(contentType).append("\r\n")
            for (h in extraHeaders) append(h).append("\r\n")
            append("Content-Length: ").append(body.size).append("\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(head.toByteArray(Charsets.ISO_8859_1))
        if (body.isNotEmpty()) out.write(body)
        out.flush()
    }

    companion object {
        private const val ALLOWED_ORIGIN = "https://covers.musichoarders.xyz"
        private const val MAX_HEADER_BYTES = 32 * 1024
        private const val MAX_BODY_BYTES = 1024 * 1024

        private fun bindLoopbackSocket(): ServerSocket {
            val loopback = InetAddress.getLoopbackAddress()
            val first = ServerSocket(0, 16, loopback)
            if (first.localPort > 1024) return first
            val second = ServerSocket(0, 16, loopback)
            runCatching { first.close() }
            return second
        }

        fun buildPickerUrl(
            artist: String,
            album: String,
            port: Int,
            darkTheme: Boolean,
            country: String = "us",
            agent: String = "ArtworkFetcher/1.0",
            text: String = "Tap an animated cover (MP4) to download it in Artwork Fetcher",
        ): String {
            val params = buildList {
                val art = AlbumQueryUtil.mainArtist(artist).ifBlank { artist.trim() }
                val alb = AlbumQueryUtil.cleanAlbum(album).ifBlank { album.trim() }
                if (art.isNotEmpty()) add("artist" to art)
                if (alb.isNotEmpty()) add("album" to alb)
                if (country.isNotBlank()) add("country" to country.trim().lowercase(Locale.ROOT))
                add("sources" to "applemusic")
                add("theme" to if (darkTheme) "dark" else "light")
                add("remote.port" to port.toString())
                add("remote.agent" to agent)
                add("remote.text" to text)
            }
            val query = params.joinToString("&") { (k, v) ->
                "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
            }
            return "$ALLOWED_ORIGIN/?$query"
        }

        internal fun parseAnimatedPick(body: String): PickValidation {
            val json = runCatching { JSONObject(body) }.getOrNull()
                ?: return PickValidation.Rejected("Invalid cover selection payload.")
            val url = json.optNonBlank("bigCoverUrl") ?: json.optNonBlank("smallCoverUrl")
            if (url.isNullOrBlank() || !url.startsWith("https://", ignoreCase = true)) {
                return PickValidation.Rejected("No animated cover URL found.")
            }
            val coverInfo = json.optJSONObject("coverInfo")
            val format = coverInfo?.optNonBlank("format")
            val width = coverInfo?.optInt("width", 0) ?: 0
            val height = coverInfo?.optInt("height", 0) ?: 0
            val cleanUrl = url.substringBefore('?').substringBefore('#')
            val isMp4 = format.equals("mp4", ignoreCase = true) || cleanUrl.endsWith(".mp4", ignoreCase = true)
            if (!isMp4) {
                return PickValidation.Rejected("Please pick an animated cover (MP4).")
            }
            val releaseInfo = json.optJSONObject("releaseInfo")
            return PickValidation.Valid(
                PickedAnimatedCover(
                    url = url,
                    width = width,
                    height = height,
                    title = releaseInfo?.optNonBlank("title"),
                    artist = releaseInfo?.optNonBlank("artist"),
                ),
            )
        }
    }
}
