package rocks.urzahil.cadence.ui.screens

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import rocks.urzahil.cadence.data.preferences.GPodderConfig
import rocks.urzahil.cadence.data.preferences.PlaybackPreferences
import rocks.urzahil.cadence.data.preferences.SyncPreferences
import rocks.urzahil.cadence.ui.components.ConfirmDialog
import rocks.urzahil.cadence.ui.util.FormatUtils

@Composable
fun SettingsScreen(
    gPodderConfig: GPodderConfig,
    playbackPreferences: PlaybackPreferences,
    lastFeedRefreshEpochMs: Long,
    downloadedBytes: Long,
    isRefreshing: Boolean,
    isBusy: Boolean,
    onSetSkipBackward: (Int) -> Unit,
    onSetSkipForward: (Int) -> Unit,
    onSetAutoDownloadNewEpisodes: (Boolean) -> Unit,
    onSetAutoDownloadUnmeteredOnly: (Boolean) -> Unit,
    onSetAutoDeletePlayedDownloads: (Boolean) -> Unit,
    onSetAutoDeletePlayedHours: (Int) -> Unit,
    onConnectGPodder: (serverUrl: String, username: String, password: String, deviceId: String) -> Unit,
    onDisconnectGPodder: () -> Unit,
    onSyncNow: () -> Unit,
    onImportOpml: () -> Unit,
    onExportOpml: () -> Unit,
    onClearAllDownloads: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var serverUrl by rememberSaveable { mutableStateOf(gPodderConfig.serverUrl) }
    var username by rememberSaveable { mutableStateOf(gPodderConfig.username) }
    var password by remember { mutableStateOf(gPodderConfig.password) }
    var deviceId by rememberSaveable { mutableStateOf(gPodderConfig.deviceId) }
    var confirmClearDownloads by remember { mutableStateOf(false) }
    // Suggested once per screen; stored config always wins.
    val suggestedDeviceId = rememberSaveable { GPodderConfig.generateDeviceId() }

    // Fill fields from stored config only while they are still empty, so a later config
    // update (e.g. sync timestamps after a sync) never overwrites what the user is typing.
    LaunchedEffect(gPodderConfig.serverUrl, gPodderConfig.username, gPodderConfig.password, gPodderConfig.deviceId) {
        if (serverUrl.isBlank()) serverUrl = gPodderConfig.serverUrl
        if (username.isBlank()) username = gPodderConfig.username
        if (password.isBlank()) password = gPodderConfig.password
        if (deviceId.isBlank()) deviceId = gPodderConfig.deviceId.ifBlank { suggestedDeviceId }
    }
    val deviceIdValid = deviceId.isBlank() || GPodderConfig.isValidDeviceId(deviceId.trim())
    val serverIsCleartext = serverUrl.trim().startsWith("http://", ignoreCase = true)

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
                                text = "Configure skip backward and forward intervals",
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

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Download new episodes",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "Automatically download newly published episodes on refresh",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = playbackPreferences.autoDownloadNewEpisodes,
                            onCheckedChange = onSetAutoDownloadNewEpisodes
                        )
                    }

                    if (playbackPreferences.autoDownloadNewEpisodes) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    text = "Unmetered networks only",
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    text = "Only auto-download on Wi-Fi or other networks that aren't metered",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = playbackPreferences.autoDownloadUnmeteredOnly,
                                onCheckedChange = onSetAutoDownloadUnmeteredOnly
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Auto-delete played episodes",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "Remove downloaded files after they have been played",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = playbackPreferences.autoDeletePlayedDownloads,
                            onCheckedChange = onSetAutoDeletePlayedDownloads
                        )
                    }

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
                                    modifier = Modifier.size(36.dp)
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
                                    modifier = Modifier.size(36.dp)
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
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        singleLine = true,
                        enabled = !isBusy,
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

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { onConnectGPodder(serverUrl, username, password, deviceId) },
                            enabled = serverUrl.isNotBlank() && username.isNotBlank() && password.isNotBlank() &&
                                deviceIdValid && !isBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (isBusy) {
                                CircularProgressIndicator(
                                    modifier = Modifier
                                        .size(18.dp)
                                        .semantics { contentDescription = "Connecting" },
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Text(if (gPodderConfig.isConfigured) "Update & Sync" else "Connect & Sync")
                            }
                        }

                        if (gPodderConfig.isConfigured) {
                            OutlinedButton(
                                onClick = {
                                    password = ""
                                    onDisconnectGPodder()
                                },
                                enabled = !isBusy
                            ) {
                                Icon(Icons.Rounded.LinkOff, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("Disconnect")
                            }
                        }
                    }

                    if (gPodderConfig.isConfigured) {
                        FilledTonalButton(
                            onClick = onSyncNow,
                            enabled = !isRefreshing && !isBusy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(8.dp))
                            Text(if (isRefreshing) "Syncing..." else "Sync Now")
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
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("Import OPML")
                        }
                        OutlinedButton(
                            onClick = onExportOpml,
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("Export OPML")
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

            // Refresh & Battery Policy Card
            ElevatedCard(
                shape = MaterialTheme.shapes.extraLarge,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BatterySaver,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Zero Background Polling",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    Text(
                        text = "Cadence never schedules background OS sync jobs. Feeds and gPodder sync run only when you open the app or manually pull to refresh. Last refresh: ${FormatUtils.formatTimestamp(context, lastFeedRefreshEpochMs)}.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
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
                modifier = Modifier.size(36.dp)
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
                modifier = Modifier.size(36.dp)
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
