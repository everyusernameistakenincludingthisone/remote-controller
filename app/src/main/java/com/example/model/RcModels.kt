package com.example.model

import com.example.ui.theme.AccentPalette
import com.example.ui.theme.ThemeMode

enum class TargetProfile(
    val shortLabel: String,
    val displayName: String,
    val superKeyLabel: String,
    val primarySpecSummary: String,
) {
    TV("TV", "Android TV / Google TV", "HOME", "Wi-Fi TV Remote, Bluetooth, USB Cable, or Internet"),
    TV_SAMSUNG("Samsung", "Samsung Tizen TV", "HOME", "Wi-Fi WebSocket (:8002), Bluetooth, or Internet"),
    TV_LG("LG", "LG webOS TV", "HOME", "Wi-Fi SSAP (:3001 / :3000), Bluetooth, or Internet"),
    DESKTOP_LINUX("Linux", "Linux PC", "Super", "Bluetooth, Remote Desktop, Internet, Wi-Fi, Direct, Nearby, or USB"),
    DESKTOP_WINDOWS("Win", "Windows PC", "Win", "Bluetooth, Remote Desktop, Internet, Wi-Fi, or USB"),
    DESKTOP_MACOS("macOS", "Mac", "Cmd", "Bluetooth, Remote Desktop, Internet, or Wi-Fi"),
    BROWSER("Web", "Browser (Android / PC / TV)", "Meta", "Bluetooth, Web Companion, Remote Desktop, or Internet"),
    ANDROID("Droid", "Android (Apps & Browser)", "Home", "Bluetooth, Remote Desktop, Internet, Direct, Nearby, USB, or Wi-Fi"),
    DRONE("Drone", "Drone", "ARM", "Wi-Fi, USB Cable, or Internet"),
}

enum class OrientationMode(val label: String) {
    AUTO("Auto"),
    LANDSCAPE("Landscape"),
    PORTRAIT("Portrait"),
}

enum class RemoteLayoutStyle(val label: String) {
    CLASSIC_DPAD("D-Pad"),
    SWIPE_TOUCHPAD("Touchpad"),
}

enum class PreferredMediaPlayer(val label: String, val description: String) {
    MPV_BUILT_IN("Built-in mpv", "Embedded native mpv player with speed, loop, subtitles & gestures"),
    ANDROID("Android Player", "Standard Android video/audio playback"),
    MPV_EXTERNAL("External Player", "Opens media in mpv app or your Android player chooser"),
}

enum class GamepadLayoutStyle(val label: String) {
    STANDARD("Standard"),
    RETRO_DPAD("Retro"),
    RACING("Arrows"),
}

enum class FullscreenInputMode(val label: String) {
    REMOTE("Remote"),
    GAMEPAD("Gamepad"),
    TRACKPAD("Trackpad"),
    KEYBOARD("Keyboard"),
    DRONE("Drone"),
    REMOTE_DESKTOP("Desktop"),
}

enum class TransportType(val badge: String, val displayName: String, val specName: String) {
    BLUETOOTH_HID("Bluetooth", "Bluetooth", "Bluetooth HIDP 1.1.1 / USB HUT 1.6"),
    ATV_REMOTE_V2("TV", "Android TV Remote", "TLS Mutual Auth + Protobuf (6466/6467)"),
    SAMSUNG_TIZEN("Samsung", "Samsung Tizen TV", "Remote Control WebSocket API (WSS 8002)"),
    LG_WEBOS("LG", "LG webOS TV", "SSAP WebSocket + Pointer Socket (3001/3000)"),
    WIFI_LAN("Wi-Fi", "Wi-Fi / Hotspot", "RFC 6455 WebSocket + UDP rc.v1"),
    WIFI_DIRECT("Direct", "Direct Wi-Fi", "Wi-Fi Alliance P2P + TCP/UDP rc.v1"),
    WIFI_AWARE("Nearby", "Nearby Wi-Fi", "Wi-Fi Aware NAN 4.0 L2 + Datapath"),
    USB_C("USB", "USB Cable", "USB Host CDC-ACM / USB Tethering"),
    NFC("NFC", "NFC Tap", "NFC Forum NDEF URI / Text"),
    IR_BLASTER("IR", "IR Blaster", "Consumer IR (NEC / RC-5 / Sony SIRC / Samsung32 / Pronto)"),
    RFB_VNC("Desktop", "Remote Desktop", "RFB 3.8 / VNC (RFC 6143)"),
    OSC_UDP("Internet", "Internet Controller", "OSC 1.0 over UDP"),
}

