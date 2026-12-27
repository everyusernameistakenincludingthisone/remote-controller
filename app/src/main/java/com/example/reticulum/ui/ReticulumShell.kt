package com.example.reticulum.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.DashboardCustomize
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.reticulum.ReticulumManager
import com.example.reticulum.data.IncomingCallOffer
import com.example.reticulum.data.ReticulumModule
import com.example.reticulum.protocol.RnsSharedInstanceClient
import com.example.ui.screens.AppLockOverlay

/**
 * App-wide incoming Reticulum call banner displayed over any screen in RC.
 */
@Composable
fun IncomingCallBanner(
    offer: IncomingCallOffer,
    onAnswer: () -> Unit,
    onDecline: () -> Unit,
    onOpenChat: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onOpenChat,
        shape = RoundedCornerShape(22.dp),
        color = Color(0xFF0D1418),
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("incoming_call_banner"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Incoming Call",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = offer.callerName,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = offer.voiceProfile.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FilledIconButton(
                onClick = onDecline,
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.size(48.dp).testTag("banner_decline_call_button"),
            ) {
                Icon(Icons.Rounded.CallEnd, contentDescription = "Decline call", tint = Color.White)
            }
            FilledIconButton(
                onClick = onAnswer,
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color(0xFF00C853)),
                modifier = Modifier.size(48.dp).testTag("banner_answer_call_button"),
            ) {
                Icon(Icons.Rounded.Call, contentDescription = "Answer call", tint = Color.Black)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReticulumSuiteShell(
    manager: ReticulumManager,
    onOpenDrawer: () -> Unit,
    onBackToRc: () -> Unit,
    onOpenSettings: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val store by manager.store.collectAsStateWithLifecycle()
    val module by manager.activeModule.collectAsStateWithLifecycle()
    val connStatus by manager.sharedClient.status.collectAsStateWithLifecycle()
    val unlockedIds by manager.unlockedIdentityIds.collectAsStateWithLifecycle()
    var showHubDialog by remember { mutableStateOf(false) }
    var showPaperStudio by remember { mutableStateOf(false) }
    var showMicronStudio by remember { mutableStateOf(false) }

    val activeId = store.identities.firstOrNull { it.id == store.activeIdentityId } ?: manager.activeIdentity
    val needsIdentityUnlock = activeId.lockEnabled &&
        (activeId.lockPinHash != null || activeId.lockBiometric) &&
        activeId.id !in unlockedIds &&
        module != ReticulumModule.PROFILE

    BackHandler(enabled = true) { onBackToRc() }

    if (needsIdentityUnlock) {
        AppLockOverlay(
            title = "Unlock ${activeId.displayName}",
            subtitle = "This Reticulum identity is locked separately from RC App Lock.",
            biometricEnabled = activeId.lockBiometric,
            hasPinConfigured = activeId.lockPinHash != null,
            onVerifyPin = manager::verifyActiveIdentityPin,
            onUnlocked = manager::unlockActiveIdentity,
            onCancel = onBackToRc,
            cancelLabel = "Back to RC",
        )
        return
    }

    Scaffold(
        containerColor = Color.Black,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    val (dotColor, statusLabel) = when (connStatus) {
                        is RnsSharedInstanceClient.Status.Connected -> Color(0xFF00E676) to "Live"
                        is RnsSharedInstanceClient.Status.Connecting -> Color(0xFFFFD54F) to "Connecting"
                        else -> MaterialTheme.colorScheme.outline to "Offline"
                    }
                    Column {
                        Text(module.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(dotColor))
                            Text(
                                text = "${activeId.displayName} • $statusLabel",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onOpenDrawer, modifier = Modifier.testTag("reticulum_drawer_button")) {
                        Icon(Icons.Rounded.Menu, contentDescription = "Open menu")
                    }
                },
                actions = {
                    IconButton(onClick = { showHubDialog = true }, modifier = Modifier.testTag("reticulum_hub_button")) {
                        Icon(Icons.Rounded.DashboardCustomize, contentDescription = "Open Reticulum Hub & Create")
                    }
                    IconButton(onClick = onBackToRc, modifier = Modifier.testTag("reticulum_back_rc_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to RC")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Black,
                    titleContentColor = Color.White,
                ),
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .padding(innerPadding),
        ) {
            when (module) {
                ReticulumModule.CHAT -> ReticulumChatCallScreen(manager = manager, onMessage = onMessage)
                ReticulumModule.NOMADNET -> NomadNetScreen(manager = manager, onMessage = onMessage)
                ReticulumModule.RRC -> RrcScreen(manager = manager, onMessage = onMessage)
                ReticulumModule.PARTYLINE -> PartyLineScreen(manager = manager, onMessage = onMessage)
                ReticulumModule.RADIO -> RadioLxstScreen(manager = manager, onMessage = onMessage)
                ReticulumModule.RETIBBS -> RetiBbsScreen(manager = manager, onMessage = onMessage)
                ReticulumModule.ANNOUNCEMENT -> AnnounceScreen(manager = manager, connStatus = connStatus, onMessage = onMessage)
                ReticulumModule.NETWORK_MAP -> NetworkMapScreen(manager = manager, connStatus = connStatus)
                ReticulumModule.PROFILE -> ReticulumProfileScreen(manager = manager, onMessage = onMessage)
                ReticulumModule.SETTINGS -> {
                    LaunchedEffect(module) {
                        onOpenSettings()
                        manager.closeSuite()
                    }
                }
            }
        }
    }

    if (showHubDialog) {
        ReticulumHubDialog(
            manager = manager,
            connStatus = connStatus,
            onOpenPaperStudio = { showPaperStudio = true },
            onOpenMicronStudio = { showMicronStudio = true },
            onOpenSettings = onOpenSettings,
            onMessage = onMessage,
            onDismiss = { showHubDialog = false },
        )
    }

    if (showPaperStudio) {
        PaperMessageDialog(
            manager = manager,
            onMessage = onMessage,
            onDismiss = { showPaperStudio = false },
        )
    }

    if (showMicronStudio) {
        NomadMicronEditorDialog(
            manager = manager,
            onMessage = onMessage,
            onDismiss = { showMicronStudio = false },
        )
    }
}
