package com.example.ui

import android.view.LayoutInflater
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.ImageLoader
import coil.compose.AsyncImage
import com.example.R
import com.example.data.MediaType
import com.example.data.StoryItem
import com.example.data.VideoWatermarkCleaner
import com.example.ui.theme.EmeraldSaved
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.SpotlightGold
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun FullScreenStoryViewer(
    stories: List<StoryItem>,
    initialIndex: Int,
    selectedIds: List<String>,
    savedIds: Set<String>,
    imageLoader: ImageLoader,
    onClose: () -> Unit,
    onDownloadStory: (StoryItem) -> Unit,
    onToggleSelect: (String) -> Unit,
    onShareStory: (StoryItem) -> Unit,
    isLocalDownloadMode: Boolean = false,
    onDeleteStory: ((StoryItem) -> Unit)? = null,
    onFindAlternateVideos: ((StoryItem) -> Unit)? = null,
    alternatePreviewUrl: String? = null,
    alternatePreviewItemId: String? = null,
    onRestorePreview: (() -> Unit)? = null,
    onAdoptPreview: ((StoryItem, String) -> Unit)? = null,
) {
    BackHandler(onBack = onClose)

    if (stories.isEmpty()) {
        LaunchedEffect(Unit) { onClose() }
        return
    }

    val safeInitial = initialIndex.coerceIn(0, stories.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeInitial, pageCount = { stories.size })
    val scope = rememberCoroutineScope()
    var isMuted by remember { mutableStateOf(false) }

    val activeStory = stories[pagerState.currentPage]
    val activeSelectionOrder = selectedIds.indexOf(activeStory.id).takeIf { it >= 0 }?.plus(1)
    val isActiveSaved = activeStory.id in savedIds

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("fullscreen_story_viewer"),
    ) {
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val story = stories[page]
            val isCurrentPage = pagerState.currentPage == page

            if (story.mediaType == MediaType.VIDEO) {
                val effectiveMediaUrl = if (alternatePreviewUrl != null && alternatePreviewItemId == story.id) {
                    alternatePreviewUrl
                } else {
                    story.mediaUrl
                }
                StoryVideoPage(
                    story = story,
                    effectiveMediaUrl = effectiveMediaUrl,
                    isCurrentPage = isCurrentPage,
                    isMuted = isMuted,
                    hideWatermark = false,
                    onToggleMute = { isMuted = !isMuted },
                )
            } else {
                StoryPhotoPage(
                    story = story,
                    displayPosition = page + 1,
                    imageLoader = imageLoader,
                )
            }
        }

        // Top overlay gradient + controls
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent)
                    )
                )
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.testTag("viewer_close_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.action_close),
                            tint = Color.White,
                        )
                    }

                    Column {
                        Text(
                            text = "${pagerState.currentPage + 1} / ${stories.size}",
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                        )
                        val relTime = TimeFormatter.formatRelativeArabic(activeStory.timestampSec)
                        val typeLabel = if (activeStory.mediaType == MediaType.VIDEO) {
                            stringResource(R.string.label_video)
                        } else {
                            stringResource(R.string.label_photo)
                        }
                        Text(
                            text = if (relTime.isNotBlank()) "$typeLabel • $relTime" else typeLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.78f),
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (!isLocalDownloadMode &&
                        activeStory.mediaType == MediaType.VIDEO &&
                        onFindAlternateVideos != null
                    ) {
                        IconButton(
                            onClick = { onFindAlternateVideos(activeStory) },
                            modifier = Modifier.testTag("viewer_find_clean_video_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoFixHigh,
                                contentDescription = stringResource(R.string.cd_find_clean_video),
                                tint = SpotlightGold,
                            )
                        }
                    }

                    if (!isLocalDownloadMode) {
                        // Toggle selection directly from viewer
                        Surface(
                            onClick = { onToggleSelect(activeStory.id) },
                            shape = RoundedCornerShape(14.dp),
                            color = if (activeSelectionOrder != null) {
                                SpotlightGold
                            } else {
                                Color.White.copy(alpha = 0.14f)
                            },
                            border = BorderStroke(
                                1.dp,
                                if (activeSelectionOrder != null) SpotlightGold else Color.White.copy(alpha = 0.3f),
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("viewer_select_button"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (activeSelectionOrder != null) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = ObsidianCanvas,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = "#$activeSelectionOrder",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = ObsidianCanvas,
                                        fontWeight = FontWeight.ExtraBold,
                                    )
                                } else {
                                    Text(
                                        text = stringResource(R.string.action_select),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Color.White,
                                    )
                                }
                            }
                        }
                    } else if (onDeleteStory != null) {
                        IconButton(
                            onClick = { onDeleteStory(activeStory) },
                            modifier = Modifier.testTag("viewer_delete_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = stringResource(R.string.action_delete),
                                tint = Color.White,
                            )
                        }
                    }

                    IconButton(
                        onClick = { onShareStory(activeStory) },
                        modifier = Modifier.testTag("viewer_share_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = stringResource(R.string.action_share),
                            tint = Color.White,
                        )
                    }
                }
            }
        }

        // Previewing alternate video banner: compare live, then adopt or cancel
        val isPreviewingActive = alternatePreviewUrl != null &&
            alternatePreviewItemId == activeStory.id &&
            alternatePreviewUrl != activeStory.mediaUrl
        if (isPreviewingActive && !isLocalDownloadMode) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = ObsidianCanvas.copy(alpha = 0.88f),
                border = BorderStroke(1.dp, SpotlightGold.copy(alpha = 0.65f)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 66.dp, start = 14.dp, end = 14.dp)
                    .fillMaxWidth()
                    .testTag("viewer_alternate_preview_banner"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoFixHigh,
                        contentDescription = null,
                        tint = SpotlightGold,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.alt_video_preview_banner),
                        style = MaterialTheme.typography.labelMedium,
                        color = SpotlightGold,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    if (onRestorePreview != null) {
                        Surface(
                            onClick = onRestorePreview,
                            shape = RoundedCornerShape(10.dp),
                            color = Color.White.copy(alpha = 0.12f),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("viewer_restore_original_button"),
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(R.string.action_alt_video_restore_original),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                )
                            }
                        }
                    }
                    if (onAdoptPreview != null) {
                        Surface(
                            onClick = { onAdoptPreview(activeStory, alternatePreviewUrl) },
                            shape = RoundedCornerShape(10.dp),
                            color = SpotlightGold,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("viewer_adopt_preview_button"),
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(R.string.action_alt_video_adopt),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ObsidianCanvas,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Bottom bar: quick prev/next navigation + high-quality download button
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))
                    )
                )
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                IconButton(
                    onClick = {
                        if (pagerState.currentPage > 0) {
                            scope.launch {
                                pagerState.animateScrollToPage(pagerState.currentPage - 1)
                            }
                        }
                    },
                    enabled = pagerState.currentPage > 0,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f))
                        .testTag("viewer_prev_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.action_previous),
                        tint = if (pagerState.currentPage > 0) Color.White else Color.White.copy(alpha = 0.35f),
                    )
                }

                Button(
                    onClick = {
                        if (isLocalDownloadMode) {
                            onShareStory(activeStory)
                        } else {
                            onDownloadStory(activeStory)
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 50.dp)
                        .testTag("viewer_download_button"),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SpotlightGold,
                        contentColor = ObsidianCanvas,
                    ),
                ) {
                    Icon(
                        imageVector = when {
                            isLocalDownloadMode -> Icons.Rounded.Share
                            isActiveSaved -> Icons.Rounded.CheckCircle
                            else -> Icons.Rounded.Download
                        },
                        contentDescription = null,
                        tint = ObsidianCanvas,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = when {
                            isLocalDownloadMode -> stringResource(R.string.action_share_file)
                            isActiveSaved -> stringResource(R.string.label_saved)
                            else -> stringResource(R.string.action_download_single)
                        },
                        style = MaterialTheme.typography.labelLarge,
                    )
                }

                IconButton(
                    onClick = {
                        if (pagerState.currentPage < stories.lastIndex) {
                            scope.launch {
                                pagerState.animateScrollToPage(pagerState.currentPage + 1)
                            }
                        }
                    },
                    enabled = pagerState.currentPage < stories.lastIndex,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f))
                        .testTag("viewer_next_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = stringResource(R.string.action_next),
                        tint = if (pagerState.currentPage < stories.lastIndex) {
                            Color.White
                        } else {
                            Color.White.copy(alpha = 0.35f)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun StoryPhotoPage(
    story: StoryItem,
    displayPosition: Int,
    imageLoader: ImageLoader,
) {
    var zoomed by remember(story.id) { mutableStateOf(false) }
    val scale = if (zoomed) 2.1f else 1f

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(story.id) {
                detectTapGestures(
                    onDoubleTap = { zoomed = !zoomed }
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = story.mediaUrl,
            imageLoader = imageLoader,
            contentDescription = stringResource(R.string.cd_story_media, displayPosition),
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                ),
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun StoryVideoPage(
    story: StoryItem,
    effectiveMediaUrl: String,
    isCurrentPage: Boolean,
    isMuted: Boolean,
    hideWatermark: Boolean,
    onToggleMute: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val exoPlayer = remember(story.id, effectiveMediaUrl) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(effectiveMediaUrl))
            repeatMode = Player.REPEAT_MODE_ONE
            prepare()
        }
    }

    var isPlaying by remember(story.id, effectiveMediaUrl) { mutableStateOf(false) }
    var isBuffering by remember(story.id, effectiveMediaUrl) { mutableStateOf(true) }
    var currentPosMs by remember(story.id, effectiveMediaUrl) { mutableLongStateOf(0L) }
    var durationMs by remember(story.id, effectiveMediaUrl) { mutableLongStateOf(0L) }
    var isUserSeeking by remember(story.id, effectiveMediaUrl) { mutableStateOf(false) }
    var sliderPosition by remember(story.id, effectiveMediaUrl) { mutableFloatStateOf(0f) }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (exoPlayer.duration > 0L) {
                    durationMs = exoPlayer.duration
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                exoPlayer.pause()
            } else if (event == Lifecycle.Event.ON_RESUME && isCurrentPage) {
                exoPlayer.play()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(isCurrentPage) {
        exoPlayer.playWhenReady = isCurrentPage
        if (!isCurrentPage) {
            exoPlayer.pause()
        }
    }

    LaunchedEffect(isMuted) {
        exoPlayer.volume = if (isMuted) 0f else 1f
    }

    LaunchedEffect(exoPlayer, isCurrentPage) {
        while (isCurrentPage) {
            val dur = exoPlayer.duration.coerceAtLeast(0L)
            val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
            if (dur > 0L) {
                durationMs = dur
                currentPosMs = pos
                if (!isUserSeeking) {
                    sliderPosition = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                }
            }
            delay(200L)
        }
    }

    val videoScale = if (hideWatermark) VideoWatermarkCleaner.LIVE_PREVIEW_SCALE else 1f

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .pointerInput(story.id) {
                detectTapGestures(
                    onTap = {
                        if (exoPlayer.isPlaying) {
                            exoPlayer.pause()
                        } else {
                            exoPlayer.play()
                        }
                    }
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        AndroidView(
            factory = { ctx ->
                (LayoutInflater.from(ctx).inflate(R.layout.view_story_player, null) as PlayerView).apply {
                    player = exoPlayer
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                }
            },
            update = { view ->
                if (view.player !== exoPlayer) {
                    view.player = exoPlayer
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = videoScale,
                    scaleY = videoScale,
                ),
        )

        if (isBuffering && isCurrentPage) {
            CircularProgressIndicator(
                color = SpotlightGold,
                modifier = Modifier.size(44.dp),
            )
        } else if (!isPlaying && isCurrentPage) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .border(1.5.dp, SpotlightGold.copy(alpha = 0.8f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = stringResource(R.string.action_play),
                    tint = SpotlightGold,
                    modifier = Modifier.size(36.dp),
                )
            }
        }

        // Video scrubber + mute/play controls positioned cleanly above bottom viewer action bar
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 14.dp, end = 14.dp, bottom = 78.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconButton(
                onClick = {
                    if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                },
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (isPlaying) {
                        stringResource(R.string.action_pause)
                    } else {
                        stringResource(R.string.action_play)
                    },
                    tint = Color.White,
                )
            }

            Text(
                text = TimeFormatter.formatMediaPositionMs(currentPosMs),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
            )

            Slider(
                value = sliderPosition,
                onValueChange = { fraction ->
                    isUserSeeking = true
                    sliderPosition = fraction
                },
                onValueChangeFinished = {
                    if (durationMs > 0L) {
                        exoPlayer.seekTo((sliderPosition * durationMs).toLong())
                    }
                    isUserSeeking = false
                },
                colors = SliderDefaults.colors(
                    thumbColor = SpotlightGold,
                    activeTrackColor = SpotlightGold,
                    inactiveTrackColor = Color.White.copy(alpha = 0.28f),
                ),
                modifier = Modifier.weight(1f),
            )

            Text(
                text = TimeFormatter.formatMediaPositionMs(durationMs),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.8f),
            )

            IconButton(
                onClick = onToggleMute,
                modifier = Modifier.testTag("viewer_mute_button"),
            ) {
                Icon(
                    imageVector = if (isMuted) {
                        Icons.AutoMirrored.Rounded.VolumeOff
                    } else {
                        Icons.AutoMirrored.Rounded.VolumeUp
                    },
                    contentDescription = if (isMuted) {
                        stringResource(R.string.action_unmute)
                    } else {
                        stringResource(R.string.action_mute)
                    },
                    tint = Color.White,
                )
            }
        }
    }
}
