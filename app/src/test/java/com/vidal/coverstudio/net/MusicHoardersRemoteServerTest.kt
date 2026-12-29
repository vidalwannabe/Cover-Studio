package com.vidal.coverstudio.net

import java.io.BufferedInputStream
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicHoardersRemoteServerTest {

    @Test
    fun buildPickerUrlIncludesCleanedMetadataSourcesThemeAndRemoteParams() {
        val darkUrl = MusicHoardersRemoteServer.buildPickerUrl(
            artist = "Ed Sheeran feat. Khalid",
            album = "÷ (Deluxe)",
            port = 45678,
            darkTheme = true,
        )
        assertTrue(darkUrl.startsWith("https://covers.musichoarders.xyz/?"))
        assertTrue(darkUrl.contains("artist=Ed+Sheeran"))
        assertTrue(darkUrl.contains("album=%C3%B7"))
        assertTrue(darkUrl.contains("country=us"))
        assertTrue(darkUrl.contains("sources=applemusic"))
        assertTrue(darkUrl.contains("theme=dark"))
        assertTrue(darkUrl.contains("remote.port=45678"))
        assertTrue(darkUrl.contains("remote.agent=CoverStudio%2F1.0"))
        assertTrue(darkUrl.contains("remote.text="))

        val lightUrl = MusicHoardersRemoteServer.buildPickerUrl(
            artist = "SZA",
            album = "SOS",
            port = 12345,
            darkTheme = false,
        )
        assertTrue(lightUrl.contains("theme=light"))
        assertTrue(lightUrl.contains("remote.port=12345"))
    }

    @Test
    fun parseAnimatedPickAcceptsMp4AndRejectsStaticOrInvalid() {
        val validWithFormat = """
            {
              "action": "primary",
              "type": "pick",
              "source": "applemusic",
              "bigCoverUrl": "https://mvod.itunes.apple.com/itunes-assets/HLSVideo116/v4/demo.mp4",
              "smallCoverUrl": "https://mvod.itunes.apple.com/itunes-assets/HLSVideo116/v4/demo.mp4",
              "coverInfo": {"format": "mp4", "width": 1080, "height": 1080, "size": 24000000},
              "releaseInfo": {"title": "÷ (Deluxe)", "artist": "Ed Sheeran"}
            }
        """.trimIndent()
        val res1 = MusicHoardersRemoteServer.parseAnimatedPick(validWithFormat)
        assertTrue(res1 is PickValidation.Valid)
        val pick1 = (res1 as PickValidation.Valid).pick
        assertEquals("https://mvod.itunes.apple.com/itunes-assets/HLSVideo116/v4/demo.mp4", pick1.url)
        assertEquals(1080, pick1.width)
        assertEquals(1080, pick1.height)
        assertEquals("÷ (Deluxe)", pick1.title)
        assertEquals("Ed Sheeran", pick1.artist)

        val validByExtensionWithoutCoverInfo = """
            {"bigCoverUrl":"https://mvod.itunes.apple.com/itunes-assets/demo.mp4?token=1"}
        """.trimIndent()
        val res2 = MusicHoardersRemoteServer.parseAnimatedPick(validByExtensionWithoutCoverInfo)
        assertTrue(res2 is PickValidation.Valid)

        val staticJpg = """
            {
              "bigCoverUrl": "https://is1-ssl.mzstatic.com/image/thumb/x/3000x3000bb.jpg",
              "coverInfo": {"format": "jpg", "width": 3000, "height": 3000}
            }
        """.trimIndent()
        val rej1 = MusicHoardersRemoteServer.parseAnimatedPick(staticJpg)
        assertTrue(rej1 is PickValidation.Rejected)

        val httpUrl = """{"bigCoverUrl":"http://example.com/demo.mp4","coverInfo":{"format":"mp4"}}"""
        assertTrue(MusicHoardersRemoteServer.parseAnimatedPick(httpUrl) is PickValidation.Rejected)
        assertTrue(MusicHoardersRemoteServer.parseAnimatedPick("not json") is PickValidation.Rejected)
    }

    @Test
    fun serverHandlesCorsOptionsLifelineStaticRejectionAndAnimatedPick() {
        val pickedRef = AtomicReference<PickedAnimatedCover?>(null)
        val pickLatch = CountDownLatch(1)
        val server = MusicHoardersRemoteServer(
            onPick = {
                pickedRef.set(it)
                pickLatch.countDown()
            },
            timeoutMs = 15_000L,
        )
        try {
            assertTrue(server.port > 1024)

            // 1. OPTIONS preflight with Origin + Private Network header
            Socket("127.0.0.1", server.port).use { s ->
                s.soTimeout = 3000
                s.getOutputStream().write(
                    (
                        "OPTIONS /remote/pick HTTP/1.1\r\n" +
                            "Host: localhost:${server.port}\r\n" +
                            "Origin: https://covers.musichoarders.xyz\r\n" +
                            "Access-Control-Request-Private-Network: true\r\n\r\n"
                        ).toByteArray(Charsets.ISO_8859_1),
                )
                s.getOutputStream().flush()
                val optResp = s.getInputStream().readBytes().toString(Charsets.ISO_8859_1)
                assertTrue(optResp.startsWith("HTTP/1.1 204 No Content"))
                assertTrue(optResp.contains("Access-Control-Allow-Origin: https://covers.musichoarders.xyz"))
                assertTrue(optResp.contains("Access-Control-Allow-Private-Network: true"))
            }

            // 2. Open GET /lifeline and confirm headers arrive immediately while stream stays open
            val lifelineHeadersReady = CountDownLatch(1)
            val lifelineClosed = CountDownLatch(1)
            val lifelineBody = AtomicReference("")
            Thread {
                Socket("127.0.0.1", server.port).use { s ->
                    s.soTimeout = 5000
                    s.getOutputStream().write(
                        "GET /lifeline HTTP/1.1\r\nHost: localhost:${server.port}\r\n\r\n"
                            .toByteArray(Charsets.ISO_8859_1),
                    )
                    s.getOutputStream().flush()
                    val inp = BufferedInputStream(s.getInputStream())
                    val head = StringBuilder()
                    while (!head.endsWith("\r\n\r\n")) {
                        val b = inp.read()
                        if (b < 0) break
                        head.append(b.toChar())
                    }
                    if (head.toString().startsWith("HTTP/1.1 200 OK")) {
                        lifelineHeadersReady.countDown()
                    }
                    val rest = inp.readBytes().toString(Charsets.UTF_8)
                    lifelineBody.set(rest)
                    lifelineClosed.countDown()
                }
            }.start()
            assertTrue(lifelineHeadersReady.await(3, TimeUnit.SECONDS))

            // 3. Static image pick is rejected with 400 and keeps /lifeline open
            val staticPayload = """{"bigCoverUrl":"https://is1-ssl.mzstatic.com/a.jpg","coverInfo":{"format":"jpg"}}"""
            val conBad = (URL("http://127.0.0.1:${server.port}/remote/pick").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                outputStream.use { it.write(staticPayload.toByteArray(Charsets.UTF_8)) }
            }
            assertEquals(400, conBad.responseCode)
            val errText = conBad.errorStream.readBytes().toString(Charsets.UTF_8)
            assertTrue(errText.contains("MP4"))
            assertEquals(1L, pickLatch.count)
            assertEquals(1L, lifelineClosed.count)

            // 4. Animated MP4 pick succeeds with 200, triggers onPick, and closes /lifeline
            val mp4Payload = """
                {
                  "bigCoverUrl": "https://mvod.itunes.apple.com/itunes-assets/divide.mp4",
                  "coverInfo": {"format": "mp4", "width": 1080, "height": 1440},
                  "releaseInfo": {"title": "÷ (Deluxe)", "artist": "Ed Sheeran"}
                }
            """.trimIndent()
            val conOk = (URL("http://127.0.0.1:${server.port}/remote/pick").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                outputStream.use { it.write(mp4Payload.toByteArray(Charsets.UTF_8)) }
            }
            assertEquals(200, conOk.responseCode)
            assertEquals("ok", conOk.inputStream.readBytes().toString(Charsets.UTF_8))

            assertTrue(pickLatch.await(3, TimeUnit.SECONDS))
            val picked = pickedRef.get()!!
            assertEquals("https://mvod.itunes.apple.com/itunes-assets/divide.mp4", picked.url)
            assertEquals(1080, picked.width)
            assertEquals(1440, picked.height)

            assertTrue(lifelineClosed.await(3, TimeUnit.SECONDS))
            assertEquals("bye", lifelineBody.get())
        } finally {
            server.stop()
        }
    }

    @Test
    fun serverReportsWhenNobodyPicksInTime() {
        val timedOut = CountDownLatch(1)
        val server = MusicHoardersRemoteServer(onPick = {}, timeoutMs = 200L, onTimeout = { timedOut.countDown() })
        try {
            assertTrue(timedOut.await(3, TimeUnit.SECONDS))
        } finally {
            server.stop()
        }
    }
}
