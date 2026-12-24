package com.example.ui.screens

import android.app.Activity
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Nfc
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.SettingsInputAntenna
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.model.RemoteAction
import com.example.protocol.IrProtocol
import com.example.transport.IrBlasterTransport
import com.example.transport.NfcBridgeTransport

@Composable
fun IrBlasterCard(
    status: IrBlasterTransport.Status,
    enabled: Boolean,
    preset: IrProtocol.IrPreset,
    lastSentLabel: String?,
    onToggleEnabled: (Boolean) -> Unit,
    onSelectPreset: (IrProtocol.IrPreset) -> Unit,
    onTestAction: (RemoteAction) -> Unit,
    onSendProntoHex: (String) -> Unit,
) {
    var prontoHex by remember { mutableStateOf("") }
    val statusText = when (status) {
        IrBlasterTransport.Status.Unavailable -> "No IR emitter detected on this device"
        is IrBlasterTransport.Status.Ready -> "${status.preset.protocolSummary} • ${status.rangesSummary}"
        is IrBlasterTransport.Status.Error -> status.message
    }
    val hasHardware = status !is IrBlasterTransport.Status.Unavailable

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth().testTag("connect_ir_card"),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Rounded.SettingsInputAntenna, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Column(modifier = Modifier.weight(1f)) {
                    Text("IR Blaster (Infrared)", style = MaterialTheme.typography.titleMedium)
                    Text(statusText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = onToggleEnabled,
                    enabled = hasHardware,
                    modifier = Modifier.testTag("ir_enable_switch"),
                )
            }

            if (hasHardware) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    IrProtocol.IrPreset.entries.forEach { item ->
                        FilterChip(
                            selected = preset == item,
                            onClick = { onSelectPreset(item) },
                            label = { Text(item.label, maxLines = 1) },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = { onTestAction(RemoteAction.POWER) },
                        enabled = enabled,
                        modifier = Modifier.weight(1f).height(48.dp),
                    ) {
                        Icon(Icons.Rounded.PowerSettingsNew, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Power", maxLines = 1)
                    }
                    FilledTonalButton(
                        onClick = { onTestAction(RemoteAction.MUTE) },
                        enabled = enabled,
                        modifier = Modifier.weight(1f).height(48.dp),
                    ) {
                        Text("Mute", maxLines = 1)
                    }
                }
                OutlinedTextField(
                    value = prontoHex,
                    onValueChange = { prontoHex = it },
                    label = { Text("Custom Pronto Hex (0000 …)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(
                    onClick = { onSendProntoHex(prontoHex) },
                    enabled = prontoHex.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    Icon(Icons.Rounded.Send, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Transmit Pronto Hex")
                }
                lastSentLabel?.let {
                    Text("Last IR: $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
fun NfcBridgeCard(
    status: NfcBridgeTransport.Status,
    lastPayload: String?,
    localIp: String,
    nfc: NfcBridgeTransport,
    onMessage: (String) -> Unit,
) {
    val activity = LocalContext.current as? Activity

    DisposableEffect(activity) {
        onDispose {
            nfc.stopReader(activity)
        }
    }

    val statusText = when (status) {
        NfcBridgeTransport.Status.Unavailable -> "No NFC hardware detected on this device"
        NfcBridgeTransport.Status.Disabled -> "NFC is turned off in Android settings"
        NfcBridgeTransport.Status.Ready -> "Ready — tap to read or write an NDEF pairing tag"
        NfcBridgeTransport.Status.Listening -> "Hold phone near an NFC tag to read…"
        is NfcBridgeTransport.Status.WaitingToWrite -> "Hold phone near writable tag to save ${status.label}…"
        is NfcBridgeTransport.Status.Success -> status.message
        is NfcBridgeTransport.Status.Error -> status.message
    }
    val supported = status !is NfcBridgeTransport.Status.Unavailable
    val active = status is NfcBridgeTransport.Status.Listening || status is NfcBridgeTransport.Status.WaitingToWrite

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth().testTag("connect_nfc_card"),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Rounded.Nfc, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Column(modifier = Modifier.weight(1f)) {
                    Text("NFC Tap Pairing", style = MaterialTheme.typography.titleMedium)
                    Text(statusText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (supported && activity != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (active) {
                        OutlinedButton(
                            onClick = { nfc.stopReader(activity) },
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                        ) {
                            Icon(Icons.Rounded.Stop, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Stop NFC")
                        }
                    } else {
                        Button(
                            onClick = {
                                if (!nfc.startReader(activity)) {
                                    onMessage("Turn on NFC in system settings")
                                }
                            },
                            modifier = Modifier.weight(1f).height(48.dp).testTag("nfc_read_button"),
                        ) {
                            Text("Read Tag", maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = {
                                val uri = NfcBridgeTransport.buildConnectUri(localIp)
                                if (!nfc.startReader(activity, writePayload = uri, writeLabel = "RC Connect")) {
                                    onMessage("Turn on NFC in system settings")
                                }
                            },
                            modifier = Modifier.weight(1f).height(48.dp).testTag("nfc_write_button"),
                        ) {
                            Text("Write Tag", maxLines = 1)
                        }
                    }
                }
                lastPayload?.let {
                    Text("Last NFC: $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}
