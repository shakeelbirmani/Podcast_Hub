package com.shakeelbirmani.podcasthub.ui

import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoDelete
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.ColorLens
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Tab
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shakeelbirmani.podcasthub.data.EpisodeCheckReceiver
import com.shakeelbirmani.podcasthub.data.Store
import com.shakeelbirmani.podcasthub.player.PlayerViewModel
import com.shakeelbirmani.podcasthub.ui.theme.Accents
import com.shakeelbirmani.podcasthub.ui.theme.MainGradient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

// Option lists live at file level so they are not rebuilt on every recomposition
private val refreshOptions = listOf(0, 1, 3, 6, 12, 24)
private val refreshNames = listOf("Off", "Every hour", "Every 3 hours", "Every 6 hours", "Every 12 hours", "Once a day")
private val themeNames = listOf("System", "Light", "Dark", "Dim blue", "Sepia")
private val startNames = listOf("Discover", "Library", "Downloads", "Last opened")
private val autoDeleteNames = listOf("Off", "Immediately when played", "After 24 hours")
private val earbudNames = listOf("Skip (-10s / +30s)", "Next / Previous episode")
private val speedOptions = listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
private val speedNames = speedOptions.map { "${it}x" }

private enum class SettingsDialog { Refresh, AutoDelete, Earbud, AutoDlCount, SkipIntro, SkipOutro }