enum class RcTab(val route: String) {
    REMOTE("remote"),
    GAMEPAD("gamepad"),
    INPUT("input"),
    MEDIA("media"),
    CONNECT("connect"),
}

enum class MediaCenterSection(val label: String) {
    HUB("Hub"),
    FILES("Files"),
    LIBRARY("Library"),
    CAST("Cast"),
    TORRENTS_BT("Torrents"),
    TORRENTS_I2P("Private"),
}

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data class Scanning(val transport: TransportType, val detail: String) : ConnectionState
    data class Connecting(val transport: TransportType, val deviceName: String) : ConnectionState
    data class PairingPinRequired(
        val deviceName: String,
        val host: String,
        val errorMessage: String? = null,
    ) : ConnectionState
    data class Connected(
        val transport: TransportType,
        val deviceName: String,
        val endpoint: String,
        val latencyMs: Int? = null,
    ) : ConnectionState
    data class Error(val transport: TransportType, val message: String) : ConnectionState
}

data class DiscoveredDevice(
    val id: String,
    val name: String,
    val address: String,
    val transport: TransportType,
    val port: Int = 0,
    val subtitle: String = "",
    val isBonded: Boolean = false,
)

enum class RemoteAction(
    val label: String,
    val atvKeyCode: Int,
    val consumerBit: Int = -1,
    val keyboardHidUsage: Byte = 0,
    val w3cCode: String = "",
    val w3cKey: String = "",
) {
    POWER("Power", 26, consumerBit = 9, w3cCode = "Power", w3cKey = "Power"),
    UP("Up", 19, keyboardHidUsage = 0x52, w3cCode = "ArrowUp", w3cKey = "ArrowUp"),
    DOWN("Down", 20, keyboardHidUsage = 0x51, w3cCode = "ArrowDown", w3cKey = "ArrowDown"),
    LEFT("Left", 21, keyboardHidUsage = 0x50, w3cCode = "ArrowLeft", w3cKey = "ArrowLeft"),
    RIGHT("Right", 22, keyboardHidUsage = 0x4F, w3cCode = "ArrowRight", w3cKey = "ArrowRight"),
    OK("OK", 23, keyboardHidUsage = 0x28, w3cCode = "Enter", w3cKey = "Enter"),
    BACK("Back", 4, consumerBit = 11, keyboardHidUsage = 0x29, w3cCode = "Escape", w3cKey = "Escape"),
    HOME("Home", 3, consumerBit = 10, w3cCode = "BrowserHome", w3cKey = "Home"),
    MENU("Menu", 82, consumerBit = 13, w3cCode = "ContextMenu", w3cKey = "ContextMenu"),
    SETTINGS("Settings", 176, w3cCode = "F10", w3cKey = "F10"),
    INFO("Info", 165, w3cCode = "KeyI", w3cKey = "i"),
    SEARCH("Search", 84, consumerBit = 12, w3cCode = "BrowserSearch", w3cKey = "BrowserSearch"),
    VOICE("Voice", 231, w3cCode = "Space", w3cKey = " "),
    SOURCE("Source", 178, w3cCode = "F8", w3cKey = "F8"),
    VOLUME_UP("Vol +", 24, consumerBit = 6, w3cCode = "AudioVolumeUp", w3cKey = "AudioVolumeUp"),
    VOLUME_DOWN("Vol -", 25, consumerBit = 7, w3cCode = "AudioVolumeDown", w3cKey = "AudioVolumeDown"),
    MUTE("Mute", 164, consumerBit = 8, w3cCode = "AudioVolumeMute", w3cKey = "AudioVolumeMute"),
    CHANNEL_UP("CH +", 166, consumerBit = 14, w3cCode = "PageUp", w3cKey = "PageUp"),
    CHANNEL_DOWN("CH -", 167, consumerBit = 15, w3cCode = "PageDown", w3cKey = "PageDown"),
    PLAY_PAUSE("Play/Pause", 85, consumerBit = 0, w3cCode = "MediaPlayPause", w3cKey = "MediaPlayPause"),
    STOP("Stop", 86, consumerBit = 1, w3cCode = "MediaStop", w3cKey = "MediaStop"),
    NEXT("Next", 87, consumerBit = 2, w3cCode = "MediaTrackNext", w3cKey = "MediaTrackNext"),
    PREVIOUS("Prev", 88, consumerBit = 3, w3cCode = "MediaTrackPrevious", w3cKey = "MediaTrackPrevious"),
    FAST_FORWARD("FF", 90, consumerBit = 4, w3cCode = "ArrowRight", w3cKey = "ArrowRight"),
    REWIND("Rewind", 89, consumerBit = 5, w3cCode = "ArrowLeft", w3cKey = "ArrowLeft"),
    NUM_0("0", 7, keyboardHidUsage = 0x27, w3cCode = "Digit0", w3cKey = "0"),
    NUM_1("1", 8, keyboardHidUsage = 0x1E, w3cCode = "Digit1", w3cKey = "1"),
    NUM_2("2", 9, keyboardHidUsage = 0x1F, w3cCode = "Digit2", w3cKey = "2"),
    NUM_3("3", 10, keyboardHidUsage = 0x20, w3cCode = "Digit3", w3cKey = "3"),
    NUM_4("4", 11, keyboardHidUsage = 0x21, w3cCode = "Digit4", w3cKey = "4"),
    NUM_5("5", 12, keyboardHidUsage = 0x22, w3cCode = "Digit5", w3cKey = "5"),
    NUM_6("6", 13, keyboardHidUsage = 0x23, w3cCode = "Digit6", w3cKey = "6"),
    NUM_7("7", 14, keyboardHidUsage = 0x24, w3cCode = "Digit7", w3cKey = "7"),
    NUM_8("8", 15, keyboardHidUsage = 0x25, w3cCode = "Digit8", w3cKey = "8"),
    NUM_9("9", 16, keyboardHidUsage = 0x26, w3cCode = "Digit9", w3cKey = "9"),
    RED("Red", 183, w3cCode = "F1", w3cKey = "F1"),
    GREEN("Green", 184, w3cCode = "F2", w3cKey = "F2"),
    YELLOW("Yellow", 185, w3cCode = "F3", w3cKey = "F3"),
    BLUE("Blue", 186, w3cCode = "F4", w3cKey = "F4"),
}

