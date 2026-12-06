package com.vidal.coverstudio.media

import android.graphics.Bitmap
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Converts a local MP4 file to an animated WebP file using MediaCodec sequential decoding
 * (with MediaMetadataRetriever fallback) and [AnimatedWebpMuxer].
 */
object Mp4ToWebpConverter {
    private const val TARGET_FPS = 15
    private const val STEP_US = 1_000_000L / TARGET_FPS
    private const val MAX_DURATION_US = 30_000_000L
    private const val MAX_WEBP_DIM = 1080
    private const val WEBP_QUALITY = 80

    fun convert(
        mp4File: File,
        webpOut: File,
        maxDimension: Int = MAX_WEBP_DIM,
        onProgress: (Float) -> Unit,
        isCancelled: () -> Boolean,
    ) {
        val decoded = try {
            decodeWithMediaCodec(mp4File, maxDimension, onProgress, isCancelled)
        } catch (e: Exception) {
            if (isCancelled()) throw e
            null
        } ?: decodeWithRetriever(mp4File, maxDimension, onProgress, isCancelled)
        if (isCancelled()) throw IOException("Cancelled")
        if (decoded.frames.isEmpty()) error("Could not decode any video frames from MP4")

        val (outW, outH, encodedFrames) = decoded
        webpOut.parentFile?.mkdirs()
        FileOutputStream(webpOut).use { fos ->
            AnimatedWebpMuxer.write(outW, outH, loopCount = 0, frames = encodedFrames, out = fos)
        }
        onProgress(1f)
    }

    private data class DecodedSet(
        val width: Int,
        val height: Int,
        val frames: List<AnimatedWebpMuxer.Frame>,
    )

