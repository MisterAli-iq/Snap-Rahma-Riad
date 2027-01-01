package com.example.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.data.DownloadLocationConfig
import com.example.data.DownloadLocationPreset
import com.example.ui.theme.MistInk
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.ObsidianElevated
import com.example.ui.theme.ObsidianOutline
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.SpotlightGold
import com.example.update.AppUpdateCheckState
import com.example.update.AppUpdateReleaseInfo

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    updateState: AppUpdateCheckState,
    autoCheckUpdatesEnabled: Boolean,
    lastCheckedAtMs: Long,
    downloadLocation: DownloadLocationConfig,
    onClose: () -> Unit,
    onCheckForUpdates: () -> Unit,
    onDownloadUpdate: (AppUpdateReleaseInfo) -> Unit,
    onOpenReleasesPage: (String) -> Unit,
    onToggleAutoCheckUpdates: (Boolean) -> Unit,
    onSelectDownloadLocationPreset: (DownloadLocationPreset) -> Unit,
    onSelectCustomDownloadFolder: (Uri) -> Unit,
    onOpenUsageGuide: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onClose)

    val customFolderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri ->
        if (treeUri != null) {
            onSelectCustomDownloadFolder(treeUri)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(ObsidianSurface, ObsidianCanvas, ObsidianCanvas)
                )
            )
            .testTag("settings_screen"),
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets.statusBars,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = ObsidianSurface.copy(alpha = 0.96f),
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                    navigationIcon = {
                        IconButton(
                            onClick = onClose,
                            modifier = Modifier.testTag("settings_back_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.action_close),
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    },
                    title = {
                        Column {
                            Text(
                                text = stringResource(R.string.settings_title),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = stringResource(R.string.developer_rights_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = SpotlightGold,
                            )
                        }
                    },
                )
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp)
                        .verticalScroll(rememberScrollState())
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // Download Save Location Card
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_download_location_card"),
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = ObsidianCard),
                        border = BorderStroke(1.dp, ObsidianOutline),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(42.dp)
                                        .clip(CircleShape)
                                        .background(ObsidianElevated),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.FolderOpen,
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
                                        text = stringResource(R.string.settings_download_location_title),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = downloadLocation.displayPathSubtitle(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = SpotlightGold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            DownloadLocationOptionRow(
                                title = stringResource(R.string.download_location_gallery_title),
                                subtitle = stringResource(R.string.download_location_gallery_subtitle),
                                selected = downloadLocation.preset == DownloadLocationPreset.GALLERY_DEFAULT,
                                onClick = {
                                    onSelectDownloadLocationPreset(DownloadLocationPreset.GALLERY_DEFAULT)
                                },
                                testTag = "download_location_gallery",
                            )

                            DownloadLocationOptionRow(
                                title = stringResource(R.string.download_location_downloads_title),
                                subtitle = stringResource(R.string.download_location_downloads_subtitle),
                                selected = downloadLocation.preset == DownloadLocationPreset.DOWNLOADS_FOLDER,
                                onClick = {
                                    onSelectDownloadLocationPreset(DownloadLocationPreset.DOWNLOADS_FOLDER)
                                },
                                testTag = "download_location_downloads",
                            )

                            DownloadLocationOptionRow(
                                title = stringResource(R.string.download_location_dcim_title),
                                subtitle = stringResource(R.string.download_location_dcim_subtitle),
                                selected = downloadLocation.preset == DownloadLocationPreset.DCIM_FOLDER,
                                onClick = {
                                    onSelectDownloadLocationPreset(DownloadLocationPreset.DCIM_FOLDER)
                                },
                                testTag = "download_location_dcim",
                            )

                            if (downloadLocation.preset == DownloadLocationPreset.CUSTOM_FOLDER &&
                                !downloadLocation.customDisplayLabel.isNullOrBlank()
                            ) {
                                DownloadLocationOptionRow(
                                    title = stringResource(R.string.download_location_custom_title),
                                    subtitle = downloadLocation.customDisplayLabel,
                                    selected = true,
                                    onClick = { customFolderPickerLauncher.launch(null) },
                                    testTag = "download_location_custom_selected",
                                )
                            }

                            Button(
                                onClick = { customFolderPickerLauncher.launch(null) },
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = SpotlightGold,
                                    contentColor = ObsidianCanvas,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("settings_pick_custom_folder_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CreateNewFolder,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.action_pick_custom_folder),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }

                    // Collapsible App Updates section (Collapsed by default)
                    SettingsUpdatesSection(
                        updateState = updateState,
                        autoCheckEnabled = autoCheckUpdatesEnabled,
                        lastCheckedAtMs = lastCheckedAtMs,
                        onCheckForUpdates = onCheckForUpdates,
                        onDownloadUpdate = onDownloadUpdate,
                        onOpenReleasesPage = onOpenReleasesPage,
                        onToggleAutoCheck = onToggleAutoCheckUpdates,
                    )

                    // Usage Guide shortcut card (re-open onboarding instructions anytime)
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = ObsidianCard),
                        border = BorderStroke(1.dp, ObsidianOutline),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 64.dp)
                                .clickable { onOpenUsageGuide() }
                                .padding(horizontal = 16.dp, vertical = 14.dp)
                                .testTag("settings_usage_guide_row"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(CircleShape)
                                    .background(ObsidianElevated),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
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
                                    text = stringResource(R.string.settings_usage_guide_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = stringResource(R.string.settings_usage_guide_subtitle),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MistInk,
                                )
                            }
                        }
                    }

                    // Dedicated Developer Rights & App Identity Card (✪Mister Ali)
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_developer_rights_card"),
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = ObsidianCard),
                        border = BorderStroke(1.dp, SpotlightGold.copy(alpha = 0.45f)),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(
                                            SpotlightGold.copy(alpha = 0.12f),
                                            Color.Transparent,
                                        )
                                    )
                                )
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(SpotlightGold.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Verified,
                                    contentDescription = null,
                                    tint = SpotlightGold,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_developer_rights_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = SpotlightGold,
                                    fontWeight = FontWeight.ExtraBold,
                                )
                                Text(
                                    text = stringResource(R.string.settings_developer_rights_subtitle),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = stringResource(
                                        R.string.settings_developer_version_line,
                                        BuildConfig.VERSION_NAME,
                                        BuildConfig.VERSION_CODE,
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MistInk,
                                )
                            }
                        }
                    }

                    DeveloperRightsFooter()
                }
            }
        }
    }
}

@Composable
private fun DownloadLocationOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (selected) SpotlightGold.copy(alpha = 0.12f) else ObsidianElevated.copy(alpha = 0.7f),
        border = BorderStroke(
            1.dp,
            if (selected) SpotlightGold.copy(alpha = 0.7f) else ObsidianOutline,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .testTag(testTag),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (selected) SpotlightGold else MistInk,
                modifier = Modifier.size(20.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (selected) SpotlightGold else MaterialTheme.colorScheme.onSurface,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MistInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