data class GamepadState(
    val buttons: Int = 0, // Bitmask: 0=A,1=B,2=X,3=Y,4=LB,5=RB,6=LT,7=RT,8=View,9=Menu,10=L3,11=R3,12=Guide
    val hat: Int = 8,     // 0=N,1=NE,2=E,3=SE,4=S,5=SW,6=W,7=NW, 8=Neutral
    val leftX: Float = 0f,
    val leftY: Float = 0f,
    val rightX: Float = 0f,
    val rightY: Float = 0f,
    val leftTrigger: Float = 0f,
    val rightTrigger: Float = 0f,
) {
    companion object {
        const val BTN_A = 1 shl 0
        const val BTN_B = 1 shl 1
        const val BTN_X = 1 shl 2
        const val BTN_Y = 1 shl 3
        const val BTN_LB = 1 shl 4
        const val BTN_RB = 1 shl 5
        const val BTN_LT = 1 shl 6
        const val BTN_RT = 1 shl 7
        const val BTN_VIEW = 1 shl 8
        const val BTN_MENU = 1 shl 9
        const val BTN_L3 = 1 shl 10
        const val BTN_R3 = 1 shl 11
        const val BTN_GUIDE = 1 shl 12
    }
}

data class ReceivedEventLog(
    val id: Long,
    val timestamp: String,
    val source: String,
    val summary: String,
    val rawPayload: String,
)

enum class GamepadElementId(val label: String) {
    LEFT_STICK("L3 Stick"),
    RIGHT_STICK("R3 Stick"),
    DPAD("D-Pad"),
    ABXY("ABXY"),
    TRIGGERS_LEFT("LT / LB"),
    TRIGGERS_RIGHT("RB / RT"),
    META_BAR("Select/Home/Start"),
    RACE_LEFT("Left"),
    RACE_RIGHT("Right"),
    RACE_BRAKE("Brake"),
    RACE_GAS("Gas"),
}

data class GamepadElementPlacement(
    val xFraction: Float,
    val yFraction: Float,
    val scale: Float = 1f,
)

