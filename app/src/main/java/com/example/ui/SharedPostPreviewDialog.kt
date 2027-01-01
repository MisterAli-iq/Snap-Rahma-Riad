package com.example.ui

import android.view.LayoutInflater
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PersonSearch
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
import com.example.ui.theme.MistInk
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.ObsidianElevated
import com.example.ui.theme.ObsidianOutline
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.SpotlightGold

@Composable
fun SharedPostPreviewDialog(
    state: SharedPostDialogState,
    savedIds: Set<String>,
    imageLoader: ImageLoader,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onDownloadItem: (StoryItem) -> Unit,
    onDownloadAll: (List<StoryItem>) -> Unit = {},
    onViewAuthorAccount: (String) -> Unit,
) {
    if (state is SharedPostDialogState.Hidden) return

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.93f)
                .widthIn(max = 520.dp)
                .testTag("shared_post_dialog"),
            shape = RoundedCornerShape(26.dp),
            color = ObsidianSurface,
            border = BorderStroke(1.2.dp, SpotlightGold.copy(alpha = 0.45f)),
            shadowElevation = 24.dp,
        ) {
            when (state) {
                is SharedPostDialogState.Loading -> {
                    SharedPostLoadingBody(onDismiss = onDismiss)
                }

                is SharedPostDialogState.Error -> {
                    SharedPostErrorBody(
                        message = state.message,
                        onRetry = onRetry,
                        onDismiss = onDismiss,
                    )
                }

                is SharedPostDialogState.Loaded -> {
                    SharedPostLoadedBody(
                        payload = state.payload,
                        savedIds = savedIds,
                        imageLoader = imageLoader,
                        onDismiss = onDismiss,
                        onDownloadItem = onDownloadItem,
                        onDownloadAll = onDownloadAll,
                        onViewAuthorAccount = onViewAuthorAccount,
                    )
                }

                SharedPostDialogState.Hidden -> Unit
            }
        }
    }
}

@Composable
private fun SharedPostLoadingBody(
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.shared_post_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("close_shared_post_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.action_close),
                    tint = MistInk,
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        CircularProgressIndicator(
            color = SpotlightGold,
            strokeWidth = 3.dp,
            modifier = Modifier.size(44.dp),
        )
        Text(
            text = stringResource(R.string.shared_post_loading),
            style = MaterialTheme.typography.bodyMedium,
            color = MistInk,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun SharedPostErrorBody(
    message: String,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.shared_post_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("close_shared_post_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.action_close),
                    tint = MistInk,
                )
            }
        }

        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(SpotlightGold.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.CloudOff,
                contentDescription = null,
                tint = SpotlightGold,
                modifier = Modifier.size(28.dp),
            )
        }

        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MistInk,
            textAlign = TextAlign.Center,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = onRetry,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = SpotlightGold,
                    contentColor = ObsidianCanvas,
                ),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("retry_shared_post_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.action_retry))
            }

            OutlinedButton(
                onClick = onDismiss,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, ObsidianOutline),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.action_close), color = MistInk)
            }
        }
    }
}

