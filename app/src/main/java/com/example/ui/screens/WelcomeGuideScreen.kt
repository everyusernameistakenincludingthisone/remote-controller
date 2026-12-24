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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.theme.AccentPalette

private data class BridgeSteps(
    val bridgeName: String,
    val icon: ImageVector,
    val recommended: Boolean = false,
    val steps: List<String>,
    val note: String? = null,
)

private data class DeviceGuide(
    val id: String,
    val shortName: String,
    val title: String,
    val icon: ImageVector,
    val summary: String,
    val bridges: List<BridgeSteps>,
)

private data class BridgeSummary(
    val name: String,
    val icon: ImageVector,
    val worksWith: String,
    val detail: String,
)

private data class UiMapRow(
    val icon: ImageVector,
    val name: String,
    val role: String,
)

private val DEVICE_GUIDES = listOf(
    DeviceGuide(
        id = "windows",
        shortName = "Windows",
        title = "Windows PC",
        icon = Icons.Rounded.Computer,
        summary = "Best with Bluetooth HID for real keyboard, mouse, and gamepad. Use Wi-Fi or USB tether for browser tools and FCast v4 casting.",
        bridges = listOf(
            BridgeSteps(
                bridgeName = "Bluetooth HID",
                icon = Icons.Rounded.Bluetooth,
                recommended = true,
                steps = listOf(
                    "On Windows: Settings → Bluetooth & devices → Add device and pair your phone.",
                    "In RC: open Connect → tap Enable.",
                    "Tap the entry labeled PC • Recommended in the paired list.",
                    "Pick the Win chip at the top of RC so shortcut labels match Windows.",
                ),
                note = "Seeing two entries with the same PC name (laptop + audio)? That is Windows exposing Audio / Phone Link alongside the PC. Remove the duplicate entries in Android Bluetooth settings, pause Phone Link briefly, re-pair once, and pick the PC entry. If a phone-initiated connect drops, click Connect next to your phone on Windows.",
            ),
            BridgeSteps(
                bridgeName = "Wi-Fi / Hotspot",
                icon = Icons.Rounded.Wifi,
                steps = listOf(
                    "Put both devices on the same Wi-Fi, or turn on your phone's hotspot.",
                    "In RC: Connect → turn on Browser Companion & Receiver Server.",
                    "On Windows, open http://<phone-ip>:8765 in any browser (or scan the QR).",
                ),
                note = "Good for inspecting live packets or using the web companion without Bluetooth.",
            ),
            BridgeSteps(
                bridgeName = "USB-C Tether",
                icon = Icons.Rounded.Usb,
                steps = listOf(
                    "Plug your phone into the PC with a USB-C data cable.",
                    "In RC: Connect → USB Type-C → pick USB Tether and enable USB Tethering in Android settings.",
                    "Tap Start next to the detected Tether IP to run Companion Server / FCast over the cable.",
                ),
                note = "Unrooted Android blocks native USB HID Gadget mode, so a phone cannot plug straight into a PC as a wired USB gamepad. Use Bluetooth HID for gamepad input.",
            ),
            BridgeSteps(
                bridgeName = "FCast v4 Cast",
                icon = Icons.Rounded.Cast,
                steps = listOf(
                    "Install and open FCast Receiver (v4 desktop receiver) on Windows.",
                    "Connect both devices to the same Wi-Fi or your phone's hotspot.",
                    "In RC: Cast → pick the discovered receiver, scan its QR, or type its IP and Port (default 46899).",
                    "Send a video, audio, photo, URL, or start Mirror This Screen.",
                ),
                note = "If Windows shows a different port number on screen, type it into the Port box next to Receiver IP.",
            ),
            BridgeSteps(
                bridgeName = "Remote Desktop (RFC 6143 / VNC)",
                icon = Icons.Rounded.DesktopWindows,
                steps = listOf(
                    "Install TightVNC, TigerVNC, or RealVNC Server on Windows (default port 5900).",
                    "In RC: Connect → Remote Desktop → enter your PC IP (or Tailscale/WireGuard/VPN address for Internet access), port 5900, and password.",
                    "Use Input, Remote, or Keyboard to move the cursor, click, scroll, and type from anywhere.",
                ),
                note = "Over the Internet, always tunnel port 5900 through a VPN (WireGuard/Tailscale) or SSH instead of exposing it publicly.",
            ),
            BridgeSteps(
                bridgeName = "Internet Controller (OSC 1.0 UDP)",
                icon = Icons.Rounded.Public,
                steps = listOf(
                    "Run any OSC 1.0 receiver on Windows (default UDP port 9000).",
                    "In RC: Connect → Internet Controller → enter IP/domain and port, then tap Start Sending.",
                    "Streams /rc/remote, /rc/key, /rc/mouse/*, /rc/gamepad, /rc/text, and /rc/drone.",
                ),
            ),
        ),
    ),
    DeviceGuide(
        id = "tv",
        shortName = "Android TV",
        title = "Android TV / Google TV",
        icon = Icons.Rounded.Tv,
        summary = "Use Wi-Fi ATV v2 for the fastest TV remote experience. Add Bluetooth HID if you also want a cursor, keyboard, or gamepad.",
        bridges = listOf(
            BridgeSteps(
                bridgeName = "Wi-Fi / Hotspot (ATV v2)",
                icon = Icons.Rounded.Wifi,
                recommended = true,
                steps = listOf(
                    "Connect your phone and TV to the same Wi-Fi (or connect the TV to your phone hotspot).",
                    "In RC: Connect → tap Scan Network, or enter the TV's IP and tap Pair TV.",
                    "Type the 6-character PIN shown on the TV.",
                    "Use the Remote tab for D-Pad, swipe touchpad, volume, channel, media, and numpad.",
                ),
            ),
            BridgeSteps(
                bridgeName = "Bluetooth HID",
                icon = Icons.Rounded.Bluetooth,
                steps = listOf(
                    "Pair your phone with the TV in system Bluetooth settings.",
                    "In RC: Connect → Enable → tap your TV.",
                    "Use Input for typing and mouse cursor, or Gamepad for TV games.",
                ),
            ),
            BridgeSteps(
                bridgeName = "USB-C (AOA 2.0 HID)",
                icon = Icons.Rounded.Usb,
                steps = listOf(
                    "Connect a USB-C data cable to an Android TV that supports USB host.",
                    "In RC: Connect → USB Type-C → pick Wired Phone / TV (AOA 2.0 HID).",
                    "Approve the USB prompt to send remote, mouse, keyboard, and gamepad input directly.",
                ),
            ),
        ),
    ),
    DeviceGuide(
        id = "samsung_tizen",
        shortName = "Samsung",
        title = "Samsung Tizen Smart TV",
        icon = Icons.Rounded.Tv,
        summary = "Direct Wi-Fi remote control for Samsung Tizen TVs (2016+ models on port 8002, older models on 8001). Approve once on the TV screen.",
        bridges = listOf(
            BridgeSteps(
                bridgeName = "Wi-Fi / Hotspot (Samsung Remote API)",
                icon = Icons.Rounded.Wifi,
                recommended = true,
                steps = listOf(
                    "Connect your phone and Samsung TV to the same Wi-Fi network.",
                    "In RC: open Connect → Samsung Tizen TV → enter your TV's IP address.",
                    "Tap Connect Samsung TV (uses encrypted WSS port 8002).",
                    "Press Allow on the TV popup the first time. RC saves the pairing token privately on this device.",
                ),
                note = "If the TV does not prompt, open TV Settings → General → External Device Manager → Device Connect Manager → Device List and set Access Notification to First Time Only.",
            ),
            BridgeSteps(
                bridgeName = "Bluetooth HID",
                icon = Icons.Rounded.Bluetooth,
                steps = listOf(
                    "Pair your phone in Samsung TV Bluetooth settings if you also want a keyboard or mouse cursor.",
                    "In RC: Connect → Bluetooth → Enable → select your TV.",
                ),
            ),
        ),
    ),
    DeviceGuide(
        id = "lg_webos",
        shortName = "LG TV",
        title = "LG webOS Smart TV",
        icon = Icons.Rounded.Tv,
        summary = "Direct Wi-Fi control for LG webOS TVs using SSAP (port 3001 encrypted, automatic fallback to port 3000 on older firmware) with pointer and button support.",
        bridges = listOf(
            BridgeSteps(
                bridgeName = "Wi-Fi / Hotspot (LG webOS SSAP)",
                icon = Icons.Rounded.Wifi,
                recommended = true,
                steps = listOf(
                    "Put your phone and LG TV on the same Wi-Fi network.",
                    "On the TV, make sure LG Connect Apps is turned on in Network settings.",
                    "In RC: open Connect → LG webOS TV → enter the TV's IP address and tap Connect LG TV.",
                    "Accept the pairing prompt on the TV screen. RC saves the client key locally for future reconnects.",
                ),
                note = "RC validates the TV's pointer socket address so touch and cursor commands only ever go to your connected LG TV.",
            ),
        ),
    ),
    DeviceGuide(
        id = "browser",
        shortName = "Browser",
        title = "Browser (Android, PC, TV)",
        icon = Icons.Rounded.Language,
        summary = "Works with real Chrome, Firefox, Brave, and Edge — even controlling one Android phone's browser from another.",
        bridges = listOf(
            BridgeSteps(
                bridgeName = "Bluetooth HID",
                icon = Icons.Rounded.Bluetooth,
                recommended = true,
                steps = listOf(
                    "Pair both devices in system Bluetooth settings (no app needed on the target).",
                    "In RC: Connect → Enable → tap the paired phone, PC, or TV.",
                    "Open the browser on the target device.",
                    "Use Remote's bottom row for Tab+, Reload, Back, URL bar, and Fullscreen (F11), or Input for scrolling and typing.",
                ),
            ),
            BridgeSteps(
                bridgeName = "Wi-Fi / Hotspot (Web Companion)",
                icon = Icons.Rounded.Wifi,
                steps = listOf(
                    "Put both devices on the same Wi-Fi or your phone hotspot.",
                    "In RC: Connect → turn on Browser Companion & Receiver Server.",
                    "Open http://<phone-ip>:8765 in the target browser (or scan the QR).",
                ),
            ),
            BridgeSteps(
                bridgeName = "Remote Desktop (noVNC / RFC 6143)",
                icon = Icons.Rounded.DesktopWindows,
                steps = listOf(
                    "When controlling a browser inside a Windows/Linux/Mac/Android host with VNC enabled, connect RC via Remote Desktop (port 5900).",
                    "Use Remote browser buttons, Input touchpad, and keyboard shortcuts straight into Chrome or Firefox.",
                ),
            ),
        ),
    ),
    DeviceGuide(
        id = "android",
        shortName = "Android",
        title = "Android → Android",
        icon = Icons.Rounded.PhoneAndroid,
        summary = "Control another phone or tablet with zero install via Bluetooth HID or USB-C, or link RC-to-RC over Wi-Fi Direct / Aware.",
        bridges = listOf(
            BridgeSteps(
                bridgeName = "Bluetooth HID",
                icon = Icons.Rounded.Bluetooth,
                recommended = true,
                steps = listOf(
                    "Pair both phones in Android Bluetooth settings.",
                    "In RC: Connect → Enable → tap the other phone.",
                    "Use Remote, Input, or Gamepad across apps, media, and browsers.",
                ),
            ),
            BridgeSteps(
                bridgeName = "USB-C (AOA 2.0 HID)",
                icon = Icons.Rounded.Usb,
                steps = listOf(
                    "Plug a USB-C cable between both Android devices.",
                    "In RC: Connect → USB Type-C → pick Wired Phone / TV (AOA 2.0 HID) → tap the detected device and approve permission.",
                ),
            ),
            BridgeSteps(
                bridgeName = "Wi-Fi Direct (No Router)",
                icon = Icons.Rounded.WifiTethering,
                steps = listOf(
                    "Turn on Wi-Fi on both phones and open Connect.",
                    "Tap Discover Wi-Fi Direct Peers and select the other phone.",
                    "RC links directly and shows incoming packets in Receiver Console.",
                ),
            ),
            BridgeSteps(
                bridgeName = "Wi-Fi Aware (Close Range)",
                icon = Icons.Rounded.Radar,
                steps = listOf(
                    "On the target phone: Connect → tap Publish.",
                    "On the controller phone: Connect → tap Subscribe.",
                    "Tap the peer when it appears (both phones need Wi-Fi Aware hardware).",
                ),
            ),
            BridgeSteps(
                bridgeName = "Remote Desktop (droidVNC-NG / RFC 6143)",
                icon = Icons.Rounded.DesktopWindows,
                steps = listOf(
                    "Install droidVNC-NG on the target Android phone or tablet (port 5900).",
                    "In RC: Connect → Remote Desktop → enter the device IP (or VPN address), port 5900, and password.",
                ),
            ),
            BridgeSteps(
                bridgeName = "Internet Controller (OSC 1.0 UDP)",
                icon = Icons.Rounded.Public,
                steps = listOf(
                    "Run any OSC 1.0 receiver app on the target Android device (UDP port 9000).",
                    "In RC: Connect → Internet Controller → enter address and port.",
                ),
            ),
        ),
    ),
    DeviceGuide(
        id = "linux",
        shortName = "Linux",
        title = "Linux PC",
        icon = Icons.Rounded.Computer,
        summary = "Supports Bluetooth HID (BlueZ), Wi-Fi Direct (P2P), Wi-Fi Aware (NAN), Wi-Fi / Hotspot, USB-C Tether, Remote Desktop (RFC 6143), and OSC 1.0 over Internet.",
        bridges = listOf(
            BridgeSteps(
                bridgeName = "Bluetooth HID",
                icon = Icons.Rounded.Bluetooth,
                recommended = true,
                steps = listOf(
                    "Pair your phone in Linux Bluetooth settings or bluetoothctl.",
                    "In RC: Connect → Enable → tap your Linux PC.",
                    "Pick the Linux profile chip at the top so the OS key sends Super.",
                ),
            ),
            BridgeSteps(
                bridgeName = "Wi-Fi Direct (P2P)",
                icon = Icons.Rounded.WifiTethering,
                steps = listOf(
                    "On Linux: run wpa_supplicant with P2P enabled (CONFIG_P2P=y) or use gnome-network-displays / p2p_find.",
                    "In RC: Connect → Wi-Fi Direct → tap Discover Wi-Fi Direct Peers.",
                    "Connect directly to the Linux peer without a router, then use the companion web dashboard or stream via FCast v4.",
                ),
            ),
            BridgeSteps(
                bridgeName = "Wi-Fi Aware (NAN)",
                icon = Icons.Rounded.Radar,
                steps = listOf(
                    "Requires a Linux Wi-Fi chipset and driver supporting NAN / USD (cfg80211/nl80211 + wpa_supplicant CONFIG_NAN=y, e.g. Intel AX / NXP IW612).",
                    "In RC: Connect → Wi-Fi Aware → tap Publish or Subscribe.",
                    "Discovers nearby Linux peers without joining a router.",
                ),
                note = "If your laptop's Wi-Fi card doesn't expose a nan0 interface, use Wi-Fi Direct or Wi-Fi / Hotspot instead.",
            ),
            BridgeSteps(
                bridgeName = "Wi-Fi / Hotspot / USB Tether",
                icon = Icons.Rounded.Wifi,
                steps = listOf(
                    "Join the same network or enable USB Tethering.",
                    "Turn on Browser Companion & Receiver Server in Connect and open http://<phone-ip>:8765.",
                ),
                note = "Unrooted Android cannot plug into Linux directly as a native USB gamepad; use Bluetooth HID for gamepad input.",
            ),
            BridgeSteps(
                bridgeName = "Remote Desktop (RFC 6143 / VNC)",
                icon = Icons.Rounded.DesktopWindows,
                steps = listOf(
                    "Install TigerVNC, x11vnc, or wayvnc (Wayland) on Linux (port 5900).",
                    "In RC: Connect → Remote Desktop → enter your Linux IP (or VPN/SSH-forwarded localhost port) and optional password.",
                ),
            ),
            BridgeSteps(
                bridgeName = "Internet Controller (OSC 1.0 UDP)",
                icon = Icons.Rounded.Public,
                steps = listOf(
                    "Start any OSC 1.0 listener (UDP 9000) over LAN, VPN, or Internet.",
                    "In RC: Connect → Internet Controller → enter address and port.",
                ),
            ),
        ),
    ),
    DeviceGuide(
        id = "macos",
        shortName = "Mac",
        title = "Mac",
        icon = Icons.Rounded.Computer,
        summary = "Works out of the box with macOS Bluetooth HID and automatically maps shortcuts to Cmd / Option.",
        bridges = listOf(
            BridgeSteps(
                bridgeName = "Bluetooth HID",
                icon = Icons.Rounded.Bluetooth,
                recommended = true,
                steps = listOf(
                    "On your Mac: System Settings → Bluetooth and pair your phone.",
                    "In RC: Connect → Enable → tap your Mac.",
                    "Pick the macOS chip at the top so Copy, Paste, Undo, and Find use Cmd.",
                ),
            ),
            BridgeSteps(
                bridgeName = "Wi-Fi / Hotspot",
                icon = Icons.Rounded.Wifi,
                steps = listOf(
                    "Put phone and Mac on the same Wi-Fi or hotspot.",
                    "Turn on Browser Companion & Receiver Server in Connect to use the web dashboard or cast via FCast v4.",
                ),
            ),
            BridgeSteps(
                bridgeName = "Remote Desktop (macOS Screen Sharing / RFC 6143)",
                icon = Icons.Rounded.DesktopWindows,
                steps = listOf(
                    "On your Mac: System Settings → General → Sharing → turn on Screen Sharing (click 'i' → VNC viewers may control screen with password).",
                    "In RC: Connect → Remote Desktop → enter your Mac IP (or VPN address), port 5900, and password.",
                ),
            ),
            BridgeSteps(
                bridgeName = "Internet Controller (OSC 1.0 UDP)",
                icon = Icons.Rounded.Public,
                steps = listOf(
                    "Send OSC 1.0 remote, mouse, keyboard, gamepad, or drone inputs to port 9000 over LAN, VPN, or Internet.",
                ),
            ),
        ),
    ),
    DeviceGuide(
        id = "fcast",
        shortName = "FCast",
        title = "FCast v4 Cast & Mirror",
        icon = Icons.Rounded.Cast,
        summary = "Stream videos, audio, photos, web streams, or mirror your screen over encrypted FCast v4 (TLS 1.3).",
        bridges = listOf(
            BridgeSteps(
                bridgeName = "Wi-Fi / Hotspot",
                icon = Icons.Rounded.Wifi,
                recommended = true,
                steps = listOf(
                    "Connect sender and receiver to the same Wi-Fi (or your phone's hotspot).",
                    "Open Cast → pick a discovered receiver, tap QR to scan, or enter IP and Port (default 46899).",
                    "Pick a local file, paste an HLS/DASH/MP4/MP3 link, or tap Mirror This Screen.",
                    "To receive on this phone instead, turn on This Device as Receiver and scan its QR from another RC phone.",
                ),
                note = "RC uses FCast v4 only (older v3-only receivers are rejected). If the receiver shows a custom port, enter it next to Receiver IP.",
            ),
            BridgeSteps(
                bridgeName = "USB-C Tether",
                icon = Icons.Rounded.Usb,
                steps = listOf(
                    "Plug into a PC via USB-C and enable USB Tethering.",
                    "In Cast, enter the PC's tether IP (and port if different from 46899) to cast over the cable.",
                ),
            ),
        ),
    ),
    DeviceGuide(
        id = "drone",
        shortName = "Drone",
        title = "Drones (MAVLink v2)",
        icon = Icons.Rounded.Flight,
        summary = "Mode 2 flight sticks plus ARM/DISARM, Takeoff, Land, and RTL over Wi-Fi UDP or a USB-C telemetry radio.",
        bridges = listOf(
            BridgeSteps(
                bridgeName = "Wi-Fi / Hotspot (UDP 14550)",
                icon = Icons.Rounded.Wifi,
                recommended = true,
                steps = listOf(
                    "Join your drone's Wi-Fi network (often 192.168.4.1).",
                    "Open Gamepad → pick the Drone mode chip.",
                    "Check IP and Port (default 14550) and tap Link.",
                ),
            ),
            BridgeSteps(
                bridgeName = "USB-C Serial",
                icon = Icons.Rounded.Usb,
                steps = listOf(
                    "Attach your USB-C telemetry radio or flight controller.",
                    "In Connect → USB Type-C → select Drone Radio (MAVLink v2), pick baud rate, and tap the device.",
                    "Open Gamepad → Drone mode to fly (no UDP link needed).",
                ),
                note = "Only fly in open areas and keep DISARM within reach.",
            ),
        ),
    ),
    DeviceGuide(
        id = "usb",
        shortName = "USB-C",
        title = "USB Type-C Cable",
        icon = Icons.Rounded.Usb,
        summary = "Choose the cable mode based on what is plugged into the other end.",
        bridges = listOf(
            BridgeSteps(
                bridgeName = "AOA 2.0 HID (Android / TV)",
                icon = Icons.Rounded.PhoneAndroid,
                recommended = true,
                steps = listOf(
                    "Connect directly to another Android phone, tablet, or TV.",
                    "Connect → USB Type-C → pick Wired Phone / TV (AOA 2.0 HID) → tap the device and approve USB permission.",
                ),
            ),
            BridgeSteps(
                bridgeName = "USB Tether (PC / Mac / Linux)",
                icon = Icons.Rounded.Computer,
                steps = listOf(
                    "Connect to a computer and enable USB Tethering in Android settings.",
                    "Tap Start next to the detected Tether IP to serve Companion, WebSocket, UDP, or FCast v4.",
                ),
                note = "Unrooted Android cannot act as a direct USB HID gamepad for PCs or consoles — use Bluetooth HID for that.",
            ),
            BridgeSteps(
                bridgeName = "HID Serial / rc.v1 / MAVLink",
                icon = Icons.Rounded.Usb,
                steps = listOf(
                    "For ESP32-S3 / Pico / Arduino HID dongles: pick Adapter Dongle (HID Serial).",
                    "For PC or Raspberry Pi serial listeners: pick Computer Serial (rc.v1 JSON).",
                    "For PX4 / ArduPilot telemetry radios: pick Drone Radio (MAVLink v2).",
                ),
            ),
        ),
    ),
)

