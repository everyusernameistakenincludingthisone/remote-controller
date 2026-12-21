package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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

private data class CompatRow(
    val topicId: String,
    val icon: ImageVector,
    val target: String,
    val mediums: List<String>,
    val bestPick: String,
)

private data class UiMapRow(
    val icon: ImageVector,
    val name: String,
    val role: String,
)

private data class GuideTopic(
    val id: String,
    val title: String,
    val badge: String,
    val icon: ImageVector,
    val bestMedium: String,
    val steps: List<String>,
    val tip: String,
    val specNote: String,
)

private val COMPAT_MATRIX = listOf(
    CompatRow(
        topicId = "tv",
        icon = Icons.Rounded.Tv,
        target = "Android TV / Google TV",
        mediums = listOf("ATV v2", "BT HID", "Hotspot"),
        bestPick = "ATV v2 (Wi-Fi)",
    ),
    CompatRow(
        topicId = "browser",
        icon = Icons.Rounded.Language,
        target = "Browser (Android / PC / TV)",
        mediums = listOf("BT HID", "Wi-Fi WS", "Hotspot"),
        bestPick = "BT HID (real tabs)",
    ),
    CompatRow(
        topicId = "android",
        icon = Icons.Rounded.PhoneAndroid,
        target = "Android → Android",
        mediums = listOf("BT HID", "P2P", "Aware", "LAN"),
        bestPick = "BT HID",
    ),
    CompatRow(
        topicId = "windows",
        icon = Icons.Rounded.Computer,
        target = "Windows PC",
        mediums = listOf("BT HID", "LAN", "P2P"),
        bestPick = "BT HID",
    ),
    CompatRow(
        topicId = "linux",
        icon = Icons.Rounded.Computer,
        target = "Linux PC",
        mediums = listOf("BT HID", "LAN", "P2P"),
        bestPick = "BT HID",
    ),
    CompatRow(
        topicId = "macos",
        icon = Icons.Rounded.Computer,
        target = "Mac",
        mediums = listOf("BT HID", "LAN", "P2P"),
        bestPick = "BT HID",
    ),
    CompatRow(
        topicId = "fcast",
        icon = Icons.Rounded.Cast,
        target = "FCast v4 Cast / Mirror",
        mediums = listOf("Wi-Fi", "Hotspot", "USB IP", "TLS 1.3"),
        bestPick = "FCast v4 only",
    ),
    CompatRow(
        topicId = "drone",
        icon = Icons.Rounded.Flight,
        target = "Drones (MAVLink v2)",
        mediums = listOf("Wi-Fi UDP 14550", "USB-C Serial"),
        bestPick = "USB-C or UDP",
    ),
    CompatRow(
        topicId = "usb",
        icon = Icons.Rounded.Usb,
        target = "USB Type-C Bridge",
        mediums = listOf("CDC-ACM Serial", "USB Tether IP"),
        bestPick = "Wired low-latency",
    ),
)

private val UI_MAP_TABS = listOf(
    UiMapRow(Icons.Rounded.SettingsRemote, "Remote", "D-Pad / Swipe, VOL, CH, media, 0–9, browser & Fullscreen"),
    UiMapRow(Icons.Rounded.SportsEsports, "Gamepad", "Standard, Retro, Arrows, Drone + Fullscreen (swipe down top edge for edit bar)"),
    UiMapRow(Icons.Rounded.Keyboard, "Input", "Trackpad, zero-scroll Keyboard, text send & Fullscreen"),
    UiMapRow(Icons.Rounded.Cast, "Cast", "FCast v4 (TLS 1.3) sender, screen mirror & receiver"),
    UiMapRow(Icons.Rounded.Wifi, "Connect", "Bluetooth HID, Wi-Fi/TV v2, Direct, Aware, USB-C & logs"),
)

private val UI_MAP_TOP = listOf(
    UiMapRow(Icons.Rounded.Devices, "Profile chip", "Switches OS shortcut labels (Super / Win / Cmd)"),
    UiMapRow(Icons.Rounded.Wifi, "Status chip", "Shows live link badge; tap to jump to Connect"),
    UiMapRow(Icons.AutoMirrored.Rounded.HelpOutline, "Guide", "This matrix, UI map & step-by-step setup"),
    UiMapRow(Icons.Rounded.Settings, "Settings", "Tuning, backup QR/file, share APK & specs"),
    UiMapRow(Icons.Rounded.Palette, "Color", "Pure black AMOLED + 6 neon accents"),
)

