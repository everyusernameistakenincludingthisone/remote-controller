package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.theme.AccentPalette

private data class GuideTopic(
    val id: String,
    val title: String,
    val badge: String,
    val icon: ImageVector,
    val summary: String,
    val steps: List<String>,
    val specNote: String,
)

private val GUIDE_TOPICS = listOf(
    GuideTopic(
        id = "tv",
        title = "Android TV / Google TV",
        badge = "TV",
        icon = Icons.Rounded.Tv,
        summary = "Two zero-adware options: Wi-Fi Android TV Remote Protocol v2 (recommended) or Bluetooth HID.",
        steps = listOf(
            "Put your phone and TV on the same Wi-Fi network (or connect the TV to your phone hotspot).",
            "Open Connect → tap Scan LAN (mDNS) or enter your TV IP address and tap Pair TV v2.",
            "Enter the 6-character hex PIN shown on your TV screen.",
            "Switch to Remote and toggle between classic D-Pad and Swipe Touchpad layouts.",
            "For keyboard, trackpad, or gamepad in TV apps/browsers, pair via Bluetooth HID (Enable HID).",
        ),
        specNote = "Spec: ATV Remote v2 (TCP 6467 pairing / 6466 control, Mutual TLS + Protobuf) & Bluetooth HIDP 1.1.1.",
    ),
    GuideTopic(
        id = "fcast",
        title = "FCast Casting & Mirroring (FUTO)",
        badge = "Cast",
        icon = Icons.Rounded.Cast,
        summary = "Cast local videos, audio, photos, stream URLs, or mirror your screen over Wi-Fi — both Sender and Receiver built in.",
        steps = listOf(
            "Keep both devices on the same Wi-Fi network (or phone hotspot).",
            "Open the Cast tab — RC auto-discovers FCast receivers via mDNS (_fcast._tcp.) or enter an IP (port 46899).",
            "Tap Video, Audio, or Photo (uses Android's zero-permission picker), paste an HLS/DASH/MP4/MP3 URL, or tap Mirror This Screen.",
            "Control Play/Pause, Stop, Seek, Volume, and Speed live from the Now Casting card.",
            "To receive streams on this device from Grayjay, PC FCast Sender, or another RC phone, toggle This Device as Receiver ON.",
        ),
        specNote = "Spec: FCast Protocol v3 (TCP 46899, mDNS _fcast._tcp., HTTP Range server :46898) • https://docs.fcast.org",
    ),
    GuideTopic(
        id = "browser",
        title = "Browser (TV & PC)",
        badge = "Web",
        icon = Icons.Rounded.Language,
        summary = "Control browser navigation, pointer movement, keyboard input, and web games using W3C standards.",
        steps = listOf(
            "For zero-install live packet view: Connect → turn ON Browser Companion & Receiver Server.",
            "Open the displayed http://<phone-ip>:8765 URL in any browser on the same Wi-Fi/Hotspot.",
            "For controlling real browser tabs, URL bar, mouse, and web games: pair via Bluetooth HID (Enable HID).",
            "Select the Web profile in the top bar for quick Ctrl+Tab, Ctrl+R, Alt+Left, Ctrl+L, and F11 controls.",
        ),
        specNote = "Spec: W3C Gamepad API, Pointer Lock 2.0, UI Events KeyboardEvent, RFC 6455 WebSocket.",
    ),
    GuideTopic(
        id = "linux",
        title = "Linux Desktop",
        badge = "Linux",
        icon = Icons.Rounded.Computer,
        summary = "Works out of the box with BlueZ Bluetooth HID (no extra daemon needed) or UDP rc.v1 listener.",
        steps = listOf(
            "Pair your phone and Linux PC in system Bluetooth settings (or run bluetoothctl).",
            "Open Connect → tap Enable HID, then select your PC from the paired devices list.",
            "Choose Linux profile in the top bar so the OS modifier key labels as Super.",
            "Optional LAN/Hotspot/P2P: run a small UDP 8766 rc.v1 listener script (see README) and tap WS / UDP.",
        ),
        specNote = "Spec: Bluetooth HIDP 1.1.1 SUBCLASS1_COMBO (Reports 0x01–0x04) & USB HUT 1.6.",
    ),
    GuideTopic(
        id = "windows",
        title = "Windows Desktop",
        badge = "Win",
        icon = Icons.Rounded.Computer,
        summary = "Plug-and-play Bluetooth HID keyboard, mouse, media remote, and W3C-aligned gamepad.",
        steps = listOf(
            "Open Windows Settings → Bluetooth & devices → Add device and pair your phone.",
            "In RC: Connect → Enable HID (tap Discoverable if Windows asks to re-detect).",
            "Tap your Windows PC in the paired list to connect all 4 HID profiles at once.",
            "Select Win profile so modifiers show as Win / Alt / Ctrl.",
        ),
        specNote = "Spec: Bluetooth HIDP 1.1.1 + USB HID 1.11 / HUT 1.6.",
    ),
    GuideTopic(
        id = "macos",
        title = "macOS Desktop",
        badge = "macOS",
        icon = Icons.Rounded.Computer,
        summary = "Native macOS Bluetooth HID support with Cmd/Option modifier mapping.",
        steps = listOf(
            "Pair your phone in macOS System Settings → Bluetooth.",
            "Open RC → Connect → Enable HID and tap your Mac.",
            "Switch target profile to macOS so Copy/Paste/Undo automatically use Cmd instead of Ctrl.",
            "Use Trackpad for pointer + scroll, or Gamepad for macOS/browser games.",
        ),
        specNote = "Spec: Bluetooth HIDP 1.1.1 + USB HID Usage Tables 1.6.",
    ),
    GuideTopic(
        id = "android",
        title = "Android → Android (No iOS)",
        badge = "Droid",
        icon = Icons.Rounded.PhoneAndroid,
        summary = "Control another Android phone or tablet over Bluetooth HID, Wi-Fi Direct, or Wi-Fi Aware.",
        steps = listOf(
            "Zero-install option: Pair both phones via Bluetooth → on Controller phone tap Enable HID → tap Target phone.",
            "Router-free Wi-Fi Direct: Open Connect on both → Discover Wi-Fi Direct Peers → connect to link directly.",
            "Low-power Wi-Fi Aware (NAN): Target taps Publish, Controller taps Subscribe on service rc_input_v1.",
            "Turn ON Browser Companion & Receiver Server on the target phone to inspect live incoming rc.v1 events.",
        ),
        specNote = "Spec: Bluetooth HIDP 1.1.1, Wi-Fi P2P (Direct), Wi-Fi Aware NAN 4.0.",
    ),
    GuideTopic(
        id = "direct",
        title = "Wi-Fi Direct (P2P)",
        badge = "P2P",
        icon = Icons.Rounded.WifiTethering,
        summary = "Direct high-speed link between two devices with no router or internet required.",
        steps = listOf(
            "Enable Wi-Fi on both devices (no router connection needed).",
            "Grant Nearby Wi-Fi Devices permission when prompted (Android 13+).",
            "Tap Discover Wi-Fi Direct Peers and select your target device.",
            "Once paired, RC resolves the Group Owner IP automatically and opens the control socket.",
        ),
        specNote = "Spec: Wi-Fi Alliance Wi-Fi Direct (Android WifiP2pManager).",
    ),
    GuideTopic(
        id = "aware",
        title = "Wi-Fi Aware (NAN)",
        badge = "NAN",
        icon = Icons.Rounded.Radar,
        summary = "Ultra-low-power proximity discovery and Layer-2 messaging without an access point.",
        steps = listOf(
            "Requires hardware Wi-Fi Aware support (FEATURE_WIFI_AWARE, API 26+).",
            "On the receiving Android device: tap Publish (service rc_input_v1).",
            "On the controlling Android device: tap Subscribe.",
            "When peers appear in the NAN cluster, tap to select and send direct L2 messages.",
        ),
        specNote = "Spec: Wi-Fi Alliance Neighbor Awareness Networking (NAN 4.0 / WifiAwareManager).",
    ),
    GuideTopic(
        id = "hotspot",
        title = "Hotspot (No Router)",
        badge = "LAN",
        icon = Icons.Rounded.Wifi,
        summary = "Use your phone's hotspot as a private local network anywhere — no mobile data needed.",
        steps = listOf(
            "Turn ON Mobile Hotspot on your phone (data can stay OFF).",
            "Connect your TV, laptop, browser device, or second Android phone to that hotspot.",
            "Check the updated local IPv4 address shown in RC → Connect (typically 192.168.43.x).",
            "Connect using ATV v2, Browser Companion URL, or WS / UDP.",
        ),
        specNote = "Spec: Standard IPv4 LAN + RFC 6455 WebSocket (:8765) + UDP rc.v1 (:8766).",
    ),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WelcomeScreen(
    currentPalette: AccentPalette,
    onSelectPalette: (AccentPalette) -> Unit,
    onGetStarted: () -> Unit,
    onOpenGuide: () -> Unit,
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.surfaceContainerLow,
                    )
                )
            )
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        val wide = maxWidth >= 640.dp

        if (wide) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 28.dp, vertical = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(28.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    WelcomeHeroText(currentPalette, onSelectPalette)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = onGetStarted,
                            modifier = Modifier.weight(1f).height(52.dp).testTag("welcome_start_button"),
                        ) {
                            Text("Start Using RC")
                            Spacer(Modifier.width(6.dp))
                            Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.size(18.dp))
                        }
                        OutlinedButton(
                            onClick = onOpenGuide,
                            modifier = Modifier.height(52.dp).testTag("welcome_guide_button"),
                        ) {
                            Text("Guide")
                        }
                    }
                }
                Column(
                    modifier = Modifier.weight(1.1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    WelcomeConnectionMatrix()
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                WelcomeHeroText(currentPalette, onSelectPalette)
                WelcomeConnectionMatrix()
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onGetStarted,
                        modifier = Modifier.fillMaxWidth().height(54.dp).testTag("welcome_start_button"),
                    ) {
                        Text("Start Using RC", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.size(18.dp))
                    }
                    OutlinedButton(
                        onClick = onOpenGuide,
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("welcome_guide_button"),
                    ) {
                        Text("Open Full Connection Guide")
                    }
                }
            }
        }
    }
}

