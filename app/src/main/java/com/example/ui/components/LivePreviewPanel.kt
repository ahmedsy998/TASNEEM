package com.example.ui.components

import android.graphics.RectF
import android.net.Uri
import android.view.TextureView
import android.view.View
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import coil.compose.AsyncImage
import com.example.data.QuranDataRepository
import com.example.media.DraggableCanvasElement
import com.example.media.FrameElementHitBoxes
import com.example.media.PlaybackSyncState
import com.example.media.VideoFrameCanvasRenderer
import com.example.model.AudioDownloadState
import com.example.model.MediaCropMode
import com.example.model.PhoneMediaBackground
import com.example.model.QuranTextStyleConfig
import com.example.model.QuranVerse
import com.example.model.RecitationHeaderConfig
import com.example.model.VerseTransitionConfig
import com.example.model.VideoAspectRatio
import com.example.model.WatermarkConfig
import com.example.ui.theme.LocalTasneemColors
import com.example.ui.theme.TasneemDeepCharcoal
import com.example.ui.theme.TasneemOrange
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Persistent Live Preview Panel ("البث الحي") - Requirements 04, 06, 07, 08, 09, 10, 12.
 * Remains fixed and visible at the top of the Video Studio while the user scrolls through settings below it.
 * Uses the exact same VideoFrameCanvasRenderer as Mp4VideoRenderEngine so the Live Preview and exported MP4
 * match 100% in aspect ratio, fonts, Tashkeel colors, single-line phrases, transitions, headers, and signature.
 */
