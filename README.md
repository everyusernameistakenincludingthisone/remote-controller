# RC — Spec-First Universal Remote, Gamepad, Keyboard, Mouse & FCast v4

An ad-free, ARM v8 (`arm64-v8a` only) Android controller built with **Kotlin**, **Jetpack Compose**, and **Material 3 Expressive**. Every protocol, report descriptor, media cast packet, and backup envelope follows an open public specification — no bloat, no ads, no tracking, no accounts.

---

## Key Features

- **Universal Control Profiles**: Android TV / Google TV, Desktop (Linux, Windows, macOS), Web Browsers, and Android-to-Android.
- **FCast Protocol v4 (by FUTO) — Sender & Receiver**:
  - Plaintext `Version` (opcode `11`) handshake on TCP `46899` followed by **in-place TLS 1.3 upgrade** with EC P-256 self-signed certificates and **SHA-256 SPKI fingerprint (`fp`) pinning**.
  - `Flatbuf` (opcode `20`) and `Resource` (opcode `21`) binary framing with 512 KiB max packet size.
  - Strict **FCast v4 only** (rejects legacy v3 peers cleanly).
  - Built-in HTTP Range media server (`:46898`) for casting local videos, audio, and photos via the zero-permission Android Photo Picker.
  - Live **Screen Mirroring** (`MediaProjection` foreground service) to FCast receivers or any browser via `/mirror`.
  - Official `fcast://r/<base64url>` QR pairing links (create & scan).
- **2 Remote Layouts**: Classic D-Pad + Media/TV keys, and Touchpad/Scroll remote.
- **3 Gamepad Layouts (Standard, Retro, Arrows/Racing)** with a **Fullscreen Black Landscape Mode**, auto-hiding top bar (swipe down or tap top handle to switch modes, drag/resize, lock, or exit), and independent saved coordinates per style.
- **Trackpad + Scroll Wheel + Keyboard**: W3C Pointer Lock 2.0 relative deltas, dedicated clearly labeled Scroll wheel strip, W3C UI Events `code`/`key`, sticky modifiers, and full text dispatch.
- **QR Codes Everywhere (Offline ZXing + CameraX + Photo Picker)**:
  - FCast v4 Receiver QR (`fcast://r/<base64url>`) — create & scan with certificate pinning.
  - Screen Mirror Viewer QR (`http://<ip>:46898/mirror`).
  - Browser Companion Dashboard QR (`http://<ip>:8765`).
  - Backup Export/Import QR (`rc://backup/<base64url>`, GZIP-compressed) — create & scan.
- **Spec-Structured Import & Export (`rc.backup.v1`)**:
  - JSON Schema Draft 2020-12 envelope supporting **Full Backup**, **Gamepad Layouts Only**, or **Settings Only**.
  - Protected with a **SHA-256 integrity checksum** (constant-time comparison) and strict bounds clamping.
  - Export via **Save to Device** (SAF), **Share** (Quick Share, WhatsApp, Drive via `FileProvider`), or **QR Code**.
  - Import via **Open File**, **Scan QR**, or **Paste JSON / Link**.
- **Share App & Export APK**: Send the installed `arm64-v8a` APK directly through Quick Share, WhatsApp, or save it to device storage from **Settings & Specs**.
- **Material 3 Expressive UI**: Light, Dark (pure `#000000` AMOLED), and System modes with 6 live accent palettes (`Cyan`, `Red`, `Yellow`, `Pink`, `Green`, `Purple`), responsive phone/tablet layouts (`NavigationBar` / `NavigationRail`), and a small, centered, non-zoomed cyan adaptive launcher icon.

---

## Implemented Specifications

| Area | Specification | Reference |
| --- | --- | --- |
| Media Casting & Mirroring | **FCast Protocol v4** (TLS 1.3 upgrade, `fp` pinning, op `20`/`21`, `fcast://r/` QR, v4-only) | <https://docs.fcast.org> |
| Android TV / Google TV | **Android TV Remote Protocol v2** (Mutual TLS 6467 PIN pairing, Protobuf 6466) | <https://github.com/tronikos/androidtvremote2> |
| Zero-Install HID | **Bluetooth HID Profile (HIDP) 1.1.1** (`SUBCLASS1_COMBO`, API 28+) | <https://www.bluetooth.com/specifications/specs/human-interface-device-profile-1-1-1/> |
| Composite Descriptor | **USB HID Usage Tables (HUT) 1.6** — Report IDs `0x01`–`0x04` (Keyboard, Mouse, Consumer, Gamepad) | <https://usb.org/hid> |
| Web Gamepad | **W3C Gamepad API** (Standard Mapping) | <https://www.w3.org/TR/gamepad/> |
| Web Trackpad | **W3C Pointer Lock 2.0** | <https://www.w3.org/TR/pointerlock-2/> |
| Web Keyboard | **W3C UI Events KeyboardEvent** (`code` & `key`) | <https://www.w3.org/TR/uievents-code/> |
| LAN / Browser Companion | **RFC 6455 WebSocket** (`:8765`) + UDP `rc.v1` (`:8766`) | <https://datatracker.ietf.org/doc/html/rfc6455> |
| Proximity P2P | **Wi-Fi Aware (NAN 4.0)** (`rc_input_v1`) | <https://www.wi-fi.org/discover-wi-fi/wi-fi-aware> |
| Router-Free P2P | **Wi-Fi Direct (`WifiP2pManager`)** | <https://www.wi-fi.org/discover-wi-fi/wi-fi-direct> |
| Backup Format | **JSON Schema Draft 2020-12** (`rc.backup.v1` + SHA-256) | <https://json-schema.org/draft/2020-12/schema> |