private val BRIDGE_SUMMARIES = listOf(
    BridgeSummary(
        name = "Bluetooth HID",
        icon = Icons.Rounded.Bluetooth,
        worksWith = "Windows, Linux, Mac, Android, TV, Browsers",
        detail = "Best overall. Acts like a real keyboard, mouse, remote, and gamepad with nothing installed on the other device.",
    ),
    BridgeSummary(
        name = "Wi-Fi / Hotspot",
        icon = Icons.Rounded.Wifi,
        worksWith = "Any browser, PC, Android, Drones",
        detail = "Use your home Wi-Fi or the phone's hotspot (mobile data not needed). Serves the web companion, WS :8765, UDP :8766, and MAVLink :14550.",
    ),
    BridgeSummary(
        name = "Android TV v2",
        icon = Icons.Rounded.Tv,
        worksWith = "Android TV, Google TV",
        detail = "Fast encrypted Wi-Fi remote with 6-character PIN pairing. Ideal for everyday TV navigation.",
    ),
    BridgeSummary(
        name = "Samsung Tizen TV",
        icon = Icons.Rounded.Tv,
        worksWith = "Samsung Tizen Smart TVs (2016+ / 8002, legacy 8001)",
        detail = "Encrypted WebSocket remote with one-time TV approval popup and locally stored pairing token.",
    ),
    BridgeSummary(
        name = "LG webOS TV",
        icon = Icons.Rounded.Tv,
        worksWith = "LG webOS Smart TVs (SSAP 3001 / 3000)",
        detail = "Direct SSAP control with locally saved client key and a host-verified pointer/button input socket.",
    ),
    BridgeSummary(
        name = "FCast v4",
        icon = Icons.Rounded.Cast,
        worksWith = "FCast v4 desktop / TV / Android receivers",
        detail = "Encrypted TLS 1.3 media casting and screen mirroring on default port 46899. Older v3-only receivers are not supported.",
    ),
    BridgeSummary(
        name = "USB Type-C",
        icon = Icons.Rounded.Usb,
        worksWith = "Android/TV (AOA HID), PC (Tether), MCUs, Drones",
        detail = "Wired low-latency link. Note: unrooted Android cannot pose as a native USB gamepad on PCs or consoles.",
    ),
    BridgeSummary(
        name = "Wi-Fi Direct",
        icon = Icons.Rounded.WifiTethering,
        worksWith = "Android, Linux",
        detail = "Direct peer-to-peer Wi-Fi link with no router needed (Linux uses wpa_supplicant P2P).",
    ),
    BridgeSummary(
        name = "Wi-Fi Aware",
        icon = Icons.Rounded.Radar,
        worksWith = "Supported Android, Linux",
        detail = "Low-power close-range discovery without joining a Wi-Fi network (requires NAN-capable hardware/driver).",
    ),
    BridgeSummary(
        name = "Remote Desktop (Live Viewer + Input)",
        icon = Icons.Rounded.DesktopWindows,
        worksWith = "Windows, Linux, macOS, Android, Browser (noVNC)",
        detail = "Standard RFB 3.8 / VNC viewer (default port 5900) with live screen rendering, pinch zoom, pan, tap/double-tap/long-press mouse, and keyboard input over LAN, VPN, or SSH tunnel.",
    ),
    BridgeSummary(
        name = "Internet Controller (OSC 1.0)",
        icon = Icons.Rounded.Public,
        worksWith = "Windows, Linux, macOS, Android, Drones & creative apps",
        detail = "Open Sound Control 1.0 over UDP (default port 9000) carrying all RC controller messages across LAN, VPN, IPv6, or Internet.",
    ),
    BridgeSummary(
        name = "NFC Tap Pairing",
        icon = Icons.Rounded.Devices,
        worksWith = "NFC-equipped Android phones & writable NFC stickers",
        detail = "Tap a tag to load a connection link, casting address, or torrent link automatically. You can also write RC's own address onto a blank tag.",
    ),
    BridgeSummary(
        name = "IR Blaster (Infrared)",
        icon = Icons.Rounded.SettingsRemote,
        worksWith = "LG, Samsung, Sony, Philips & universal infrared TVs",
        detail = "If your phone has a built-in infrared emitter, turn on IR Blaster in Connect, pick your TV brand (or paste a raw Pronto Hex code), and point at the TV.",
    ),
    BridgeSummary(
        name = "More Cast (DLNA, DIAL, HLS)",
        icon = Icons.Rounded.Cast,
        worksWith = "Smart TVs, Kodi, VLC, Xbox, PlayStation & Safari/Chrome",
        detail = "Alongside FCast v4, Cast supports DLNA for sending streams to TVs, DIAL for launching TV apps like YouTube or Netflix, and live HLS playlists for screen sharing.",
    ),
)