fun elementsForStyle(style: GamepadLayoutStyle): List<GamepadElementId> = when (style) {
    GamepadLayoutStyle.STANDARD -> listOf(
        GamepadElementId.TRIGGERS_LEFT,
        GamepadElementId.TRIGGERS_RIGHT,
        GamepadElementId.LEFT_STICK,
        GamepadElementId.DPAD,
        GamepadElementId.ABXY,
        GamepadElementId.RIGHT_STICK,
        GamepadElementId.META_BAR,
    )
    GamepadLayoutStyle.RETRO_DPAD -> listOf(
        GamepadElementId.TRIGGERS_LEFT,
        GamepadElementId.TRIGGERS_RIGHT,
        GamepadElementId.DPAD,
        GamepadElementId.ABXY,
        GamepadElementId.META_BAR,
    )
    GamepadLayoutStyle.RACING -> listOf(
        GamepadElementId.RACE_LEFT,
        GamepadElementId.RACE_RIGHT,
        GamepadElementId.RACE_BRAKE,
        GamepadElementId.RACE_GAS,
        GamepadElementId.META_BAR,
    )
}

fun defaultPlacementsForStyle(style: GamepadLayoutStyle): Map<GamepadElementId, GamepadElementPlacement> = when (style) {
    GamepadLayoutStyle.STANDARD -> mapOf(
        GamepadElementId.TRIGGERS_LEFT to GamepadElementPlacement(0.15f, 0.12f, 0.94f),
        GamepadElementId.TRIGGERS_RIGHT to GamepadElementPlacement(0.85f, 0.12f, 0.94f),
        GamepadElementId.LEFT_STICK to GamepadElementPlacement(0.13f, 0.44f, 0.92f),
        GamepadElementId.DPAD to GamepadElementPlacement(0.28f, 0.74f, 0.90f),
        GamepadElementId.ABXY to GamepadElementPlacement(0.87f, 0.44f, 0.92f),
        GamepadElementId.RIGHT_STICK to GamepadElementPlacement(0.72f, 0.74f, 0.90f),
        GamepadElementId.META_BAR to GamepadElementPlacement(0.50f, 0.87f, 0.86f),
    )
    GamepadLayoutStyle.RETRO_DPAD -> mapOf(
        GamepadElementId.TRIGGERS_LEFT to GamepadElementPlacement(0.15f, 0.13f, 0.96f),
        GamepadElementId.TRIGGERS_RIGHT to GamepadElementPlacement(0.85f, 0.13f, 0.96f),
        GamepadElementId.DPAD to GamepadElementPlacement(0.19f, 0.56f, 1.05f),
        GamepadElementId.ABXY to GamepadElementPlacement(0.81f, 0.56f, 1.05f),
        GamepadElementId.META_BAR to GamepadElementPlacement(0.50f, 0.87f, 0.90f),
    )
    GamepadLayoutStyle.RACING -> mapOf(
        GamepadElementId.RACE_LEFT to GamepadElementPlacement(0.13f, 0.60f, 0.96f),
        GamepadElementId.RACE_RIGHT to GamepadElementPlacement(0.31f, 0.60f, 0.96f),
        GamepadElementId.RACE_BRAKE to GamepadElementPlacement(0.70f, 0.64f, 0.96f),
        GamepadElementId.RACE_GAS to GamepadElementPlacement(0.87f, 0.56f, 0.96f),
        GamepadElementId.META_BAR to GamepadElementPlacement(0.50f, 0.87f, 0.88f),
    )
}

fun defaultAllGamepadPlacements(): Map<GamepadLayoutStyle, Map<GamepadElementId, GamepadElementPlacement>> =
    GamepadLayoutStyle.entries.associateWith { defaultPlacementsForStyle(it) }

data class DroneState(
    val throttle: Float = 0f, // 0..1
    val yaw: Float = 0f,      // -1..1
    val pitch: Float = 0f,    // -1..1
    val roll: Float = 0f,     // -1..1
    val armed: Boolean = false,
)

