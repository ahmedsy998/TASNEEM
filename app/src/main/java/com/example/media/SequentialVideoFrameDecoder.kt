package com.example.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.view.Surface
import java.io.File

/**
 * Monotonic sequential hardware MediaCodec video decoder outputting directly to an
 * OpenGL ES SurfaceTexture (via [outputSurface]).
 *
 * Unlike MediaMetadataRetriever.getFrameAtTime(OPTION_CLOSEST), which forces full backward
 * I-frame re-decoding and Bitmap allocation on every single output frame, this decoder advances
 * forward in stream order without seeking — only seeking back to 0 when a background video loops.
 */
class SequentialVideoFrameDecoder(
    private val context: Context,
    private val uri: Uri,
    private val outputSurface: Surface,
    private val compositor: EglVideoCompositor
) {
    private val extractor = MediaExtractor()
    private var decoder: MediaCodec? = null
    private val bufferInfo = MediaCodec.BufferInfo()

    var displayWidth: Int = 1080
        private set
    var displayHeight: Int = 1920
        private set
    var durationMs: Long = 0L
        private set

    private var extractorInputDone = false
    private var decoderOutputEos = false
    private var lastRenderedSourcePtsUs: Long = -1L
    private var hasRenderedAtLeastOneFrame = false

    fun prepare(): Boolean {
        return try {
            var rotationDeg = 0
            val retr = MediaMetadataRetriever()
            try {
                if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                    retr.setDataSource(File(uri.path!!).absolutePath)
                } else {
                    retr.setDataSource(context, uri)
                }
                rotationDeg = retr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                durationMs = retr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            } catch (_: Exception) {
            } finally {
                try { retr.release() } catch (_: Exception) {}
            }

            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                extractor.setDataSource(File(uri.path!!).absolutePath)
            } else {
                extractor.setDataSource(context, uri, null)
            }

            var videoTrackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("video/")) {
                    videoTrackIndex = i
                    format = fmt
                    break
                }
            }
            if (videoTrackIndex < 0 || format == null) return false

            extractor.selectTrack(videoTrackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return false

            val rawW = if (format.containsKey(MediaFormat.KEY_WIDTH)) format.getInteger(MediaFormat.KEY_WIDTH) else 1080
            val rawH = if (format.containsKey(MediaFormat.KEY_HEIGHT)) format.getInteger(MediaFormat.KEY_HEIGHT) else 1920
            if (rotationDeg == 0 && format.containsKey(MediaFormat.KEY_ROTATION)) {
                rotationDeg = format.getInteger(MediaFormat.KEY_ROTATION)
            }
            if (durationMs <= 0L && format.containsKey(MediaFormat.KEY_DURATION)) {
                durationMs = (format.getLong(MediaFormat.KEY_DURATION) / 1000L).coerceAtLeast(0L)
            }

            val rotated = (rotationDeg % 180) != 0
            displayWidth = if (rotated) rawH else rawW
            displayHeight = if (rotated) rawW else rawH

            decoder = MediaCodec.createDecoderByType(mime).apply {
                configure(format, outputSurface, null, 0)
                start()
            }
            true
        } catch (_: Exception) {
            release()
            false
        }
    }

    /**
     * Advances the decoder monotonically to [targetVideoUs] and updates [compositor]'s OES texture.
     * If [targetVideoUs] wrapped around for a background loop, seeks cleanly to 0 once.
     */
    fun decodeFrameAtUs(targetVideoUs: Long): Boolean {
        val codec = decoder ?: return false

        // Loop wrap detection: only seek back to 0 when the background video restarts
        if (hasRenderedAtLeastOneFrame && targetVideoUs < lastRenderedSourcePtsUs - 50_000L) {
            try {
                extractor.seekTo(0L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                codec.flush()
                compositor.resetPendingVideoFrameFlag()
                extractorInputDone = false
                decoderOutputEos = false
                lastRenderedSourcePtsUs = -1L
            } catch (_: Exception) {
                return hasRenderedAtLeastOneFrame
            }
        }

        // If the already-latched frame already covers targetVideoUs (e.g. 24fps source in 30fps output),
        // reuse the current GPU texture cleanly without dropping or re-decoding.
        if (hasRenderedAtLeastOneFrame && !decoderOutputEos && lastRenderedSourcePtsUs >= targetVideoUs) {
            return true
        }

        if (decoderOutputEos) {
            return hasRenderedAtLeastOneFrame
        }

        var iterations = 0
        val maxIterations = 600
        while (!decoderOutputEos && iterations < maxIterations) {
            iterations++
            if (!extractorInputDone) {
                val inIdx = codec.dequeueInputBuffer(5_000L)
                if (inIdx >= 0) {
                    val inBuf = codec.getInputBuffer(inIdx)
                    if (inBuf != null) {
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(
                                inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            extractorInputDone = true
                        } else {
                            val pts = extractor.sampleTime.coerceAtLeast(0L)
                            codec.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                            extractor.advance()
                        }
                    }
                }
            }

            val outIdx = codec.dequeueOutputBuffer(bufferInfo, 5_000L)
            when {
                outIdx >= 0 -> {
                    val isEos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    val pts = bufferInfo.presentationTimeUs
                    val shouldRender = !isEos && (pts >= targetVideoUs - 8_000L || !hasRenderedAtLeastOneFrame)
                    if (shouldRender && bufferInfo.size >= 0) {
                        compositor.resetPendingVideoFrameFlag()
                        codec.releaseOutputBuffer(outIdx, true)
                        if (compositor.awaitAndLatchNewVideoFrame(200L)) {
                            lastRenderedSourcePtsUs = pts
                            hasRenderedAtLeastOneFrame = true
                            if (pts >= targetVideoUs - 8_000L) {
                                return true
                            }
                        }
                    } else {
                        codec.releaseOutputBuffer(outIdx, false)
                    }
                    if (isEos) {
                        decoderOutputEos = true
                        return hasRenderedAtLeastOneFrame
                    }
                }
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val newFmt = codec.outputFormat
                    if (newFmt.containsKey(MediaFormat.KEY_WIDTH) && newFmt.containsKey(MediaFormat.KEY_HEIGHT)) {
                        val w = newFmt.getInteger(MediaFormat.KEY_WIDTH)
                        val h = newFmt.getInteger(MediaFormat.KEY_HEIGHT)
                        if (w > 0 && h > 0 && displayWidth <= 0) {
                            displayWidth = w
                            displayHeight = h
                        }
                    }
                }
            }
        }
        return hasRenderedAtLeastOneFrame
    }

    fun release() {
        try { decoder?.stop() } catch (_: Exception) {}
        try { decoder?.release() } catch (_: Exception) {}
        decoder = null
        try { extractor.release() } catch (_: Exception) {}
    }
}