private val GUIDE_TOPICS = listOf(
    GuideTopic(
        id = "tv",
        title = "Android TV / Google TV",
        badge = "TV",
        icon = Icons.Rounded.Tv,
        bestMedium = "Wi-Fi ATV v2 (best for TV) • BT HID (for mouse/gamepad/browser)",
        steps = listOf(
            "Connect your phone and TV to the same Wi-Fi (or connect the TV to your phone hotspot).",
            "Open Connect → tap Scan LAN, or type the TV's IP address and tap Pair TV v2.",
            "Enter the 6-character PIN displayed on the TV screen.",
            "Open Remote and use D-Pad or Swipe, VOL/CH rockers, media bar, 0–9 numpad, and color keys.",
            "Need cursor, typing, or gamepad inside TV apps? Pair the TV in system Bluetooth settings and tap Enable HID in Connect.",
        ),
        tip = "Use Remote → top-right toggle to switch between D-Pad and Swipe Touchpad.",
        specNote = "ATV Remote v2 (TLS 6466/6467, Protobuf) • Bluetooth HIDP 1.1.1",
    ),
    GuideTopic(
        id = "browser",
        title = "Browser (Android / PC / TV)",
        badge = "Web",
        icon = Icons.Rounded.Language,
        bestMedium = "BT HID (controls real Chrome/Firefox/Brave) • Wi-Fi WS (Companion page)",
        steps = listOf(
            "Control a real browser (including Android Chrome, Firefox, or Brave from another Android): pair both devices in system Bluetooth settings.",
            "On this controller phone, open Connect → tap Enable HID → tap the paired phone, PC, or TV.",
            "Open the browser on the target device. Use Remote's bottom shortcut row: Tab+ (Ctrl+Tab), Rld (Ctrl+R), Nav (Alt+Left), URL (Ctrl+L), F11 (fullscreen).",
            "Use Input → Trackpad to move/click/scroll web pages, and Input → Keyboard or Text Send to type URLs and search queries.",
            "For zero-pairing packet view & web dashboard instead: Connect → turn ON Companion Server and open http://<phone-ip>:8765 (or scan its QR).",
        ),
        tip = "On Android → Android, Bluetooth HID works natively with Chrome, Firefox, Brave, and Edge — no app needed on the second phone.",
        specNote = "Bluetooth HIDP 1.1.1 • W3C Gamepad, Pointer Lock 2.0, KeyboardEvent, WS :8765",
    ),
    GuideTopic(
        id = "android",
        title = "Android → Android",
        badge = "Droid",
        icon = Icons.Rounded.PhoneAndroid,
        bestMedium = "BT HID (zero-install apps & browser) • P2P / Aware / LAN (rc.v1)",
        steps = listOf(
            "BT HID (works with any app & browser): pair both phones in Android Bluetooth settings, then Connect → Enable HID → tap the target phone.",
            "Wi-Fi Direct (no router): open Connect on both phones → Discover Wi-Fi Direct Peers → tap the peer to link directly.",
            "Wi-Fi Aware (low-power proximity): on Target phone tap Publish; on Controller phone tap Subscribe (service rc_input_v1).",
            "To inspect incoming rc.v1 packets on the target phone, turn ON Companion Server under Connect → Receiver Console.",
            "Pick the Droid profile chip in the top bar for Android-friendly labels. All browser keys (Tab+, Rld, Nav, URL, F11) stay available.",
        ),
        tip = "Bluetooth HID controls media, scrolling, typing, browsers, and games on the second Android with nothing installed on it.",
        specNote = "Bluetooth HIDP 1.1.1 • Wi-Fi Direct P2P • Wi-Fi Aware NAN 4.0",
    ),
    GuideTopic(
        id = "windows",
        title = "Windows PC",
        badge = "Win",
        icon = Icons.Rounded.Computer,
        bestMedium = "BT HID (plug & play) • LAN / P2P (rc.v1 UDP 8766)",
        steps = listOf(
            "On Windows: Settings → Bluetooth & devices → Add device → pair your phone.",
            "In RC: open Connect → tap Enable HID (tap Discoverable if Windows asks to re-detect).",
            "Tap your Windows PC in the paired list to connect.",
            "If Windows drops a phone-initiated connection, click Connect next to your phone inside Windows Bluetooth & devices.",
            "Pick the Win profile chip so modifier keys display as Win / Alt / Ctrl.",
        ),
        tip = "Windows often prefers host-initiated reconnects — clicking Connect once on the PC stabilizes the link.",
        specNote = "Bluetooth HIDP 1.1.1 • USB HID 1.11 / HUT 1.6",
    ),
    GuideTopic(
        id = "linux",
        title = "Linux PC",
        badge = "Linux",
        icon = Icons.Rounded.Computer,
        bestMedium = "BT HID (BlueZ native) • LAN / P2P (rc.v1 UDP 8766)",
        steps = listOf(
            "Pair your phone with your PC using system Bluetooth settings or bluetoothctl.",
            "In RC: open Connect → tap Enable HID → tap your PC in the paired list.",
            "Pick the Linux profile chip so the OS modifier displays as Super.",
            "Optional over Wi-Fi/Hotspot: connect via WS / UDP on port 8765 / 8766 to send rc.v1 packets.",
        ),
        tip = "Zero extra daemons needed over Bluetooth HID with BlueZ.",
        specNote = "Bluetooth HIDP 1.1.1 • USB HUT 1.6 • rc.v1",
    ),
    GuideTopic(
        id = "macos",
        title = "Mac",
        badge = "macOS",
        icon = Icons.Rounded.Computer,
        bestMedium = "BT HID (native) • LAN / P2P (rc.v1)",
        steps = listOf(
            "Open macOS System Settings → Bluetooth and pair your phone.",
            "In RC: open Connect → tap Enable HID → tap your Mac.",
            "Pick the macOS profile chip so Copy, Paste, Undo, and Find automatically send Cmd instead of Ctrl.",
            "Use Input → Trackpad for pointer + scroll, or Gamepad for controller-enabled Mac & web games.",
        ),
        tip = "Alt switches label to Option automatically under the macOS profile.",
        specNote = "Bluetooth HIDP 1.1.1 • USB HUT 1.6",
    ),
    GuideTopic(
        id = "fcast",
        title = "FCast Cast & Mirror",
        badge = "Cast",
        icon = Icons.Rounded.Cast,
        bestMedium = "Same Wi-Fi or phone hotspot (TCP 46899 / TLS 1.3)",
        steps = listOf(
            "Put sender and receiver on the same Wi-Fi network (or phone hotspot).",
            "Open the Cast tab — RC auto-discovers receivers, or tap QR to scan, or enter the IP address and tap Connect.",
            "Send a local Video, Audio, or Photo, paste an HLS/DASH/MP4/MP3 URL, or tap Mirror This Screen.",
            "Use Play/Pause, Stop, Seek, Volume, and Speed on the Now Casting card.",
            "To receive streams on this phone, switch This Device as Receiver ON (scan its QR from another RC phone to pair over TLS 1.3).",
        ),
        tip = "Screen mirroring also provides a Browser Mirror URL & QR for any phone, PC, or tablet browser.",
        specNote = "FCast v4 ONLY (TLS 1.3 + FlatBuffers) • TCP 46899 • HTTP Range :46898",
    ),
    GuideTopic(
        id = "drone",
        title = "Drones (MAVLink v2)",
        badge = "Drone",
        icon = Icons.Rounded.Flight,
        bestMedium = "Wi-Fi / Hotspot UDP 14550 or USB Type-C Serial",
        steps = listOf(
            "Connect to your drone's Wi-Fi AP (commonly 192.168.4.1) OR attach a USB-C telemetry radio / flight controller under Connect → USB Type-C.",
            "Open Gamepad → select the Drone mode chip.",
            "Verify the IP and Port (default 14550) and tap Link (not needed for USB-C serial once attached).",
            "Use Mode 2 sticks: Left stick holds Throttle vertically and centers Yaw; Right stick controls Pitch & Roll.",
            "Use ARM/DISARM, Takeoff, Land, and RTL buttons along the top flight bar. Tap Fullscreen for pure black landscape flying.",
        ),
        tip = "Only fly in open areas and keep DISARM ready. Settings → Export saves your Drone IP/Port and custom fullscreen positions.",
        specNote = "MAVLink v2 (0xFD, CRC-16/MCRF4XX) • UDP 14550 / USB CDC-ACM",
    ),
    GuideTopic(
        id = "usb",
        title = "USB Type-C (AOA HID / Serial / Tether)",
        badge = "USB-C",
        icon = Icons.Rounded.Usb,
        bestMedium = "Wired cable — lowest latency, zero Wi-Fi",
        steps = listOf(
            "Android → Android / TV (AOA 2.0 HID): Plug a USB-C cable between devices, choose AOA 2.0 HID mode in Connect → USB Type-C, tap the device, and approve USB permission. RC sends Gamepad, Mouse, Keyboard & Remote directly — no app needed on target.",
            "PC / Linux / macOS / Console Gamepad limitation: Unrooted Android blocks native USB HID Gadget mode (/dev/hidg*), so a phone cannot plug straight into a PC/console as a native USB gamepad. Use Bluetooth HID for native PC/console gamepad.",
            "PC / Mac / Linux over USB cable (IP): Tap USB Tether → enable USB Tethering in Android settings → tap Start next to the detected Tether IP to run Companion Server / WS / UDP / FCast v4 directly over USB.",
            "MCU HID Dongle / Drones / Serial: Choose HID Serial (for ESP32-S3/Pico/Arduino HID bridges), rc.v1 JSON (for PC/Pi serial receivers), or MAVLink v2 (for PX4/ArduPilot flight controllers), pick baud rate, and tap the USB device.",
        ),
        tip = "Use Bluetooth HID for native wireless PC/console gamepad, and AOA 2.0 HID or USB Tethering for wired zero-Wi-Fi control.",
        specNote = "AOA 2.0 HID (req 51–57) • CDC-ACM (HID/rc.v1/MAVLink) • USB Tethering IPv4",
    ),
    GuideTopic(
        id = "direct",
        title = "Wi-Fi Direct (P2P)",
        badge = "P2P",
        icon = Icons.Rounded.WifiTethering,
        bestMedium = "Router-free peer-to-peer Wi-Fi",
        steps = listOf(
            "Turn ON Wi-Fi on both devices (no router or internet needed).",
            "Grant Nearby Wi-Fi Devices permission when asked.",
            "Connect → tap Discover Wi-Fi Direct Peers → select the target device.",
            "Once linked, RC resolves the Group Owner IP automatically.",
        ),
        tip = "Ideal when there is no router and Bluetooth range or bandwidth is too tight.",
        specNote = "Wi-Fi Alliance Direct (WifiP2pManager)",
    ),
    GuideTopic(
        id = "aware",
        title = "Wi-Fi Aware (NAN)",
        badge = "NAN",
        icon = Icons.Rounded.Radar,
        bestMedium = "Ultra-low-power proximity link (no router)",
        steps = listOf(
            "Requires hardware Wi-Fi Aware support on both Android devices.",
            "On the receiver phone: Connect → tap Publish.",
            "On the controller phone: Connect → tap Subscribe.",
            "Tap the discovered peer to exchange direct Layer-2 control packets.",
        ),
        tip = "Great for quick close-range Android-to-Android discovery without joining Wi-Fi.",
        specNote = "Wi-Fi Aware NAN 4.0 (rc_input_v1)",
    ),
    GuideTopic(
        id = "hotspot",
        title = "Hotspot (No Router)",
        badge = "Hotspot",
        icon = Icons.Rounded.Wifi,
        bestMedium = "Phone's private Wi-Fi network (data can stay OFF)",
        steps = listOf(
            "Enable Mobile Hotspot on your phone (mobile data is not required).",
            "Join your TV, PC, browser device, or second Android to that hotspot.",
            "Open Connect to see the updated local IP address (typically 192.168.43.x).",
            "Use ATV v2, FCast, Companion Server, or WS / UDP as normal.",
        ),
        tip = "The fastest way to cast or use ATV v2 when no home Wi-Fi exists.",
        specNote = "IPv4 LAN • WS :8765 • UDP :8766 • FCast :46899",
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
                    .padding(horizontal = 24.dp, vertical = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(0.95f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    WelcomeHero(currentPalette, onSelectPalette)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = onGetStarted,
                            modifier = Modifier.weight(1f).height(52.dp).testTag("welcome_start_button"),
                        ) {
                            Text("Start")
                            Spacer(Modifier.width(6.dp))
                            Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.size(18.dp))
                        }
                        OutlinedButton(
                            onClick = onOpenGuide,
                            modifier = Modifier.height(52.dp).testTag("welcome_guide_button"),
                        ) {
                            Text("Full Guide")
                        }
                    }
                }
                Column(
                    modifier = Modifier.weight(1.15f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CompatibilityMatrixCard(onSelectTopic = { onOpenGuide() })
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                WelcomeHero(currentPalette, onSelectPalette)
                CompatibilityMatrixCard(onSelectTopic = { onOpenGuide() })
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onGetStarted,
                        modifier = Modifier.fillMaxWidth().height(52.dp).testTag("welcome_start_button"),
                    ) {
                        Text("Start Using RC", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.size(18.dp))
                    }
                    OutlinedButton(
                        onClick = onOpenGuide,
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("welcome_guide_button"),
                    ) {
                        Text("Step-by-Step Guide & App Map")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WelcomeHero(
    currentPalette: AccentPalette,
    onSelectPalette: (AccentPalette) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "RC — One controller, zero ads.",
            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = "Pure black AMOLED. Pick your accent color below.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(top = 2.dp),
        ) {
            AccentPalette.entries.forEach { palette ->
                val selected = palette == currentPalette
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(palette.swatchHex)
                        .border(
                            width = if (selected) 3.dp else 1.dp,
                            color = if (selected) Color.White else palette.swatchHex.copy(alpha = 0.5f),
                            shape = CircleShape,
                        )
                        .clickable { onSelectPalette(palette) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (selected) {
                        Icon(
                            Icons.Rounded.Check,
                            contentDescription = palette.label,
                            tint = Color.Black,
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
private fun CompatibilityMatrixCard(
    onSelectTopic: (String) -> Unit,
) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "What Connects to What",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = "Tap a row",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            COMPAT_MATRIX.forEachIndexed { idx, row ->
                Surface(
                    onClick = { onSelectTopic(row.topicId) },
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    imageVector = row.icon,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = row.target,
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            Text(
                                text = row.bestPick,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            row.mediums.forEach { med ->
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                                ) {
                                    Text(
                                        text = med,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                if (idx == COMPAT_MATRIX.lastIndex) {
                    Text(
                        text = "No iOS target support.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun WhereEverythingIsCard() {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Where Everything Is",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = "Bottom Tabs",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            UI_MAP_TABS.forEach { item ->
                MapRowItem(item)
            }
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                modifier = Modifier.padding(vertical = 2.dp),
            )
            Text(
                text = "Top Bar",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            UI_MAP_TOP.forEach { item ->
                MapRowItem(item)
            }
        }
    }
}

@Composable
private fun MapRowItem(item: UiMapRow) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.size(30.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = item.icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = item.role,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
                .widthIn(max = 720.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Sheet Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("Guide & App Map", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "1. Compatibility  •  2. App Map  •  3. Setup Steps",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, "Close guide")
                }
            }

            // 1. Compatibility Matrix FIRST
            CompatibilityMatrixCard(onSelectTopic = { selectedTopicId = it })

            // 2. Step-by-step selector & detail card
            Text(
                text = "Step-by-Step Setup",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 2.dp),
            )

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(topic.icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                        Text(topic.title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = topic.bestMedium,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                    topic.steps.forEachIndexed { idx, step ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.size(22.dp),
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
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = topic.tip,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = topic.specNote,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }

            // 3. Where Everything Is UI Map
            WhereEverythingIsCard()
        }
    }
}
