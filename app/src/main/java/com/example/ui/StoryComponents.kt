package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import com.example.R
import com.example.data.ArtistProfile
import com.example.data.ContentSection
import com.example.data.MediaSortOrder
import com.example.data.MediaType
import com.example.data.MergeStage
import com.example.data.StoryItem
import com.example.data.StorySubSection
import com.example.ui.theme.EmeraldSaved
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.ObsidianElevated
import com.example.ui.theme.SpotlightGold

@Composable
fun ArtistProfileBanner(
    profile: ArtistProfile,
    displayTitle: String,
    isTemporaryAccount: Boolean,
    isCurrentPinned: Boolean,
    totalStories: Int,
    totalPosts: Int,
    imageLoader: ImageLoader,
    onOpenSnapchat: () -> Unit,
    onTogglePinCurrent: () -> Unit,
    onSaveAndNameCurrent: () -> Unit,
    onReturnToDefaultRahma: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val previewBannerPainter = if (LocalInspectionMode.current) {
        painterResource(R.drawable.img_stage_banner_1798584746224)
    } else {
        null
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("artist_profile_banner"),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(
            width = 1.dp,
            color = if (!profile.isDefaultRahma) SpotlightGold.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 132.dp),
        ) {
            AsyncImage(
                model = R.drawable.img_stage_banner_1798584746224,
                imageLoader = imageLoader,
                contentDescription = stringResource(R.string.cd_stage_banner),
                placeholder = previewBannerPainter,
                error = previewBannerPainter,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .matchParentSize(),
            )

            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                ObsidianCanvas.copy(alpha = 0.92f),
                                ObsidianCanvas.copy(alpha = 0.74f),
                                ObsidianCanvas.copy(alpha = 0.86f),
                            )
                        )
                    )
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(66.dp)
                            .clip(CircleShape)
                            .border(
                                width = 2.5.dp,
                                brush = Brush.linearGradient(
                                    listOf(SpotlightGold, Color(0xFFFF9F1C))
                                ),
                                shape = CircleShape,
                            )
                            .padding(3.dp)
                            .clip(CircleShape)
                            .background(ObsidianElevated),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (!profile.avatarUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = profile.avatarUrl,
                                imageLoader = imageLoader,
                                contentDescription = stringResource(R.string.cd_profile_avatar),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = stringResource(R.string.cd_profile_avatar),
                                tint = SpotlightGold,
                                modifier = Modifier.size(30.dp),
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = displayTitle.ifBlank { profile.displayName.ifBlank { "@${profile.username}" } },
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (profile.isDefaultRahma) {
                                Icon(
                                    imageVector = Icons.Rounded.Verified,
                                    contentDescription = stringResource(R.string.artist_badge),
                                    tint = SpotlightGold,
                                    modifier = Modifier.size(18.dp),
                                )
                            } else {
                                AccountStatusBadge(
                                    isPinned = isCurrentPinned,
                                    isTemporary = isTemporaryAccount,
                                )
                            }
                        }

                        Text(
                            text = "@${profile.username} • ${stringResource(R.string.developer_rights_badge)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = SpotlightGold.copy(alpha = 0.9f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )

                        Spacer(modifier = Modifier.height(2.dp))

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            StatBadgePill(
                                text = stringResource(R.string.label_stories_count, totalStories),
                                highlight = true,
                            )
                            StatBadgePill(
                                text = stringResource(R.string.label_posts_count, totalPosts),
                                highlight = false,
                            )
                        }
                    }

                    Surface(
                        onClick = onOpenSnapchat,
                        shape = CircleShape,
                        color = SpotlightGold.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, SpotlightGold.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("open_snapchat_button"),
                    ) {
                        Box(
                            modifier = Modifier.size(48.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = stringResource(R.string.action_open_snapchat),
                                tint = SpotlightGold,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }

                // Quick Pin / Save & Name / Return to Rahma Riad bar when viewing a switched account
                if (!profile.isDefaultRahma) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            onClick = onTogglePinCurrent,
                            shape = RoundedCornerShape(12.dp),
                            color = if (isCurrentPinned) SpotlightGold else ObsidianElevated.copy(alpha = 0.92f),
                            border = BorderStroke(1.dp, SpotlightGold.copy(alpha = 0.55f)),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("banner_pin_account_button"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PushPin,
                                    contentDescription = null,
                                    tint = if (isCurrentPinned) ObsidianCanvas else SpotlightGold,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (isCurrentPinned) {
                                        stringResource(R.string.action_unpin_account)
                                    } else {
                                        stringResource(R.string.action_pin_account)
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isCurrentPinned) ObsidianCanvas else SpotlightGold,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        Surface(
                            onClick = onSaveAndNameCurrent,
                            shape = RoundedCornerShape(12.dp),
                            color = ObsidianElevated.copy(alpha = 0.92f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("banner_name_account_button"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.action_save_and_name),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        Surface(
                            onClick = onReturnToDefaultRahma,
                            shape = RoundedCornerShape(12.dp),
                            color = ObsidianElevated.copy(alpha = 0.92f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("banner_return_rahma_button"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.RestartAlt,
                                    contentDescription = stringResource(R.string.action_return_default_rahma),
                                    tint = SpotlightGold,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.action_return_short),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SpotlightGold,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SectionSwitcherBar(
    activeSection: ContentSection,
    allCount: Int,
    storiesCount: Int,
    postsCount: Int,
    onSelectSection: (ContentSection) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("section_switcher_bar"),
        shape = RoundedCornerShape(18.dp),
        color = ObsidianCard,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionTabButton(
                title = stringResource(R.string.section_all),
                count = allCount,
                icon = Icons.Rounded.AutoAwesome,
                selected = activeSection == ContentSection.ALL,
                onClick = { onSelectSection(ContentSection.ALL) },
                testTag = "section_all_tab",
                modifier = Modifier.weight(1f),
            )
            SectionTabButton(
                title = stringResource(R.string.section_stories),
                count = storiesCount,
                icon = Icons.Rounded.AutoStories,
                selected = activeSection == ContentSection.STORIES,
                onClick = { onSelectSection(ContentSection.STORIES) },
                testTag = "section_stories_tab",
                modifier = Modifier.weight(1f),
            )
            SectionTabButton(
                title = stringResource(R.string.section_posts),
                count = postsCount,
                icon = Icons.Rounded.Collections,
                selected = activeSection == ContentSection.POSTS,
                onClick = { onSelectSection(ContentSection.POSTS) },
                testTag = "section_posts_tab",
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
fun StorySubSectionBar(
    activeSubSection: StorySubSection,
    activeCount: Int,
    pinnedCount: Int,
    onSelectSubSection: (StorySubSection) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("story_sub_section_bar"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StorySubTabButton(
            title = stringResource(R.string.story_sub_active),
            count = activeCount,
            icon = Icons.Rounded.Bolt,
            selected = activeSubSection == StorySubSection.ACTIVE,
            onClick = { onSelectSubSection(StorySubSection.ACTIVE) },
            testTag = "story_sub_active_tab",
            modifier = Modifier.weight(1f),
        )
        StorySubTabButton(
            title = stringResource(R.string.story_sub_pinned),
            count = pinnedCount,
            icon = Icons.Rounded.PushPin,
            selected = activeSubSection == StorySubSection.PINNED,
            onClick = { onSelectSubSection(StorySubSection.PINNED) },
            testTag = "story_sub_pinned_tab",
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun StorySubTabButton(
    title: String,
    count: Int,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (selected) SpotlightGold.copy(alpha = 0.18f) else ObsidianCard,
        border = BorderStroke(
            width = if (selected) 1.4.dp else 1.dp,
            color = if (selected) SpotlightGold else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = modifier
            .heightIn(min = 48.dp)
            .testTag(testTag),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) SpotlightGold else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(17.dp),
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) SpotlightGold else MaterialTheme.colorScheme.onSurface,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.width(6.dp))
            Surface(
                shape = RoundedCornerShape(50),
                color = if (selected) SpotlightGold else ObsidianElevated,
            ) {
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected) ObsidianCanvas else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun SectionTabButton(
    title: String,
    count: Int,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (selected) SpotlightGold else Color.Transparent,
        modifier = modifier
            .heightIn(min = 48.dp)
            .testTag(testTag),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) ObsidianCanvas else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) ObsidianCanvas else MaterialTheme.colorScheme.onSurface,
                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.width(4.dp))
            Surface(
                shape = RoundedCornerShape(50),
                color = if (selected) {
                    ObsidianCanvas.copy(alpha = 0.16f)
                } else {
                    ObsidianElevated
                },
            ) {
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected) ObsidianCanvas else SpotlightGold,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun StatBadgePill(
    text: String,
    highlight: Boolean,
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (highlight) SpotlightGold.copy(alpha = 0.18f) else ObsidianElevated.copy(alpha = 0.85f),
        border = if (highlight) BorderStroke(1.dp, SpotlightGold.copy(alpha = 0.4f)) else null,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = if (highlight) SpotlightGold else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
        )
    }
}

@Composable
fun FilterChipsRow(
    selectedFilter: MediaFilter,
    allCount: Int,
    videoCount: Int,
    photoCount: Int,
    onFilterSelected: (MediaFilter) -> Unit,
    modifier: Modifier = Modifier,
    selectedSort: MediaSortOrder? = null,
    onSortSelected: ((MediaSortOrder) -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterPill(
                label = "${stringResource(R.string.filter_all)} ($allCount)",
                selected = selectedFilter == MediaFilter.ALL,
                onClick = { onFilterSelected(MediaFilter.ALL) },
                testTag = "filter_all_chip",
            )
            FilterPill(
                label = "${stringResource(R.string.filter_videos)} ($videoCount)",
                selected = selectedFilter == MediaFilter.VIDEOS,
                onClick = { onFilterSelected(MediaFilter.VIDEOS) },
                testTag = "filter_videos_chip",
            )
            FilterPill(
                label = "${stringResource(R.string.filter_photos)} ($photoCount)",
                selected = selectedFilter == MediaFilter.PHOTOS,
                onClick = { onFilterSelected(MediaFilter.PHOTOS) },
                testTag = "filter_photos_chip",
            )
        }

        if (selectedSort != null && onSortSelected != null) {
            SortOrderDropdownButton(
                selectedSort = selectedSort,
                onSortSelected = onSortSelected,
            )
        }
    }
}

@Composable
fun SortOrderDropdownButton(
    selectedSort: MediaSortOrder,
    onSortSelected: (MediaSortOrder) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }

    val activeLabel = when (selectedSort) {
        MediaSortOrder.NEWEST -> stringResource(R.string.sort_newest)
        MediaSortOrder.OLDEST -> stringResource(R.string.sort_oldest)
        MediaSortOrder.MOST_POPULAR -> stringResource(R.string.sort_most_popular)
    }

    Box(modifier = modifier) {
        Surface(
            onClick = { expanded = true },
            shape = RoundedCornerShape(14.dp),
            color = ObsidianElevated,
            border = BorderStroke(1.dp, SpotlightGold.copy(alpha = 0.55f)),
            modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("sort_order_button"),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Sort,
                    contentDescription = stringResource(R.string.cd_sort_media),
                    tint = SpotlightGold,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = activeLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = SpotlightGold,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = SpotlightGold,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = ObsidianCard,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, SpotlightGold.copy(alpha = 0.35f)),
            modifier = Modifier.testTag("sort_order_menu"),
        ) {
            val options = listOf(
                Triple(MediaSortOrder.NEWEST, R.string.sort_newest, Icons.Rounded.Schedule),
                Triple(MediaSortOrder.OLDEST, R.string.sort_oldest, Icons.Rounded.History),
                Triple(MediaSortOrder.MOST_POPULAR, R.string.sort_most_popular, Icons.Rounded.LocalFireDepartment),
            )
            options.forEach { (order, labelRes, icon) ->
                val isSelected = selectedSort == order
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(labelRes),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (isSelected) SpotlightGold else MaterialTheme.colorScheme.onSurface,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = if (isSelected) SpotlightGold else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp),
                        )
                    },
                    trailingIcon = {
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = SpotlightGold,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    },
                    onClick = {
                        expanded = false
                        onSortSelected(order)
                    },
                    modifier = Modifier.testTag("sort_option_${order.name.lowercase()}"),
                )
            }
        }
    }
}

