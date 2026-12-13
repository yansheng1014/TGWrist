package com.tgwrist.app.ui

import android.graphics.BitmapFactory
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material3.FilledIconButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButtonDefaults
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import coil.size.Size
import com.tgwrist.app.R
import com.tgwrist.app.media.CustomRenderersFactory
import com.tgwrist.app.media.TdlibFileDataSourceFactory
import com.tgwrist.app.media.TdlibFileStreamingManager
import com.tgwrist.app.media.TdlibVideoUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.drinkless.tdlib.TdApi
import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds

private val VIDEO_DOCUMENT_EXTENSIONS = setOf(
    "mp4", "m4v", "mkv", "mov", "webm", "avi", "3gp", "ts", "flv"
)

fun isPlayableVideoDocument(mimeType: String?, fileName: String?): Boolean {
    val mime = mimeType.orEmpty().trim()
    if (mime.startsWith("video/", ignoreCase = true)) return true
    val ext = fileName.orEmpty().substringAfterLast('.', "").lowercase(Locale.ROOT)
    return ext in VIDEO_DOCUMENT_EXTENSIONS
}

fun TdApi.Thumbnail?.isStaticImageThumbnail(): Boolean = when (this?.format) {
    is TdApi.ThumbnailFormatJpeg,
    is TdApi.ThumbnailFormatPng,
    is TdApi.ThumbnailFormatWebp -> true
    else -> false
}

fun formatVideoPreviewDuration(totalSeconds: Int): String {
    val safe = totalSeconds.coerceAtLeast(0)
    val hours = safe / 3600
    val minutes = (safe % 3600) / 60
    val seconds = safe % 60
    return if (hours > 0) {
        String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.ROOT, "%d:%02d", minutes, seconds)
    }
}

@Composable
fun rememberMinithumbnailBitmap(bytes: ByteArray?): ImageBitmap? {
    val key = remember(bytes) { bytes?.contentHashCode() ?: 0 }
    val bitmap by produceState<ImageBitmap?>(initialValue = null, key1 = key, key2 = bytes?.size) {
        value = if (bytes == null || bytes.isEmpty()) {
            null
        } else {
            withContext(Dispatchers.Default) {
                runCatching {
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }.getOrNull()
            }
        }
    }
    return bitmap
}

/**
 * Wear Material 3 direct video preview & inline playback card.
 *
 * - Renders static thumbnail / minithumbnail immediately with zero decoder allocation until tapped.
 * - Supports instant inline playback via TextureView + ExoPlayer (both local files & TDLib streaming).
 * - Preserves spoiler/secret protection, lifecycle pause/cleanup, error recovery, and seamless
 *   position handoff to fullscreen [VideoPlayerScreen].
 */