enum class PanelElementId(val label: String) {
    // Remote fullscreen
    REM_TOP_BAR("Power / Top"),
    REM_VOL("VOL"),
    REM_CENTER("D-Pad / Pad"),
    REM_CH("CH"),
    REM_NAV("Nav Bar"),
    REM_MEDIA("Media Bar"),
    REM_BROWSER("Browser / 0-9"),
    // Trackpad fullscreen
    TP_SURFACE("Trackpad"),
    TP_SCROLL("Scroll"),
    TP_BUTTONS("L / M / R"),
    // Keyboard fullscreen
    KB_MODS("Modifiers"),
    KB_DECK("Keys"),
    // Drone fullscreen
    DR_LEFT_STICK("Throttle / Yaw"),
    DR_RIGHT_STICK("Pitch / Roll"),
    DR_ACTIONS("Flight Actions"),
}

fun defaultPanelPlacements(mode: FullscreenInputMode): Map<PanelElementId, GamepadElementPlacement> = when (mode) {
    FullscreenInputMode.REMOTE -> mapOf(
        PanelElementId.REM_TOP_BAR to GamepadElementPlacement(0.50f, 0.12f, 0.90f),
        PanelElementId.REM_VOL to GamepadElementPlacement(0.08f, 0.56f, 0.94f),
        PanelElementId.REM_CENTER to GamepadElementPlacement(0.29f, 0.56f, 0.94f),
        PanelElementId.REM_CH to GamepadElementPlacement(0.50f, 0.56f, 0.94f),
        PanelElementId.REM_NAV to GamepadElementPlacement(0.79f, 0.34f, 0.92f),
        PanelElementId.REM_MEDIA to GamepadElementPlacement(0.79f, 0.57f, 0.92f),
        PanelElementId.REM_BROWSER to GamepadElementPlacement(0.79f, 0.80f, 0.92f),
    )
    FullscreenInputMode.TRACKPAD -> mapOf(
        PanelElementId.TP_SURFACE to GamepadElementPlacement(0.41f, 0.44f, 1.0f),
        PanelElementId.TP_SCROLL to GamepadElementPlacement(0.89f, 0.44f, 1.0f),
        PanelElementId.TP_BUTTONS to GamepadElementPlacement(0.41f, 0.87f, 0.96f),
    )
    FullscreenInputMode.KEYBOARD -> mapOf(
        PanelElementId.KB_MODS to GamepadElementPlacement(0.50f, 0.18f, 0.92f),
        PanelElementId.KB_DECK to GamepadElementPlacement(0.50f, 0.66f, 0.96f),
    )
    FullscreenInputMode.DRONE -> mapOf(
        PanelElementId.DR_LEFT_STICK to GamepadElementPlacement(0.22f, 0.58f, 0.96f),
        PanelElementId.DR_RIGHT_STICK to GamepadElementPlacement(0.78f, 0.58f, 0.96f),
        PanelElementId.DR_ACTIONS to GamepadElementPlacement(0.50f, 0.17f, 0.90f),
    )
    FullscreenInputMode.GAMEPAD, FullscreenInputMode.REMOTE_DESKTOP -> emptyMap()
}

fun defaultAllPanelPlacements(): Map<FullscreenInputMode, Map<PanelElementId, GamepadElementPlacement>> =
    FullscreenInputMode.entries
        .filter { it != FullscreenInputMode.GAMEPAD && it != FullscreenInputMode.REMOTE_DESKTOP }
        .associateWith { defaultPanelPlacements(it) }