@Composable
fun SettingsScreen(pvm: PlayerViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var dialog by remember { mutableStateOf<SettingsDialog?>(null) }

    val version = remember {
        try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    // ---------- File pickers (file IO always off the main thread) ----------
    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            try {
                ctx.contentResolver.takePersistableUriPermission(treeUri, flags)
            } catch (_: Exception) {
            }
            Store.setDownloadFolder(treeUri.toString())
            Store.toast("Download folder updated")
        }
    }

    val opmlExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/xml")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val xml = Store.exportOpmlXml()
                    withContext(Dispatchers.IO) {
                        ctx.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(xml.toByteArray(Charsets.UTF_8))
                        }
                    }
                    Store.toast("Exported OPML subscriptions")
                } catch (e: Exception) {
                    Store.toast("OPML export failed: ${e.message}")
                }
            }
        }
    }

    val opmlImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val text = withContext(Dispatchers.IO) {
                        ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    }
                    if (text.isNullOrBlank()) {
                        Store.toast("Selected OPML file is empty")
                        return@launch
                    }
                    Store.toast("Importing OPML feeds\u2026")
                    val imported = Store.importOpmlXml(text)
                    Store.toast(
                        if (imported > 0) "Imported $imported podcast${if (imported > 1) "s" else ""}"
                        else "No new podcasts found to import"
                    )
                } catch (e: Exception) {
                    Store.toast("OPML import failed: ${e.message}")
                }
            }
        }
    }

    val backupExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val json = Store.exportBackupJson()
                    withContext(Dispatchers.IO) {
                        ctx.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(json.toByteArray(Charsets.UTF_8))
                        }
                    }
                    Store.toast("Backup saved")
                } catch (e: Exception) {
                    Store.toast("Backup failed: ${e.message}")
                }
            }
        }
    }

    val backupImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val json = withContext(Dispatchers.IO) {
                        ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    }
                    if (!json.isNullOrBlank() && Store.restoreBackupJson(json)) {
                        Store.toast("Backup restored")
                    } else {
                        Store.toast("Invalid or empty backup file")
                    }
                } catch (e: Exception) {
                    Store.toast("Restore failed: ${e.message}")
                }
            }
        }
    }

    // ---------- Screen ----------
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 14.dp, bottom = 24.dp + LocalFloatingInset.current),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Column {
            Text("Settings", fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
            Text(
                "Make Podcast Hub yours",
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
            )
        }

        SettingsSection("Appearance", Icons.Rounded.ColorLens) {
            ChoiceRow(
                icon = Icons.Rounded.DarkMode,
                title = "Theme",
                options = themeNames,
                selectedIndex = Store.themeMode,
                onSelect = { Store.setThemeMode(it) }
            )
            SettingsDivider()
            AccentRow(
                selectedIndex = Store.accent,
                onSelect = { Store.setAccent(it) }
            )
            SettingsDivider()
            ChoiceRow(
                icon = Icons.Rounded.Home,
                title = "Start screen",
                options = startNames,
                selectedIndex = Store.startPage,
                onSelect = { Store.setStartPage(it) }
            )
            SettingsDivider()
            SettingsSwitchRow(
                icon = Icons.Rounded.Tab,
                title = "Show tab names",
                subtitle = "Labels under the bottom navigation icons",
                checked = Store.showNavLabels,
                onCheckedChange = { Store.changeShowNavLabels(it) }
            )
        }

        SettingsSection("Playback", Icons.Rounded.PlayCircle) {
            ChoiceRow(
                icon = Icons.Rounded.Speed,
                title = "Default playback speed",
                options = speedNames,
                selectedIndex = speedOptions.indexOfFirst { abs(it - Store.globalSpeed) < 0.05f },
                onSelect = { pvm.changeDefaultSpeed(speedOptions[it]) }
            )
            SettingsDivider()
            SettingsSwitchRow(
                icon = Icons.Rounded.FastForward,
                title = "Skip silence",
                subtitle = "Jump over quiet pauses automatically",
                checked = Store.skipSilence,
                onCheckedChange = { Store.changeSkipSilence(it) }
            )
            SettingsDivider()
            SettingsSwitchRow(
                icon = Icons.AutoMirrored.Rounded.VolumeUp,
                title = "Volume boost",
                subtitle = "Enhance quieter speech audio",
                checked = Store.volumeBoost,
                onCheckedChange = { Store.changeVolumeBoost(it) }
            )
            SettingsDivider()
            SettingsSwitchRow(
                icon = Icons.Rounded.PlayCircle,
                title = "Continuous playback",
                subtitle = "Play the next episode automatically",
                checked = Store.continuousPlayback,
                onCheckedChange = { Store.changeContinuousPlayback(it) }
            )
            SettingsDivider()
            SettingsRow(
                icon = Icons.Rounded.SkipNext,
                title = "Skip intro",
                subtitle = if (Store.skipIntroSeconds > 0) "${Store.skipIntroSeconds} seconds" else "Off",
                onClick = { dialog = SettingsDialog.SkipIntro }
            )
            SettingsDivider()
            SettingsRow(
                icon = Icons.Rounded.SkipPrevious,
                title = "Skip outro",
                subtitle = if (Store.skipOutroSeconds > 0) "${Store.skipOutroSeconds} seconds" else "Off",
                onClick = { dialog = SettingsDialog.SkipOutro }
            )
            SettingsDivider()
            SettingsRow(
                icon = Icons.Rounded.Headphones,
                title = "Headphone & earbud controls",
                subtitle = earbudNames.getOrElse(Store.earbudButtonMode) { earbudNames.first() },
                onClick = { dialog = SettingsDialog.Earbud }
            )
            SettingsDivider()
            SettingsSwitchRow(
                icon = Icons.Rounded.Vibration,
                title = "Shake to extend sleep timer",
                subtitle = "Shake in the last minute to add 5 minutes",
                checked = Store.shakeToResetSleep,
                onCheckedChange = { Store.changeShakeToResetSleep(it) }
            )
        }

        SettingsSection("Downloads & storage", Icons.Rounded.Storage) {
            SettingsRow(
                icon = Icons.Rounded.Folder,
                title = "Download folder",
                subtitle = Store.folderLabel,
                onClick = { folderPicker.launch(null) }
            )
            SettingsDivider()
            if (Store.downloadFolder.isNotEmpty()) {
                SettingsRow(
                    icon = Icons.Rounded.Restore,
                    title = "Use app storage",
                    subtitle = "Reset the download folder",
                    onClick = { Store.setDownloadFolder("") }
                )
                SettingsDivider()
            }
            SettingsSwitchRow(
                icon = Icons.Rounded.Wifi,
                title = "Wi-Fi only downloads",
                subtitle = "Wait for Wi-Fi instead of using mobile data",
                checked = Store.wifiOnlyDownloads,
                onCheckedChange = { Store.changeWifiOnlyDownloads(it) }
            )
            SettingsDivider()
            SettingsSwitchRow(
                icon = Icons.Rounded.CloudDownload,
                title = "Auto-download new episodes",
                subtitle = "For shows where auto-download is enabled",
                checked = Store.autoDownloadEnabled,
                onCheckedChange = { Store.changeAutoDownloadEnabled(it) }
            )
            SettingsDivider()
            SettingsRow(
                icon = Icons.Rounded.Tune,
                title = "Auto-download limit",
                subtitle = "Up to ${Store.autoDownloadCount} episode${if (Store.autoDownloadCount > 1) "s" else ""} per show",
                enabled = Store.autoDownloadEnabled,
                onClick = { dialog = SettingsDialog.AutoDlCount }
            )
            SettingsDivider()
            SettingsRow(
                icon = Icons.Rounded.AutoDelete,
                title = "Auto-delete played episodes",
                subtitle = autoDeleteNames.getOrElse(Store.autoDeleteMode) { autoDeleteNames[1] },
                onClick = { dialog = SettingsDialog.AutoDelete }
            )
        }

        SettingsSection("Updates & notifications", Icons.Rounded.Notifications) {
            SettingsRow(
                icon = Icons.Rounded.Refresh,
                title = "Background refresh",
                subtitle = refreshNames[refreshOptions.indexOf(Store.refreshHours).coerceAtLeast(0)],
                onClick = { dialog = SettingsDialog.Refresh }
            )
            SettingsDivider()
            SettingsSwitchRow(
                icon = Icons.Rounded.Notifications,
                title = "New episode notifications",
                subtitle = "Alert me after a background refresh",
                checked = Store.notifyNewEpisodes,
                onCheckedChange = { Store.changeNotifyNewEpisodes(it) }
            )
        }

        SettingsSection("Backup & data", Icons.Rounded.Backup) {
            SettingsRow(
                icon = Icons.Rounded.Backup,
                title = "Export backup",
                subtitle = "Subscriptions, positions and settings as JSON",
                onClick = { backupExportLauncher.launch("podcasthub_backup.json") }
            )
            SettingsDivider()
            SettingsRow(
                icon = Icons.Rounded.Restore,
                title = "Restore backup",
                subtitle = "Load a previously saved JSON backup",
                onClick = { backupImportLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }
            )
            SettingsDivider()
            SettingsRow(
                icon = Icons.Rounded.FileUpload,
                title = "Export OPML",
                subtitle = "Share your subscriptions with other apps",
                onClick = { opmlExportLauncher.launch("podcasthub_subscriptions.opml") }
            )
            SettingsDivider()
            SettingsRow(
                icon = Icons.Rounded.FileDownload,
                title = "Import OPML",
                subtitle = "Subscribe to feeds from an OPML file",
                onClick = { opmlImportLauncher.launch(arrayOf("text/xml", "application/xml", "text/x-opml", "*/*")) }
            )
        }

        SettingsSection("About", Icons.Rounded.Info) {
            SettingsInfoRow(
                icon = Icons.Rounded.Info,
                title = "Podcast Hub by Shakeel Ahmed Birmani",
                subtitle = if (version.isNotBlank()) "Version $version" else "Version unknown"
            )
        }

        Spacer(Modifier.height(8.dp))
    }

    // ---------- Dialogs ----------
    val close = { dialog = null }
    when (dialog) {
        SettingsDialog.Refresh -> OptionChoiceDialog(
            "Background refresh", refreshNames, refreshOptions.indexOf(Store.refreshHours), close
        ) {
            Store.changeRefreshHours(refreshOptions[it])
            EpisodeCheckReceiver.schedulePeriodic(ctx)
        }
        SettingsDialog.AutoDelete -> OptionChoiceDialog(
            "Auto-delete played episodes", autoDeleteNames, Store.autoDeleteMode, close
        ) { Store.changeAutoDeleteMode(it) }
        SettingsDialog.Earbud -> OptionChoiceDialog(
            "Headphone & earbud controls", earbudNames, Store.earbudButtonMode, close
        ) { Store.changeEarbudButtonMode(it) }
        SettingsDialog.AutoDlCount -> {
            val counts = (1..10).toList()
            OptionChoiceDialog(
                "Auto-download limit",
                counts.map { "$it episode${if (it > 1) "s" else ""}" },
                (Store.autoDownloadCount - 1).coerceIn(0, 9),
                close
            ) { Store.changeAutoDownloadCount(counts[it]) }
        }
        SettingsDialog.SkipIntro -> SecondsDialog("Skip intro", Store.skipIntroSeconds, close) {
            Store.changeSkipIntroSeconds(it)
        }
        SettingsDialog.SkipOutro -> SecondsDialog("Skip outro", Store.skipOutroSeconds, close) {
            Store.changeSkipOutroSeconds(it)
        }
        null -> Unit
    }
}