    private fun decodeWithMediaCodec(
        mp4File: File,
        maxDimension: Int,
        onProgress: (Float) -> Unit,
        isCancelled: () -> Boolean,
    ): DecodedSet? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(mp4File.absolutePath)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) {
                    trackIndex = i
                    format = f
                    break
                }
            }
            if (trackIndex < 0 || format == null) return null
            extractor.selectTrack(trackIndex)

            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION).coerceIn(STEP_US, MAX_DURATION_US)
            } else {
                10_000_000L
            }
            val srcW = format.getInteger(MediaFormat.KEY_WIDTH)
            val srcH = format.getInteger(MediaFormat.KEY_HEIGHT)
            val (outW, outH) = targetDimensions(srcW, srcH, maxDimension)

            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var nextCaptureUs = 0L
            var lastPtsUs = 0L
            val argb = IntArray(outW * outH)
            val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val frames = mutableListOf<AnimatedWebpMuxer.Frame>()
            val timestamps = mutableListOf<Long>()

            while (!outputDone) {
                if (isCancelled()) throw IOException("Cancelled")
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(buf, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val pts = extractor.sampleTime
                            codec.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                            if (pts > MAX_DURATION_US) {
                                inputDone = true
                            } else {
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                if (outIdx >= 0) {
                    var image: Image? = null
                    try {
                        val eos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        if (info.size > 0 && info.presentationTimeUs >= nextCaptureUs && info.presentationTimeUs <= MAX_DURATION_US) {
                            image = codec.getOutputImage(outIdx)
                            if (image != null) {
                                yuvImageToScaledArgb(image, argb, outW, outH)
                                bitmap.setPixels(argb, 0, outW, 0, 0, outW, outH)
                                val webpBytes = compressWebp(bitmap)
                                frames += AnimatedWebpMuxer.Frame(webpBytes, durationMs = (STEP_US / 1000L).toInt())
                                timestamps += info.presentationTimeUs
                                nextCaptureUs = info.presentationTimeUs + STEP_US
                                lastPtsUs = info.presentationTimeUs
                                onProgress((lastPtsUs.toFloat() / durationUs.toFloat()).coerceIn(0f, 0.95f))
                            }
                        }
                        if (eos) outputDone = true
                    } finally {
                        try { image?.close() } catch (_: Exception) { }
                        codec.releaseOutputBuffer(outIdx, false)
                    }
                }
            }
            bitmap.recycle()
            if (frames.isEmpty()) return null
            val adjusted = applyFrameDurations(frames, timestamps)
            return DecodedSet(outW, outH, adjusted)
        } finally {
            try { codec?.stop() } catch (_: Exception) { }
            try { codec?.release() } catch (_: Exception) { }
            try { extractor.release() } catch (_: Exception) { }
        }
    }

    private fun decodeWithRetriever(
        mp4File: File,
        maxDimension: Int,
        onProgress: (Float) -> Unit,
        isCancelled: () -> Boolean,
    ): DecodedSet {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(mp4File.absolutePath)
            val durMs = (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 5000L)
                .coerceIn(100L, 30_000L)
            val srcW = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 768
            val srcH = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 768
            val (outW, outH) = targetDimensions(srcW, srcH, maxDimension)
            val stepMs = 1000L / TARGET_FPS
            val count = (durMs / stepMs).toInt().coerceAtLeast(1)
            val frames = ArrayList<AnimatedWebpMuxer.Frame>(count)
            for (i in 0 until count) {
                if (isCancelled()) throw IOException("Cancelled")
                val timeUs = i * stepMs * 1000L
                val bmp = if (Build.VERSION.SDK_INT >= 27) {
                    r.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST, outW, outH)
                } else {
                    r.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)?.let { raw ->
                        if (raw.width == outW && raw.height == outH) raw
                        else Bitmap.createScaledBitmap(raw, outW, outH, true).also { raw.recycle() }
                    }
                }
                if (bmp != null) {
                    frames += AnimatedWebpMuxer.Frame(compressWebp(bmp), stepMs.toInt())
                    bmp.recycle()
                }
                onProgress(((i + 1).toFloat() / count.toFloat()).coerceIn(0f, 0.95f))
            }
            return DecodedSet(outW, outH, frames)
        } finally {
            try { r.release() } catch (_: Exception) { }
        }
    }

    private fun applyFrameDurations(
        frames: List<AnimatedWebpMuxer.Frame>,
        timestampsUs: List<Long>,
    ): List<AnimatedWebpMuxer.Frame> {
        if (frames.size <= 1) return frames
        val defaultMs = (STEP_US / 1000L).toInt()
        return frames.mapIndexed { idx, f ->
            val durMs = if (idx < timestampsUs.lastIndex) {
                ((timestampsUs[idx + 1] - timestampsUs[idx]) / 1000L).toInt().coerceIn(20, 1000)
            } else {
                defaultMs
            }
            f.copy(durationMs = durMs)
        }
    }

    private fun targetDimensions(srcW: Int, srcH: Int, maxDim: Int): Pair<Int, Int> {
        val maxSide = maxOf(srcW, srcH)
        if (maxSide <= maxDim) return (srcW and 1.inv()).coerceAtLeast(2) to (srcH and 1.inv()).coerceAtLeast(2)
        val scale = maxDim.toFloat() / maxSide.toFloat()
        val w = ((srcW * scale).toInt() and 1.inv()).coerceAtLeast(2)
        val h = ((srcH * scale).toInt() and 1.inv()).coerceAtLeast(2)
        return w to h
    }

    @Suppress("DEPRECATION")
    private fun compressWebp(bitmap: Bitmap): ByteArray {
        val baos = ByteArrayOutputStream(32 * 1024)
        val fmt = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
        bitmap.compress(fmt, WEBP_QUALITY, baos)
        return baos.toByteArray()
    }

    private fun yuvImageToScaledArgb(image: Image, outArgb: IntArray, dstW: Int, dstH: Int) {
        val crop = image.cropRect
        val srcW = crop.width()
        val srcH = crop.height()
        val planes = image.planes
        val yBuf = planes[0].buffer
        val uBuf = planes[1].buffer
        val vBuf = planes[2].buffer
        val yRow = planes[0].rowStride
        val yPix = planes[0].pixelStride
        val uRow = planes[1].rowStride
        val uPix = planes[1].pixelStride
        val vRow = planes[2].rowStride
        val vPix = planes[2].pixelStride

        for (dy in 0 until dstH) {
            val sy = crop.top + (dy * srcH) / dstH
            val yBase = sy * yRow
            val uvBaseY = sy ushr 1
            val uBase = uvBaseY * uRow
            val vBase = uvBaseY * vRow
            val outRow = dy * dstW
            for (dx in 0 until dstW) {
                val sx = crop.left + (dx * srcW) / dstW
                val y = (yBuf.get(yBase + sx * yPix).toInt() and 0xFF) - 16
                val uvX = sx ushr 1
                val u = (uBuf.get(uBase + uvX * uPix).toInt() and 0xFF) - 128
                val v = (vBuf.get(vBase + uvX * vPix).toInt() and 0xFF) - 128

                val c = if (y < 0) 0 else y
                val r = (298 * c + 409 * v + 128) shr 8
                val g = (298 * c - 100 * u - 208 * v + 128) shr 8
                val b = (298 * c + 516 * u + 128) shr 8

                val rc = if (r < 0) 0 else if (r > 255) 255 else r
                val gc = if (g < 0) 0 else if (g > 255) 255 else g
                val bc = if (b < 0) 0 else if (b > 255) 255 else b
                outArgb[outRow + dx] = (0xFF shl 24) or (rc shl 16) or (gc shl 8) or bc
            }
        }
    }
}
