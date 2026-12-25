package rocks.urzahil.cadence.ui.screens

import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import rocks.urzahil.cadence.data.preferences.DailyRefreshSettings
import rocks.urzahil.cadence.data.preferences.GPodderConfig
import rocks.urzahil.cadence.data.preferences.PlaybackPreferences
import rocks.urzahil.cadence.data.preferences.SyncPreferences
import rocks.urzahil.cadence.ui.components.ConfirmDialog
import rocks.urzahil.cadence.ui.util.FormatUtils
import java.util.Calendar

@Composable
fun SettingsScreen(
    gPodderConfig: GPodderConfig,
    playbackPreferences: PlaybackPreferences,
    dailyRefreshSettings: DailyRefreshSettings,
    downloadedBytes: Long,
    isRefreshing: Boolean,
    isGPodderBusy: Boolean,
    isImportingOpml: Boolean,
    onSetSkipBackward: (Int) -> Unit,
    onSetSkipForward: (Int) -> Unit,
    onSetAutoPlayNext: (Boolean) -> Unit,
    onSetShowRemainingTime: (Boolean) -> Unit,
    onSetAutoDownloadNewEpisodes: (Boolean) -> Unit,
    onSetAutoDownloadUnmeteredOnly: (Boolean) -> Unit,
    onSetAutoDeletePlayedDownloads: (Boolean) -> Unit,
    onSetAutoDeletePlayedHours: (Int) -> Unit,
    onSetDailyRefreshEnabled: (Boolean) -> Unit,
    onSetDailyRefreshTime: (hour: Int, minute: Int) -> Unit,
    onSetDailyRefreshUnmeteredOnly: (Boolean) -> Unit,
    onSetDailyRefreshChargingOnly: (Boolean) -> Unit,
    onConnectGPodder: (
        serverUrl: String,
        username: String,
        password: String,
        deviceId: String,
        onConnected: () -> Unit
    ) -> Unit,
    onDisconnectGPodder: () -> Unit,
    onSyncNow: () -> Unit,
    onImportOpml: () -> Unit,
    onExportOpml: () -> Unit,
    onClearAllDownloads: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var confirmClearDownloads by remember { mutableStateOf(false) }
    var showGPodderDialog by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = {
                    Text(
                        text = "Settings",
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Playback Skip Intervals Card
            ElevatedCard(
                shape = MaterialTheme.shapes.extraLarge,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayCircleOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column {
                            Text(
                                text = "Playback",
                                style = MaterialTheme.typography.titleLarge
                            )
                            Text(
                                text = "Skip intervals, times shown and what happens when an episode ends",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    SkipIntervalRow(
                        label = "Skip backward",
                        seconds = playbackPreferences.skipBackwardSec,
                        onDecrement = { onSetSkipBackward((playbackPreferences.skipBackwardSec - 5).coerceAtLeast(SyncPreferences.MIN_SKIP_SEC)) },
                        onIncrement = { onSetSkipBackward((playbackPreferences.skipBackwardSec + 5).coerceAtMost(SyncPreferences.MAX_SKIP_SEC)) }
                    )

                    SkipIntervalRow(
                        label = "Skip forward",
                        seconds = playbackPreferences.skipForwardSec,
                        onDecrement = { onSetSkipForward((playbackPreferences.skipForwardSec - 5).coerceAtLeast(SyncPreferences.MIN_SKIP_SEC)) },
                        onIncrement = { onSetSkipForward((playbackPreferences.skipForwardSec + 5).coerceAtMost(SyncPreferences.MAX_SKIP_SEC)) }
                    )

                    SettingsSwitchRow(
                        title = "Play next automatically",
                        subtitle = "When an episode ends, start the one after it in Up Next, then carry on from the top",
                        checked = playbackPreferences.autoPlayNext,
                        onCheckedChange = onSetAutoPlayNext
                    )

                    SettingsSwitchRow(
                        title = "Show time left",
                        subtitle = "Next to a progress bar, show the time left instead of the episode's full length",
                        checked = playbackPreferences.showRemainingTime,
                        onCheckedChange = onSetShowRemainingTime
                    )
                }
            }

            // Auto-download & Auto-delete Card
            ElevatedCard(
                shape = MaterialTheme.shapes.extraLarge,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column {
                            Text(
                                text = "Auto-download",
                                style = MaterialTheme.typography.titleLarge
                            )
                            Text(
                                text = "Manage automatic episode downloads and cleanup",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    SettingsSwitchRow(
                        title = "Download new episodes",
                        subtitle = "Automatically download newly published episodes on refresh",
                        checked = playbackPreferences.autoDownloadNewEpisodes,
                        onCheckedChange = onSetAutoDownloadNewEpisodes
                    )

                    if (playbackPreferences.autoDownloadNewEpisodes) {
                        SettingsSwitchRow(
                            title = "Only on unmetered networks",
                            subtitle = "Waits for Wi-Fi or another unmetered network to download episodes",
                            checked = playbackPreferences.autoDownloadUnmeteredOnly,
                            onCheckedChange = onSetAutoDownloadUnmeteredOnly,
                            indented = true
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    SettingsSwitchRow(
                        title = "Auto-delete played episodes",
                        subtitle = "Remove downloaded files after they have been played",
                        checked = playbackPreferences.autoDeletePlayedDownloads,
                        onCheckedChange = onSetAutoDeletePlayedDownloads
                    )

                    if (playbackPreferences.autoDeletePlayedDownloads) {
                        val hourSteps = listOf(1, 2, 6, 12, 24, 48, 72, 168)
                        val currentHours = playbackPreferences.autoDeletePlayedHours
                        val prevHours = hourSteps.lastOrNull { it < currentHours } ?: hourSteps.first()
                        val nextHours = hourSteps.firstOrNull { it > currentHours } ?: hourSteps.last()

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Delete if older than",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilledTonalIconButton(
                                    onClick = { onSetAutoDeletePlayedHours(prevHours) },
                                    enabled = currentHours > hourSteps.first(),
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Remove,
                                        contentDescription = "Decrease hours",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Text(
                                    text = "${currentHours}h",
                                    style = MaterialTheme.typography.titleMedium,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.width(52.dp)
                                )
                                FilledTonalIconButton(
                                    onClick = { onSetAutoDeletePlayedHours(nextHours) },
                                    enabled = currentHours < hourSteps.last(),
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Add,
                                        contentDescription = "Increase hours",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
            DailyRefreshCard(
                settings = dailyRefreshSettings,
                onSetEnabled = onSetDailyRefreshEnabled,
                onSetTime = onSetDailyRefreshTime,
                onSetUnmeteredOnly = onSetDailyRefreshUnmeteredOnly,
                onSetChargingOnly = onSetDailyRefreshChargingOnly
            )

            // Custom gPodder v2 Sync Card
            ElevatedCard(
                shape = MaterialTheme.shapes.extraLarge,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (gPodderConfig.isConfigured) Icons.Rounded.CloudDone else Icons.Rounded.CloudSync,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column {
                            Text(
                                text = "gPodder Sync",
                                style = MaterialTheme.typography.titleLarge
                            )
                            Text(
                                text = if (gPodderConfig.isConfigured) {
                                    "Connected as ${gPodderConfig.username} • Last sync: ${FormatUtils.formatTimestamp(context, gPodderConfig.lastSyncCompletedEpochMs)}"
                                } else {
                                    "Connect gpodder.net or any custom gPodder API v2 server"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (gPodderConfig.isConfigured) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { showGPodderDialog = true },
                                enabled = !isGPodderBusy,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("Edit server")
                            }
                            OutlinedButton(
                                onClick = onDisconnectGPodder,
                                enabled = !isGPodderBusy
                            ) {
                                Icon(Icons.Rounded.LinkOff, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("Disconnect")
                            }
                        }

                        FilledTonalButton(
                            onClick = onSyncNow,
                            enabled = !isRefreshing && !isGPodderBusy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(8.dp))
                            Text(if (isRefreshing) "Syncing..." else "Sync Now")
                        }
                    } else {
                        Button(
                            onClick = { showGPodderDialog = true },
                            enabled = !isGPodderBusy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Set up server")
                        }
                    }
                }
            }

            // OPML Import & Export Card
            ElevatedCard(
                shape = MaterialTheme.shapes.extraLarge,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "OPML Subscriptions",
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = "Import your podcast list from another player or export a backup.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        FilledTonalButton(
                            onClick = onImportOpml,
                            enabled = !isImportingOpml,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (isImportingOpml) {
                                CircularProgressIndicator(
                                    modifier = Modifier
                                        .size(18.dp)
                                        .semantics { contentDescription = "Importing" },
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.size(6.dp))
                            Text(if (isImportingOpml) "Importing…" else "Import")
                        }
                        OutlinedButton(
                            onClick = onExportOpml,
                            enabled = !isImportingOpml,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("Export")
                        }
                    }
                }
            }

            // Offline Storage Card
            ElevatedCard(
                shape = MaterialTheme.shapes.extraLarge,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Storage,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column {
                            Text(
                                text = "Offline Storage",
                                style = MaterialTheme.typography.titleLarge
                            )
                            Text(
                                text = "${FormatUtils.formatFileSize(downloadedBytes)} stored locally",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = { confirmClearDownloads = true },
                        enabled = downloadedBytes > 0L,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(8.dp))
                        Text("Clear All Downloaded Episodes")
                    }
                }
            }
        }
    }

    if (showGPodderDialog) {
        GPodderServerDialog(
            gPodderConfig = gPodderConfig,
            isBusy = isGPodderBusy,
            onConnect = { url, user, pass, device ->
                onConnectGPodder(url, user, pass, device) { showGPodderDialog = false }
            },
            onDismiss = { showGPodderDialog = false }
        )
    }

    if (confirmClearDownloads) {
        ConfirmDialog(
            title = "Delete all downloads?",
            text = "${FormatUtils.formatFileSize(downloadedBytes)} of downloaded episodes will be removed from this device.",
            confirmLabel = "Delete all",
            onConfirm = onClearAllDownloads,
            onDismiss = { confirmClearDownloads = false }
        )
    }
}

@Composable
private fun GPodderServerDialog(
    gPodderConfig: GPodderConfig,
    isBusy: Boolean,
    onConnect: (serverUrl: String, username: String, password: String, deviceId: String) -> Unit,
    onDismiss: () -> Unit
) {
    var serverUrl by rememberSaveable { mutableStateOf(gPodderConfig.serverUrl) }
    var username by rememberSaveable { mutableStateOf(gPodderConfig.username) }
    // Not saveable, so the password never lands in the saved instance state.
    var password by remember { mutableStateOf(gPodderConfig.password) }
    var deviceId by rememberSaveable {
        mutableStateOf(gPodderConfig.deviceId.ifBlank { GPodderConfig.generateDeviceId() })
    }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }

    // Fill fields from stored config only while they are still empty, so a later config
    // update (e.g. sync timestamps after a sync) never overwrites what the user is typing.
    LaunchedEffect(gPodderConfig.serverUrl, gPodderConfig.username, gPodderConfig.password, gPodderConfig.deviceId) {
        if (serverUrl.isBlank()) serverUrl = gPodderConfig.serverUrl
        if (username.isBlank()) username = gPodderConfig.username
        if (password.isBlank()) password = gPodderConfig.password
        if (deviceId.isBlank()) deviceId = gPodderConfig.deviceId
    }
    val deviceIdValid = deviceId.isBlank() || GPodderConfig.isValidDeviceId(deviceId.trim())
    val serverIsCleartext = serverUrl.trim().startsWith("http://", ignoreCase = true)
    val canConnect = serverUrl.isNotBlank() && username.isNotBlank() && password.isNotBlank() &&
        deviceIdValid && !isBusy

    AlertDialog(
        // Stay open while connecting, so the result isn't lost behind a closed dialog.
        onDismissRequest = { if (!isBusy) onDismiss() },
        icon = { Icon(Icons.Rounded.CloudSync, contentDescription = null) },
        title = { Text("gPodder server") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Connect gpodder.net or any custom gPodder API v2 server",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = serverUrl,
                    onValueChange = { serverUrl = it },
                    label = { Text("Server URL") },
                    placeholder = { Text("https://gpodder.net or https://pods.yourdomain.tld") },
                    singleLine = true,
                    enabled = !isBusy,
                    isError = serverIsCleartext,
                    supportingText = if (serverIsCleartext) {
                        { Text("Unencrypted http:// — your password is sent in plain text. Use https:// if your server supports it.") }
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Username") },
                    singleLine = true,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password") },
                    visualTransformation = if (passwordVisible) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    singleLine = true,
                    enabled = !isBusy,
                    trailingIcon = {
                        // Long server passwords are easy to mistype with no way to check.
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                imageVector = if (passwordVisible) {
                                    Icons.Rounded.VisibilityOff
                                } else {
                                    Icons.Rounded.Visibility
                                },
                                contentDescription = if (passwordVisible) "Hide password" else "Show password"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = deviceId,
                    onValueChange = { deviceId = it },
                    label = { Text("Device ID") },
                    isError = !deviceIdValid,
                    supportingText = {
                        Text(
                            if (deviceIdValid) {
                                "Unique name for this phone on your gPodder account"
                            } else {
                                "Use only letters, digits, '.', '-' and '_'"
                            }
                        )
                    },
                    singleLine = true,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConnect(serverUrl, username, password, deviceId) },
                enabled = canConnect
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .size(18.dp)
                            .semantics { contentDescription = "Connecting" },
                        strokeWidth = 2.dp
                    )
                } else {
                    Text(if (gPodderConfig.isConfigured) "Save & Sync" else "Connect & Sync")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("Cancel") }
        }
    )
}

@Composable
private fun DailyRefreshCard(
    settings: DailyRefreshSettings,
    onSetEnabled: (Boolean) -> Unit,
    onSetTime: (hour: Int, minute: Int) -> Unit,
    onSetUnmeteredOnly: (Boolean) -> Unit,
    onSetChargingOnly: (Boolean) -> Unit
) {
    val context = LocalContext.current
    var showTimePicker by rememberSaveable { mutableStateOf(false) }
    // Android's own 12/24-hour setting, which is what the TimePicker below follows. A
    // java.time localized format uses the JVM locale instead, so the two disagreed.
    val formattedTime = remember(settings.hour, settings.minute, context) {
        val at = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, settings.hour)
            set(Calendar.MINUTE, settings.minute)
        }
        DateFormat.getTimeFormat(context).format(at.time)
    }

    ElevatedCard(
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Schedule,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column {
                    Text(
                        text = "Daily refresh",
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = "Check feeds and sync gPodder once a day in the background",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            SettingsSwitchRow(
                title = "Refresh every day",
                subtitle = "Android may run it later than the chosen time to save battery",
                checked = settings.enabled,
                onCheckedChange = onSetEnabled
            )

            if (settings.enabled) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            onClickLabel = "Change refresh time",
                            role = Role.Button,
                            onClick = { showTimePicker = true }
                        )
                        .padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Time",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = formattedTime,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                SettingsSwitchRow(
                    title = "Only on unmetered networks",
                    subtitle = "Waits for Wi-Fi or another unmetered network, which may delay the refresh",
                    checked = settings.unmeteredOnly,
                    onCheckedChange = onSetUnmeteredOnly,
                    indented = true
                )
                SettingsSwitchRow(
                    title = "Only while charging",
                    subtitle = "Waits until the phone is plugged in, which may delay the refresh",
                    checked = settings.chargingOnly,
                    onCheckedChange = onSetChargingOnly,
                    indented = true
                )
            }
        }
    }

    if (showTimePicker) {
        val pickerState = rememberTimePickerState(
            initialHour = settings.hour,
            initialMinute = settings.minute,
            is24Hour = DateFormat.is24HourFormat(context)
        )
        AlertDialog(
            onDismissRequest = { showTimePicker = false },
            title = { Text("Daily refresh time") },
            text = { TimePicker(state = pickerState) },
            confirmButton = {
                TextButton(onClick = {
                    onSetTime(pickerState.hour, pickerState.minute)
                    showTimePicker = false
                }) { Text("OK") }
            },
            dismissButton = {
                TextButton(onClick = { showTimePicker = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    indented: Boolean = false
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // The whole row toggles, and TalkBack reads label and state as one switch.
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(start = if (indented) 12.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = if (indented) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun SkipIntervalRow(
    label: String,
    seconds: Int,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilledTonalIconButton(
                onClick = onDecrement,
                enabled = seconds > SyncPreferences.MIN_SKIP_SEC,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Remove,
                    contentDescription = "Decrease $label",
                    modifier = Modifier.size(18.dp)
                )
            }
            Text(
                text = "${seconds}s",
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(44.dp)
            )
            FilledTonalIconButton(
                onClick = onIncrement,
                enabled = seconds < SyncPreferences.MAX_SKIP_SEC,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "Increase $label",
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