private val UI_MAP_TABS = listOf(
    UiMapRow(Icons.Rounded.SettingsRemote, "Remote", "Default Swipe touchpad (switchable to D-Pad or 0–9), volume, channel, media, and browser keys"),
    UiMapRow(Icons.Rounded.SportsEsports, "Gamepad", "Standard, Retro, Arrows, and Racing on a pure black customizable canvas"),
    UiMapRow(Icons.Rounded.Keyboard, "Trackpad & Keyboard", "Full trackpad and compact keyboard with a dedicated typing box"),
    UiMapRow(Icons.Rounded.Flight, "Drone", "Mode 2 flight sticks plus ARM/DISARM, Takeoff, Land, and RTL"),
    UiMapRow(Icons.Rounded.DesktopWindows, "Desktop", "Live Remote Desktop viewer with pinch zoom, touch clicks, and typing"),
    UiMapRow(Icons.Rounded.Cast, "Cast", "FCast v4, DLNA, DIAL, HLS, Media Library, Torrents, and Private Torrents"),
    UiMapRow(Icons.Rounded.Devices, "Files & Split-Zip", "Browse, search, sort, copy/move/zip, and combine split archives (.z01+.zip, .001, .part1)"),
    UiMapRow(Icons.Rounded.Wifi, "Connect", "Link Bluetooth, Android TV, Samsung Tizen, LG webOS, Wi-Fi, Direct, Aware, USB-C, NFC, IR, or Desktop"),
)

