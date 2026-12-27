package com.example.reticulum.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.reticulum.data.ReticulumModule
import com.example.reticulum.data.RnsIdentity
import com.example.reticulum.protocol.RnsIdentityCrypto
import com.example.reticulum.protocol.RnsSharedInstanceClient

private fun ReticulumModule.icon(): ImageVector = when (this) {
    ReticulumModule.CHAT -> Icons.Rounded.Chat
    ReticulumModule.NOMADNET -> Icons.Rounded.Language
    ReticulumModule.RRC -> Icons.Rounded.Groups
    ReticulumModule.PARTYLINE -> Icons.Rounded.RecordVoiceOver
    ReticulumModule.RADIO -> Icons.Rounded.Radio
    ReticulumModule.RETIBBS -> Icons.Rounded.Forum
    ReticulumModule.ANNOUNCEMENT -> Icons.Rounded.Campaign
    ReticulumModule.NETWORK_MAP -> Icons.Rounded.Hub
    ReticulumModule.PROFILE -> Icons.Rounded.Person
    ReticulumModule.SETTINGS -> Icons.Rounded.Settings
}

@Composable
fun ReticulumDrawerSheet(
    activeIdentity: RnsIdentity,
    activeModule: ReticulumModule,
    reticulumOpen: Boolean,
    connectionStatus: RnsSharedInstanceClient.Status,
    onSelectModule: (ReticulumModule) -> Unit,
    onCloseSuite: () -> Unit,
) {
    val (statusText, statusColor) = when (connectionStatus) {
        is RnsSharedInstanceClient.Status.Connected -> "Connected" to MaterialTheme.colorScheme.primary
        is RnsSharedInstanceClient.Status.Connecting -> "Connecting…" to MaterialTheme.colorScheme.tertiary
        is RnsSharedInstanceClient.Status.Unavailable -> "Offline" to MaterialTheme.colorScheme.outline
        RnsSharedInstanceClient.Status.Disconnected -> "Offline" to MaterialTheme.colorScheme.outline
    }

    ModalDrawerSheet(
        drawerContainerColor = Color(0xFF0A0A0D),
        drawerContentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.width(304.dp).fillMaxHeight(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Surface(
                onClick = { onSelectModule(ReticulumModule.PROFILE) },
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth().testTag("drawer_identity_card"),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.Person,
                            contentDescription = "Active profile",
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = activeIdentity.displayName,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(statusColor))
                            Text(
                                text = "$statusText • ${RnsIdentityCrypto.shortAddress(activeIdentity.destinationAddress)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
            Text(
                text = "Reticulum Suite",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )

            ReticulumModule.entries.forEach { module ->
                val selected = reticulumOpen && activeModule == module
                if (module == ReticulumModule.SETTINGS) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp), color = MaterialTheme.colorScheme.outlineVariant)
                }
                NavigationDrawerItem(
                    label = {
                        Column {
                            Text(module.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                module.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    selected = selected,
                    onClick = { onSelectModule(module) },
                    icon = { Icon(module.icon(), contentDescription = module.label) },
                    colors = NavigationDrawerItemDefaults.colors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                        selectedIconColor = MaterialTheme.colorScheme.primary,
                        selectedTextColor = MaterialTheme.colorScheme.onSurface,
                        unselectedContainerColor = Color.Transparent,
                    ),
                    modifier = Modifier.testTag("drawer_item_${module.name.lowercase()}"),
                )
            }

            if (reticulumOpen) {
                Spacer(Modifier.height(8.dp))
                Surface(
                    onClick = onCloseSuite,
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("drawer_back_to_rc_button"),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("Back to RC Remote", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}