fun defaultPortraitPlacementsForStyle(style: GamepadLayoutStyle): Map<GamepadElementId, GamepadElementPlacement> = when (style) {
    GamepadLayoutStyle.STANDARD -> mapOf(
        GamepadElementId.TRIGGERS_LEFT to GamepadElementPlacement(0.22f, 0.12f, 0.90f),
        GamepadElementId.TRIGGERS_RIGHT to GamepadElementPlacement(0.78f, 0.12f, 0.90f),
        GamepadElementId.LEFT_STICK to GamepadElementPlacement(0.24f, 0.36f, 0.92f),
        GamepadElementId.ABXY to GamepadElementPlacement(0.76f, 0.36f, 0.92f),
        GamepadElementId.DPAD to GamepadElementPlacement(0.26f, 0.64f, 0.92f),
        GamepadElementId.RIGHT_STICK to GamepadElementPlacement(0.74f, 0.64f, 0.92f),
        GamepadElementId.META_BAR to GamepadElementPlacement(0.50f, 0.88f, 0.90f),
    )
    GamepadLayoutStyle.RETRO_DPAD -> mapOf(
        GamepadElementId.TRIGGERS_LEFT to GamepadElementPlacement(0.22f, 0.14f, 0.94f),
        GamepadElementId.TRIGGERS_RIGHT to GamepadElementPlacement(0.78f, 0.14f, 0.94f),
        GamepadElementId.DPAD to GamepadElementPlacement(0.27f, 0.54f, 1.0f),
        GamepadElementId.ABXY to GamepadElementPlacement(0.73f, 0.54f, 1.0f),
        GamepadElementId.META_BAR to GamepadElementPlacement(0.50f, 0.87f, 0.90f),
    )
    GamepadLayoutStyle.RACING -> mapOf(
        GamepadElementId.RACE_LEFT to GamepadElementPlacement(0.22f, 0.56f, 0.90f),
        GamepadElementId.RACE_RIGHT to GamepadElementPlacement(0.50f, 0.56f, 0.90f),
        GamepadElementId.RACE_BRAKE to GamepadElementPlacement(0.28f, 0.75f, 0.90f),
        GamepadElementId.RACE_GAS to GamepadElementPlacement(0.74f, 0.73f, 0.92f),
        GamepadElementId.META_BAR to GamepadElementPlacement(0.50f, 0.90f, 0.88f),
    )
}

fun defaultAllPortraitGamepadPlacements(): Map<GamepadLayoutStyle, Map<GamepadElementId, GamepadElementPlacement>> =
    GamepadLayoutStyle.entries.associateWith { defaultPortraitPlacementsForStyle(it) }

fun defaultPortraitPanelPlacements(mode: FullscreenInputMode): Map<PanelElementId, GamepadElementPlacement> = when (mode) {
    FullscreenInputMode.REMOTE -> mapOf(
        PanelElementId.REM_TOP_BAR to GamepadElementPlacement(0.50f, 0.11f, 0.86f),
        PanelElementId.REM_VOL to GamepadElementPlacement(0.11f, 0.37f, 0.94f),
        PanelElementId.REM_CENTER to GamepadElementPlacement(0.50f, 0.37f, 0.92f),
        PanelElementId.REM_CH to GamepadElementPlacement(0.89f, 0.37f, 0.94f),
        PanelElementId.REM_NAV to GamepadElementPlacement(0.50f, 0.63f, 0.92f),
        PanelElementId.REM_MEDIA to GamepadElementPlacement(0.50f, 0.76f, 0.92f),
        PanelElementId.REM_BROWSER to GamepadElementPlacement(0.50f, 0.88f, 0.90f),
    )
    FullscreenInputMode.TRACKPAD -> mapOf(
        PanelElementId.TP_SURFACE to GamepadElementPlacement(0.41f, 0.44f, 1.0f),
        PanelElementId.TP_SCROLL to GamepadElementPlacement(0.89f, 0.44f, 1.0f),
        PanelElementId.TP_BUTTONS to GamepadElementPlacement(0.50f, 0.86f, 0.96f),
    )
    FullscreenInputMode.KEYBOARD -> mapOf(
        PanelElementId.KB_MODS to GamepadElementPlacement(0.50f, 0.22f, 0.94f),
        PanelElementId.KB_DECK to GamepadElementPlacement(0.50f, 0.64f, 0.96f),
    )
    FullscreenInputMode.DRONE -> mapOf(
        PanelElementId.DR_ACTIONS to GamepadElementPlacement(0.50f, 0.15f, 0.88f),
        PanelElementId.DR_LEFT_STICK to GamepadElementPlacement(0.50f, 0.43f, 0.94f),
        PanelElementId.DR_RIGHT_STICK to GamepadElementPlacement(0.50f, 0.75f, 0.94f),
    )
    FullscreenInputMode.GAMEPAD, FullscreenInputMode.REMOTE_DESKTOP -> emptyMap()
}

fun defaultAllPortraitPanelPlacements(): Map<FullscreenInputMode, Map<PanelElementId, GamepadElementPlacement>> =
    FullscreenInputMode.entries
        .filter { it != FullscreenInputMode.GAMEPAD && it != FullscreenInputMode.REMOTE_DESKTOP }
        .associateWith { defaultPortraitPanelPlacements(it) }

