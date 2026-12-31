package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AlternateEmail
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.SwitchAccount
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ArtistProfile
import com.example.data.RecentSnapchatAccount
import com.example.data.SavedSnapchatAccount
import com.example.ui.theme.CoralError
import com.example.ui.theme.MistInk
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.ObsidianElevated
import com.example.ui.theme.ObsidianOutline
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.SpotlightGold

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountSwitcherSheet(
    activeUsername: String,
    activeDisplayTitle: String,
    isTemporaryAccount: Boolean,
    isCurrentPinned: Boolean,
    savedAccounts: List<SavedSnapchatAccount>,
    recentAccounts: List<RecentSnapchatAccount>,
    onDismiss: () -> Unit,
    onSwitchTemporary: (rawInput: String) -> Unit,
    onSaveAndSwitch: (rawInput: String, customName: String) -> Unit,
    onSelectSaved: (username: String) -> Unit,
    onSelectRecent: (username: String) -> Unit,
    onRemoveRecent: (username: String) -> Unit,
    onClearRecent: () -> Unit,
    onTogglePin: (username: String, defaultName: String) -> Unit,
    onRenameAccount: (username: String, newName: String) -> Unit,
    onDeleteAccount: (username: String) -> Unit,
    onReturnToDefaultRahma: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var usernameInput by remember { mutableStateOf("") }
    var customNameInput by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<Pair<String, String>?>(null) }

    val isDefaultRahma = activeUsername.equals(ArtistProfile.RAHMA_USERNAME, ignoreCase = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ObsidianSurface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        modifier = Modifier.testTag("account_switcher_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Sheet Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(SpotlightGold.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SwitchAccount,
                            contentDescription = null,
                            tint = SpotlightGold,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Column {
                        Text(
                            text = stringResource(R.string.switcher_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.switcher_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MistInk,
                        )
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("close_switcher_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.action_close),
                        tint = MistInk,
                    )
                }
            }

            // Current Active Account Summary (if switched away from default Rahma Riad)
            if (!isDefaultRahma) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = ObsidianCard,
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (isCurrentPinned) SpotlightGold else SpotlightGold.copy(alpha = 0.35f),
                    ),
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
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = activeDisplayTitle,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    AccountStatusBadge(isPinned = isCurrentPinned, isTemporary = isTemporaryAccount)
                                }
                                Text(
                                    text = "@$activeUsername",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SpotlightGold,
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilledTonalButton(
                                onClick = { onTogglePin(activeUsername, activeDisplayTitle.takeUnless { it == "@$activeUsername" }.orEmpty()) },
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = if (isCurrentPinned) SpotlightGold else ObsidianElevated,
                                    contentColor = if (isCurrentPinned) ObsidianCanvas else SpotlightGold,
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("pin_current_account_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PushPin,
                                    contentDescription = null,
                                    modifier = Modifier.size(17.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (isCurrentPinned) {
                                        stringResource(R.string.action_unpin_account)
                                    } else {
                                        stringResource(R.string.action_pin_account)
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                )
                            }

                            OutlinedButton(
                                onClick = {
                                    val existingName = savedAccounts
                                        .firstOrNull { it.username.equals(activeUsername, ignoreCase = true) }
                                        ?.customName
                                        .orEmpty()
                                    renameTarget = activeUsername to existingName
                                },
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, ObsidianOutline),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("name_current_account_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(17.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.action_save_and_name),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = onReturnToDefaultRahma,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, SpotlightGold.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("return_to_rahma_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.RestartAlt,
                                contentDescription = null,
                                tint = SpotlightGold,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.action_return_default_rahma),
                                style = MaterialTheme.typography.labelLarge,
                                color = SpotlightGold,
                            )
                        }
                    }
                }
            }

            // Input form: Enter any Snapchat username or profile link
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = ObsidianCard,
                border = BorderStroke(1.dp, ObsidianOutline),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(
                        value = usernameInput,
                        onValueChange = { usernameInput = it },
                        label = { Text(stringResource(R.string.switcher_username_label)) },
                        placeholder = { Text(stringResource(R.string.switcher_username_placeholder)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.AlternateEmail,
                                contentDescription = null,
                                tint = SpotlightGold,
                            )
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(
                            onGo = {
                                if (usernameInput.isNotBlank()) {
                                    onSwitchTemporary(usernameInput)
                                }
                            }
                        ),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = SpotlightGold,
                            unfocusedBorderColor = ObsidianOutline,
                            focusedLabelColor = SpotlightGold,
                            cursorColor = SpotlightGold,
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("username_input_field"),
                    )

                    OutlinedTextField(
                        value = customNameInput,
                        onValueChange = { customNameInput = it },
                        label = { Text(stringResource(R.string.switcher_custom_name_label)) },
                        placeholder = { Text(stringResource(R.string.switcher_custom_name_placeholder)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Person,
                                contentDescription = null,
                                tint = MistInk,
                            )
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = SpotlightGold,
                            unfocusedBorderColor = ObsidianOutline,
                            focusedLabelColor = SpotlightGold,
                            cursorColor = SpotlightGold,
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("custom_name_input_field"),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = { onSwitchTemporary(usernameInput) },
                            enabled = usernameInput.isNotBlank(),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SpotlightGold,
                                contentColor = ObsidianCanvas,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 50.dp)
                                .testTag("temp_switch_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.History,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.action_switch_temporary),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                            )
                        }

                        FilledTonalButton(
                            onClick = { onSaveAndSwitch(usernameInput, customNameInput) },
                            enabled = usernameInput.isNotBlank(),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = ObsidianElevated,
                                contentColor = SpotlightGold,
                            ),
                            border = BorderStroke(1.dp, SpotlightGold.copy(alpha = 0.4f)),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 50.dp)
                                .testTag("save_and_switch_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.BookmarkAdd,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.action_save_and_switch),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = ObsidianOutline.copy(alpha = 0.6f))

            // Default Account Quick Row (Rahma Riad)
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (isDefaultRahma) SpotlightGold.copy(alpha = 0.12f) else ObsidianCard,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (isDefaultRahma) SpotlightGold else ObsidianOutline,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onReturnToDefaultRahma)
                    .testTag("default_rahma_account_row"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Verified,
                        contentDescription = null,
                        tint = SpotlightGold,
                        modifier = Modifier.size(22.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.artist_name),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "${stringResource(R.string.artist_handle)} • ${stringResource(R.string.switcher_default_badge)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MistInk,
                        )
                    }
                    if (isDefaultRahma) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = SpotlightGold,
                        ) {
                            Text(
                                text = stringResource(R.string.switcher_active_now),
                                style = MaterialTheme.typography.labelSmall,
                                color = ObsidianCanvas,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }

            // Recently Viewed History Section (تم عرضها مؤخراً)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = null,
                        tint = SpotlightGold,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.switcher_recent_accounts_title, recentAccounts.size),
                        style = MaterialTheme.typography.titleSmall,
                        color = SpotlightGold,
                        modifier = Modifier.testTag("recent_accounts_section_title"),
                    )
                }
                if (recentAccounts.isNotEmpty()) {
                    TextButton(
                        onClick = onClearRecent,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("clear_recent_accounts_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.action_clear_recent),
                            style = MaterialTheme.typography.labelMedium,
                            color = CoralError.copy(alpha = 0.9f),
                        )
                    }
                }
            }

            if (recentAccounts.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = ObsidianCard.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, ObsidianOutline.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.switcher_recent_empty_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MistInk,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    recentAccounts.forEach { recent ->
                        val matchingSaved = savedAccounts.firstOrNull {
                            it.username.equals(recent.username, ignoreCase = true)
                        }
                        val isActive = recent.username.equals(activeUsername, ignoreCase = true)
                        val resolvedLabel = matchingSaved?.customName?.takeIf { it.isNotBlank() }
                            ?: recent.labelOrUsername
                        RecentAccountRow(
                            recent = recent,
                            displayLabel = resolvedLabel,
                            isActive = isActive,
                            isPinned = matchingSaved?.isPinned == true,
                            onSelect = { onSelectRecent(recent.username) },
                            onTogglePin = {
                                onTogglePin(
                                    recent.username,
                                    matchingSaved?.customName?.ifBlank { recent.displayName } ?: recent.displayName,
                                )
                            },
                            onRenameOrSave = {
                                renameTarget = recent.username to (
                                    matchingSaved?.customName?.ifBlank { recent.displayName } ?: recent.displayName
                                )
                            },
                            onRemove = { onRemoveRecent(recent.username) },
                        )
                    }
                }
            }

            HorizontalDivider(color = ObsidianOutline.copy(alpha = 0.5f))

            // Saved Accounts List
            Text(
                text = stringResource(R.string.switcher_saved_accounts_title, savedAccounts.size),
                style = MaterialTheme.typography.titleSmall,
                color = SpotlightGold,
            )

            if (savedAccounts.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = ObsidianCard.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, ObsidianOutline.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.switcher_saved_empty_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MistInk,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    savedAccounts.forEach { account ->
                        val isActive = account.username.equals(activeUsername, ignoreCase = true)
                        SavedAccountRow(
                            account = account,
                            isActive = isActive,
                            onSelect = { onSelectSaved(account.username) },
                            onTogglePin = { onTogglePin(account.username, account.customName) },
                            onRename = { renameTarget = account.username to account.customName },
                            onDelete = { onDeleteAccount(account.username) },
                        )
                    }
                }
            }
        }
    }

    // Rename / Save custom label dialog
    val activeRename = renameTarget
    if (activeRename != null) {
        RenameAccountDialog(
            username = activeRename.first,
            initialName = activeRename.second,
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                onRenameAccount(activeRename.first, newName)
                renameTarget = null
            },
        )
    }
}