private val UI_MAP_TOP = listOf(
    UiMapRow(Icons.Rounded.Devices, "Top edge handle", "Tap or swipe down to open the auto-hiding bar; swipe left/right on the handle to switch controllers"),
    UiMapRow(Icons.Rounded.Devices, "Edit / Lock", "Unlock to drag and resize controls, then lock again. Portrait and Landscape save separately"),
    UiMapRow(Icons.Rounded.Devices, "Rotate", "Switch between Portrait and Landscape directly inside the top bar"),
    UiMapRow(Icons.AutoMirrored.Rounded.HelpOutline, "Guide", "This device-by-device setup guide"),
    UiMapRow(Icons.Rounded.Settings, "Settings", "Theme, player choice, backup QR/file, share APK, and specs"),
    UiMapRow(Icons.Rounded.Palette, "Color", "Pure black AMOLED with 6 accent colors"),
)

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
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        val wide = maxWidth >= 640.dp

        if (wide) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 32.dp, vertical = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(32.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    WelcomeHero(currentPalette, onSelectPalette)
                    WelcomeActions(onGetStarted, onOpenGuide, inline = true)
                }
                Column(
                    modifier = Modifier.weight(0.9f).verticalScroll(rememberScrollState()),
                ) {
                    WelcomeHighlights()
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 28.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(28.dp)) {
                    WelcomeHero(currentPalette, onSelectPalette)
                    WelcomeHighlights()
                }
                Spacer(Modifier.height(28.dp))
                WelcomeActions(onGetStarted, onOpenGuide, inline = false)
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
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = "RC",
            style = MaterialTheme.typography.displayMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = "Control TVs, PCs, phones, browsers, and drones from one screen.",
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = "Pick an accent color. You can change it anytime.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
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
                            width = if (selected) 2.5.dp else 1.dp,
                            color = if (selected) Color.White else palette.swatchHex.copy(alpha = 0.4f),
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

