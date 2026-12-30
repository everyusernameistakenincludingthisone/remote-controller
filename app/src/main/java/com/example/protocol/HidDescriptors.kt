package com.example.protocol

import com.example.model.GamepadState
import com.example.model.SpecEntry
import kotlin.math.roundToInt

/**
 * Standard USB HID Usage Tables (HUT 1.6) & Bluetooth HID Profile 1.1.1 composite report descriptor.
 *
 * Report ID 0x01: Boot-compatible Keyboard (8 bytes: mod, reserved, 6x usage)
 * Report ID 0x02: Relative Mouse + Wheel (4 bytes: 3 buttons + 5 pad, dX, dY, wheel)
 * Report ID 0x03: Consumer Control TV/Media Remote (2 bytes: 16x 1-bit usages)
 * Report ID 0x04: W3C Standard-aligned Gamepad (9 bytes: 16 buttons, hat+pad, LX, LY, RX, RY, LT, RT)
 */
object HidDescriptors {

    const val REPORT_ID_KEYBOARD: Int = 0x01
    const val REPORT_ID_MOUSE: Int = 0x02
    const val REPORT_ID_CONSUMER: Int = 0x03
    const val REPORT_ID_GAMEPAD: Int = 0x04

    // Modifier bit flags (USB HID Usage Page 0x07, Usages 0xE0..0xE7)
    const val MOD_LCTRL: Int = 1 shl 0
    const val MOD_LSHIFT: Int = 1 shl 1
    const val MOD_LALT: Int = 1 shl 2
    const val MOD_LGUI: Int = 1 shl 3
    const val MOD_RCTRL: Int = 1 shl 4
    const val MOD_RSHIFT: Int = 1 shl 5
    const val MOD_RALT: Int = 1 shl 6
    const val MOD_RGUI: Int = 1 shl 7

    // Mouse button bit flags
    const val MOUSE_LEFT: Int = 1 shl 0
    const val MOUSE_RIGHT: Int = 1 shl 1
    const val MOUSE_MIDDLE: Int = 1 shl 2

