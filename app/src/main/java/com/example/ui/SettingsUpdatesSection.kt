package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.ui.theme.CoralError
import com.example.ui.theme.EmeraldSaved
import com.example.ui.theme.MistInk
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.ObsidianElevated
import com.example.ui.theme.ObsidianOutline
import com.example.ui.theme.SpotlightGold
import com.example.update.AppUpdateCheckState
import com.example.update.AppUpdateManager
import com.example.update.AppUpdateReleaseInfo

/**
 * Collapsible "تحديثات التطبيق" card embedded inside SettingsScreen.
 * Collapsed by default; supports RTL Arabic layout, Material 3 styling, and >= 48.dp touch targets.
 */
@Composable
fun SettingsUpdatesSection(
    updateState: AppUpdateCheckState,
    autoCheckEnabled: Boolean,
    lastCheckedAtMs: Long,
    onCheckForUpdates: () -> Unit,
    onDownloadUpdate: (AppUpdateReleaseInfo) -> Unit,
    onOpenReleasesPage: (String) -> Unit,
    onToggleAutoCheck: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    currentVersionName: String = BuildConfig.VERSION_NAME,
    currentVersionCode: Int = BuildConfig.VERSION_CODE,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }

    val badgeLabel: String
    val badgeBg: Color
    val badgeFg: Color
    when (updateState) {
        is AppUpdateCheckState.UpdateAvailable -> {
            badgeLabel = stringResource(R.string.updates_badge_available, updateState.release.versionName)
            badgeBg = SpotlightGold
            badgeFg = ObsidianCanvas
        }

        is AppUpdateCheckState.UpToDate -> {
            badgeLabel = stringResource(R.string.updates_badge_up_to_date)
            badgeBg = EmeraldSaved.copy(alpha = 0.18f)
            badgeFg = EmeraldSaved
        }

        is AppUpdateCheckState.Checking -> {
            badgeLabel = stringResource(R.string.updates_badge_checking)
            badgeBg = SpotlightGold.copy(alpha = 0.16f)
            badgeFg = SpotlightGold
        }

        is AppUpdateCheckState.Idle,
        is AppUpdateCheckState.Error -> {
            badgeLabel = "v$currentVersionName"
            badgeBg = ObsidianElevated
            badgeFg = MaterialTheme.colorScheme.onSurfaceVariant
        }
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("updates_section_card"),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = ObsidianCard),
        border = BorderStroke(
            width = if (updateState is AppUpdateCheckState.UpdateAvailable) 1.5.dp else 1.dp,
            color = if (updateState is AppUpdateCheckState.UpdateAvailable) {
                SpotlightGold.copy(alpha = 0.7f)
            } else {
                ObsidianOutline
            },
        ),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Collapsible Header Row (48.dp+ touch target)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 16.dp, vertical = 14.dp)
                    .testTag("updates_section_header"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(
                            if (updateState is AppUpdateCheckState.UpdateAvailable) {
                                SpotlightGold.copy(alpha = 0.22f)
                            } else {
                                ObsidianElevated
                            }
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (updateState is AppUpdateCheckState.UpdateAvailable) {
                            Icons.Rounded.NewReleases
                        } else {
                            Icons.Rounded.SystemUpdate
                        },
                        contentDescription = null,
                        tint = SpotlightGold,
                        modifier = Modifier.size(22.dp),
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.settings_updates_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = stringResource(R.string.settings_updates_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MistInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Surface(
                    shape = RoundedCornerShape(50),
                    color = badgeBg,
                    modifier = Modifier.testTag("updates_status_badge"),
                ) {
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeFg,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }

                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) {
                        stringResource(R.string.action_collapse)
                    } else {
                        stringResource(R.string.action_expand)
                    },
                    tint = MistInk,
                    modifier = Modifier.size(22.dp),
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 16.dp)
                        .testTag("updates_section_body"),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    HorizontalDivider(color = ObsidianOutline.copy(alpha = 0.7f))

                    // App Version & Last Check Info Card
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = ObsidianElevated.copy(alpha = 0.65f),
                        border = BorderStroke(1.dp, ObsidianOutline.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = stringResource(
                                    R.string.updates_current_version_line,
                                    currentVersionName,
                                    currentVersionCode,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = SpotlightGold,
                                modifier = Modifier.testTag("updates_current_version_text"),
                            )
                            Text(
                                text = stringResource(
                                    R.string.updates_last_checked_line,
                                    AppUpdateManager.formatLastCheckedArabic(lastCheckedAtMs),
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MistInk,
                                modifier = Modifier.testTag("updates_last_checked_text"),
                            )
                            Text(
                                text = stringResource(
                                    R.string.updates_repo_active_line,
                                    AppUpdateManager.DEFAULT_REPO_SLUG,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MistInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("updates_repo_active_text"),
                            )
                        }
                    }

                    // Primary Check for Updates Button
                    val isChecking = updateState is AppUpdateCheckState.Checking
                    Button(
                        onClick = onCheckForUpdates,
                        enabled = !isChecking,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SpotlightGold,
                            contentColor = ObsidianCanvas,
                            disabledContainerColor = SpotlightGold.copy(alpha = 0.45f),
                            disabledContentColor = ObsidianCanvas,
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .testTag("check_updates_button"),
                    ) {
                        if (isChecking) {
                            CircularProgressIndicator(
                                strokeWidth = 2.2.dp,
                                color = ObsidianCanvas,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.updates_badge_checking),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.action_check_updates),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }

                    // State-driven result panel
                    when (updateState) {
                        is AppUpdateCheckState.UpdateAvailable -> {
                            UpdateAvailablePanel(
                                release = updateState.release,
                                onDownloadUpdate = { onDownloadUpdate(updateState.release) },
                                onOpenReleasesPage = { onOpenReleasesPage(updateState.release.releasePageUrl) },
                            )
                        }

                        is AppUpdateCheckState.UpToDate -> {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = EmeraldSaved.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, EmeraldSaved.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("updates_up_to_date_card"),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = null,
                                        tint = EmeraldSaved,
                                        modifier = Modifier.size(22.dp),
                                    )
                                    Text(
                                        text = stringResource(
                                            R.string.updates_up_to_date_message,
                                            updateState.currentVersionName,
                                        ),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        }

                        is AppUpdateCheckState.Error -> {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = CoralError.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, CoralError.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("updates_error_card"),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.Top,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.ErrorOutline,
                                            contentDescription = null,
                                            tint = CoralError,
                                            modifier = Modifier.size(22.dp),
                                        )
                                        Text(
                                            text = updateState.message,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            onOpenReleasesPage(AppUpdateManager.RELEASES_PAGE_URL)
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, SpotlightGold.copy(alpha = 0.55f)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("error_open_releases_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                            contentDescription = null,
                                            tint = SpotlightGold,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = stringResource(R.string.action_open_releases_page),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = SpotlightGold,
                                        )
                                    }
                                }
                            }
                        }

                        AppUpdateCheckState.Idle,
                        AppUpdateCheckState.Checking -> Unit
                    }

                    HorizontalDivider(color = ObsidianOutline.copy(alpha = 0.55f))

                    // Read-only official GitHub Releases link card (view releases only, not editable)
                    Surface(
                        onClick = { onOpenReleasesPage(AppUpdateManager.RELEASES_PAGE_URL) },
                        shape = RoundedCornerShape(16.dp),
                        color = ObsidianElevated.copy(alpha = 0.7f),
                        border = BorderStroke(1.dp, SpotlightGold.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .testTag("updates_releases_link_card"),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Link,
                                    contentDescription = null,
                                    tint = SpotlightGold,
                                    modifier = Modifier.size(20.dp),
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.updates_repo_readonly_title),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = stringResource(R.string.updates_repo_readonly_subtitle),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MistInk,
                                    )
                                }
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                    contentDescription = stringResource(R.string.action_view_releases),
                                    tint = SpotlightGold,
                                    modifier = Modifier.size(18.dp),
                                )
                            }

                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = ObsidianCanvas.copy(alpha = 0.75f),
                                border = BorderStroke(1.dp, ObsidianOutline.copy(alpha = 0.7f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = AppUpdateManager.RELEASES_PAGE_URL,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SpotlightGold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .padding(horizontal = 10.dp, vertical = 8.dp)
                                        .testTag("updates_readonly_url_text"),
                                )
                            }

                            OutlinedButton(
                                onClick = { onOpenReleasesPage(AppUpdateManager.RELEASES_PAGE_URL) },
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, SpotlightGold.copy(alpha = 0.6f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("updates_view_releases_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                    contentDescription = null,
                                    tint = SpotlightGold,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.action_view_releases),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = SpotlightGold,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = ObsidianOutline.copy(alpha = 0.55f))

                    // Auto-check toggle switch (48.dp+ touch target, single Material 3 Switch semantics node)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .toggleable(
                                value = autoCheckEnabled,
                                role = Role.Switch,
                                onValueChange = onToggleAutoCheck,
                            )
                            .padding(horizontal = 4.dp, vertical = 6.dp)
                            .testTag("auto_check_updates_switch"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.settings_auto_check_updates_title),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = stringResource(R.string.settings_auto_check_updates_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MistInk,
                            )
                        }
                        Switch(
                            checked = autoCheckEnabled,
                            onCheckedChange = null,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = ObsidianCanvas,
                                checkedTrackColor = SpotlightGold,
                                uncheckedThumbColor = MistInk,
                                uncheckedTrackColor = ObsidianElevated,
                                uncheckedBorderColor = ObsidianOutline,
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdateAvailablePanel(
    release: AppUpdateReleaseInfo,
    onDownloadUpdate: () -> Unit,
    onOpenReleasesPage: () -> Unit,
) {
    val formattedSize = AppUpdateManager.formatApkSize(release.apkSizeBytes)

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = SpotlightGold.copy(alpha = 0.10f),
        border = BorderStroke(1.2.dp, SpotlightGold.copy(alpha = 0.65f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("update_available_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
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
                    Icon(
                        imageVector = Icons.Rounded.NewReleases,
                        contentDescription = null,
                        tint = SpotlightGold,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = release.title.ifBlank { release.tagName },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Surface(
                    shape = RoundedCornerShape(50),
                    color = SpotlightGold,
                ) {
                    Text(
                        text = "v${release.versionName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = ObsidianCanvas,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            if (formattedSize.isNotBlank()) {
                Text(
                    text = stringResource(R.string.updates_apk_size_line, formattedSize),
                    style = MaterialTheme.typography.labelMedium,
                    color = SpotlightGold,
                    modifier = Modifier.testTag("update_apk_size_text"),
                )
            }

            if (release.changelog.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ObsidianCard.copy(alpha = 0.9f),
                    border = BorderStroke(1.dp, ObsidianOutline.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.updates_changelog_title),
                            style = MaterialTheme.typography.labelMedium,
                            color = SpotlightGold,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = release.changelog,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("update_changelog_text"),
                        )
                    }
                }
            }

            Button(
                onClick = onDownloadUpdate,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = SpotlightGold,
                    contentColor = ObsidianCanvas,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .testTag("download_update_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Download,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.action_download_update),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                )
            }

            OutlinedButton(
                onClick = onOpenReleasesPage,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, SpotlightGold.copy(alpha = 0.55f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("open_releases_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                    contentDescription = null,
                    tint = SpotlightGold,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.action_open_releases_page),
                    style = MaterialTheme.typography.labelLarge,
                    color = SpotlightGold,
                )
            }
        }
    }
}