@Composable
private fun WelcomeHighlights() {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        MapRowItem(
            UiMapRow(
                Icons.Rounded.SettingsRemote,
                "Remote & Trackpad",
                "TV navigation, browser shortcuts, keyboard, and mouse.",
            )
        )
        MapRowItem(
            UiMapRow(
                Icons.Rounded.SportsEsports,
                "Gamepad & Drone",
                "Customizable controls on a clean black canvas.",
            )
        )
        MapRowItem(
            UiMapRow(
                Icons.Rounded.Cast,
                "Cast & Mirror",
                "Encrypted media casting, library, and screen sharing.",
            )
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        Text(
            text = "Works over Bluetooth, Wi-Fi, Hotspot, Direct, Aware, and USB-C. Setup Guide has full details for each device.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun WelcomeActions(
    onGetStarted: () -> Unit,
    onOpenGuide: () -> Unit,
    inline: Boolean,
) {
    if (inline) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = onGetStarted,
                modifier = Modifier.weight(1f).heightIn(min = 52.dp).testTag("welcome_start_button"),
            ) {
                Text("Start")
                Spacer(Modifier.width(8.dp))
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.size(18.dp))
            }
            OutlinedButton(
                onClick = onOpenGuide,
                modifier = Modifier.heightIn(min = 52.dp).testTag("welcome_guide_button"),
            ) {
                Text("Setup Guide")
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = onGetStarted,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("welcome_start_button"),
            ) {
                Text("Start Using RC", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.width(8.dp))
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.size(18.dp))
            }
            OutlinedButton(
                onClick = onOpenGuide,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("welcome_guide_button"),
            ) {
                Text("Read Setup Guide")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectionGuideSheet(
    onDismiss: () -> Unit,
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var selectedDeviceId by remember { mutableStateOf("windows") }
    val selectedDevice = DEVICE_GUIDES.firstOrNull { it.id == selectedDeviceId } ?: DEVICE_GUIDES.first()
    val tabs = listOf("Connect", "Bridges", "App Map")

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 720.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Setup Guide",
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
                    )
                    Text(
                        text = "Plain steps for each device and connection type.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close guide")
                }
            }

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                tabs.forEachIndexed { index, label ->
                    SegmentedButton(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = tabs.size),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(label, maxLines = 1)
                    }
                }
            }

            when (selectedTab) {
                0 -> ConnectByDeviceSection(
                    selectedDeviceId = selectedDeviceId,
                    selectedDevice = selectedDevice,
                    onSelectDevice = { selectedDeviceId = it },
                )
                1 -> BridgesOverviewSection()
                2 -> AppMapSection()
            }
        }
    }
}