    val COMPOSITE_REPORT_MAP: ByteArray = intArrayOf(
        // ==================== Report ID 1: Keyboard ====================
        0x05, 0x01,       // Usage Page (Generic Desktop)
        0x09, 0x06,       // Usage (Keyboard)
        0xA1, 0x01,       // Collection (Application)
        0x85, 0x01,       //   Report ID (1)
        0x05, 0x07,       //   Usage Page (Keyboard/Keypad)
        0x19, 0xE0,       //   Usage Minimum (Left Control)
        0x29, 0xE7,       //   Usage Maximum (Right GUI)
        0x15, 0x00,       //   Logical Minimum (0)
        0x25, 0x01,       //   Logical Maximum (1)
        0x75, 0x01,       //   Report Size (1)
        0x95, 0x08,       //   Report Count (8)
        0x81, 0x02,       //   Input (Data, Variable, Absolute) - Modifier byte
        0x95, 0x01,       //   Report Count (1)
        0x75, 0x08,       //   Report Size (8)
        0x81, 0x03,       //   Input (Constant, Variable, Absolute) - Reserved byte
        0x95, 0x06,       //   Report Count (6)
        0x75, 0x08,       //   Report Size (8)
        0x15, 0x00,       //   Logical Minimum (0)
        0x25, 0x65,       //   Logical Maximum (101)
        0x05, 0x07,       //   Usage Page (Keyboard/Keypad)
        0x19, 0x00,       //   Usage Minimum (0)
        0x29, 0x65,       //   Usage Maximum (101)
        0x81, 0x00,       //   Input (Data, Array, Absolute) - 6-key rollover
        0xC0,             // End Collection

        // ==================== Report ID 2: Mouse ====================
        0x05, 0x01,       // Usage Page (Generic Desktop)
        0x09, 0x02,       // Usage (Mouse)
        0xA1, 0x01,       // Collection (Application)
        0x09, 0x01,       //   Usage (Pointer)
        0xA1, 0x00,       //   Collection (Physical)
        0x85, 0x02,       //     Report ID (2)
        0x05, 0x09,       //     Usage Page (Button)
        0x19, 0x01,       //     Usage Minimum (Button 1 - Left)
        0x29, 0x03,       //     Usage Maximum (Button 3 - Middle)
        0x15, 0x00,       //     Logical Minimum (0)
        0x25, 0x01,       //     Logical Maximum (1)
        0x95, 0x03,       //     Report Count (3)
        0x75, 0x01,       //     Report Size (1)
        0x81, 0x02,       //     Input (Data, Variable, Absolute)
        0x95, 0x01,       //     Report Count (1)
        0x75, 0x05,       //     Report Size (5)
        0x81, 0x03,       //     Input (Constant, Variable, Absolute) - Padding
        0x05, 0x01,       //     Usage Page (Generic Desktop)
        0x09, 0x30,       //     Usage (X)
        0x09, 0x31,       //     Usage (Y)
        0x09, 0x38,       //     Usage (Wheel)
        0x15, 0x81,       //     Logical Minimum (-127)
        0x25, 0x7F,       //     Logical Maximum (127)
        0x75, 0x08,       //     Report Size (8)
        0x95, 0x03,       //     Report Count (3)
        0x81, 0x06,       //     Input (Data, Variable, Relative)
        0xC0,             //   End Collection
        0xC0,             // End Collection

        // ==================== Report ID 3: Consumer Control ====================
        0x05, 0x0C,       // Usage Page (Consumer)
        0x09, 0x01,       // Usage (Consumer Control)
        0xA1, 0x01,       // Collection (Application)
        0x85, 0x03,       //   Report ID (3)
        0x15, 0x00,       //   Logical Minimum (0)
        0x25, 0x01,       //   Logical Maximum (1)
        0x75, 0x01,       //   Report Size (1)
        0x95, 0x10,       //   Report Count (16)
        0x0A, 0xCD, 0x00, //   Bit 0:  Play/Pause
        0x0A, 0xB7, 0x00, //   Bit 1:  Stop
        0x0A, 0xB5, 0x00, //   Bit 2:  Scan Next Track
        0x0A, 0xB6, 0x00, //   Bit 3:  Scan Previous Track
        0x0A, 0xB3, 0x00, //   Bit 4:  Fast Forward
        0x0A, 0xB4, 0x00, //   Bit 5:  Rewind
        0x0A, 0xE9, 0x00, //   Bit 6:  Volume Increment
        0x0A, 0xEA, 0x00, //   Bit 7:  Volume Decrement
        0x0A, 0xE2, 0x00, //   Bit 8:  Mute
        0x0A, 0x30, 0x00, //   Bit 9:  Power
        0x0A, 0x23, 0x02, //   Bit 10: AC Home
        0x0A, 0x24, 0x02, //   Bit 11: AC Back
        0x0A, 0x21, 0x02, //   Bit 12: AC Search
        0x0A, 0x40, 0x00, //   Bit 13: Menu
        0x0A, 0x9C, 0x00, //   Bit 14: Channel Increment
        0x0A, 0x9D, 0x00, //   Bit 15: Channel Decrement
        0x81, 0x02,       //   Input (Data, Variable, Absolute)
        0xC0,             // End Collection

        // ==================== Report ID 4: Standard Gamepad ====================
        0x05, 0x01,       // Usage Page (Generic Desktop)
        0x09, 0x05,       // Usage (Game Pad)
        0xA1, 0x01,       // Collection (Application)
        0x85, 0x04,       //   Report ID (4)
        // 16 buttons (2 bytes)
        0x05, 0x09,       //   Usage Page (Button)
        0x19, 0x01,       //   Usage Minimum (Button 1)
        0x29, 0x10,       //   Usage Maximum (Button 16)
        0x15, 0x00,       //   Logical Minimum (0)
        0x25, 0x01,       //   Logical Maximum (1)
        0x75, 0x01,       //   Report Size (1)
        0x95, 0x10,       //   Report Count (16)
        0x81, 0x02,       //   Input (Data, Variable, Absolute)
        // Hat switch (4 bits) + padding (4 bits) (1 byte)
        0x05, 0x01,       //   Usage Page (Generic Desktop)
        0x09, 0x39,       //   Usage (Hat switch)
        0x15, 0x00,       //   Logical Minimum (0)
        0x25, 0x07,       //   Logical Maximum (7)
        0x35, 0x00,       //   Physical Minimum (0)
        0x46, 0x3B, 0x01, //   Physical Maximum (315)
        0x65, 0x14,       //   Unit (Eng Rot: Angular Pos)
        0x75, 0x04,       //   Report Size (4)
        0x95, 0x01,       //   Report Count (1)
        0x81, 0x42,       //   Input (Data, Variable, Absolute, Null State)
        0x65, 0x00,       //   Unit (None)
        0x35, 0x00,       //   Physical Minimum (0) - reset for sticks/triggers (Windows HID compliance)
        0x45, 0x00,       //   Physical Maximum (0) - reset for sticks/triggers
        0x75, 0x04,       //   Report Size (4)
        0x95, 0x01,       //   Report Count (1)
        0x81, 0x03,       //   Input (Constant, Variable, Absolute) - Padding
        // Dual analog sticks: X, Y, Z, Rz (4 bytes, -127..127)
        0x05, 0x01,       //   Usage Page (Generic Desktop)
        0x09, 0x30,       //   Usage (X) - Left Stick X
        0x09, 0x31,       //   Usage (Y) - Left Stick Y
        0x09, 0x32,       //   Usage (Z) - Right Stick X
        0x09, 0x35,       //   Usage (Rz) - Right Stick Y
        0x15, 0x81,       //   Logical Minimum (-127)
        0x25, 0x7F,       //   Logical Maximum (127)
        0x75, 0x08,       //   Report Size (8)
        0x95, 0x04,       //   Report Count (4)
        0x81, 0x02,       //   Input (Data, Variable, Absolute)
        // Analog Triggers: Brake (LT), Accelerator (RT) (2 bytes, 0..255)
        0x05, 0x02,       //   Usage Page (Simulation Controls)
        0x09, 0xC5,       //   Usage (Brake) - LT
        0x09, 0xC4,       //   Usage (Accelerator) - RT
        0x15, 0x00,       //   Logical Minimum (0)
        0x26, 0xFF, 0x00, //   Logical Maximum (255)
        0x75, 0x08,       //   Report Size (8)
        0x95, 0x02,       //   Report Count (2)
        0x81, 0x02,       //   Input (Data, Variable, Absolute)
        0xC0,             // End Collection
    ).map { it.toByte() }.toByteArray()

    fun encodeKeyboardReport(modifiers: Int, keyUsages: List<Byte>): ByteArray {
        val report = ByteArray(8)
        report[0] = (modifiers and 0xFF).toByte()
        report[1] = 0x00
        keyUsages.take(6).forEachIndexed { index, usage ->
            report[2 + index] = usage
        }
        return report
    }

    fun encodeMouseReport(buttons: Int, dx: Int, dy: Int, wheel: Int): ByteArray {
        return byteArrayOf(
            (buttons and 0x07).toByte(),
            dx.coerceIn(-127, 127).toByte(),
            dy.coerceIn(-127, 127).toByte(),
            wheel.coerceIn(-127, 127).toByte(),
        )
    }