@Composable
private fun SavedAccountRow(
    account: SavedSnapchatAccount,
    isActive: Boolean,
    onSelect: () -> Unit,
    onTogglePin: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isActive) SpotlightGold.copy(alpha = 0.12f) else ObsidianCard,
        border = BorderStroke(
            width = 1.dp,
            color = when {
                isActive -> SpotlightGold
                account.isPinned -> SpotlightGold.copy(alpha = 0.45f)
                else -> ObsidianOutline
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect)
            .testTag("saved_account_row_${account.username}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = account.labelOrUsername,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (account.isPinned) {
                        AccountStatusBadge(isPinned = true, isTemporary = false)
                    }
                }
                Text(
                    text = "@${account.username}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isActive) SpotlightGold else MistInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            IconButton(
                onClick = onTogglePin,
                modifier = Modifier.testTag("pin_saved_account_${account.username}"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PushPin,
                    contentDescription = if (account.isPinned) {
                        stringResource(R.string.action_unpin_account)
                    } else {
                        stringResource(R.string.action_pin_account)
                    },
                    tint = if (account.isPinned) SpotlightGold else MistInk,
                    modifier = Modifier.size(20.dp),
                )
            }

            IconButton(
                onClick = onRename,
                modifier = Modifier.testTag("rename_saved_account_${account.username}"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Edit,
                    contentDescription = stringResource(R.string.action_rename_account),
                    tint = MistInk,
                    modifier = Modifier.size(20.dp),
                )
            }

            IconButton(
                onClick = onDelete,
                modifier = Modifier.testTag("delete_saved_account_${account.username}"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = stringResource(R.string.action_delete),
                    tint = CoralError.copy(alpha = 0.85f),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun RecentAccountRow(
    recent: RecentSnapchatAccount,
    displayLabel: String,
    isActive: Boolean,
    isPinned: Boolean,
    onSelect: () -> Unit,
    onTogglePin: () -> Unit,
    onRenameOrSave: () -> Unit,
    onRemove: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isActive) SpotlightGold.copy(alpha = 0.12f) else ObsidianCard,
        border = BorderStroke(
            width = 1.dp,
            color = when {
                isActive -> SpotlightGold
                isPinned -> SpotlightGold.copy(alpha = 0.45f)
                else -> ObsidianOutline
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect)
            .testTag("recent_account_row_${recent.username}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(
                        if (isActive) SpotlightGold.copy(alpha = 0.22f) else ObsidianElevated
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.History,
                    contentDescription = null,
                    tint = if (isActive) SpotlightGold else MistInk,
                    modifier = Modifier.size(18.dp),
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = displayLabel,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (isPinned) {
                        AccountStatusBadge(isPinned = true, isTemporary = false)
                    }
                }
                Text(
                    text = "@${recent.username}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isActive) SpotlightGold else MistInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            IconButton(
                onClick = onTogglePin,
                modifier = Modifier.testTag("pin_recent_account_${recent.username}"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PushPin,
                    contentDescription = if (isPinned) {
                        stringResource(R.string.action_unpin_account)
                    } else {
                        stringResource(R.string.action_pin_account)
                    },
                    tint = if (isPinned) SpotlightGold else MistInk,
                    modifier = Modifier.size(20.dp),
                )
            }

            IconButton(
                onClick = onRenameOrSave,
                modifier = Modifier.testTag("save_recent_account_${recent.username}"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Edit,
                    contentDescription = stringResource(R.string.action_save_and_name),
                    tint = MistInk,
                    modifier = Modifier.size(20.dp),
                )
            }

            IconButton(
                onClick = onRemove,
                modifier = Modifier.testTag("remove_recent_account_${recent.username}"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.action_remove_from_recent),
                    tint = MistInk,
                    modifier = Modifier.size(19.dp),
                )
            }
        }
    }
}