@Composable
private fun ConnectByDeviceSection(
    selectedDeviceId: String,
    selectedDevice: DeviceGuide,
    onSelectDevice: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(
            text = "What are you connecting to?",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DEVICE_GUIDES.forEach { device ->
                FilterChip(
                    selected = device.id == selectedDeviceId,
                    onClick = { onSelectDevice(device.id) },
                    label = { Text(device.shortName) },
                    leadingIcon = {
                        Icon(device.icon, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    selectedDevice.icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Text(
                    text = selectedDevice.title,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                )
            }
            Text(
                text = selectedDevice.summary,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

        selectedDevice.bridges.forEachIndexed { idx, bridge ->
            BridgeGuideBlock(bridge)
            if (idx < selectedDevice.bridges.lastIndex) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
            }
        }
    }
}

@Composable
private fun BridgeGuideBlock(bridge: BridgeSteps) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                    imageVector = bridge.icon,
                    contentDescription = null,
                    tint = if (bridge.recommended) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = bridge.bridgeName,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            if (bridge.recommended) {
                Text(
                    text = "Best",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        bridge.steps.forEachIndexed { stepIndex, step ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    text = "${stepIndex + 1}.",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.width(18.dp),
                )
                Text(
                    text = step,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        bridge.note?.let { noteText ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = noteText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun BridgesOverviewSection() {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        BRIDGE_SUMMARIES.forEachIndexed { idx, bridge ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    imageVector = bridge.icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 2.dp).size(20.dp),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = bridge.name,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = bridge.worksWith,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = bridge.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (idx < BRIDGE_SUMMARIES.lastIndex) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
            }
        }
        Text(
            text = "Limits: no iOS target support, and unrooted Android cannot plug into a PC or console as a native USB gamepad.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AppMapSection() {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            text = "Bottom Tabs",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        UI_MAP_TABS.forEach { MapRowItem(it) }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

        Text(
            text = "Top Bar",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        UI_MAP_TOP.forEach { MapRowItem(it) }
    }
}

@Composable
private fun MapRowItem(item: UiMapRow) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = item.icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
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