enum class PowerMode(val label: String, val pollCapHz: Int, val description: String) {
    FAST("Fast", 120, "Lowest latency & fastest live polling"),
    BALANCED("Balanced", 60, "Smooth performance with smart reconnect intervals"),
    BATTERY_SAVER("Saver", 30, "30Hz cap, slower reconnects & 15fps mirroring"),
}

val DEFAULT_NAV_TAB_ORDER: List<String> = listOf(
    RcTab.REMOTE.name,
    RcTab.GAMEPAD.name,
    RcTab.MEDIA.name,
    RcTab.CONNECT.name,
)

val DEFAULT_MEDIA_SECTION_ORDER: List<String> = listOf(
    MediaCenterSection.HUB.name,
    MediaCenterSection.FILES.name,
    MediaCenterSection.LIBRARY.name,
    MediaCenterSection.CAST.name,
    MediaCenterSection.TORRENTS_BT.name,
    MediaCenterSection.TORRENTS_I2P.name,
)

data class RcSettings(
    val accentPalette: AccentPalette = AccentPalette.CYAN,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val targetProfile: TargetProfile = TargetProfile.TV,
    val remoteLayoutStyle: RemoteLayoutStyle = RemoteLayoutStyle.SWIPE_TOUCHPAD,
    val preferredMediaPlayer: PreferredMediaPlayer = PreferredMediaPlayer.MPV_BUILT_IN,
    val gamepadLayoutStyle: GamepadLayoutStyle = GamepadLayoutStyle.STANDARD,
    val hapticsEnabled: Boolean = true,
    val pointerSensitivity: Float = 1.6f,
    val stickDeadzone: Float = 0.08f,
    val pollingRateHz: Int = 60,
    val keepScreenOn: Boolean = true,
    val lastHostIp: String = "",
    val lastHostPort: Int = 8765,
    val lastFCastHost: String = "",
    val lastDroneHost: String = "192.168.4.1",
    val lastDronePort: Int = 14550,
    val onboardingComplete: Boolean = false,
    // Security, Isolation & Power
    val i2pOnlyMode: Boolean = false,
    val batterySaver: Boolean = false,
    val powerMode: PowerMode = PowerMode.BALANCED,
    val blockScreenshots: Boolean = false,
    val killGuardNotification: Boolean = false,
    val appLockEnabled: Boolean = false,
    val appLockBiometric: Boolean = true,
    val appLockTimeoutSec: Int = 60, // 0=immediate, 30, 60, 300, 900, -1=manual
    // Separate UI & Text Scaling + Movable Tabs
    val uiScale: Float = 1.0f,
    val textScale: Float = 1.0f,
    val navTabOrder: List<String> = DEFAULT_NAV_TAB_ORDER,
    val mediaSectionOrder: List<String> = DEFAULT_MEDIA_SECTION_ORDER,
    // Decoupled Reticulum Suite (External Shared Instance only)
    val reticulumEnabled: Boolean = true,
    val rnsSharedHost: String = "127.0.0.1",
    val rnsSharedPort: Int = 37428,
    val rnsPropagationAddress: String = "",
    // External I2P router (i2pd / I2P Java) — never bundled inside the app
    val i2cpHost: String = "127.0.0.1",
    val i2cpPort: Int = 7654,
    val i2pProxyHost: String = "127.0.0.1",
    val i2pProxyPort: Int = 4444,
    // Landscape custom placements (kept under original names for full backward compatibility)
    val gamepadPlacementsByStyle: Map<GamepadLayoutStyle, Map<GamepadElementId, GamepadElementPlacement>> =
        defaultAllGamepadPlacements(),
    val panelPlacementsByMode: Map<FullscreenInputMode, Map<PanelElementId, GamepadElementPlacement>> =
        defaultAllPanelPlacements(),
    // Separate Portrait custom placements
    val gamepadPlacementsPortrait: Map<GamepadLayoutStyle, Map<GamepadElementId, GamepadElementPlacement>> =
        defaultAllPortraitGamepadPlacements(),
    val panelPlacementsPortrait: Map<FullscreenInputMode, Map<PanelElementId, GamepadElementPlacement>> =
        defaultAllPortraitPanelPlacements(),
)

data class SpecEntry(
    val title: String,
    val version: String,
    val scope: String,
    val url: String,
    val details: String,
    val inputs: String = "",
    val outputs: String = "",
    val bridges: String = "",
)