@Composable
private fun SharedPostLoadedBody(
    payload: com.example.data.SharedPostPayload,
    savedIds: Set<String>,
    imageLoader: ImageLoader,
    onDismiss: () -> Unit,
    onDownloadItem: (StoryItem) -> Unit,
    onDownloadAll: (List<StoryItem>) -> Unit,
    onViewAuthorAccount: (String) -> Unit,
) {
    val items = payload.items
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { items.size })
    var isMuted by remember { mutableStateOf(false) }

    val activeItem = items.getOrNull(pagerState.currentPage) ?: items.first()
    val isSaved = activeItem.id in savedIds

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = SpotlightGold.copy(alpha = 0.16f),
                ) {
                    Icon(
                        imageVector = if (activeItem.mediaType == MediaType.VIDEO) {
                            Icons.Rounded.Videocam
                        } else {
                            Icons.Rounded.Photo
                        },
                        contentDescription = null,
                        tint = SpotlightGold,
                        modifier = Modifier
                            .padding(8.dp)
                            .size(20.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (payload.isStory) {
                            stringResource(R.string.shared_story_title)
                        } else {
                            stringResource(R.string.shared_post_title)
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val relTime = TimeFormatter.formatRelativeArabic(activeItem.timestampSec)
                    val subtitle = buildString {
                        append(
                            if (activeItem.mediaType == MediaType.VIDEO) {
                                stringResource(R.string.label_video)
                            } else {
                                stringResource(R.string.label_photo)
                            }
                        )
                        if (relTime.isNotBlank()) {
                            append(" • $relTime")
                        }
                        if (items.size > 1) {
                            append(" • ${pagerState.currentPage + 1} / ${items.size}")
                        }
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = SpotlightGold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            IconButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("close_shared_post_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.action_close),
                    tint = MistInk,
                )
            }
        }

        // Preview Viewport (Video Player or Photo)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(390.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Color.Black),
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val item = items[page]
                val isCurrent = pagerState.currentPage == page
                if (item.mediaType == MediaType.VIDEO) {
                    SharedPostVideoPlayer(
                        mediaUrl = item.mediaUrl,
                        isCurrent = isCurrent,
                        isMuted = isMuted,
                        onToggleMute = { isMuted = !isMuted },
                    )
                } else {
                    AsyncImage(
                        model = item.mediaUrl,
                        imageLoader = imageLoader,
                        contentDescription = stringResource(R.string.shared_post_title),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        // Direct High-Quality Download Button
        Button(
            onClick = { onDownloadItem(activeItem) },
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (isSaved) EmeraldSaved else SpotlightGold,
                contentColor = ObsidianCanvas,
            ),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .testTag("shared_post_download_button"),
        ) {
            Icon(
                imageVector = if (isSaved) Icons.Rounded.CheckCircle else Icons.Rounded.Download,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = if (isSaved) {
                    stringResource(R.string.shared_post_downloaded)
                } else {
                    stringResource(R.string.action_direct_download)
                },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.ExtraBold,
            )
        }

        // One-tap Download All button when a shared `/t/` story link contains multiple snaps
        if (items.size > 1) {
            OutlinedButton(
                onClick = { onDownloadAll(items) },
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, SpotlightGold.copy(alpha = 0.55f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("shared_post_download_all_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Download,
                    contentDescription = null,
                    tint = SpotlightGold,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.action_download_all_shared, items.size),
                    style = MaterialTheme.typography.labelLarge,
                    color = SpotlightGold,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        // Optional: Browse shared post author temporarily
        val author = payload.authorUsername?.takeIf { it.isNotBlank() }
        if (author != null) {
            OutlinedButton(
                onClick = { onViewAuthorAccount(author) },
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, ObsidianOutline),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("shared_post_view_author_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PersonSearch,
                    contentDescription = null,
                    tint = SpotlightGold,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.action_browse_shared_author, author),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun SharedPostVideoPlayer(
    mediaUrl: String,
    isCurrent: Boolean,
    isMuted: Boolean,
    onToggleMute: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }

    val exoPlayer = remember(mediaUrl) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(mediaUrl))
            repeatMode = Player.REPEAT_MODE_ONE
            prepare()
        }
    }

    LaunchedEffect(isCurrent, isPlaying) {
        exoPlayer.playWhenReady = isCurrent && isPlaying
    }

    LaunchedEffect(isMuted) {
        exoPlayer.volume = if (isMuted) 0f else 1f
    }

    DisposableEffect(exoPlayer, lifecycleOwner) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
            }
        }
        val lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                exoPlayer.playWhenReady = false
            } else if (event == Lifecycle.Event.ON_RESUME && isCurrent && isPlaying) {
                exoPlayer.playWhenReady = true
            }
        }
        exoPlayer.addListener(listener)
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
        onDispose {
            exoPlayer.removeListener(listener)
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            exoPlayer.release()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { isPlaying = !isPlaying }
                )
            },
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
            modifier = Modifier.fillMaxSize(),
        )

        if (isBuffering) {
            CircularProgressIndicator(
                color = SpotlightGold,
                strokeWidth = 2.5.dp,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(36.dp),
            )
        }

        if (!isPlaying && !isBuffering) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.6f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = stringResource(R.string.action_play),
                    tint = SpotlightGold,
                    modifier = Modifier.size(32.dp),
                )
            }
        }

        // Bottom-end controls: Play/Pause + Mute
        Row(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = ObsidianCard.copy(alpha = 0.78f),
            ) {
                IconButton(onClick = { isPlaying = !isPlaying }) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) {
                            stringResource(R.string.action_pause)
                        } else {
                            stringResource(R.string.action_play)
                        },
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Surface(
                shape = CircleShape,
                color = ObsidianCard.copy(alpha = 0.78f),
            ) {
                IconButton(onClick = onToggleMute) {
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
                        tint = if (isMuted) MistInk else SpotlightGold,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}