    fun encodeConsumerReport(bitMask: Int): ByteArray {
        return byteArrayOf(
            (bitMask and 0xFF).toByte(),
            ((bitMask ushr 8) and 0xFF).toByte(),
        )
    }

    fun encodeGamepadReport(state: GamepadState): ByteArray {
        val b = state.buttons
        val lx = (state.leftX.coerceIn(-1f, 1f) * 127f).roundToInt().coerceIn(-127, 127)
        val ly = (state.leftY.coerceIn(-1f, 1f) * 127f).roundToInt().coerceIn(-127, 127)
        val rx = (state.rightX.coerceIn(-1f, 1f) * 127f).roundToInt().coerceIn(-127, 127)
        val ry = (state.rightY.coerceIn(-1f, 1f) * 127f).roundToInt().coerceIn(-127, 127)
        val lt = (state.leftTrigger.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val rt = (state.rightTrigger.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        return byteArrayOf(
            (b and 0xFF).toByte(),
            ((b ushr 8) and 0xFF).toByte(),
            (state.hat.coerceIn(0, 8) and 0x0F).toByte(),
            lx.toByte(),
            ly.toByte(),
            rx.toByte(),
            ry.toByte(),
            lt.toByte(),
            rt.toByte(),
        )
    }

    /** Maps a printable US-ANSI character to (modifierMask, hidUsageCode). */
    fun charToHidUsage(ch: Char): Pair<Int, Byte>? = when (ch) {
        in 'a'..'z' -> 0 to (0x04 + (ch - 'a')).toByte()
        in 'A'..'Z' -> MOD_LSHIFT to (0x04 + (ch - 'A')).toByte()
        '1' -> 0 to 0x1E
        '!' -> MOD_LSHIFT to 0x1E
        '2' -> 0 to 0x1F
        '@' -> MOD_LSHIFT to 0x1F
        '3' -> 0 to 0x20
        '#' -> MOD_LSHIFT to 0x20
        '4' -> 0 to 0x21
        '$' -> MOD_LSHIFT to 0x21
        '5' -> 0 to 0x22
        '%' -> MOD_LSHIFT to 0x22
        '6' -> 0 to 0x23
        '^' -> MOD_LSHIFT to 0x23
        '7' -> 0 to 0x24
        '&' -> MOD_LSHIFT to 0x24
        '8' -> 0 to 0x25
        '*' -> MOD_LSHIFT to 0x25
        '9' -> 0 to 0x26
        '(' -> MOD_LSHIFT to 0x26
        '0' -> 0 to 0x27
        ')' -> MOD_LSHIFT to 0x27
        '\n', '\r' -> 0 to 0x28
        '\t' -> 0 to 0x2B
        ' ' -> 0 to 0x2C
        '-' -> 0 to 0x2D
        '_' -> MOD_LSHIFT to 0x2D
        '=' -> 0 to 0x2E
        '+' -> MOD_LSHIFT to 0x2E
        '[' -> 0 to 0x2F
        '{' -> MOD_LSHIFT to 0x2F
        ']' -> 0 to 0x30
        '}' -> MOD_LSHIFT to 0x30
        '\\' -> 0 to 0x31
        '|' -> MOD_LSHIFT to 0x31
        ';' -> 0 to 0x33
        ':' -> MOD_LSHIFT to 0x33
        '\'' -> 0 to 0x34
        '"' -> MOD_LSHIFT to 0x34
        '`' -> 0 to 0x35
        '~' -> MOD_LSHIFT to 0x35
        ',' -> 0 to 0x36
        '<' -> MOD_LSHIFT to 0x36
        '.' -> 0 to 0x37
        '>' -> MOD_LSHIFT to 0x37
        '/' -> 0 to 0x38
        '?' -> MOD_LSHIFT to 0x38
        else -> null
    }

    fun w3cCodeToHidUsage(code: String): Byte = when (code) {
        "Enter" -> 0x28
        "Escape" -> 0x29
        "Backspace" -> 0x2A
        "Tab" -> 0x2B
        "Space" -> 0x2C
        "Minus" -> 0x2D
        "Equal" -> 0x2E
        "BracketLeft" -> 0x2F
        "BracketRight" -> 0x30
        "Backslash" -> 0x31
        "Semicolon" -> 0x33
        "Quote" -> 0x34
        "Backquote" -> 0x35
        "Comma" -> 0x36
        "Period" -> 0x37
        "Slash" -> 0x38
        "CapsLock" -> 0x39
        "F1" -> 0x3A
        "F2" -> 0x3B
        "F3" -> 0x3C
        "F4" -> 0x3D
        "F5" -> 0x3E
        "F6" -> 0x3F
        "F7" -> 0x40
        "F8" -> 0x41
        "F9" -> 0x42
        "F10" -> 0x43
        "F11" -> 0x44
        "F12" -> 0x45
        "Insert" -> 0x49
        "Home" -> 0x4A
        "PageUp" -> 0x4B
        "Delete" -> 0x4C
        "End" -> 0x4D
        "PageDown" -> 0x4E
        "ArrowRight" -> 0x4F
        "ArrowLeft" -> 0x50
        "ArrowDown" -> 0x51
        "ArrowUp" -> 0x52
        else -> if (code.startsWith("Key") && code.length == 4) {
            val ch = code[3].lowercaseChar()
            if (ch in 'a'..'z') (0x04 + (ch - 'a')).toByte() else 0
        } else if (code.startsWith("Digit") && code.length == 6) {
            val ch = code[5]
            charToHidUsage(ch)?.second ?: 0
        } else {
            0
        }
    }

    val SPEC_CATALOG: List<SpecEntry> = listOf(
        SpecEntry(
            title = "FCast Protocol (by FUTO)",
            version = "v4 ONLY (TLS 1.3 + FlatBuffers)",
            scope = "Encrypted Sender & Receiver Casting / Mirror",
            url = "https://docs.fcast.org",
            details = "Strict FCast v4: plaintext Version (op 11) handshake on TCP 46899 rejects peers < v4, upgrades in-place strictly to TLS 1.3 with EC P-256 SHA-256 SPKI fingerprint pinning (Base64/Base64URL/Hex from mDNS fp & fcast://r/ QR URL), FlatBuffers binary packet layout (op 20) & Resource (op 21) framing (512 KiB max), RFC 9110 HTTP Range/HEAD media server (:46898), and MediaProjection mirroring.",
            inputs = "Cast controls, QR pairing, Local media, Screen mirror",
            outputs = "TV, Android, Linux, Windows, macOS, Browser (mirror URL)",
            bridges = "Wi-Fi & Hotspot, USB Tethering (IP), Wi-Fi Direct (IP)",
        ),
        SpecEntry(
            title = "MAVLink v2",
            version = "v2.0 (0xFD + CRC-16/MCRF4XX)",
            scope = "Open-Source Drone Control (TX GCS)",
            url = "https://mavlink.io/en/guide/serialization.html",
            details = "Standard MAVLink v2 packet encoder with trailing-zero truncation (down to 0 bytes), per-message CRC_EXTRA bytes, 1 Hz HEARTBEAT (ID 0) over UDP & USB-C serial, Mode 2 MANUAL_CONTROL (ID 69), and COMMAND_LONG (ID 76) for ARM/DISARM, Takeoff, Land, and Return-to-Launch.",
            inputs = "Drone controller (Mode 2 sticks, ARM, Takeoff, Land, RTL)",
            outputs = "Drones & flight controllers (PX4, ArduPilot)",
            bridges = "Wi-Fi & Hotspot (UDP 14550), USB Type-C (CDC-ACM Serial)",
        ),
        SpecEntry(
            title = "Android Open Accessory (AOA 2.0 HID)",
            version = "AOA v2.0 (EP0 req 51–57)",
            scope = "Wired USB-C Host → Android / TV HID",
            url = "https://source.android.com/docs/core/interaction/accessories/aoa2",
            details = "Probes attached Android devices with ACCESSORY_GET_PROTOCOL (51), switches via SEND_STRING (52) & START (53), registers our composite HID report map via REGISTER_HID (54) & chunked SET_HID_REPORT_DESC (56), and streams Keyboard, Mouse, Consumer Remote, and Gamepad events via SEND_HID_EVENT (57). Note: unrooted Android cannot act as a native USB HID peripheral to PC/consoles (ConfigFS /dev/hidg* requires root).",
            inputs = "Remote, Gamepad, Trackpad, Keyboard",
            outputs = "Android phones, tablets & Android TV (wired Host → Accessory)",
            bridges = "USB Type-C (Host OTG)",
        ),
        SpecEntry(
            title = "USB Host CDC-ACM & Tethering",
            version = "Android UsbManager / CDC 1.2",
            scope = "Wired Serial & Cable IP Link",
            url = "https://developer.android.com/develop/connectivity/usb/host",
            details = "Enumerates attached USB-C serial/bulk devices with explicit PendingIntent permission, 8N1 line coding (57.6k/115.2k/921.6k baud) + DTR/RTS, selectable wire modes (framed HID binary for MCU dongles, rc.v1 JSON lines for PC/Pi, raw MAVLink v2 for drones), and USB Tethering IPv4 (usb0/rndis0/ncm0) quick-start server.",
            inputs = "Drone controller, Remote, Gamepad, Trackpad, Keyboard",
            outputs = "Drones, MCU HID dongles, Linux, Windows, macOS, Android",
            bridges = "USB Type-C",
        ),
        SpecEntry(
            title = "Android TV Remote Protocol v2",
            version = "v2 (TLS + Protobuf)",
            scope = "Android TV & Google TV",
            url = "https://github.com/tronikos/androidtvremote2",
            details = "mDNS _androidtvremote2._tcp discovery, Mutual TLS X.509 pairing on TCP 6467 with SHA-256 6-char PIN challenge, RemoteKeyInject & App Links on TCP 6466.",
            inputs = "Remote (D-Pad, Swipe, VOL/CH, Media, 0–9, Color keys)",
            outputs = "Android TV / Google TV",
            bridges = "Wi-Fi & Hotspot, USB Tethering (IP)",
        ),
        SpecEntry(
            title = "Samsung Tizen Remote Control API",
            version = "v2 WebSocket (WSS :8002 / WS :8001)",
            scope = "Samsung Tizen Smart TV Control",
            url = "https://developer.samsung.com/smarttv/develop/guides/fundamentals/using-samsung-remote-control.html",
            details = "Connects to wss://<tv-ip>:8002/api/v2/channels/samsung.remote.control with RFC 4648 Base64 app name and optional stored pairing token (host-matched LAN TLS verification). Sends ms.remote.control SendRemoteKey and Base64 SendInputString payloads.",
            inputs = "Remote (D-Pad, VOL/CH, Media, 0–9, Color keys), Text input",
            outputs = "Samsung Tizen Smart TVs",
            bridges = "Wi-Fi & Hotspot, USB Tethering (IP)",
        ),
        SpecEntry(
            title = "LG webOS SSAP (Simple Service Access Protocol)",
            version = "SSAP v1 (WSS :3001 / WS :3000)",
            scope = "LG webOS Smart TV Control & Pointer Socket",
            url = "https://webostv.developer.lge.com/develop/guides/connect-sdk-guide",
            details = "SSAP register handshake with locally stored client-key and automatic WSS :3001 to WS :3000 fallback (host-matched LAN TLS verification). Validates the returned getPointerInputSocket URI strictly to ws/wss on the exact connected TV host before sending plain-text move, click, scroll, and button commands.",
            inputs = "Remote (D-Pad, VOL/CH, Media, 0–9, Color keys), Trackpad pointer, Text",
            outputs = "LG webOS Smart TVs",
            bridges = "Wi-Fi & Hotspot, USB Tethering (IP)",
        ),
        SpecEntry(
            title = "Bluetooth HID Profile (HIDP)",
            version = "1.1.1 (API 28+)",
            scope = "Plug-and-Play Composite Input",
            url = "https://www.bluetooth.com/specifications/specs/human-interface-device-profile-1-1-1/",
            details = "Android BluetoothHidDevice SUBCLASS1_COMBO SDP registration exposing Keyboard (ID 1), Mouse (ID 2), Consumer Remote (ID 3), and Gamepad (ID 4).",
            inputs = "Remote, Gamepad, Trackpad, Keyboard",
            outputs = "Android, Linux, Windows, macOS, Android TV, Chrome/Firefox",
            bridges = "Bluetooth",
        ),
        SpecEntry(
            title = "USB HID Usage Tables (HUT)",
            version = "1.6 / HID 1.11",
            scope = "Composite Input Descriptor",
            url = "https://usb.org/hid",
            details = "Pages 0x01 (Generic Desktop), 0x02 (Simulation Triggers), 0x07 (Keyboard/Keypad), 0x09 (Buttons), and 0x0C (Consumer Control Media/TV).",
            inputs = "Remote, Gamepad, Trackpad, Keyboard",
            outputs = "Android, Linux, Windows, macOS, Android TV, Browsers",
            bridges = "Bluetooth",
        ),
        SpecEntry(
            title = "W3C Gamepad API",
            version = "Standard Mapping",
            scope = "Browser & TV Web Games",
            url = "https://www.w3.org/TR/gamepad/",
            details = "17-button + 4-axis standard layout (A/B/X/Y, LB/RB, LT/RT, View/Menu, L3/R3, D-Pad, Home) streamed over HID Report ID 4 and rc.v1 WebSocket.",
            inputs = "Gamepad (Standard, Retro, Arrows)",
            outputs = "Browser (Chrome/Firefox), Linux, Windows, macOS, Android, TV",
            bridges = "Bluetooth, Wi-Fi & Hotspot, Wi-Fi Direct, Wi-Fi Aware, USB Tethering",
        ),
        SpecEntry(
            title = "W3C Pointer Lock 2.0",
            version = "2.0 Working Draft",
            scope = "Relative Trackpad & Aim",
            url = "https://www.w3.org/TR/pointerlock-2/",
            details = "Unbounded relative movementX/movementY deltas and scroll wheel deltas compatible with Chromium, Firefox, Safari, and TV browsers.",
            inputs = "Trackpad, Remote Swipe",
            outputs = "Browser (Chrome/Firefox), Linux, Windows, macOS, Android, TV",
            bridges = "Bluetooth, Wi-Fi & Hotspot, Wi-Fi Direct, Wi-Fi Aware, USB Tethering",
        ),
        SpecEntry(
            title = "W3C UI Events KeyboardEvent",
            version = "code & key Specs",
            scope = "Cross-OS Keyboard & Browser Shortcuts",
            url = "https://www.w3.org/TR/uievents-code/",
            details = "Physical layout-independent code values (KeyA, ArrowUp, Enter, Space, Tab, F11) paired with evaluated key values and modifier masks.",
            inputs = "Keyboard, Text Send, Remote Browser Row",
            outputs = "Browser (Chrome/Firefox), Linux, Windows, macOS, Android, TV",
            bridges = "Bluetooth, Wi-Fi & Hotspot, Wi-Fi Direct, Wi-Fi Aware, USB Tethering",
        ),
        SpecEntry(
            title = "RFC 6455 WebSocket + rc.v1",
            version = "RFC 6455",
            scope = "LAN / Hotspot / Companion Dashboard",
            url = "https://datatracker.ietf.org/doc/html/rfc6455",
            details = "Built-in HTTP + WebSocket companion server on port 8765 plus OkHttp client and low-latency UDP rc.v1 JSON frames on port 8766.",
            inputs = "Remote, Gamepad, Trackpad, Keyboard",
            outputs = "Android, Linux, Windows, macOS, Browser (Companion)",
            bridges = "Wi-Fi & Hotspot, Wi-Fi Direct, USB Tethering",
        ),
        SpecEntry(
            title = "Wi-Fi Aware (NAN)",
            version = "NAN 4.0 (API 26+)",
            scope = "Direct Android Proximity",
            url = "https://www.wi-fi.org/discover-wi-fi/wi-fi-aware",
            details = "WifiAwareManager infrastructure-free clustering with publish/subscribe service 'rc_input_v1' and direct Layer-2 messaging.",
            inputs = "Remote, Gamepad, Trackpad, Keyboard",
            outputs = "Android phones & tablets",
            bridges = "Wi-Fi Aware",
        ),
        SpecEntry(
            title = "Wi-Fi Direct (P2P)",
            version = "Wi-Fi P2P Specification",
            scope = "Router-Free Peer Link",
            url = "https://www.wi-fi.org/discover-wi-fi/wifi-direct",
            details = "WifiP2pManager direct peer discovery and group owner negotiation enabling router-free high-throughput local control.",
            inputs = "Remote, Gamepad, Trackpad, Keyboard",
            outputs = "Android, Linux, Windows",
            bridges = "Wi-Fi Direct",
        ),
        SpecEntry(
            title = "RC Backup Envelope",
            version = "rc.backup.v1 (Draft 2020-12)",
            scope = "Import / Export & QR Sharing",
            url = "https://json-schema.org/draft/2020-12/schema",
            details = "Versioned JSON Schema Draft 2020-12 envelope covering Full, Gamepad/Fullscreen Layouts, and Settings (including drone endpoint & I2P endpoints, never PIN secrets) with SHA-256 verification, bounds clamping, and compact GZIP QR URLs (rc://backup/).",
            inputs = "Settings, Gamepad & Fullscreen custom layouts, Drone & I2P endpoints",
            outputs = "RC Android devices (File, Share sheet, QR code)",
            bridges = "Local storage, Android Share, QR Camera",
        ),
        SpecEntry(
            title = "BitTorrent Protocol (Clearnet)",
            version = "BEP 3, 7, 9, 10, 15, 23, 52",
            scope = "Separate Clearnet Torrent & Magnet Engine",
            url = "https://www.bittorrent.org/beps/bep_0003.html",
            details = "Strict canonical Bencode codec (raw byte key ordering, depth cap, no -0/leading zeros), SHA-1 (v1) & SHA-256 (v2) Merkle root & hybrid .torrent parsing with path-traversal rejection, magnet URI parser/builder, HTTP + BEP 15 UDP tracker announces, BEP 3/9/10 peer wire + ut_metadata SHA-1 fetch, compact IPv4/IPv6 peers, and strict containment hard-blocked when I2P-Only Mode is ON.",
            inputs = "Magnet URIs, .torrent files, QR codes, JSON import/export",
            outputs = "Multimedia Center Library & clearnet BitTorrent peers",
            bridges = "Wi-Fi & Hotspot, Clearnet IP (blocked in I2P-Only Mode)",
        ),
        SpecEntry(
            title = "I2CP & SAM v3.1 (External I2P Router)",
            version = "I2CP v0.9.63 (0x2A) + SAM v3.1",
            scope = "External i2pd / I2P Java Router Link",
            url = "https://geti2p.net/spec/i2cp",
            details = "Connects strictly to an external user-managed i2pd or I2P Java router (no bundled router inside RC). Implements I2CP 0x2A handshake, Mapping codec, CreateSession/SessionStatus, GetDate/SetDate clock-skew probe, GetBandwidthLimits, Disconnect, DestLookup, HostLookup/HostReply, plus SAM v3.1 HELLO/NAMING/SESSION/STREAM framing.",
            inputs = "I2CP & SAM endpoint configuration, router probe requests",
            outputs = "External i2pd / I2P Java router",
            bridges = "Loopback / LAN TCP (I2CP 127.0.0.1:7654, SAM 127.0.0.1:7656)",
        ),
        SpecEntry(
            title = "I2P BitTorrent Extensions",
            version = ".b32.i2p & 32-byte Compact Peers",
            scope = "Strictly Isolated Anonymous Torrent Engine",
            url = "https://geti2p.net/spec/b32encrypted",
            details = "Separate storage (i2p_torrents_v1.json) and strict tracker guard rejecting any non-.i2p/.b32.i2p tracker even when I2P-Only Mode is OFF. Decodes RFC 4648 Base32 .b32.i2p destinations and 32-byte SHA-256 compact peer hashes exclusively through the router HTTP proxy (default 127.0.0.1:4444) with zero clearnet fallback.",
            inputs = "I2P Magnet URIs, .torrent files, QR codes, JSON import/export",
            outputs = "i2pd / I2P Java HTTP Proxy & Multimedia Center Library",
            bridges = "I2P HTTP Proxy (127.0.0.1:4444) + I2CP (127.0.0.1:7654)",
        ),
        SpecEntry(
            title = "Android Security & Quick Settings APIs",
            version = "TileService / BiometricPrompt / PBKDF2",
            scope = "Emergency Kill Switch, App Lock & Quick Tiles",
            url = "https://developer.android.com/reference/android/service/quicksettings/TileService",
            details = "3 Quick Settings Tiles (RC Kill, RC Remote, FCast/Media), optional persistent foreground Kill Guard notification (specialUse), salted PBKDF2-HMAC-SHA256 PIN lock with constant-time compare, and native Android BiometricPrompt.",
            inputs = "Quick Settings Tiles, Notification action, Panic button, PIN/Biometric",
            outputs = "Local app security & session teardown",
            bridges = "Android System UI & Biometric hardware",
        ),
        SpecEntry(
            title = "RFB 3.8 / VNC (Remote Framebuffer)",
            version = "RFC 6143",
            scope = "Live Remote Desktop Viewer & Cross-OS Input",
            url = "https://www.rfc-editor.org/rfc/rfc6143",
            details = "Implements ProtocolVersion handshake (RFB 003.008), SecurityType None (1) and VNC Auth DES challenge-response with bit-reversed key bytes (2), ClientInit/ServerInit parsing, SetPixelFormat (32-bpp BGRX), SetEncodings (Raw), FramebufferUpdateRequest with bounds-checked Raw rectangle decoding for live viewing, PointerEvent (type 5), KeyEvent (type 4, X11 keysyms), and ClientCutText (type 6). Passwords stay strictly in memory.",
            inputs = "Remote Desktop viewer (pinch zoom, pan, tap/double-tap/long-press), Trackpad, Mouse, Keyboard, Text",
            outputs = "Windows, Linux, macOS (Screen Sharing), Android (droidVNC-NG), Browser (noVNC)",
            bridges = "Wi-Fi & Hotspot, VPN/Tailscale/WireGuard, SSH Tunnel, USB Tethering",
        ),
        SpecEntry(
            title = "Open Sound Control (OSC)",
            version = "1.0 Specification",
            scope = "UDP Input Streaming (LAN / VPN / Internet)",
            url = "https://opensoundcontrol.org/spec-1_0.html",
            details = "Exact 4-byte null-padded OSC address patterns and type tags (i, f, s, T, F) with big-endian 32-bit ints and IEEE-754 floats over UDP (default port 9000). Dispatches /rc/remote, /rc/key, /rc/text, /rc/mouse/move, /rc/mouse/click, /rc/mouse/scroll, /rc/gamepad, and /rc/drone.",
            inputs = "Remote, Gamepad, Trackpad, Keyboard, Drone",
            outputs = "Windows, Linux, macOS, Android, TouchOSC, OBS, Godot, Unity",
            bridges = "Wi-Fi & Hotspot, VPN/WireGuard, IPv6, Internet UDP",
        ),
        SpecEntry(
            title = "libmpv Media Engine (Exempt from Spec Rule)",
            version = "dev.jdtech.mpv:libmpv:1.1.0 (arm64-v8a)",
            scope = "Built-in Audio/Video/Subtitle Player + External Chooser",
            url = "https://mpv.io/manual/stable/",
            details = "Native hardware-accelerated libmpv engine (vo=gpu, gpu-context=android, hwdec=mediacodec) for local files, Media Library, streams, and incoming FCast v4 media, with automatic Android MediaPlayer/VideoView fallback and one-tap External Player handoff (is.xyz.mpv or system chooser).",
            inputs = "Local files, Media Library, Streams, FCast v4 Receiver, .srt/.vtt/.ass, mpv.conf",
            outputs = "On-device playback or external Android media player",
            bridges = "Local storage, HTTP/HTTPS streams, FCast v4",
        ),
        SpecEntry(
            title = "NFC Forum NDEF Specification",
            version = "NDEF v1.0 (RTD_URI / RTD_TEXT)",
            scope = "Zero-Friction Tap Pairing & Tag Write",
            url = "https://nfc-forum.org/build/specifications",
            details = "Foreground Reader Mode reading & writing standard NDEF URI and UTF-8/UTF-16 Text records for rc://connect, fcast://r/, magnet:, and HTTP casting links.",
            inputs = "NFC tag taps, Write RC / FCast link action",
            outputs = "NFC-equipped Android phones & writable NDEF tags",
            bridges = "NFC (Hardware)",
        ),
        SpecEntry(
            title = "Consumer Infrared (IR Blaster)",
            version = "NEC / NEC-Ext / Samsung32 / Sony SIRC / RC-5 / Pronto Hex",
            scope = "Line-of-Sight Universal TV Remote",
            url = "https://developer.android.com/reference/android/hardware/ConsumerIrManager",
            details = "Encodes carrier-modulated pulse-width timing patterns (36–40 kHz) for LG, Samsung, Sony, Philips RC-5, and generic NEC TVs plus raw Pronto Hex (`0000`) bursts through ConsumerIrManager.",
            inputs = "Remote buttons (Power, D-Pad, VOL/CH, Media, 0–9, Color), Pronto Hex",
            outputs = "Infrared-controlled TVs, set-top boxes, receivers & projectors",
            bridges = "IR Blaster / Infrared (Hardware)",
        ),
        SpecEntry(
            title = "DLNA / UPnP AV 1.0",
            version = "SSDP + SOAP AVTransport:1 / RenderingControl:1",
            scope = "Additional Casting Protocol #1",
            url = "https://openconnectivity.org/developer/specifications/upnp-resources/upnp/",
            details = "Multicast SSDP discovery (239.255.255.250:1900), safe same-host controlURL validation, XML entity escaping, SetAVTransportURI (DIDL-Lite), Play, Pause, Stop, Seek, and SetVolume.",
            inputs = "Stream URLs, Local media, Screen mirror HLS",
            outputs = "Smart TVs, Kodi, VLC, Xbox, PlayStation & DLNA renderers",
            bridges = "Wi-Fi & Hotspot, USB Tethering (IP)",
        ),
        SpecEntry(
            title = "DIAL (Discovery and Launch)",
            version = "v2.2.1 (SSDP + REST)",
            scope = "Additional Casting Protocol #2",
            url = "http://www.dial-multiscreen.org/dial-protocol-specification",
            details = "Discovers Smart TVs via SSDP urn:dial-multiscreen-org:service:dial:1, validates same-host Application-URL, queries app status, launches (POST), and stops (DELETE) apps such as YouTube, Netflix, Plex, and Kodi.",
            inputs = "TV App launch & stop controls",
            outputs = "Smart TVs & streaming sticks supporting DIAL",
            bridges = "Wi-Fi & Hotspot",
        ),
        SpecEntry(
            title = "HLS (HTTP Live Streaming)",
            version = "RFC 8216",
            scope = "Additional Casting Protocol #3",
            url = "https://www.rfc-editor.org/rfc/rfc8216",
            details = "Generates RFC 8216 #EXTM3U / #EXT-X-VERSION:3 live sliding-window playlists (/mirror.m3u8) with rolling MPEG-TS segments (/mirror/seg_<n>.ts) and validates remote/VOD .m3u8 playlists.",
            inputs = "Screen Mirroring, .m3u8 playlists",
            outputs = "Safari, Chrome, Smart TVs, DLNA renderers, mpv & Android VideoView",
            bridges = "Wi-Fi & Hotspot, USB Tethering (IP)",
        ),
        SpecEntry(
            title = "PKZIP + Zip64 + Split-Zip & POSIX USTAR TAR / GZIP",
            version = "APPNOTE 6.3.10 + RFC 1952",
            scope = "File Manager & Multi-Part Archive Combiner/Extractor",
            url = "https://pkware.cachefly.net/webdocs/casestudies/APPNOTE.TXT",
            details = "Full ZIP inspect/verify/create/extract plus dedicated multi-part combining: strips PK\\x07\\x08 spanning marker on .z01+.zip and rewrites Central Directory local-header offsets, disk numbers, EOCD & Zip64 EOCD offsets; also merges sequential .zip.001, .7z.001, .tar.001, and .part1.rar sets with missing-part detection, Zip-Slip path containment, and Zip-Bomb size limits.",
            inputs = "Local files, SAF picks, .zip/.tar/.tgz/.gz, .z01+.zip, .001, .part1 sets",
            outputs = "RC File Manager workspace, Media Library, Torrent imports & External Share",
            bridges = "Local App Storage & Android SAF",
        ),
        SpecEntry(
            title = "Reticulum Network Stack (RNS)",
            version = "External Shared Instance (HDLC TCP)",
            scope = "Decoupled Reticulum Suite Transport",
            url = "https://reticulum.network/manual/reference.html",
            details = "Client-only connection to an external user-managed Reticulum Shared Instance (no embedded daemon or CLI tools). Implements HDLC 0x7E framing with async IO writer queue, Channel envelopes (>HHH), Buffer StreamDataMessage (SMT_STREAM_DATA 0xFF00 with safe compressed-frame guard), Link 3-byte MTU/Mode signalling (LINKREQUEST 64B + 3B / LRPROOF 96B + 3B), received peer ratchet tracking (30d expiry / 512 history), encrypted multi-identity management, live announce feed, and Network Map.",
            inputs = "Shared Instance host:port, Announces, Links, Streams",
            outputs = "External Reticulum Shared Instance daemon",
            bridges = "Loopback / LAN TCP (default 127.0.0.1:37428)",
        ),
        SpecEntry(
            title = "LXMF & LXST (Lightweight Extensible Message / Streaming)",
            version = "MessagePack (integer map keys preserved)",
            scope = "Unified Chat, Propagation Nodes & Voice Calling",
            url = "https://github.com/markqvist/LXMF",
            details = "Binary MessagePack encoder/decoder preserving integer map keys, direct & propagation-node delivery, interactive FIELD_REACTION (0x40) tap-backs, Sideband FIELD_COMMANDS (0x09 cmd 0x01 telemetry request) & FIELD_RESULTS (0x0A), telemetry/stream parsing, editable/deletable threads, contacts, dialer, call history, Codec2/Opus/Raw voice profiles, and looping incoming call ringtone.",
            inputs = "Messages, Reactions, Commands, Voice calls, Propagation Nodes",
            outputs = "LXMF/LXST peers & propagation nodes",
            bridges = "External Reticulum Shared Instance",
        ),
        SpecEntry(
            title = "Micron Markup (.mu) & NomadNet",
            version = "Native AST Parser (Zero HTML / JS / WebView)",
            scope = "Decentralized Page Browser & Resource Transfers",
            url = "https://github.com/markqvist/NomadNet",
            details = "Renders pure Micron (.mu) pages natively in Compose with zero HTML, JavaScript, or WebView. Supports regular & private tabs, bookmarks, trust pin key-change alerts, live /file/ Resource transfer progress with cancel/retry, offline saved pages, history, downloads, find in page, source view, and .mu import/export.",
            inputs = ".mu files, NomadNet node addresses, Resource transfers",
            outputs = "Native Compose Micron viewport",
            bridges = "External Reticulum Shared Instance & Local .mu files",
        ),
        SpecEntry(
            title = "RRC, PartyLine, Radio-LXST & RetiBBS",
            version = "Open Reticulum Community Protocols",
            scope = "Modular Social, Voice, Radio & BBS Suite",
            url = "https://github.com/fr33n0w/radio-lxst",
            details = "Independent modules inside the Hamburger menu: RRC hubs & normalized rooms, PartyLine group voice rooms (mute/deafen/PTT), Radio-LXST streaming & broadcasting (URL/folder/live mic), and RetiBBS boards/posts/single replies with JSON & .mu export.",
            inputs = "Chat messages, Voice/PTT, Audio streams, BBS posts",
            outputs = "Reticulum hubs, rooms, radio listeners & BBS nodes",
            bridges = "External Reticulum Shared Instance",
        ),
        SpecEntry(
            title = "Open Geospatial Grids & MBTiles 1.3",
            version = "WGS84 / IARU QTH / OLC / NGA.STND.0037 / MBTiles 1.3",
            scope = "Offline Coordinates & Tile Maps",
            url = "https://github.com/mapbox/mbtiles-spec/blob/master/1.3/spec.md",
            details = "Pure offline coordinate conversion between WGS84, Maidenhead QTH Locator, Open Location Code (Plus Code), UTM (with Norway/Svalbard zone rules), and MGRS (1m precision). Includes a read-only SQLite MBTiles 1.3 metadata and tile reader with spec-compliant XYZ-to-TMS row flipping.",
            inputs = "WGS84 latitude/longitude, local .mbtiles SQLite archives",
            outputs = "Formatted grid references & offline raster/vector map tiles",
            bridges = "Offline device storage & LXMF telemetry summaries",
        ),
    )
}