// ---------------------------------------------------------------------------------------
// Dialogs
// ---------------------------------------------------------------------------------------

@Composable
private fun OptionChoiceDialog(
    title: String,
    options: List<String>,
    selectedIndex: Int,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                options.forEachIndexed { idx, label ->
                    val isSel = idx == selectedIndex
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (isSel) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                                else Color.Transparent
                            )
                            .clickable {
                                onSelect(idx)
                                onDismiss()
                            }
                            .padding(horizontal = 14.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            label,
                            modifier = Modifier.weight(1f),
                            fontSize = 15.sp,
                            fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                            color = if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                        if (isSel) {
                            Icon(
                                Icons.Rounded.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
private fun SecondsDialog(
    title: String,
    initial: Int,
    onDismiss: () -> Unit,
    onSave: (Int) -> Unit
) {
    var seconds by remember { mutableIntStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text(
                    if (seconds == 0) "Off" else "$seconds seconds",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
                Slider(
                    value = seconds.toFloat(),
                    onValueChange = { seconds = (it / 5f).roundToInt() * 5 },
                    valueRange = 0f..180f,
                    steps = 35
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        confirmButton = {
            TextButton(onClick = {
                onSave(seconds)
                onDismiss()
            }) { Text("Save") }
        }
    )
}

// ---------------------------------------------------------------------------------------
// Building blocks
// ---------------------------------------------------------------------------------------

@Composable
private fun SettingsSection(
    title: String,
    icon: ImageVector,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier.padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(MainGradient),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
            }
            Spacer(Modifier.width(10.dp))
            Text(
                title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                .padding(vertical = 4.dp),
            content = content
        )
    }
}

@Composable
private fun SettingsDivider() {
    Box(
        Modifier
            .padding(start = 70.dp, end = 16.dp)
            .fillMaxWidth()
            .height(1.dp)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f))
    )
}

@Composable
private fun IconTile(icon: ImageVector) {
    Box(
        Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MainGradient),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun RowTexts(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    maxSubtitleLines: Int = 2
) {
    Column(modifier) {
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text(
            subtitle,
            fontSize = 12.5.sp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f),
            maxLines = maxSubtitleLines,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SettingsRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconTile(icon)
        Spacer(Modifier.width(14.dp))
        RowTexts(title, subtitle, Modifier.weight(1f), maxSubtitleLines = 1)
        Icon(
            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
        )
    }
}

@Composable
private fun SettingsSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconTile(icon)
        Spacer(Modifier.width(14.dp))
        RowTexts(title, subtitle, Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SettingsInfoRow(icon: ImageVector, title: String, subtitle: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconTile(icon)
        Spacer(Modifier.width(14.dp))
        RowTexts(title, subtitle, Modifier.weight(1f), maxSubtitleLines = 1)
    }
}

/** Settings row that shows the current choice and opens a drop-down list. */
@Composable
private fun ChoiceRow(
    icon: ImageVector,
    title: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { open = true }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconTile(icon)
        Spacer(Modifier.width(14.dp))
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        // The list opens right under this box
        Box {
            Row(
                Modifier
                    .clip(CircleShape)
                    .background(tintGradient())
                    .border(accentBorder, CircleShape)
                    .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(options.getOrNull(selectedIndex) ?: "Custom", fontSize = 13.sp, maxLines = 1)
                Icon(Icons.Rounded.ArrowDropDown, contentDescription = null, modifier = Modifier.size(20.dp))
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEachIndexed { i, label ->
                    DropdownMenuItem(
                        text = {
                            Text(label, fontWeight = if (i == selectedIndex) FontWeight.Bold else FontWeight.Normal)
                        },
                        trailingIcon = if (i == selectedIndex) {
                            { Icon(Icons.Rounded.Check, contentDescription = "Selected", tint = MaterialTheme.colorScheme.primary) }
                        } else null,
                        onClick = {
                            open = false
                            onSelect(i)
                        }
                    )
                }
            }
        }
    }
}

/** Settings row with the current accent colour and a drop-down list of all of them. */
@Composable
private fun AccentRow(selectedIndex: Int, onSelect: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val current = Accents.getOrNull(selectedIndex) ?: Accents.first()
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { open = true }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconTile(Icons.Rounded.ColorLens)
        Spacer(Modifier.width(14.dp))
        Text("Accent colour", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Box {
            Row(
                Modifier
                    .clip(CircleShape)
                    .background(tintGradient())
                    .border(accentBorder, CircleShape)
                    .padding(start = 10.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(18.dp).clip(CircleShape).background(Brush.linearGradient(listOf(current.start, current.end))))
                Spacer(Modifier.width(8.dp))
                Text(current.name, fontSize = 13.sp, maxLines = 1)
                Icon(Icons.Rounded.ArrowDropDown, contentDescription = null, modifier = Modifier.size(20.dp))
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                Accents.forEachIndexed { i, accent ->
                    DropdownMenuItem(
                        leadingIcon = {
                            Box(Modifier.size(22.dp).clip(CircleShape).background(Brush.linearGradient(listOf(accent.start, accent.end))))
                        },
                        text = { Text(accent.name, fontWeight = if (i == selectedIndex) FontWeight.Bold else FontWeight.Normal) },
                        trailingIcon = if (i == selectedIndex) {
                            { Icon(Icons.Rounded.Check, contentDescription = "Selected", tint = MaterialTheme.colorScheme.primary) }
                        } else null,
                        onClick = {
                            open = false
                            onSelect(i)
                        }
                    )
                }
            }
        }
    }
}