@Composable
private fun WelcomeHeroText(
    currentPalette: AccentPalette,
    onSelectPalette: (AccentPalette) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "One clean, spec-first controller for everything you own.",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = "Zero ads. Zero tracking. Strictly open specs (HIDP 1.1.1, USB HUT 1.6, ATV Remote v2, W3C Gamepad / Pointer Lock / KeyboardEvent, Wi-Fi Direct, Wi-Fi Aware).",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(top = 4.dp),
        ) {
            AccentPalette.entries.forEach { palette ->
                val selected = palette == currentPalette
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(palette.swatchHex)
                        .border(
                            width = if (selected) 3.dp else 1.dp,
                            color = if (selected) MaterialTheme.colorScheme.onBackground else Color.Transparent,
                            shape = CircleShape,
                        )
                        .clickable { onSelectPalette(palette) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (selected) {
                        Icon(
                            Icons.Rounded.Check,
                            contentDescription = palette.label,
                            tint = if (palette == AccentPalette.YELLOW) Color.Black else Color(0xFF0A0F12),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WelcomeConnectionMatrix() {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "Connect using any of 4 radios",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SpecPill(Icons.Rounded.Bluetooth, "Bluetooth HID")
                SpecPill(Icons.Rounded.Wifi, "Wi-Fi / Hotspot")
                SpecPill(Icons.Rounded.WifiTethering, "Wi-Fi Direct")
                SpecPill(Icons.Rounded.Radar, "Wi-Fi Aware")
            }
        }
    }

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "Control any supported device (No iOS)",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SpecPill(Icons.Rounded.Tv, "Android TV / Google TV")
                SpecPill(Icons.Rounded.Language, "Browser")
                SpecPill(Icons.Rounded.Computer, "Linux")
                SpecPill(Icons.Rounded.Computer, "Windows")
                SpecPill(Icons.Rounded.Computer, "macOS")
                SpecPill(Icons.Rounded.PhoneAndroid, "Android → Android")
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                Icons.Rounded.SportsEsports,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Text(
                text = "Tip: Open Gamepad → Fullscreen Black to drag, resize, and lock every button & stick exactly where your thumbs rest. Saved automatically!",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}

@Composable
private fun SpecPill(icon: ImageVector, text: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary)
            Text(text, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectionGuideSheet(
    onDismiss: () -> Unit,
) {
    var selectedTopicId by remember { mutableStateOf("tv") }
    val topic = GUIDE_TOPICS.firstOrNull { it.id == selectedTopicId } ?: GUIDE_TOPICS.first()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 680.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("Connection Guide", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "How to connect every radio to every platform",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, "Close guide")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GUIDE_TOPICS.forEach { item ->
                    FilterChip(
                        selected = item.id == selectedTopicId,
                        onClick = { selectedTopicId = item.id },
                        label = { Text(item.badge) },
                        leadingIcon = { Icon(item.icon, null, Modifier.size(16.dp)) },
                    )
                }
            }

            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(topic.title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                    Text(topic.summary, style = MaterialTheme.typography.bodyMedium)
                    topic.steps.forEachIndexed { idx, step ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.size(24.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = "${idx + 1}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                }
                            }
                            Text(step, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = topic.specNote,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }
            }
        }
    }
}