@Composable
private fun FilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (selected) SpotlightGold else ObsidianCard,
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) SpotlightGold else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag(testTag),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) ObsidianCanvas else MaterialTheme.colorScheme.onSurface,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StoryGridTile(
    story: StoryItem,
    displayPosition: Int,
    selectionOrder: Int?,
    isSelectionMode: Boolean,
    isSaved: Boolean,
    imageLoader: ImageLoader,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggleSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isSelected = selectionOrder != null
    val scale by animateFloatAsState(
        targetValue = if (isSelected) 0.96f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
        label = "tile_selection_scale",
    )

    val borderColor = if (isSelected) SpotlightGold else MaterialTheme.colorScheme.outlineVariant
    val borderWidth = if (isSelected) 2.5.dp else 1.dp

    Box(
        modifier = modifier
            .scale(scale)
            .aspectRatio(9f / 16f)
            .clip(RoundedCornerShape(16.dp))
            .background(ObsidianCard)
            .border(borderWidth, borderColor, RoundedCornerShape(16.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .testTag("story_grid_tile_${story.index}"),
    ) {
        val context = LocalContext.current
        val thumbRequest = remember(story.thumbnailUrl, story.mediaType) {
            ImageRequest.Builder(context)
                .data(story.thumbnailUrl)
                .size(360, 640)
                .crossfade(150)
                .apply {
                    if (story.mediaType == MediaType.VIDEO) {
                        videoFrameMillis(500L)
                    }
                }
                .build()
        }
        AsyncImage(
            model = thumbRequest,
            imageLoader = imageLoader,
            contentDescription = stringResource(R.string.cd_story_thumbnail, displayPosition),
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )

        // Subtle dark vignette for crisp overlay legibility
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.Black.copy(alpha = 0.45f),
                            0.30f to Color.Transparent,
                            0.68f to Color.Transparent,
                            1.0f to Color.Black.copy(alpha = 0.82f),
                        )
                    )
                )
        )

        if (isSelected) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(SpotlightGold.copy(alpha = 0.14f))
            )
        }

        // Top-Start: show selection circle/order badge ONLY once selection mode has started
        if (isSelectionMode || isSelected) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .minimumInteractiveComponentSize()
                    .size(48.dp)
                    .clickable(onClick = onToggleSelect)
                    .testTag("story_select_badge_${story.index}"),
                contentAlignment = Alignment.Center,
            ) {
                if (isSelected) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(SpotlightGold)
                            .border(1.5.dp, ObsidianCanvas, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = selectionOrder.toString(),
                            style = MaterialTheme.typography.labelMedium,
                            color = ObsidianCanvas,
                            fontWeight = FontWeight.ExtraBold,
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.55f))
                            .border(
                                width = 1.5.dp,
                                color = Color.White.copy(alpha = 0.92f),
                                shape = CircleShape,
                            )
                    )
                }
            }
        }

        // Top-End: Media type pill (Video or Photo)
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = Color.Black.copy(alpha = 0.58f),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Icon(
                    imageVector = if (story.mediaType == MediaType.VIDEO) {
                        Icons.Rounded.Videocam
                    } else {
                        Icons.Rounded.Photo
                    },
                    contentDescription = null,
                    tint = if (story.mediaType == MediaType.VIDEO) SpotlightGold else Color.White,
                    modifier = Modifier.size(13.dp),
                )
                val durationLabel = TimeFormatter.formatDuration(story.durationSec)
                if (durationLabel != null) {
                    Text(
                        text = durationLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                    )
                }
            }
        }

        // Center subtle play emblem for videos when not selected
        if (story.mediaType == MediaType.VIDEO && !isSelectionMode) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f))
                    .border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        // Clean bottom bar: show relative publish time ("منذ ...") on BOTH photos and videos, plus saved indicator
        val timeText = TimeFormatter.formatRelativeArabic(story.timestampSec)
        if (timeText.isNotBlank() || isSaved) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (timeText.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color.Black.copy(alpha = 0.56f),
                        modifier = Modifier.weight(1f, fill = false),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Schedule,
                                contentDescription = null,
                                tint = SpotlightGold.copy(alpha = 0.92f),
                                modifier = Modifier.size(11.dp),
                            )
                            Text(
                                text = timeText,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.94f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                } else {
                    Spacer(modifier = Modifier.width(1.dp))
                }

                if (isSaved) {
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = stringResource(R.string.label_saved),
                        tint = EmeraldSaved,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun SelectionBottomActionBar(
    visible: Boolean,
    selectedCount: Int,
    selectedVideoCount: Int,
    onDownloadSelected: () -> Unit,
    onMergeAndDownload: () -> Unit,
    modifier: Modifier = Modifier,
    showMoveToHighlights: Boolean = false,
    onMoveToHighlights: () -> Unit = {},
) {
    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
        modifier = modifier,
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = ObsidianCard.copy(alpha = 0.97f),
            tonalElevation = 8.dp,
            shadowElevation = 16.dp,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            border = BorderStroke(1.dp, SpotlightGold.copy(alpha = 0.25f)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.label_selected_count, selectedCount),
                        style = MaterialTheme.typography.titleSmall,
                        color = SpotlightGold,
                    )
                    Text(
                        text = stringResource(R.string.label_merge_order_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (showMoveToHighlights) {
                    OutlinedButton(
                        onClick = onMoveToHighlights,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("move_to_highlights_button"),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, SpotlightGold.copy(alpha = 0.7f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = SpotlightGold.copy(alpha = 0.12f),
                            contentColor = SpotlightGold,
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PushPin,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "${stringResource(R.string.action_move_to_highlights)} ($selectedCount)",
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Button 1: Download Selected (تنزيل المحدد)
                    Button(
                        onClick = onDownloadSelected,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 52.dp)
                            .testTag("download_selected_button"),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SpotlightGold,
                            contentColor = ObsidianCanvas,
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "${stringResource(R.string.action_download_selected)} ($selectedCount)",
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    // Button 2 right beside it: Merge & Download (دمج وتنزيل)
                    FilledTonalButton(
                        onClick = onMergeAndDownload,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 52.dp)
                            .testTag("merge_download_button"),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = if (selectedVideoCount >= 2) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                ObsidianElevated
                            },
                            contentColor = if (selectedVideoCount >= 2) {
                                SpotlightGold
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        ),
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (selectedVideoCount >= 2) {
                                SpotlightGold.copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            },
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MovieCreation,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        val mergeLabel = if (selectedVideoCount >= 2) {
                            "${stringResource(R.string.action_merge_and_download)} ($selectedVideoCount)"
                        } else {
                            stringResource(R.string.action_merge_and_download)
                        }
                        Text(
                            text = mergeLabel,
                            style = MaterialTheme.typography.labelLarge,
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
fun BatchOperationDialog(
    operationState: BatchOperationState,
    onCancel: () -> Unit,
) {
    if (operationState is BatchOperationState.Idle) return

    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = ObsidianCard,
            border = BorderStroke(1.dp, SpotlightGold.copy(alpha = 0.35f)),
            tonalElevation = 8.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                when (operationState) {
                    is BatchOperationState.Downloading -> {
                        val fraction = if (operationState.total > 0) {
                            operationState.current.toFloat() / operationState.total.toFloat()
                        } else {
                            0f
                        }
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = null,
                            tint = SpotlightGold,
                            modifier = Modifier.size(34.dp),
                        )
                        Text(
                            text = stringResource(R.string.progress_downloading_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(
                                R.string.progress_downloading_item,
                                operationState.current,
                                operationState.total,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(50)),
                            color = SpotlightGold,
                            trackColor = ObsidianElevated,
                        )
                    }

                    is BatchOperationState.Merging -> {
                        val p = operationState.progress
                        Icon(
                            imageVector = Icons.Rounded.MovieCreation,
                            contentDescription = null,
                            tint = SpotlightGold,
                            modifier = Modifier.size(34.dp),
                        )
                        Text(
                            text = stringResource(R.string.action_merge_and_download),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        val stageText = when (p.stage) {
                            MergeStage.DOWNLOADING_CLIPS -> stringResource(
                                R.string.progress_merging_download,
                                p.currentClip,
                                p.totalClips,
                            )

                            MergeStage.MERGING_VIDEO -> stringResource(
                                R.string.progress_merging_combine,
                                p.totalClips,
                                p.percent,
                            )

                            MergeStage.SAVING_TO_GALLERY -> stringResource(
                                R.string.progress_saving_gallery
                            )
                        }
                        Text(
                            text = stageText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        LinearProgressIndicator(
                            progress = { (p.percent / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(50)),
                            color = SpotlightGold,
                            trackColor = ObsidianElevated,
                        )
                    }

                    BatchOperationState.Idle -> Unit
                }

                TextButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("cancel_operation_button"),
                ) {
                    Text(
                        text = stringResource(R.string.action_cancel),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
fun LoadingStoriesState(
    activeUsername: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        CircularProgressIndicator(
            color = SpotlightGold,
            strokeWidth = 3.dp,
            modifier = Modifier.size(44.dp),
        )
        Text(
            text = stringResource(R.string.state_loading_stories, activeUsername),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun EmptyOrErrorState(
    isError: Boolean,
    activeUsername: String,
    activeSection: ContentSection,
    activeStorySubSection: StorySubSection,
    otherSubSectionCount: Int,
    otherSectionCount: Int,
    errorMessage: String?,
    onRetry: () -> Unit,
    onSwitchOtherStorySubSection: () -> Unit,
    onSwitchOtherSection: () -> Unit,
    onOpenSnapchat: () -> Unit,
    modifier: Modifier = Modifier,
    isCheckingActiveStories: Boolean = false,
    onDeepCheckActiveStories: (() -> Unit)? = null,
    onOpenWebSession: (() -> Unit)? = null,
) {
    val showActiveStoriesChecking = !isError &&
        activeSection == ContentSection.STORIES &&
        activeStorySubSection == StorySubSection.ACTIVE &&
        isCheckingActiveStories

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 18.dp),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = ObsidianCard),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(SpotlightGold.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                if (showActiveStoriesChecking) {
                    CircularProgressIndicator(
                        color = SpotlightGold,
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(30.dp),
                    )
                } else {
                    Icon(
                        imageVector = if (isError) Icons.Rounded.CloudOff else Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = SpotlightGold,
                        modifier = Modifier.size(32.dp),
                    )
                }
            }

            Text(
                text = when {
                    isError -> stringResource(R.string.state_error_title)
                    showActiveStoriesChecking -> stringResource(R.string.story_sub_active)
                    activeSection == ContentSection.ALL -> stringResource(R.string.state_empty_all_title)
                    activeSection == ContentSection.POSTS -> stringResource(R.string.state_empty_posts_title)
                    activeStorySubSection == StorySubSection.PINNED -> stringResource(R.string.state_empty_pinned_title)
                    else -> stringResource(R.string.state_empty_title)
                },
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )

            Text(
                text = when {
                    isError -> errorMessage?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.state_error_network)
                    showActiveStoriesChecking -> stringResource(R.string.state_checking_active_stories, activeUsername)
                    activeSection == ContentSection.ALL -> stringResource(R.string.state_empty_all_subtitle, activeUsername)
                    activeSection == ContentSection.POSTS -> stringResource(R.string.state_empty_posts_subtitle, activeUsername)
                    activeStorySubSection == StorySubSection.PINNED -> stringResource(R.string.state_empty_pinned_subtitle, activeUsername)
                    else -> stringResource(R.string.state_empty_subtitle, activeUsername)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            if (!isError &&
                activeSection == ContentSection.STORIES &&
                activeStorySubSection == StorySubSection.ACTIVE &&
                !isCheckingActiveStories &&
                onDeepCheckActiveStories != null
            ) {
                OutlinedButton(
                    onClick = onDeepCheckActiveStories,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, SpotlightGold.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("deep_check_active_stories_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = SpotlightGold,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.action_deep_check_active_stories),
                        color = SpotlightGold,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }

                if (onOpenWebSession != null) {
                    Button(
                        onClick = onOpenWebSession,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SpotlightGold,
                            contentColor = ObsidianCanvas,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .testTag("open_interactive_web_session_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Language,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.action_open_interactive_web_session),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            if (!isError && activeSection == ContentSection.STORIES && otherSubSectionCount > 0) {
                Button(
                    onClick = onSwitchOtherStorySubSection,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SpotlightGold,
                        contentColor = ObsidianCanvas,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .testTag("switch_other_story_sub_button"),
                ) {
                    Text(
                        text = if (activeStorySubSection == StorySubSection.ACTIVE) {
                            stringResource(R.string.action_browse_pinned_stories, otherSubSectionCount)
                        } else {
                            stringResource(R.string.action_browse_active_stories, otherSubSectionCount)
                        },
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            } else if (!isError && otherSectionCount > 0) {
                Button(
                    onClick = onSwitchOtherSection,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SpotlightGold,
                        contentColor = ObsidianCanvas,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .testTag("switch_other_section_button"),
                ) {
                    Text(
                        text = if (activeSection == ContentSection.STORIES) {
                            stringResource(R.string.action_browse_posts, otherSectionCount)
                        } else {
                            stringResource(R.string.action_browse_stories, otherSectionCount)
                        },
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onRetry,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, SpotlightGold.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("retry_stories_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        tint = SpotlightGold,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isError) {
                            stringResource(R.string.action_retry)
                        } else {
                            stringResource(R.string.action_refresh)
                        },
                        color = SpotlightGold,
                    )
                }

                OutlinedButton(
                    onClick = onOpenSnapchat,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("empty_open_snapchat_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.action_open_snapchat),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
fun DeveloperRightsFooter(
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp)
            .testTag("developer_rights_footer"),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(50),
            color = ObsidianCard.copy(alpha = 0.94f),
            border = BorderStroke(1.dp, SpotlightGold.copy(alpha = 0.45f)),
            tonalElevation = 4.dp,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Verified,
                    contentDescription = null,
                    tint = SpotlightGold,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(R.string.developer_rights_footer),
                    style = MaterialTheme.typography.labelMedium,
                    color = SpotlightGold,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
fun SelectAllTopPill(
    allSelected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        color = if (allSelected) SpotlightGold else SpotlightGold.copy(alpha = 0.14f),
        border = BorderStroke(
            width = 1.dp,
            color = if (enabled) SpotlightGold.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = modifier
            .heightIn(min = 48.dp)
            .testTag("select_all_button"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (allSelected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = ObsidianCanvas,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = if (allSelected) {
                    stringResource(R.string.action_deselect_all)
                } else {
                    stringResource(R.string.action_select_all)
                },
                style = MaterialTheme.typography.labelMedium,
                color = if (allSelected) ObsidianCanvas else SpotlightGold,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