@Composable
fun AccountStatusBadge(
    isPinned: Boolean,
    isTemporary: Boolean,
    modifier: Modifier = Modifier,
) {
    val label = when {
        isPinned -> stringResource(R.string.badge_pinned)
        isTemporary -> stringResource(R.string.badge_temporary)
        else -> return
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = if (isPinned) SpotlightGold else SpotlightGold.copy(alpha = 0.18f),
        border = if (isPinned) null else BorderStroke(1.dp, SpotlightGold.copy(alpha = 0.45f)),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (isPinned) ObsidianCanvas else SpotlightGold,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
fun RenameAccountDialog(
    username: String,
    initialName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var nameText by remember(username, initialName) { mutableStateOf(initialName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ObsidianCard,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        shape = RoundedCornerShape(22.dp),
        title = {
            Text(
                text = stringResource(R.string.rename_dialog_title),
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "@$username",
                    style = MaterialTheme.typography.labelLarge,
                    color = SpotlightGold,
                )
                OutlinedTextField(
                    value = nameText,
                    onValueChange = { nameText = it },
                    label = { Text(stringResource(R.string.switcher_custom_name_label)) },
                    placeholder = { Text(stringResource(R.string.switcher_custom_name_placeholder)) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SpotlightGold,
                        unfocusedBorderColor = ObsidianOutline,
                        focusedLabelColor = SpotlightGold,
                        cursorColor = SpotlightGold,
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rename_account_input"),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(nameText) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = SpotlightGold,
                    contentColor = ObsidianCanvas,
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.testTag("confirm_rename_button"),
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("cancel_rename_button"),
            ) {
                Text(stringResource(R.string.action_cancel), color = MistInk)
            }
        },
    )
}