> **FCast v4 binary schema note:** RC performs the real v4 plaintext `Version` handshake, strict TLS 1.3 upgrade with EC P-256 SPKI fingerprint pinning, real `fcast://r/` QR URL encoding/decoding, and real 512 KiB `OP_FLATBUF` (`20`) / `OP_RESOURCE` (`21`) framing while rejecting legacy v3 peers. Because upstream `fcast.fbs` union enum IDs are maintained on FUTO's repository (`gitlab.futo.org/videostreaming/fcast`), RC currently packs `Packet { msg_type, msg { payload } }` using genuine FlatBuffers wire layout; you can drop in `flatc --kotlin`-generated bindings from upstream `fcast.fbs` if strict cross-binary union-ID matching is required for a specific receiver build.

---

## How to Connect

### 1. Bluetooth HID (Linux, Windows, macOS, TV, Android — No Companion App)
1. Pair your phone to the target device in Android Bluetooth settings.
2. Open **Connect → Bluetooth HID Device → Enable HID**.
3. Tap the paired host in the list. Your phone now acts as a standard Keyboard, Mouse, Consumer TV Remote, and Gamepad.

### 2. Android TV / Google TV over Wi-Fi (ATV Remote v2)
1. Connect both devices to the same Wi-Fi/hotspot.
2. Open **Connect → Scan LAN** (or enter the TV IP and tap **Pair TV v2**).
3. Enter the 6-character hex PIN shown on the TV screen.

### 3. Browser Companion & Android-to-Android over Wi-Fi / Hotspot
1. Open **Connect → Browser Companion & Receiver Server** and toggle it **On**.
2. Tap the **QR icon** next to the displayed `http://<ip>:8765` URL and open it on any browser, TV, or second Android device.
3. For Android-to-Android without a router, use **Wi-Fi Direct (P2P)** or **Wi-Fi Aware (NAN 4.0)** directly in the Connect tab.

### 4. FCast v4 Casting & Screen Mirroring
1. Open the **Cast** tab.
2. **Send:** Pick a discovered receiver (mDNS `_fcast._tcp.`), tap **Scan QR** for an `fcast://r/...` code (pins the receiver's TLS 1.3 key), or enter its IP manually.
3. Cast a local Video/Audio/Photo, stream an `http://` or `https://` URL, or tap **Mirror This Screen**.
4. **Receive:** Toggle **This Device as Receiver** on and tap the **QR icon** to share your `fcast://r/...` pairing link.

---

## Architecture & Security Highlights

- **ARM v8 Only**: `abiFilters += listOf("arm64-v8a")` keeps APK size small and targets modern 64-bit Android devices.
- **Zero Broad Storage Permissions**: Uses Android Photo Picker (`PickVisualMedia`), Storage Access Framework (`CreateDocument` / `OpenDocument`), and a restricted `FileProvider` confined to `cacheDir/share/`.
- **Hardened Local Servers**:
  - `FCastMediaServer` enforces socket timeouts, header counts/lengths, CRLF-safe MIME types, full byte-skip loops, strict HTTP `416` Range validation, `X-Content-Type-Options: nosniff`, bounded in-memory media entries (max 32), and clean stream shutdown on release.
  - `LanAndWebCompanion` enforces header limits, RFC 6455 key length checks, strict EOF & negative-length frame rejection, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, and safe `textContent` DOM updates in the companion dashboard.
  - Receiver `WebView` disables JavaScript, file access, and content access.
  - FCast v4 validates URLs to `http://`/`https://` and verifies pinned SPKI SHA-256 fingerprints with constant-time comparison (`MessageDigest.isEqual`).
  - `BackupManager` enforces a 1 MiB cap (including during GZIP decompression), validates `format`/`schemaVersion`, verifies SHA-256 integrity, and clamps every imported parameter.
- **Zero Ads / Zero Tracking / Zero Dynamic Code Loading**.

---

## Building & GitHub Actions Releases

### Local Build & Tests
```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

### Automated APK Releases on GitHub
The included workflow [`.github/workflows/release-apk.yml`](.github/workflows/release-apk.yml) automatically:
1. Runs unit tests (`:app:testDebugUnitTest`).
2. Builds the `arm64-v8a` APK (`assembleRelease` when signing secrets are configured, or `assembleDebug` fallback so your first push succeeds out of the box).
3. Computes `SHA256SUMS.txt`.
4. Uploads build artifacts and publishes the APK directly to **GitHub Releases** on every push to `main`/`master`, tag `v*`, or manual trigger.

To enable **signed release APKs**, add these repository secrets under **Settings → Secrets and variables → Actions**:
- `KEYSTORE_BASE64` — base64-encoded contents of your `.jks` keystore (`base64 -w0 my-upload-key.jks`)
- `STORE_PASSWORD` — keystore password
- `KEY_PASSWORD` — upload key password
