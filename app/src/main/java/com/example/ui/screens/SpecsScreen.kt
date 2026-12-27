package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.BackupManager
import com.example.data.BackupScope
import com.example.model.PowerMode
import com.example.model.PreferredMediaPlayer
import com.example.model.RcSettings
import com.example.protocol.HidDescriptors
import com.example.ui.theme.AccentPalette
import com.example.ui.theme.ThemeMode
import com.example.util.QrDisplayDialog
import com.example.util.QrScannerDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SpecsScreen(
    settings: RcSettings,
    txCount: Long,
    onSelectPalette: (AccentPalette) -> Unit,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onSelectPreferredPlayer: (PreferredMediaPlayer) -> Unit = {},
    onHapticsChange: (Boolean) -> Unit,
    onKeepScreenOnChange: (Boolean) -> Unit,
    onSensitivityChange: (Float) -> Unit,
    onDeadzoneChange: (Float) -> Unit,
    onPollingRateChange: (Int) -> Unit,
    onImportSettings: (RcSettings, String) -> Unit,
    onMessage: (String) -> Unit,
    onOpenGuide: () -> Unit,
    hasPinConfigured: Boolean,
    onI2pOnlyModeChange: (Boolean) -> Unit,
    onBatterySaverChange: (Boolean) -> Unit,
    onKillGuardNotificationChange: (Boolean) -> Unit,
    onAppLockEnabledChange: (Boolean) -> Unit,
    onAppLockBiometricChange: (Boolean) -> Unit,
    onAppLockTimeoutChange: (Int) -> Unit,
    onSavePin: (String) -> Result<Unit>,
    onClearPin: () -> Unit,
    onLockNow: () -> Unit,
    onTriggerKillSwitch: () -> Unit,
    onSaveI2pEndpoints: (i2cpHost: String, i2cpPort: Int, proxyHost: String, proxyPort: Int) -> Unit,
    onBlockScreenshotsChange: (Boolean) -> Unit = {},
    onPowerModeChange: (PowerMode) -> Unit = {},
    onUiScaleChange: (Float) -> Unit = {},
    onTextScaleChange: (Float) -> Unit = {},
    onNavTabOrderChange: (List<String>) -> Unit = {},
    onMediaSectionOrderChange: (List<String>) -> Unit = {},
    onReticulumEnabledChange: (Boolean) -> Unit = {},
    onSaveReticulumConnection: (host: String, port: Int, propagationAddress: String) -> Unit = { _, _, _ -> },
    onTestRingtone: () -> Unit = {},
) {
    val context = LocalContext.current
    val clipboard = remember(context) { context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager }
    val scope = rememberCoroutineScope()

    var backupScope by remember { mutableStateOf(BackupScope.FULL) }
    var showBackupQr by remember { mutableStateOf<String?>(null) }
    var showScanBackupQr by remember { mutableStateOf(false) }
    var showPasteDialog by remember { mutableStateOf(false) }
    var pasteText by remember { mutableStateOf("") }
    var apkBusy by remember { mutableStateOf(false) }
    var showPinDialog by remember { mutableStateOf(false) }
    var pinInput by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf<String?>(null) }
    var i2cpHost by remember(settings.i2cpHost) { mutableStateOf(settings.i2cpHost) }
    var i2cpPort by remember(settings.i2cpPort) { mutableStateOf(settings.i2cpPort.toString()) }
    var i2pProxyHost by remember(settings.i2pProxyHost) { mutableStateOf(settings.i2pProxyHost) }
    var i2pProxyPort by remember(settings.i2pProxyPort) { mutableStateOf(settings.i2pProxyPort.toString()) }
    var rnsHost by remember(settings.rnsSharedHost) { mutableStateOf(settings.rnsSharedHost) }
    var rnsPort by remember(settings.rnsSharedPort) { mutableStateOf(settings.rnsSharedPort.toString()) }
    var rnsPropAddr by remember(settings.rnsPropagationAddress) { mutableStateOf(settings.rnsPropagationAddress) }

    fun handleImportRaw(raw: String) {
        scope.launch {
            val result = withContext(Dispatchers.Default) {
                BackupManager.decodeQrOrRawBackup(raw).mapCatching { json ->
                    BackupManager.importJson(json, settings).getOrThrow()
                }
            }
            result
                .onSuccess { res -> onImportSettings(res.settings, res.summary) }
                .onFailure { onMessage("Import failed: ${it.message}") }
        }
    }

    val saveBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                val json = BackupManager.exportJson(settings, backupScope)
                BackupManager.writeTextToUri(context, uri, json)
            }
            result
                .onSuccess { onMessage("Saved ${backupScope.label} to device") }
                .onFailure { onMessage("Save failed: ${it.message}") }
        }
    }

    val openBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val read = withContext(Dispatchers.IO) {
                BackupManager.readTextFromUri(context, uri)
            }
            read
                .onSuccess { handleImportRaw(it) }
                .onFailure { onMessage("Read failed: ${it.message}") }
        }
    }

    val saveApkLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.android.package-archive"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        apkBusy = true
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                BackupManager.copyInstalledApkToUri(context, uri)
            }
            apkBusy = false
            res
                .onSuccess { bytes ->
                    val mb = "%.1f".format(bytes / (1024.0 * 1024.0))
                    onMessage("APK saved to device ($mb MB)")
                }
                .onFailure { onMessage("APK export failed: ${it.message}") }
        }
    }

    showBackupQr?.let { qrPayload ->
        QrDisplayDialog(
            title = "${backupScope.label} QR",
            subtitle = "Scan this code in another RC app under Settings → Scan QR. Protected by SHA-256 checksum.",
            content = qrPayload,
            onDismiss = { showBackupQr = null },
        )
    }

    if (showScanBackupQr) {
        QrScannerDialog(
            title = "Scan RC Backup QR",
            subtitle = "Supports rc://backup/… QR codes created from RC.",
            onResult = { text ->
                showScanBackupQr = false
                handleImportRaw(text)
            },
            onDismiss = { showScanBackupQr = false },
        )
    }

    if (showPasteDialog) {
        AlertDialog(
            onDismissRequest = { showPasteDialog = false },
            title = { Text("Paste Backup JSON or Link") },
            text = {
                OutlinedTextField(
                    value = pasteText,
                    onValueChange = { pasteText = it },
                    placeholder = { Text("Paste rc.backup.v1 JSON or rc://backup/…") },
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth().testTag("backup_paste_input"),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val content = pasteText
                        pasteText = ""
                        showPasteDialog = false
                        handleImportRaw(content)
                    },
                    enabled = pasteText.isNotBlank(),
                    modifier = Modifier.testTag("backup_paste_confirm_button"),
                ) {
                    Text("Import")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPasteDialog = false }) { Text("Cancel") }
            },
        )
    }

    if (showPinDialog) {
        AlertDialog(
            onDismissRequest = {
                showPinDialog = false
                pinInput = ""
                pinError = null
            },
            title = { Text(if (hasPinConfigured) "Change App Lock PIN" else "Set App Lock PIN") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Enter a 4–8 digit PIN. Stored strictly on-device using salted PBKDF2-HMAC-SHA256 (never exported).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = {
                            pinInput = it.filter(Char::isDigit).take(8)
                            pinError = null
                        },
                        label = { Text("PIN (4–8 digits)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("settings_pin_input"),
                    )
                    pinError?.let { err ->
                        Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSavePin(pinInput)
                            .onSuccess {
                                pinInput = ""
                                pinError = null
                                showPinDialog = false
                            }
                            .onFailure { pinError = it.message }
                    },
                    enabled = pinInput.length in 4..8,
                    modifier = Modifier.testTag("settings_pin_save_button"),
                ) {
                    Text("Save PIN")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showPinDialog = false
                        pinInput = ""
                        pinError = null
                    }
                ) { Text("Cancel") }
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(
            modifier = Modifier.widthIn(max = 720.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Identity & Zero-Adware Banner
            Surface(
                onClick = onOpenGuide,
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.fillMaxWidth().testTag("specs_open_guide_card"),
            ) {
                Row(
                    modifier = Modifier.padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        Icons.Rounded.Verified,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(30.dp),
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Clean, Fast & Ad-Free",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Text(
                            text = "Encrypted casting • Zero Ads • $txCount actions sent",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                        )
                    }
                }
            }

            // Theme & 6 Expressive Accent Colors Card
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Theme & Color", style = MaterialTheme.typography.titleMedium)
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        ThemeMode.entries.forEachIndexed { idx, mode ->
                            SegmentedButton(
                                selected = settings.themeMode == mode,
                                onClick = { onSelectThemeMode(mode) },
                                shape = SegmentedButtonDefaults.itemShape(idx, ThemeMode.entries.size),
                            ) {
                                Text(mode.label)
                            }
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AccentPalette.entries.chunked(3).forEach { rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                            ) {
                                rowItems.forEach { palette ->
                                    val selected = settings.accentPalette == palette
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .minimumInteractiveComponentSize()
                                            .clip(RoundedCornerShape(14.dp))
                                            .clickable { onSelectPalette(palette) }
                                            .padding(6.dp)
                                            .testTag("specs_color_${palette.name.lowercase()}"),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(44.dp)
                                                .clip(CircleShape)
                                                .background(palette.swatchHex)
                                                .border(
                                                    width = if (selected) 3.dp else 1.dp,
                                                    color = if (selected) Color.White else palette.swatchHex.copy(alpha = 0.5f),
                                                    shape = CircleShape,
                                                ),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            if (selected) {
                                                Icon(
                                                    Icons.Rounded.Check,
                                                    contentDescription = palette.label,
                                                    tint = Color.Black,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                            }
                                        }
                                        Text(
                                            palette.label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (selected) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Display Scaling & Movable Tabs Card
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Display & Tab Order", style = MaterialTheme.typography.titleMedium)

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("UI Scale", style = MaterialTheme.typography.bodyMedium)
                        Text("${(settings.uiScale * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    Slider(
                        value = settings.uiScale,
                        onValueChange = onUiScaleChange,
                        valueRange = 0.80f..1.25f,
                        modifier = Modifier.testTag("settings_ui_scale_slider"),
                    )

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Text Scale", style = MaterialTheme.typography.bodyMedium)
                        Text("${(settings.textScale * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    Slider(
                        value = settings.textScale,
                        onValueChange = onTextScaleChange,
                        valueRange = 0.80f..1.40f,
                        modifier = Modifier.testTag("settings_text_scale_slider"),
                    )

                    Text("Navigation Tabs Order", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    settings.navTabOrder.forEachIndexed { idx, tabKey ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(tabKey.lowercase().replaceFirstChar(Char::uppercase), style = MaterialTheme.typography.bodyMedium)
                            Row {
                                IconButton(
                                    onClick = {
                                        if (idx > 0) {
                                            val next = settings.navTabOrder.toMutableList()
                                            val tmp = next[idx - 1]; next[idx - 1] = next[idx]; next[idx] = tmp
                                            onNavTabOrderChange(next)
                                        }
                                    },
                                    enabled = idx > 0,
                                ) { Icon(Icons.Rounded.ArrowUpward, "Move tab up") }
                                IconButton(
                                    onClick = {
                                        if (idx < settings.navTabOrder.lastIndex) {
                                            val next = settings.navTabOrder.toMutableList()
                                            val tmp = next[idx + 1]; next[idx + 1] = next[idx]; next[idx] = tmp
                                            onNavTabOrderChange(next)
                                        }
                                    },
                                    enabled = idx < settings.navTabOrder.lastIndex,
                                ) { Icon(Icons.Rounded.ArrowDownward, "Move tab down") }
                            }
                        }
                    }

                    Text("Media Center Sections Order", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    settings.mediaSectionOrder.forEachIndexed { idx, key ->
                        val label = when (key) {
                            "TORRENTS_BT" -> "Torrents"
                            "TORRENTS_I2P" -> "Private (I2P)"
                            else -> key.lowercase().replaceFirstChar(Char::uppercase)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(label, style = MaterialTheme.typography.bodyMedium)
                            Row {
                                IconButton(
                                    onClick = {
                                        if (idx > 0) {
                                            val next = settings.mediaSectionOrder.toMutableList()
                                            val tmp = next[idx - 1]; next[idx - 1] = next[idx]; next[idx] = tmp
                                            onMediaSectionOrderChange(next)
                                        }
                                    },
                                    enabled = idx > 0,
                                ) { Icon(Icons.Rounded.ArrowUpward, "Move section up") }
                                IconButton(
                                    onClick = {
                                        if (idx < settings.mediaSectionOrder.lastIndex) {
                                            val next = settings.mediaSectionOrder.toMutableList()
                                            val tmp = next[idx + 1]; next[idx + 1] = next[idx]; next[idx] = tmp
                                            onMediaSectionOrderChange(next)
                                        }
                                    },
                                    enabled = idx < settings.mediaSectionOrder.lastIndex,
                                ) { Icon(Icons.Rounded.ArrowDownward, "Move section down") }
                            }
                        }
                    }
                }
            }

            // Input & Hardware Tuning Card
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Input Tuning", style = MaterialTheme.typography.titleMedium)

                    ToggleRow(
                        title = "Tactile Haptics",
                        subtitle = "Crisp clicks on D-Pad, buttons, and modifiers",
                        checked = settings.hapticsEnabled,
                        onCheckedChange = onHapticsChange,
                    )
                    ToggleRow(
                        title = "Keep Screen On",
                        subtitle = "Prevents sleep during TV & gaming sessions",
                        checked = settings.keepScreenOn,
                        onCheckedChange = onKeepScreenOnChange,
                    )

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Pointer Sensitivity", style = MaterialTheme.typography.bodyMedium)
                        Text("${"%.1f".format(settings.pointerSensitivity)}x", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    Slider(
                        value = settings.pointerSensitivity,
                        onValueChange = onSensitivityChange,
                        valueRange = 0.5f..3.5f,
                    )

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Stick Deadzone", style = MaterialTheme.typography.bodyMedium)
                        Text("${(settings.stickDeadzone * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    Slider(
                        value = settings.stickDeadzone,
                        onValueChange = onDeadzoneChange,
                        valueRange = 0.0f..0.25f,
                    )

                    Text("Target Polling Rate", style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(30, 60, 120).forEach { hz ->
                            FilterChip(
                                selected = settings.pollingRateHz == hz,
                                onClick = { onPollingRateChange(hz) },
                                label = { Text("${hz}Hz") },
                            )
                        }
                    }
                }
            }

            // Security, Kill Switch & App Lock Card
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth().testTag("settings_security_card"),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("Security & Isolation", style = MaterialTheme.typography.titleMedium)
                    }

                    ToggleRow(
                        title = "Private-Only Mode",
                        subtitle = "Blocks normal internet streams and standard torrents so traffic stays private or on your local network.",
                        checked = settings.i2pOnlyMode,
                        onCheckedChange = onI2pOnlyModeChange,
                    )
                    ToggleRow(
                        title = "Block Screenshots & Recording",
                        subtitle = "Prevents screenshots, screen recording, and previews in Recents.",
                        checked = settings.blockScreenshots,
                        onCheckedChange = onBlockScreenshotsChange,
                    )
                    ToggleRow(
                        title = "Kill Guard Notification",
                        subtitle = "Persistent notification with one-tap KILL SWITCH button.",
                        checked = settings.killGuardNotification,
                        onCheckedChange = onKillGuardNotificationChange,
                    )

                    Button(
                        onClick = onTriggerKillSwitch,
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth().height(50.dp).testTag("settings_kill_switch_button"),
                    ) {
                        Icon(Icons.Rounded.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Emergency Kill Switch")
                    }

                    ToggleRow(
                        title = "Optional App Lock",
                        subtitle = "Lock RC with BiometricPrompt and/or salted PIN.",
                        checked = settings.appLockEnabled,
                        onCheckedChange = onAppLockEnabledChange,
                    )
                    if (settings.appLockEnabled) {
                        ToggleRow(
                            title = "Unlock with Biometrics",
                            subtitle = "Use fingerprint or face prompt automatically when locked.",
                            checked = settings.appLockBiometric,
                            onCheckedChange = onAppLockBiometricChange,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilledTonalButton(
                                onClick = { showPinDialog = true },
                                modifier = Modifier.weight(1f).testTag("settings_set_pin_button"),
                            ) {
                                Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (hasPinConfigured) "Change PIN" else "Set PIN", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = onLockNow,
                                modifier = Modifier.weight(1f).testTag("settings_lock_now_button"),
                            ) {
                                Text("Lock Now", maxLines = 1)
                            }
                        }
                        if (hasPinConfigured) {
                            TextButton(onClick = onClearPin) {
                                Text("Remove PIN", color = MaterialTheme.colorScheme.error)
                            }
                        }
                        Text("Auto-lock Timeout", style = MaterialTheme.typography.bodySmall)
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(
                                0 to "Now",
                                30 to "30s",
                                60 to "1m",
                                300 to "5m",
                                -1 to "Never",
                            ).forEach { (sec, label) ->
                                FilterChip(
                                    selected = settings.appLockTimeoutSec == sec,
                                    onClick = { onAppLockTimeoutChange(sec) },
                                    label = { Text(label, maxLines = 1) },
                                )
                            }
                        }
                    }
                }
            }

            // Media Player Engine Choice
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Media Player", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Choose how Library videos and incoming streams play. External mpv opens the separate mpv app if installed.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        PreferredMediaPlayer.entries.forEachIndexed { idx, player ->
                            SegmentedButton(
                                selected = settings.preferredMediaPlayer == player,
                                onClick = { onSelectPreferredPlayer(player) },
                                shape = SegmentedButtonDefaults.itemShape(idx, PreferredMediaPlayer.entries.size),
                                modifier = Modifier.testTag("settings_player_${player.name.lowercase()}"),
                            ) {
                                Text(player.label, maxLines = 1)
                            }
                        }
                    }
                }
            }

            // Battery Saver & External Private Router Card
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.BatterySaver, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("Power & Private Router", style = MaterialTheme.typography.titleMedium)
                    }
                    Text("Power Mode", style = MaterialTheme.typography.labelLarge)
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        PowerMode.entries.forEachIndexed { idx, mode ->
                            SegmentedButton(
                                selected = settings.powerMode == mode,
                                onClick = { onPowerModeChange(mode) },
                                shape = SegmentedButtonDefaults.itemShape(idx, PowerMode.entries.size),
                                modifier = Modifier.testTag("settings_power_${mode.name.lowercase()}"),
                            ) {
                                Text(mode.label, maxLines = 1)
                            }
                        }
                    }
                    Text(
                        text = settings.powerMode.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ToggleRow(
                        title = "Battery Saver Mode",
                        subtitle = "Shortcut to Saver power mode (30Hz cap & 15fps mirroring).",
                        checked = settings.batterySaver,
                        onCheckedChange = onBatterySaverChange,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Rounded.Router, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        Text("External Router Addresses", style = MaterialTheme.typography.labelLarge)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = i2cpHost,
                            onValueChange = { i2cpHost = it },
                            label = { Text("Router Host") },
                            singleLine = true,
                            modifier = Modifier.weight(1.6f),
                        )
                        OutlinedTextField(
                            value = i2cpPort,
                            onValueChange = { i2cpPort = it.filter(Char::isDigit).take(5) },
                            label = { Text("Port") },
                            singleLine = true,
                            modifier = Modifier.weight(0.9f),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = i2pProxyHost,
                            onValueChange = { i2pProxyHost = it },
                            label = { Text("HTTP Proxy") },
                            singleLine = true,
                            modifier = Modifier.weight(1.6f),
                        )
                        OutlinedTextField(
                            value = i2pProxyPort,
                            onValueChange = { i2pProxyPort = it.filter(Char::isDigit).take(5) },
                            label = { Text("Port") },
                            singleLine = true,
                            modifier = Modifier.weight(0.9f),
                        )
                    }
                    FilledTonalButton(
                        onClick = {
                            onSaveI2pEndpoints(
                                i2cpHost.trim().ifBlank { "127.0.0.1" },
                                i2cpPort.toIntOrNull()?.coerceIn(1, 65535) ?: 7654,
                                i2pProxyHost.trim().ifBlank { "127.0.0.1" },
                                i2pProxyPort.toIntOrNull()?.coerceIn(1, 65535) ?: 4444,
                            )
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("settings_save_i2p_button"),
                    ) {
                        Text("Save I2P Endpoints")
                    }
                }
            }

            // Single Unified Reticulum Suite Connection Card (External Shared Instance Only)
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth().testTag("settings_reticulum_card"),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Router, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("Reticulum Suite & Connection", style = MaterialTheme.typography.titleMedium)
                    }
                    ToggleRow(
                        title = "Enable Reticulum Suite",
                        subtitle = "Shows the modular Chat, NomadNet, RRC, PartyLine, Radio, and BBS drawer. Turn off to use RC Core only.",
                        checked = settings.reticulumEnabled,
                        onCheckedChange = onReticulumEnabledChange,
                    )
                    if (settings.reticulumEnabled) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = rnsHost,
                                onValueChange = { rnsHost = it },
                                label = { Text("Shared Instance Host") },
                                singleLine = true,
                                modifier = Modifier.weight(1.6f),
                            )
                            OutlinedTextField(
                                value = rnsPort,
                                onValueChange = { rnsPort = it.filter(Char::isDigit).take(5) },
                                label = { Text("Port") },
                                singleLine = true,
                                modifier = Modifier.weight(0.9f),
                            )
                        }
                        OutlinedTextField(
                            value = rnsPropAddr,
                            onValueChange = { rnsPropAddr = it },
                            label = { Text("Default Propagation Node (optional)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(
                                onClick = {
                                    onSaveReticulumConnection(
                                        rnsHost.trim().ifBlank { "127.0.0.1" },
                                        rnsPort.toIntOrNull()?.coerceIn(1, 65535) ?: 37428,
                                        rnsPropAddr.trim(),
                                    )
                                },
                                modifier = Modifier.weight(1f).height(48.dp).testTag("settings_save_rns_button"),
                            ) { Text("Save Connection") }
                            OutlinedButton(
                                onClick = onTestRingtone,
                                modifier = Modifier.height(48.dp).testTag("settings_test_ringtone_button"),
                            ) { Text("Test Ringtone") }
                        }
                    }
                }
            }

            // Import & Export Card (rc.backup.v1 / JSON Schema Draft 2020-12)
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Import & Export (rc.backup.v1)", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = backupScope.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        BackupScope.entries.forEachIndexed { idx, scope ->
                            SegmentedButton(
                                selected = backupScope == scope,
                                onClick = { backupScope = scope },
                                shape = SegmentedButtonDefaults.itemShape(idx, BackupScope.entries.size),
                                modifier = Modifier.testTag("backup_scope_${scope.id}"),
                            ) {
                                Text(
                                    when (scope) {
                                        BackupScope.FULL -> "Full"
                                        BackupScope.GAMEPAD_LAYOUTS -> "Gamepad"
                                        BackupScope.SETTINGS -> "Settings"
                                    },
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    Text("Export", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalButton(
                            onClick = { saveBackupLauncher.launch(BackupManager.suggestedFileName(backupScope)) },
                            modifier = Modifier.weight(1f).testTag("backup_save_button"),
                        ) {
                            Icon(Icons.Rounded.SaveAlt, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Save", maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = {
                                scope.launch {
                                    val res = withContext(Dispatchers.IO) {
                                        val json = BackupManager.exportJson(settings, backupScope)
                                        BackupManager.shareBackupFile(context, backupScope, json)
                                    }
                                    res.onFailure { onMessage("Share failed: ${it.message}") }
                                }
                            },
                            modifier = Modifier.weight(1f).testTag("backup_share_button"),
                        ) {
                            Icon(Icons.Rounded.Share, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Share", maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = {
                                scope.launch {
                                    val qrUrl = withContext(Dispatchers.Default) {
                                        BackupManager.encodeQrBackupUrl(settings, backupScope)
                                    }
                                    if (qrUrl != null) {
                                        showBackupQr = qrUrl
                                    } else {
                                        onMessage("Backup is too large for a single QR code — use Save or Share.")
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f).testTag("backup_qr_button"),
                        ) {
                            Icon(Icons.Rounded.QrCode2, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("QR", maxLines = 1)
                        }
                    }

                    Text("Import", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { openBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                            modifier = Modifier.weight(1f).testTag("backup_open_button"),
                        ) {
                            Icon(Icons.Rounded.FileUpload, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("File", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { showScanBackupQr = true },
                            modifier = Modifier.weight(1f).testTag("backup_scan_qr_button"),
                        ) {
                            Icon(Icons.Rounded.QrCodeScanner, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Scan", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = {
                                pasteText = clipboard?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                                showPasteDialog = true
                            },
                            modifier = Modifier.weight(1f).testTag("backup_paste_button"),
                        ) {
                            Icon(Icons.Rounded.ContentPaste, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Paste", maxLines = 1)
                        }
                    }
                }
            }

            // Share App & Export APK Card
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Android,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(26.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Share App & Export APK", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "Send via Quick Share, WhatsApp, or save ${BackupManager.apkFileName(context)} to device storage.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = {
                                if (apkBusy) return@Button
                                apkBusy = true
                                scope.launch {
                                    val res = withContext(Dispatchers.IO) {
                                        BackupManager.shareInstalledApk(context)
                                    }
                                    apkBusy = false
                                    res.onFailure { onMessage("Share APK failed: ${it.message}") }
                                }
                            },
                            enabled = !apkBusy,
                            modifier = Modifier.weight(1f).height(48.dp).testTag("share_apk_button"),
                        ) {
                            if (apkBusy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            } else {
                                Icon(Icons.Rounded.Share, null, Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(8.dp))
                            Text("Share APK", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { saveApkLauncher.launch(BackupManager.apkFileName(context)) },
                            enabled = !apkBusy,
                            modifier = Modifier.weight(1f).height(48.dp).testTag("save_apk_button"),
                        ) {
                            Icon(Icons.Rounded.FileDownload, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Save APK", maxLines = 1)
                        }
                    }
                }
            }

            // Specifications Catalog
            Text(
                text = "Implemented Specifications",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            )
            Text(
                text = "Every bridge, input, output, cast, torrent, and I2P component follows the specs below. Only the built-in mpv-style player requires no formal specification.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )

            HidDescriptors.SPEC_CATALOG.forEach { spec ->
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(spec.title, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = "${spec.version} • ${spec.scope}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Row {
                                IconButton(
                                    onClick = { clipboard?.setPrimaryClip(ClipData.newPlainText("Spec URL", spec.url)) },
                                ) {
                                    Icon(Icons.Rounded.ContentCopy, stringResource(R.string.cd_copy), Modifier.size(18.dp))
                                }
                                IconButton(
                                    onClick = {
                                        runCatching {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(spec.url)))
                                        }
                                    },
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, "Open specification", Modifier.size(18.dp))
                                }
                            }
                        }
                        Text(
                            text = spec.details,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (spec.inputs.isNotBlank() || spec.outputs.isNotBlank() || spec.bridges.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    if (spec.inputs.isNotBlank()) {
                                        SpecMappingLine(label = "Inputs", value = spec.inputs)
                                    }
                                    if (spec.outputs.isNotBlank()) {
                                        SpecMappingLine(label = "Outputs", value = spec.outputs)
                                    }
                                    if (spec.bridges.isNotBlank()) {
                                        SpecMappingLine(label = "Bridges", value = spec.bridges)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SpecMappingLine(
    label: String,
    value: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "$label:",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}
