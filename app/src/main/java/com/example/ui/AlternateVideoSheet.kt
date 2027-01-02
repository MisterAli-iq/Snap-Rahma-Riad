package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Hd
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import coil.compose.AsyncImage
import com.example.R
import com.example.data.AlternateSearchResult
import com.example.data.AlternateSortMode
import com.example.data.AlternateSourceKind
import com.example.data.AlternateVideoCandidate
import com.example.data.AlternateVideoFinder
import com.example.ui.theme.EmeraldSaved
import com.example.ui.theme.MistInk
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.ObsidianElevated
import com.example.ui.theme.ObsidianOutline
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.SpotlightGold
import java.util.Locale

data class AlternateVideoSheetState(
    val isOpen: Boolean = false,
    val isLoading: Boolean = false,
    val targetItemId: String? = null,
    val result: AlternateSearchResult? = null,
    val sortMode: AlternateSortMode = AlternateSortMode.BEST_MATCH,
    val deepSearchEnabled: Boolean = false,
    val previewUrl: String? = null,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlternateVideoSheet(
    state: AlternateVideoSheetState,
    imageLoader: ImageLoader,
    onDismiss: () -> Unit,
    onSelectSortMode: (AlternateSortMode) -> Unit,
    onToggleDeepSearch: () -> Unit,
    onRefresh: () -> Unit,
    onPreviewCandidate: (AlternateVideoCandidate) -> Unit,
    onAdoptCandidate: (AlternateVideoCandidate) -> Unit,
    onOpenWebSessionFallback: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val result = state.result

    val sortedExact = remember(result, state.sortMode) {
        result?.let { AlternateVideoFinder.sortCandidates(it.exactMatches, state.sortMode) }.orEmpty()
    }
    val sortedClose = remember(result, state.sortMode) {
        result?.let { AlternateVideoFinder.sortCandidates(it.closeMatches, state.sortMode) }.orEmpty()
    }
    val hasAlternateClean = remember(sortedExact, sortedClose) {
        (sortedExact + sortedClose).any { !it.isCurrent && it.isLikelyWatermarkFree }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ObsidianSurface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .size(width = 40.dp, height = 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(ObsidianOutline)
            )
        },
        modifier = Modifier.testTag("alternate_video_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = SpotlightGold.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, SpotlightGold.copy(alpha = 0.35f)),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoFixHigh,
                            contentDescription = null,
                            tint = SpotlightGold,
                            modifier = Modifier
                                .padding(8.dp)
                                .size(22.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.alt_video_sheet_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(R.string.alt_video_sheet_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MistInk,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                IconButton(
                    onClick = onRefresh,
                    enabled = !state.isLoading,
                    modifier = Modifier.testTag("alt_video_refresh_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.action_alt_video_retry_refresh),
                        tint = if (state.isLoading) MistInk else SpotlightGold,
                    )
                }

                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("alt_video_close_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.action_close),
                        tint = MistInk,
                    )
                }
            }

            // Sort chips + Deep Unfiltered Search ("بحث عميق") button in one clean row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SortChipItem(
                    label = stringResource(R.string.alt_video_sort_best),
                    selected = state.sortMode == AlternateSortMode.BEST_MATCH,
                    onClick = { onSelectSortMode(AlternateSortMode.BEST_MATCH) },
                    testTag = "alt_sort_best",
                )
                SortChipItem(
                    label = stringResource(R.string.alt_video_sort_quality),
                    selected = state.sortMode == AlternateSortMode.HIGHEST_QUALITY,
                    onClick = { onSelectSortMode(AlternateSortMode.HIGHEST_QUALITY) },
                    testTag = "alt_sort_quality",
                )
                SortChipItem(
                    label = stringResource(R.string.alt_video_sort_size),
                    selected = state.sortMode == AlternateSortMode.LARGEST_SIZE,
                    onClick = { onSelectSortMode(AlternateSortMode.LARGEST_SIZE) },
                    testTag = "alt_sort_size",
                )

                // Deep Search ("بحث عميق") toggle button right beside sort controls
                Surface(
                    onClick = onToggleDeepSearch,
                    shape = RoundedCornerShape(12.dp),
                    color = if (state.deepSearchEnabled) SpotlightGold else ObsidianElevated,
                    border = BorderStroke(
                        1.dp,
                        if (state.deepSearchEnabled) SpotlightGold else SpotlightGold.copy(alpha = 0.45f),
                    ),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("alt_deep_search_button"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.TravelExplore,
                            contentDescription = null,
                            tint = if (state.deepSearchEnabled) ObsidianCanvas else SpotlightGold,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(R.string.alt_video_deep_search_label),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = if (state.deepSearchEnabled) ObsidianCanvas else SpotlightGold,
                        )
                    }
                }
            }

            if (state.deepSearchEnabled) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = SpotlightGold.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, SpotlightGold.copy(alpha = 0.30f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = SpotlightGold,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(R.string.alt_video_deep_search_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = SpotlightGold,
                        )
                    }
                }
            } else if (result?.usedCache == true) {
                Text(
                    text = stringResource(R.string.alt_video_cached_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MistInk,
                    modifier = Modifier.padding(horizontal = 2.dp),
                )
            }

            // Loading state
            if (state.isLoading) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(
                        color = SpotlightGold,
                        modifier = Modifier.size(34.dp),
                    )
                    Text(
                        text = stringResource(
                            if (state.deepSearchEnabled) {
                                R.string.alt_video_deep_searching
                            } else {
                                R.string.alt_video_searching
                            }
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MistInk,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 14.dp),
                ) {
                    if (sortedExact.isNotEmpty()) {
                        item(key = "header_exact") {
                            Text(
                                text = stringResource(R.string.alt_video_section_exact, sortedExact.size),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = SpotlightGold,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                        items(sortedExact, key = { "exact_${it.url}" }) { candidate ->
                            AlternateVideoCandidateCard(
                                candidate = candidate,
                                isPreviewing = state.previewUrl == candidate.url,
                                imageLoader = imageLoader,
                                onPreview = { onPreviewCandidate(candidate) },
                                onAdopt = { onAdoptCandidate(candidate) },
                            )
                        }
                    }

                    if (sortedClose.isNotEmpty()) {
                        item(key = "header_close") {
                            Text(
                                text = stringResource(
                                    if (state.deepSearchEnabled) {
                                        R.string.alt_video_section_all_deep
                                    } else {
                                        R.string.alt_video_section_close
                                    },
                                    sortedClose.size,
                                ),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MistInk,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                        items(sortedClose, key = { "close_${it.url}" }) { candidate ->
                            AlternateVideoCandidateCard(
                                candidate = candidate,
                                isPreviewing = state.previewUrl == candidate.url,
                                imageLoader = imageLoader,
                                onPreview = { onPreviewCandidate(candidate) },
                                onAdopt = { onAdoptCandidate(candidate) },
                            )
                        }
                    }

                    if (!hasAlternateClean) {
                        item(key = "fallback_note") {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = ObsidianCard,
                                border = BorderStroke(1.dp, ObsidianOutline),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.Top,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.WarningAmber,
                                            contentDescription = null,
                                            tint = SpotlightGold,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Text(
                                            text = stringResource(R.string.alt_video_empty_clean_note),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MistInk,
                                        )
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        if (!state.deepSearchEnabled) {
                                            OutlinedButton(
                                                onClick = onToggleDeepSearch,
                                                shape = RoundedCornerShape(12.dp),
                                                border = BorderStroke(1.dp, SpotlightGold.copy(alpha = 0.6f)),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .heightIn(min = 48.dp)
                                                    .testTag("alt_video_fallback_deep_button"),
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.TravelExplore,
                                                    contentDescription = null,
                                                    tint = SpotlightGold,
                                                    modifier = Modifier.size(16.dp),
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    text = stringResource(R.string.alt_video_deep_search_label),
                                                    color = SpotlightGold,
                                                    style = MaterialTheme.typography.labelMedium,
                                                )
                                            }
                                        }
                                        OutlinedButton(
                                            onClick = onOpenWebSessionFallback,
                                            shape = RoundedCornerShape(12.dp),
                                            border = BorderStroke(1.dp, ObsidianOutline),
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp)
                                                .testTag("alt_video_open_web_session_button"),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Language,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = stringResource(R.string.action_alt_video_open_web_session),
                                                style = MaterialTheme.typography.labelMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SortChipItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            )
        },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = SpotlightGold.copy(alpha = 0.2f),
            selectedLabelColor = SpotlightGold,
            containerColor = ObsidianCard,
            labelColor = MistInk,
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = ObsidianOutline,
            selectedBorderColor = SpotlightGold.copy(alpha = 0.7f),
        ),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag(testTag),
    )
}

@Composable
private fun AlternateVideoCandidateCard(
    candidate: AlternateVideoCandidate,
    isPreviewing: Boolean,
    imageLoader: ImageLoader,
    onPreview: () -> Unit,
    onAdopt: () -> Unit,
) {
    val borderColor = when {
        isPreviewing -> SpotlightGold
        candidate.isCurrent -> ObsidianOutline
        candidate.isLikelyWatermarkFree -> EmeraldSaved.copy(alpha = 0.55f)
        else -> ObsidianOutline
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isPreviewing) ObsidianElevated else ObsidianCard,
        border = BorderStroke(if (isPreviewing) 1.5.dp else 1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onPreview)
            .testTag("alt_video_candidate_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 60.dp, height = 78.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(ObsidianCanvas),
                    contentAlignment = Alignment.Center,
                ) {
                    if (candidate.thumbnailUrl.isNotBlank()) {
                        AsyncImage(
                            model = candidate.thumbnailUrl,
                            imageLoader = imageLoader,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.matchParentSize(),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.Black.copy(alpha = 0.6f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (isPreviewing) Icons.Rounded.CheckCircle else Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = if (isPreviewing) SpotlightGold else Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    // Top badges row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (isPreviewing) {
                            MiniBadge(
                                text = stringResource(R.string.alt_video_badge_previewing),
                                background = SpotlightGold.copy(alpha = 0.22f),
                                content = SpotlightGold,
                            )
                        } else if (candidate.isCurrent) {
                            MiniBadge(
                                text = stringResource(R.string.alt_video_badge_current),
                                background = Color.White.copy(alpha = 0.12f),
                                content = Color.White,
                            )
                        }

                        if (candidate.isLikelyWatermarkFree) {
                            MiniBadge(
                                text = stringResource(R.string.alt_video_badge_clean),
                                background = EmeraldSaved.copy(alpha = 0.18f),
                                content = EmeraldSaved,
                                icon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Verified,
                                        contentDescription = null,
                                        tint = EmeraldSaved,
                                        modifier = Modifier.size(12.dp),
                                    )
                                },
                            )
                        } else {
                            MiniBadge(
                                text = stringResource(R.string.alt_video_badge_watermarked),
                                background = SpotlightGold.copy(alpha = 0.14f),
                                content = SpotlightGold,
                            )
                        }

                        if (!candidate.isCurrent && candidate.matchScore > 0) {
                            MiniBadge(
                                text = stringResource(R.string.alt_video_badge_match, candidate.matchScore),
                                background = ObsidianElevated,
                                content = MistInk,
                            )
                        }
                    }

                    // Source + metadata row (resolution, file size, duration)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = sourceLabelFor(candidate.sourceKind),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        candidate.resolutionLabel?.let { res ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Hd,
                                    contentDescription = null,
                                    tint = SpotlightGold,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = res,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SpotlightGold,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                        candidate.fileSizeBytes?.let { bytes ->
                            Text(
                                text = formatFileSizeMb(bytes),
                                style = MaterialTheme.typography.labelSmall,
                                color = MistInk,
                            )
                        }
                    }

                    if (!candidate.title.isNullOrBlank()) {
                        Text(
                            text = candidate.title,
                            style = MaterialTheme.typography.bodySmall,
                            color = MistInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        Text(
                            text = candidate.url.substringAfter("://").take(58),
                            style = MaterialTheme.typography.bodySmall,
                            color = MistInk.copy(alpha = 0.78f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onPreview,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, if (isPreviewing) SpotlightGold else ObsidianOutline),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("alt_video_preview_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = if (isPreviewing) SpotlightGold else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(
                            if (isPreviewing) R.string.alt_video_badge_previewing else R.string.action_alt_video_preview
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isPreviewing) SpotlightGold else MaterialTheme.colorScheme.onSurface,
                    )
                }

                if (!candidate.isCurrent) {
                    Button(
                        onClick = onAdopt,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SpotlightGold,
                            contentColor = ObsidianCanvas,
                        ),
                        modifier = Modifier
                            .weight(1.3f)
                            .heightIn(min = 48.dp)
                            .testTag("alt_video_adopt_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.action_alt_video_adopt),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniBadge(
    text: String,
    background: Color,
    content: Color,
    icon: (@Composable () -> Unit)? = null,
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = background,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            icon?.invoke()
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = content,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun sourceLabelFor(kind: AlternateSourceKind): String = when (kind) {
    AlternateSourceKind.CURRENT_ITEM -> stringResource(R.string.alt_video_source_current)
    AlternateSourceKind.CLEAN_SNAP_URLS -> stringResource(R.string.alt_video_source_clean)
    AlternateSourceKind.ACCOUNT_CACHE -> stringResource(R.string.alt_video_source_cache)
    AlternateSourceKind.LIVE_REFETCH -> stringResource(R.string.alt_video_source_live)
    AlternateSourceKind.WATERMARKED_META -> stringResource(R.string.alt_video_source_meta)
    AlternateSourceKind.DIRECT_STREAM -> stringResource(R.string.alt_video_source_stream)
}

private fun formatFileSizeMb(bytes: Long): String {
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return if (mb >= 1.0) {
        String.format(Locale.US, "%.1f MB", mb)
    } else {
        "${(bytes / 1024L).coerceAtLeast(1L)} KB"
    }
}