@OptIn(UnstableApi::class)
@Composable
fun DirectVideoPreviewCard(
    playbackTarget: String?,
    thumbnailPath: String,
    thumbnailProgress: Float = 0f,
    minithumbnailBytes: ByteArray? = null,
    durationSeconds: Int = 0,
    videoWidth: Int = 0,
    videoHeight: Int = 0,
    isCircular: Boolean = false,
    isHidden: Boolean = false,
    onReveal: () -> Unit = {},
    isPreviewPlaying: Boolean,
    onPreviewPlayingChange: (Boolean) -> Unit,
    onBeforeStartPlayback: () -> Unit = {},
    onOpenFullscreen: (positionMs: Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val shape = if (isCircular) CircleShape else RoundedCornerShape(16.dp)
    val containerAspect = remember(isCircular, videoWidth, videoHeight) {
        when {
            isCircular -> 1f
            videoWidth > 0 && videoHeight > 0 ->
                (videoWidth.toFloat() / videoHeight.toFloat()).coerceIn(0.8f, 1.6f)
            else -> 1.35f
        }
    }
    val miniBitmap = rememberMinithumbnailBitmap(minithumbnailBytes)
    val canPlay = !playbackTarget.isNullOrBlank()
    val durationLabel = remember(durationSeconds) {
        if (durationSeconds > 0) formatVideoPreviewDuration(durationSeconds) else ""
    }

    var firstFrameRendered by remember(playbackTarget, isPreviewPlaying) { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(containerAspect)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer),
        contentAlignment = Alignment.Center,
    ) {
        // 1) Active inline video player layer (TextureView works safely inside TransformingLazyColumn & Pager)
        if (!isHidden && isPreviewPlaying && !playbackTarget.isNullOrBlank()) {
            InlineVideoPlayerLayer(
                playbackTarget = playbackTarget,
                fallbackDurationMs = durationSeconds.coerceAtLeast(0) * 1000L,
                fallbackAspectRatio = if (videoWidth > 0 && videoHeight > 0) {
                    (videoWidth.toFloat() / videoHeight.toFloat()).coerceIn(0.3f, 3.5f)
                } else {
                    containerAspect
                },
                isCircular = isCircular,
                onFirstFrameRendered = { firstFrameRendered = true },
                onOpenFullscreen = { posMs ->
                    onPreviewPlayingChange(false)
                    onOpenFullscreen(posMs)
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        // 2) Thumbnail / minithumbnail layer (remains visible until first video frame renders to avoid black flash)
        if (!isPreviewPlaying || !firstFrameRendered || isHidden) {
            if (thumbnailPath.isNotBlank()) {
                Image(
                    painter = rememberAsyncImagePainter(
                        model = ImageRequest.Builder(context)
                            .data(thumbnailPath)
                            .size(Size.ORIGINAL)
                            .crossfade(true)
                            .build()
                    ),
                    contentDescription = stringResource(R.string.Video),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (miniBitmap != null) {
                Image(
                    bitmap = miniBitmap,
                    contentDescription = stringResource(R.string.Video),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (thumbnailProgress in 0.01f..0.99f) {
                CircularProgressIndicator(
                    progress = thumbnailProgress,
                    modifier = Modifier.size(36.dp),
                )
            }
        }

        // 3) Spoiler / secret protection overlay
        if (isHidden) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.6f))
                    .clickable(onClick = onReveal),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Visibility,
                    contentDescription = stringResource(R.string.video_note_reveal),
                    tint = Color.White,
                    modifier = Modifier.size(40.dp),
                )
            }
        } else if (!isPreviewPlaying) {
            // 4) Idle state: tap anywhere to start direct inline preview playback
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (canPlay) {
                            Modifier.clickable {
                                onBeforeStartPlayback()
                                onPreviewPlayingChange(true)
                            }
                        } else {
                            Modifier
                        }
                    ),
            ) {
                if (canPlay) {
                    FilledIconButton(
                        onClick = {
                            onBeforeStartPlayback()
                            onPreviewPlayingChange(true)
                        },
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = Color.Black.copy(alpha = 0.58f),
                            contentColor = Color.White,
                        ),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(44.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(R.string.video_preview_play),
                            modifier = Modifier.size(26.dp),
                        )
                    }

                    if (!isCircular) {
                        FilledIconButton(
                            onClick = {
                                onBeforeStartPlayback()
                                onOpenFullscreen(0L)
                            },
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = Color.Black.copy(alpha = 0.54f),
                                contentColor = Color.White,
                            ),
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                                .size(30.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Fullscreen,
                                contentDescription = stringResource(R.string.video_fullscreen),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }

                if (durationLabel.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .align(if (isCircular) Alignment.BottomCenter else Alignment.BottomStart)
                            .padding(if (isCircular) 10.dp else 6.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black.copy(alpha = 0.62f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(10.dp),
                        )
                        Spacer(modifier = Modifier.width(2.dp))
                        Text(
                            text = durationLabel,
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun InlineVideoPlayerLayer(
    playbackTarget: String,
    fallbackDurationMs: Long,
    fallbackAspectRatio: Float,
    isCircular: Boolean,
    onFirstFrameRendered: () -> Unit,
    onOpenFullscreen: (positionMs: Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val primaryColor = MaterialTheme.colorScheme.primary

    val tdlibRequest = remember(playbackTarget) {
        TdlibVideoUri.parse(TdlibVideoUri.toMediaUri(playbackTarget))
    }

    var preferSoftwareDecoder by remember(playbackTarget) { mutableStateOf(false) }

    val exoPlayer = remember(playbackTarget, preferSoftwareDecoder) {
        val trackSelector = DefaultTrackSelector(context).apply {
            parameters = buildUponParameters()
                .setPreferredAudioLanguage("und")
                .setExceedVideoConstraintsIfNecessary(true)
                .setExceedRendererCapabilitiesIfNecessary(true)
                .build()
        }
        val isSlowNet = tdlibRequest != null && isLowBandwidthWatchNetwork(context)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ if (isSlowNet) 6_000 else 3_000,
                /* maxBufferMs = */ if (isSlowNet) 18_000 else 10_000,
                /* bufferForPlaybackMs = */ if (isSlowNet) 1_500 else 800,
                /* bufferForPlaybackAfterRebufferMs = */ if (isSlowNet) 3_000 else 1_500,
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        ExoPlayer.Builder(context)
            .setRenderersFactory(CustomRenderersFactory(context, preferSoftwareVideo = preferSoftwareDecoder))
            .setTrackSelector(trackSelector)
            .setLoadControl(loadControl)
            .setWakeMode(C.WAKE_MODE_NONE)
            .build()
            .apply {
                val uri = TdlibVideoUri.toMediaUri(playbackTarget)
                val req = TdlibVideoUri.parse(uri)
                if (req == null) {
                    setMediaItem(MediaItem.fromUri(uri))
                } else {
                    val mediaItem = MediaItem.fromUri(uri)
                    val dataSourceFactory: DataSource.Factory = TdlibFileDataSourceFactory()
                    setMediaSource(
                        ProgressiveMediaSource.Factory(dataSourceFactory)
                            .createMediaSource(mediaItem)
                    )
                }
                videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT
                videoChangeFrameRateStrategy = C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
                playbackParameters = PlaybackParameters(1.0f)
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(),
                    /* handleAudioFocus = */ true,
                )
                if (req != null && req.startPositionMs > 0L) {
                    seekTo(req.startPositionMs)
                }
                prepare()
                playWhenReady = true
            }
    }

    var isPlaying by remember(exoPlayer) { mutableStateOf(true) }
    var isBuffering by remember(exoPlayer) { mutableStateOf(true) }
    var isEnded by remember(exoPlayer) { mutableStateOf(false) }
    var hasError by remember(exoPlayer) { mutableStateOf(false) }
    var isMuted by remember(exoPlayer) { mutableStateOf(false) }
    var controlsVisible by remember(exoPlayer) { mutableStateOf(false) }
    var interactionTick by remember(exoPlayer) { mutableIntStateOf(0) }
    var positionMs by remember(exoPlayer) { mutableLongStateOf(0L) }
    var bufferedMs by remember(exoPlayer) { mutableLongStateOf(0L) }
    var durationMs by remember(exoPlayer) { mutableLongStateOf(fallbackDurationMs) }
    var videoAspectRatio by remember(exoPlayer) { mutableFloatStateOf(fallbackAspectRatio.coerceIn(0.3f, 3.5f)) }
    var handedOffToFullscreen by remember(exoPlayer) { mutableStateOf(false) }

    fun showControlsTemporarily() {
        controlsVisible = true
        interactionTick++
    }

    // Lifecycle guard: pause inline preview when screen backgrounds / navigates away
    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                exoPlayer.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Player state listener + guaranteed resource release
    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                onFirstFrameRendered()
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    val ratio = (videoSize.width * videoSize.pixelWidthHeightRatio) / videoSize.height
                    if (ratio.isFinite() && ratio > 0f) {
                        videoAspectRatio = ratio.coerceIn(0.3f, 3.5f)
                    }
                }
            }

            override fun onEvents(player: Player, events: Player.Events) {
                isPlaying = player.playWhenReady && player.playbackState != Player.STATE_ENDED
                isBuffering = player.playbackState == Player.STATE_BUFFERING
                isEnded = player.playbackState == Player.STATE_ENDED
                hasError = player.playerError != null
                val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: fallbackDurationMs
                durationMs = dur
                positionMs = player.currentPosition.coerceAtLeast(0L)
                bufferedMs = player.bufferedPosition.coerceAtLeast(0L)
                if (isEnded || hasError) {
                    controlsVisible = true
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val isDecoderIssue =
                    error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED
                if (isDecoderIssue && !preferSoftwareDecoder) {
                    preferSoftwareDecoder = true
                    return
                }
                hasError = true
                isBuffering = false
                controlsVisible = true
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
            // Cancel in-flight TDLib streaming only if we are closing preview (not handing off to fullscreen)
            if (!handedOffToFullscreen && tdlibRequest != null) {
                TdlibFileStreamingManager.cancelDownloadAsync(tdlibRequest.fileId)
            }
        }
    }

    // Poll progress at 400ms only when progress bar/controls are actively shown to minimize CPU & heat
    LaunchedEffect(exoPlayer, isPlaying, isEnded, hasError, controlsVisible, isBuffering) {
        if (!controlsVisible && !isBuffering) return@LaunchedEffect
        while (isPlaying && !isEnded && !hasError) {
            positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            bufferedMs = exoPlayer.bufferedPosition.coerceAtLeast(0L)
            val dur = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: fallbackDurationMs
            if (dur > 0L) durationMs = dur
            delay(400L.milliseconds)
        }
    }

    // Auto-hide inline overlay controls after 3s
    LaunchedEffect(controlsVisible, isPlaying, hasError, isEnded, interactionTick) {
        if (controlsVisible && isPlaying && !hasError && !isEnded) {
            delay(3_000L.milliseconds)
            controlsVisible = false
        }
    }

    val progress = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val bufferedProgress = if (durationMs > 0L) (bufferedMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

    BoxWithConstraints(
        modifier = modifier.background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        val ratio = videoAspectRatio.coerceIn(0.3f, 3.5f)
        val surfaceWidth = if (isCircular) {
            maxOf(maxWidth, maxHeight * ratio)
        } else {
            minOf(maxWidth, maxHeight * ratio)
        }
        val surfaceHeight = surfaceWidth / ratio

        AndroidView(
            factory = { ctx ->
                TextureView(ctx).apply {
                    tag = exoPlayer
                    exoPlayer.setVideoTextureView(this)
                }
            },
            update = { view ->
                if (view.tag !== exoPlayer) {
                    view.tag = exoPlayer
                    exoPlayer.setVideoTextureView(view)
                }
                view.keepScreenOn = isPlaying && !isEnded && !hasError
            },
            onRelease = { view ->
                exoPlayer.clearVideoTextureView(view)
                view.keepScreenOn = false
            },
            modifier = Modifier.size(surfaceWidth, surfaceHeight),
        )

        // Tap surface to toggle inline overlay controls
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    if (controlsVisible || hasError || isEnded || !isPlaying) {
                        Color.Black.copy(alpha = 0.36f)
                    } else {
                        Color.Transparent
                    }
                )
                .clickable {
                    if (controlsVisible && isPlaying && !hasError && !isEnded) {
                        controlsVisible = false
                    } else {
                        showControlsTemporarily()
                    }
                },
        )

        if (isBuffering && !hasError) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f))
                    .padding(8.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    indicatorColor = primaryColor,
                    strokeWidth = 2.5.dp,
                )
            }
        }

        if (controlsVisible || !isPlaying || isEnded || hasError) {
            // Center action: Play / Pause / Replay / Retry
            if (!isBuffering || hasError) {
                FilledIconButton(
                    onClick = {
                        when {
                            hasError -> {
                                hasError = false
                                isBuffering = true
                                exoPlayer.prepare()
                                exoPlayer.play()
                            }
                            isEnded -> {
                                exoPlayer.seekTo(0L)
                                exoPlayer.play()
                            }
                            exoPlayer.playWhenReady -> exoPlayer.pause()
                            else -> exoPlayer.play()
                        }
                        showControlsTemporarily()
                    },
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = Color.Black.copy(alpha = 0.62f),
                        contentColor = Color.White,
                    ),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(42.dp),
                ) {
                    Icon(
                        imageVector = when {
                            hasError -> Icons.Rounded.Refresh
                            isEnded -> Icons.Rounded.Replay
                            isPlaying -> Icons.Rounded.Pause
                            else -> Icons.Rounded.PlayArrow
                        },
                        contentDescription = stringResource(
                            when {
                                hasError -> R.string.video_retry
                                isEnded -> R.string.video_replay
                                isPlaying -> R.string.pause
                                else -> R.string.play
                            }
                        ),
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            // Bottom utility row: Mute + Fullscreen handoff
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(
                        horizontal = if (isCircular) 26.dp else 8.dp,
                        vertical = if (isCircular) 12.dp else 8.dp,
                    ),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledIconButton(
                    onClick = {
                        isMuted = !isMuted
                        exoPlayer.volume = if (isMuted) 0f else 1f
                        showControlsTemporarily()
                    },
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = Color.Black.copy(alpha = 0.58f),
                        contentColor = Color.White,
                    ),
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(
                        imageVector = if (isMuted) {
                            Icons.AutoMirrored.Rounded.VolumeOff
                        } else {
                            Icons.AutoMirrored.Rounded.VolumeUp
                        },
                        contentDescription = stringResource(
                            if (isMuted) R.string.video_unmute else R.string.video_mute
                        ),
                        modifier = Modifier.size(16.dp),
                    )
                }

                FilledIconButton(
                    onClick = {
                        val currentPos = exoPlayer.currentPosition.coerceAtLeast(0L)
                        handedOffToFullscreen = true
                        exoPlayer.pause()
                        onOpenFullscreen(currentPos)
                    },
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = Color.Black.copy(alpha = 0.58f),
                        contentColor = Color.White,
                    ),
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Fullscreen,
                        contentDescription = stringResource(R.string.video_fullscreen),
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }

        // Progress indicator: circular ring for VideoNote, sleek bottom bar for regular videos
        if (isCircular) {
            Canvas(modifier = Modifier.fillMaxSize().padding(2.dp)) {
                val strokeWidth = 3.dp.toPx()
                val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                drawArc(
                    color = Color.White.copy(alpha = 0.22f),
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    style = stroke,
                )
                if (bufferedProgress > 0f) {
                    drawArc(
                        color = Color.White.copy(alpha = 0.45f),
                        startAngle = -90f,
                        sweepAngle = 360f * bufferedProgress,
                        useCenter = false,
                        style = stroke,
                    )
                }
                if (progress > 0f) {
                    drawArc(
                        color = primaryColor,
                        startAngle = -90f,
                        sweepAngle = 360f * progress,
                        useCenter = false,
                        style = stroke,
                    )
                }
            }
        } else {
            Canvas(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(3.dp),
            ) {
                val y = size.height / 2f
                val stroke = size.height
                drawLine(
                    color = Color.White.copy(alpha = 0.22f),
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = stroke,
                )
                if (bufferedProgress > 0f) {
                    drawLine(
                        color = Color.White.copy(alpha = 0.45f),
                        start = Offset(0f, y),
                        end = Offset(size.width * bufferedProgress, y),
                        strokeWidth = stroke,
                    )
                }
                if (progress > 0f) {
                    drawLine(
                        color = primaryColor,
                        start = Offset(0f, y),
                        end = Offset(size.width * progress, y),
                        strokeWidth = stroke,
                    )
                }
            }
        }
    }
}