@Composable
fun PersistentLivePreviewPanel(
    surahNameAr: String,
    selectedVerses: List<QuranVerse>,
    reciterNameAr: String,
    playbackSyncStateFlow: StateFlow<PlaybackSyncState>,
    audioDownloadState: AudioDownloadState,
    phoneMedia: PhoneMediaBackground,
    textStyle: QuranTextStyleConfig,
    recitationHeader: RecitationHeaderConfig = RecitationHeaderConfig(),
    verseTransition: VerseTransitionConfig = VerseTransitionConfig(),
    watermark: WatermarkConfig,
    aspectRatio: VideoAspectRatio,
    isFullscreen: Boolean,
    onTogglePlayPause: () -> Unit,
    onSeekToMs: (Long) -> Unit,
    onUpdateWatermarkPosition: (Float, Float) -> Unit,
    onUpdateTextPosition: (Float, Float) -> Unit,
    onUpdateSurahHeaderPosition: (Float, Float) -> Unit = { _, _ -> },
    onUpdateVerseNumberPosition: (Float, Float) -> Unit = { _, _ -> },
    onUpdateReciterHeaderPosition: (Float, Float) -> Unit = { _, _ -> },
    onToggleFullscreen: () -> Unit,
    modifier: Modifier = Modifier
) {
    val playbackSyncState by playbackSyncStateFlow.collectAsStateWithLifecycle()
    val colors = LocalTasneemColors.current
    val activeVerse = selectedVerses.find { it.verseNumber == playbackSyncState.activeVerseNumber }
        ?: selectedVerses.firstOrNull()
        ?: QuranVerse(112, 1, "قُلْ هُوَ ٱللَّهُ أَحَدٌ")

    val activeSegment = remember(audioDownloadState, activeVerse.verseNumber) {
        (audioDownloadState as? AudioDownloadState.Ready)?.segments?.find {
            it.verseNumber == activeVerse.verseNumber
        }
    }

    val localVerseTimeMs = remember(playbackSyncState.overallPositionMs, playbackSyncState.currentVersePositionMs, activeSegment) {
        if (activeSegment != null) {
            (playbackSyncState.overallPositionMs - activeSegment.startOffsetMs).coerceAtLeast(0L)
        } else {
            playbackSyncState.currentVersePositionMs.coerceAtLeast(0L)
        }
    }

    Surface(
        color = colors.elevatedSurface,
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        shape = if (isFullscreen) RoundedCornerShape(0.dp) else RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("persistent_live_preview_panel")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            // Top Header Row: "البث الحي" badge + Active Surah/Verse summary + Fullscreen toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        color = TasneemOrange.copy(alpha = 0.18f),
                        shape = RoundedCornerShape(50),
                        border = androidx.compose.foundation.BorderStroke(1.dp, TasneemOrange)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.RadioButtonChecked,
                                contentDescription = null,
                                tint = TasneemOrange,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "البث الحي",
                                style = MaterialTheme.typography.labelLarge,
                                color = TasneemOrange
                            )
                        }
                    }

                    Text(
                        text = "سورة $surahNameAr · الآية ${QuranDataRepository.toArabicDigits(activeVerse.verseNumber)} (${aspectRatio.id})",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textPrimary
                    )
                }

                // Fullscreen / Return to Editor Action
                Surface(
                    shape = RoundedCornerShape(50),
                    color = colors.cardBackground,
                    border = androidx.compose.foundation.BorderStroke(1.dp, colors.borderSubtle),
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onToggleFullscreen)
                        .testTag("toggle_fullscreen_preview_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                            contentDescription = if (isFullscreen) "العودة إلى المحرر" else "معاينة بملء الشاشة",
                            tint = TasneemOrange,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (isFullscreen) "العودة إلى المحرر" else "ملء الشاشة",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.textPrimary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Video Canvas Container with true aspect ratio (9:16 portrait, 16:9 landscape, 1:1 square)
            val previewBoxHeight = when {
                isFullscreen -> 470.dp
                aspectRatio == VideoAspectRatio.LANDSCAPE_16_9 -> 195.dp
                aspectRatio == VideoAspectRatio.SQUARE_1_1 -> 215.dp
                else -> 235.dp
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(previewBoxHeight),
                contentAlignment = Alignment.Center
            ) {
                LivePreviewVideoFrame(
                    surahNameAr = surahNameAr,
                    activeVerse = activeVerse,
                    activeSegment = activeSegment,
                    localVerseTimeMs = localVerseTimeMs,
                    reciterNameAr = reciterNameAr,
                    isPlaying = playbackSyncState.isPlaying,
                    phoneMedia = phoneMedia,
                    textStyle = textStyle,
                    recitationHeader = recitationHeader,
                    verseTransition = verseTransition,
                    watermark = watermark,
                    aspectRatio = aspectRatio,
                    onUpdateWatermarkPosition = onUpdateWatermarkPosition,
                    onUpdateTextPosition = onUpdateTextPosition,
                    onUpdateSurahHeaderPosition = onUpdateSurahHeaderPosition,
                    onUpdateVerseNumberPosition = onUpdateVerseNumberPosition,
                    onUpdateReciterHeaderPosition = onUpdateReciterHeaderPosition
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Audio Download Status or Playback & Seek Controls
            when (audioDownloadState) {
                is AudioDownloadState.Downloading -> {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "جاري تحميل تلاوة الآية ${QuranDataRepository.toArabicDigits(audioDownloadState.currentVerseNumber)} (${audioDownloadState.downloadedCount}/${audioDownloadState.selectedVerseCount})...",
                                style = MaterialTheme.typography.bodySmall,
                                color = TasneemOrange
                            )
                            Text(
                                text = "${(audioDownloadState.progressFraction * 100).roundToInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textPrimary
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        LinearProgressIndicator(
                            progress = { audioDownloadState.progressFraction },
                            color = TasneemOrange,
                            trackColor = colors.cardBackground,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                        )
                    }
                }

                is AudioDownloadState.Error -> {
                    Text(
                        text = audioDownloadState.messageAr,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFF8A65)
                    )
                }

                else -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        IconButton(
                            onClick = onTogglePlayPause,
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(TasneemOrange)
                                .testTag("live_preview_play_pause_button")
                        ) {
                            Icon(
                                imageVector = if (playbackSyncState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (playbackSyncState.isPlaying) "إيقاف مؤقت" else "تشغيل المعاينة",
                                tint = TasneemDeepCharcoal,
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        val totalMs = playbackSyncState.totalDurationMs.coerceAtLeast(1L)
                        val currentMs = playbackSyncState.overallPositionMs.coerceIn(0L, totalMs)

                        Slider(
                            value = currentMs.toFloat(),
                            onValueChange = { onSeekToMs(it.toLong()) },
                            valueRange = 0f..totalMs.toFloat(),
                            colors = SliderDefaults.colors(
                                thumbColor = TasneemOrange,
                                activeTrackColor = TasneemOrange,
                                inactiveTrackColor = colors.cardBackground
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(26.dp)
                        )

                        Text(
                            text = "${formatMillis(currentMs)} / ${formatMillis(playbackSyncState.totalDurationMs)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.textSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LivePreviewVideoFrame(
    surahNameAr: String,
    activeVerse: QuranVerse,
    activeSegment: com.example.model.VerseAudioSegment?,
    localVerseTimeMs: Long,
    reciterNameAr: String,
    isPlaying: Boolean,
    phoneMedia: PhoneMediaBackground,
    textStyle: QuranTextStyleConfig,
    recitationHeader: RecitationHeaderConfig,
    verseTransition: VerseTransitionConfig,
    watermark: WatermarkConfig,
    aspectRatio: VideoAspectRatio,
    onUpdateWatermarkPosition: (Float, Float) -> Unit,
    onUpdateTextPosition: (Float, Float) -> Unit,
    onUpdateSurahHeaderPosition: (Float, Float) -> Unit,
    onUpdateVerseNumberPosition: (Float, Float) -> Unit,
    onUpdateReciterHeaderPosition: (Float, Float) -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val frameRenderer = remember(context) { VideoFrameCanvasRenderer(context) }

    val currentWatermark by rememberUpdatedState(watermark)
    val currentTextStyle by rememberUpdatedState(textStyle)
    val currentHeader by rememberUpdatedState(recitationHeader)

    var lastHitBoxes by remember { mutableStateOf(FrameElementHitBoxes()) }
    var activeDragElement by remember { mutableStateOf<DraggableCanvasElement?>(null) }

    val aspectModifier = if (aspectRatio == VideoAspectRatio.LANDSCAPE_16_9) {
        Modifier
            .fillMaxWidth(0.95f)
            .aspectRatio(aspectRatio.ratioValue, matchHeightConstraintsFirst = false)
    } else {
        Modifier
            .fillMaxHeight()
            .aspectRatio(aspectRatio.ratioValue, matchHeightConstraintsFirst = true)
    }

    BoxWithConstraints(
        modifier = aspectModifier
            .clip(RoundedCornerShape(16.dp))
            .background(TasneemDeepCharcoal)
            .border(1.5.dp, TasneemOrange.copy(alpha = 0.55f), RoundedCornerShape(16.dp)),
        contentAlignment = Alignment.Center
    ) {
        val frameWidthPx = with(density) { maxWidth.toPx().coerceAtLeast(1f) }
        val frameHeightPx = with(density) { maxHeight.toPx().coerceAtLeast(1f) }

        // 1. Background Media Layer (Phone / Curated Image or Video)
        if (!phoneMedia.uriString.isNullOrBlank()) {
            val contentScale = when (phoneMedia.cropMode) {
                MediaCropMode.CENTER_CROP, MediaCropMode.CUSTOM_PAN_ZOOM -> ContentScale.Crop
                MediaCropMode.FIT_CENTER -> ContentScale.Fit
            }

            if (phoneMedia.isVideo) {
                PhoneBackgroundVideoSurface(
                    videoUriString = phoneMedia.uriString,
                    phoneMedia = phoneMedia,
                    isPlaying = isPlaying,
                    scale = phoneMedia.scale,
                    offsetX = phoneMedia.offsetX * frameWidthPx * 0.35f,
                    offsetY = phoneMedia.offsetY * frameHeightPx * 0.35f
                )
            } else {
                val brightnessShift = (phoneMedia.brightness * 255f).coerceIn(-160f, 160f)
                val colorMatrix = remember(brightnessShift) {
                    ColorMatrix(
                        floatArrayOf(
                            1f, 0f, 0f, 0f, brightnessShift,
                            0f, 1f, 0f, 0f, brightnessShift,
                            0f, 0f, 1f, 0f, brightnessShift,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                }

                AsyncImage(
                    model = Uri.parse(phoneMedia.uriString),
                    contentDescription = "خلفية الفيديو المختارة",
                    contentScale = contentScale,
                    colorFilter = ColorFilter.colorMatrix(colorMatrix),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("live_preview_image_background_surface")
                        .graphicsLayer {
                            scaleX = phoneMedia.scale
                            scaleY = phoneMedia.scale
                            translationX = phoneMedia.offsetX * frameWidthPx * 0.35f
                            translationY = phoneMedia.offsetY * frameHeightPx * 0.35f
                        }
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0xFF1D2227),
                                Color(0xFF282F36),
                                Color(0xFF1D2227)
                            )
                        )
                    )
            )
        }

        // 2. Unified Canvas Overlay (100% shared with Mp4VideoRenderEngine)
        // Renders dimming, single-line Quranic phrase, independent Tashkeel colors,
        // 7 transition animations, 3 independent header elements, and Personal Signature + Social Icons.
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(frameWidthPx, frameHeightPx) {
                    detectDragGestures(
                        onDragStart = { startOffset ->
                            val x = startOffset.x
                            val y = startOffset.y
                            val pad = 32f
                            activeDragElement = when {
                                expandRect(lastHitBoxes.signatureBounds, pad).contains(x, y) ->
                                    DraggableCanvasElement.SIGNATURE_WATERMARK
                                expandRect(lastHitBoxes.surahNameBounds, pad).contains(x, y) ->
                                    DraggableCanvasElement.SURAH_NAME
                                expandRect(lastHitBoxes.verseNumberBounds, pad).contains(x, y) ->
                                    DraggableCanvasElement.VERSE_NUMBER
                                expandRect(lastHitBoxes.reciterNameBounds, pad).contains(x, y) ->
                                    DraggableCanvasElement.RECITER_NAME
                                else -> DraggableCanvasElement.QURAN_VERSE
                            }
                        },
                        onDragEnd = { activeDragElement = null },
                        onDragCancel = { activeDragElement = null },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val dxNorm = dragAmount.x / frameWidthPx
                            val dyNorm = dragAmount.y / frameHeightPx
                            when (activeDragElement ?: DraggableCanvasElement.QURAN_VERSE) {
                                DraggableCanvasElement.SIGNATURE_WATERMARK -> {
                                    onUpdateWatermarkPosition(
                                        (currentWatermark.normalizedX + dxNorm).coerceIn(0.08f, 0.92f),
                                        (currentWatermark.normalizedY + dyNorm).coerceIn(0.06f, 0.94f)
                                    )
                                }
                                DraggableCanvasElement.SURAH_NAME -> {
                                    onUpdateSurahHeaderPosition(
                                        (currentHeader.surahName.normalizedX + dxNorm).coerceIn(0.08f, 0.92f),
                                        (currentHeader.surahName.normalizedY + dyNorm).coerceIn(0.06f, 0.92f)
                                    )
                                }
                                DraggableCanvasElement.VERSE_NUMBER -> {
                                    onUpdateVerseNumberPosition(
                                        (currentHeader.verseNumber.normalizedX + dxNorm).coerceIn(0.08f, 0.92f),
                                        (currentHeader.verseNumber.normalizedY + dyNorm).coerceIn(0.06f, 0.92f)
                                    )
                                }
                                DraggableCanvasElement.RECITER_NAME -> {
                                    onUpdateReciterHeaderPosition(
                                        (currentHeader.reciterName.normalizedX + dxNorm).coerceIn(0.08f, 0.92f),
                                        (currentHeader.reciterName.normalizedY + dyNorm).coerceIn(0.06f, 0.92f)
                                    )
                                }
                                DraggableCanvasElement.QURAN_VERSE -> {
                                    onUpdateTextPosition(
                                        (currentTextStyle.normalizedX + dxNorm).coerceIn(0.12f, 0.88f),
                                        (currentTextStyle.normalizedY + dyNorm).coerceIn(0.14f, 0.86f)
                                    )
                                }
                            }
                        }
                    )
                }
        ) {
            drawIntoCanvas { composeCanvas ->
                lastHitBoxes = frameRenderer.renderFrame(
                    canvas = composeCanvas.nativeCanvas,
                    frameWidth = size.width.toInt().coerceAtLeast(1),
                    frameHeight = size.height.toInt().coerceAtLeast(1),
                    backgroundBitmap = null,
                    mediaConfig = phoneMedia,
                    surahNameAr = surahNameAr,
                    activeVerse = activeVerse,
                    activeSegment = activeSegment,
                    localVerseTimeMs = localVerseTimeMs,
                    reciterNameAr = reciterNameAr,
                    textConfig = textStyle,
                    headerConfig = recitationHeader,
                    transitionConfig = verseTransition,
                    watermarkConfig = watermark,
                    drawBackground = false
                )
            }
        }

        // Semantic test tag target for automated Robolectric tests verifying the draggable watermark
        if (watermark.enabled) {
            val wmOffsetX = ((watermark.normalizedX - 0.5f) * frameWidthPx).roundToInt()
            val wmOffsetY = ((watermark.normalizedY - 0.5f) * frameHeightPx).roundToInt()
            Box(
                modifier = Modifier
                    .offset { IntOffset(wmOffsetX, wmOffsetY) }
                    .size(48.dp, 24.dp)
                    .testTag("draggable_tasneem_watermark")
            )
        }
    }
}

private fun expandRect(rect: RectF, pad: Float): RectF {
    if (rect.isEmpty) return RectF()
    return RectF(rect.left - pad, rect.top - pad, rect.right + pad, rect.bottom + pad)
}

@Composable
private fun PhoneBackgroundVideoSurface(
    videoUriString: String,
    phoneMedia: PhoneMediaBackground,
    isPlaying: Boolean,
    scale: Float,
    offsetX: Float,
    offsetY: Float
) {
    val context = LocalContext.current
    val curatedRepo = remember(context) { com.example.data.CuratedBackgroundMediaRepository(context) }
    val curatedItem = remember(phoneMedia.curatedItemId) {
        phoneMedia.curatedItemId?.takeIf { it.isNotBlank() }?.let { curatedRepo.findItemById(it) }
    }

    var hasRenderedHardwareVideoFrame by remember(videoUriString) { mutableStateOf(false) }
    var playbackState by remember(videoUriString) { mutableIntStateOf(Player.STATE_IDLE) }
    var playerErrorMessageAr by remember(videoUriString) { mutableStateOf<String?>(null) }
    var videoWidth by remember(videoUriString) { mutableIntStateOf(0) }
    var videoHeight by remember(videoUriString) { mutableIntStateOf(0) }
    var pixelWidthHeightRatio by remember(videoUriString) { mutableFloatStateOf(1f) }
    var liveClockMs by remember { mutableLongStateOf(0L) }
    var retryToken by remember(videoUriString) { mutableIntStateOf(0) }

    val parsedUri = remember(videoUriString) { Uri.parse(videoUriString) }
    val isMissingLocalFile = remember(videoUriString, retryToken) {
        if (parsedUri.scheme == "file") {
            val filePath = parsedUri.path
            filePath.isNullOrBlank() || !File(filePath).let { it.exists() && it.length() > 0L }
        } else {
            false
        }
    }

    // Run procedural animation clock ONLY when rendering a curated background scene without hardware frames
    LaunchedEffect(curatedItem, hasRenderedHardwareVideoFrame, videoUriString) {
        if (curatedItem != null && !hasRenderedHardwareVideoFrame) {
            val startNs = System.nanoTime()
            while (true) {
                androidx.compose.runtime.withFrameNanos { nowNs ->
                    liveClockMs = ((nowNs - startNs) / 1_000_000L).coerceAtLeast(0L)
                }
            }
        }
    }

    val bgPlayer = remember(videoUriString, retryToken) {
        if (isMissingLocalFile) {
            playerErrorMessageAr = "تعذر العثور على ملف الفيديو المختار."
            null
        } else {
            ExoPlayer.Builder(context).build().apply {
                volume = 0f // Muted background video; Quranic recitation is the audio track
                repeatMode = if (phoneMedia.loopVideoInExport) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
                setMediaItem(MediaItem.fromUri(parsedUri))
                prepare()
                playWhenReady = true
            }
        }
    }

    var attachedTextureView by remember { mutableStateOf<TextureView?>(null) }

    DisposableEffect(bgPlayer) {
        if (bgPlayer == null) {
            onDispose { }
        } else {
            val listener = object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    hasRenderedHardwareVideoFrame = true
                    playerErrorMessageAr = null
                }

                override fun onPlaybackStateChanged(state: Int) {
                    playbackState = state
                    if (state == Player.STATE_READY) {
                        playerErrorMessageAr = null
                    }
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (videoSize.width > 0 && videoSize.height > 0) {
                        videoWidth = videoSize.width
                        videoHeight = videoSize.height
                        pixelWidthHeightRatio = if (videoSize.pixelWidthHeightRatio > 0f) {
                            videoSize.pixelWidthHeightRatio
                        } else {
                            1f
                        }
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    hasRenderedHardwareVideoFrame = false
                    playerErrorMessageAr = when (error.errorCode) {
                        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
                        PlaybackException.ERROR_CODE_IO_NO_PERMISSION ->
                            "تعذر الوصول إلى ملف الفيديو المختار من الهاتف."
                        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                        PlaybackException.ERROR_CODE_DECODING_FAILED,
                        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
                            "صيغة أو ترميز الفيديو غير مدعوم على هذا الجهاز."
                        else -> "تعذر تشغيل ملف الفيديو المختار. اضغط لإعادة المحاولة."
                    }
                }
            }
            bgPlayer.addListener(listener)
            onDispose {
                bgPlayer.removeListener(listener)
                attachedTextureView?.let { tv ->
                    bgPlayer.clearVideoTextureView(tv)
                    if (tv.tag === bgPlayer) {
                        tv.tag = null
                    }
                }
                attachedTextureView = null
                bgPlayer.release()
            }
        }
    }

    LaunchedEffect(bgPlayer, phoneMedia.loopVideoInExport) {
        bgPlayer?.repeatMode = if (phoneMedia.loopVideoInExport) {
            Player.REPEAT_MODE_ALL
        } else {
            Player.REPEAT_MODE_OFF
        }
    }

    LaunchedEffect(bgPlayer, isPlaying, videoUriString) {
        if (bgPlayer != null && playerErrorMessageAr == null) {
            bgPlayer.playWhenReady = true
            if (!bgPlayer.isPlaying && playbackState != Player.STATE_ENDED) {
                bgPlayer.play()
            }
        }
    }

    val latestVideoWidth by rememberUpdatedState(videoWidth)
    val latestVideoHeight by rememberUpdatedState(videoHeight)
    val latestPixelRatio by rememberUpdatedState(pixelWidthHeightRatio)
    val latestCropMode by rememberUpdatedState(phoneMedia.cropMode)

    LaunchedEffect(attachedTextureView, videoWidth, videoHeight, pixelWidthHeightRatio, phoneMedia.cropMode) {
        attachedTextureView?.let { tv ->
            applyTextureViewScaleMatrix(
                textureView = tv,
                videoWidth = videoWidth,
                videoHeight = videoHeight,
                pixelWidthHeightRatio = pixelWidthHeightRatio,
                cropMode = phoneMedia.cropMode
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .testTag("live_preview_video_background_surface")
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offsetX
                translationY = offsetY
            }
    ) {
        // Curated continuous motion canvas (only for curated library video items before/without hardware surface)
        if (!hasRenderedHardwareVideoFrame && curatedItem != null) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val durMs = (phoneMedia.durationMs.takeIf { it > 0L } ?: 6000L).coerceAtLeast(1000L)
                val effectiveMs = if (phoneMedia.loopVideoInExport) {
                    liveClockMs % durMs
                } else {
                    liveClockMs.coerceAtMost(durMs)
                }
                val phase = (effectiveMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f)
                drawIntoCanvas { composeCanvas ->
                    curatedRepo.drawCuratedSceneFrame(
                        canvas = composeCanvas.nativeCanvas,
                        width = size.width.coerceAtLeast(1f),
                        height = size.height.coerceAtLeast(1f),
                        item = curatedItem,
                        phase = phase
                    )
                }
            }
        }

        // Hardware ExoPlayer TextureView for real phone & MP4/content URI videos
        if (bgPlayer != null) {
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).also { textureView ->
                        textureView.isOpaque = false
                        textureView.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                            (v as? TextureView)?.let { tv ->
                                applyTextureViewScaleMatrix(
                                    textureView = tv,
                                    videoWidth = latestVideoWidth,
                                    videoHeight = latestVideoHeight,
                                    pixelWidthHeightRatio = latestPixelRatio,
                                    cropMode = latestCropMode
                                )
                            }
                        }
                        attachedTextureView = textureView
                        textureView.tag = bgPlayer
                        bgPlayer.setVideoTextureView(textureView)
                    }
                },
                update = { textureView ->
                    attachedTextureView = textureView
                    if (textureView.tag !== bgPlayer) {
                        textureView.tag = bgPlayer
                        bgPlayer.setVideoTextureView(textureView)
                    }
                    applyTextureViewScaleMatrix(
                        textureView = textureView,
                        videoWidth = videoWidth,
                        videoHeight = videoHeight,
                        pixelWidthHeightRatio = pixelWidthHeightRatio,
                        cropMode = phoneMedia.cropMode
                    )
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        // Apply brightness shift overlay if non-zero
        if (kotlin.math.abs(phoneMedia.brightness) > 0.01f) {
            val alpha = kotlin.math.abs(phoneMedia.brightness).coerceIn(0f, 0.65f)
            val tint = if (phoneMedia.brightness > 0f) Color.White.copy(alpha = alpha) else Color.Black.copy(alpha = alpha)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(tint)
            )
        }

        // Loading / Buffering indicator for phone videos while preparing first frame
        if (curatedItem == null && playerErrorMessageAr == null &&
            (!hasRenderedHardwareVideoFrame || playbackState == Player.STATE_BUFFERING)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(TasneemDeepCharcoal.copy(alpha = 0.55f))
                    .testTag("video_preview_loading_overlay"),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        color = TasneemOrange,
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(30.dp)
                    )
                    Text(
                        text = "جاري تجهيز معاينة الفيديو...",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White
                    )
                }
            }
        }

        // Graceful Error & Retry overlay if video fails to load or format is unsupported
        if (playerErrorMessageAr != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(TasneemDeepCharcoal.copy(alpha = 0.84f))
                    .padding(16.dp)
                    .testTag("video_preview_error_overlay"),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ErrorOutline,
                        contentDescription = null,
                        tint = Color(0xFFFF8A65),
                        modifier = Modifier.size(30.dp)
                    )
                    Text(
                        text = playerErrorMessageAr!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFFCCBC),
                        textAlign = TextAlign.Center
                    )
                    Button(
                        onClick = {
                            playerErrorMessageAr = null
                            hasRenderedHardwareVideoFrame = false
                            retryToken++
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = TasneemOrange,
                            contentColor = TasneemDeepCharcoal
                        ),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.size(4.dp))
                        Text("إعادة المحاولة", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

private fun applyTextureViewScaleMatrix(
    textureView: TextureView,
    videoWidth: Int,
    videoHeight: Int,
    pixelWidthHeightRatio: Float = 1f,
    cropMode: MediaCropMode
) {
    val viewW = textureView.width.toFloat()
    val viewH = textureView.height.toFloat()
    if (viewW <= 0f || viewH <= 0f || videoWidth <= 0 || videoHeight <= 0) return

    val effectiveVideoW = videoWidth.toFloat() * pixelWidthHeightRatio.coerceAtLeast(0.5f)
    val videoRatio = effectiveVideoW / videoHeight.toFloat()
    val viewRatio = viewW / viewH

    var scaleX = 1f
    var scaleY = 1f

    when (cropMode) {
        MediaCropMode.CENTER_CROP, MediaCropMode.CUSTOM_PAN_ZOOM -> {
            if (videoRatio > viewRatio) {
                scaleX = videoRatio / viewRatio
            } else {
                scaleY = viewRatio / videoRatio
            }
        }
        MediaCropMode.FIT_CENTER -> {
            if (videoRatio > viewRatio) {
                scaleY = viewRatio / videoRatio
            } else {
                scaleX = videoRatio / viewRatio
            }
        }
    }

    val matrix = android.graphics.Matrix()
    matrix.setScale(scaleX, scaleY, viewW / 2f, viewH / 2f)
    textureView.setTransform(matrix)
}

fun formatMillis(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.US, "%02d:%02d", minutes, seconds)
}
