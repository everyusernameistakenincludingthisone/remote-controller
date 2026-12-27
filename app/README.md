# RC

**RC** is a universal remote controller, integrated multimedia center, and decoupled Reticulum communication suite for Android (`arm64-v8a`), built on a pure `#000000` AMOLED Material 3 Expressive interface with 6 customizable accents (`Cyan`, `Red`, `Yellow`, `Pink`, `Green`, `Purple`).

## Architecture Overview

### 1. RC Core (Controllers & Bridges)
- **Single-page fixed controllers** on pure black in both Portrait and Landscape (no scrolling, no clutter, drag-to-reposition & resize edit mode with separate saved Portrait and Landscape layouts):
  - Remote Controller (Swipe Touchpad or D-Pad)
  - Mouse & Keyboard (W3C KeyboardEvent codes & HID usages)
  - Trackpad (relative deltas & wheel)
  - Gamepad / Controller / Joystick (Standard, Retro, Racing)
  - Drone Controller (MAVLink)
- **Hardware & Software Bridges**:
  - Bluetooth HID Device Profile 1.1.1 (USB HUT 1.6 composite descriptor)
  - Wi-Fi & Hotspot (`RFC 6455` WebSocket + UDP `rc.v1`)
  - Wi-Fi Aware (NAN 4.0) & Wi-Fi Direct (P2P)
  - USB Type-C (Accessory / Tethering)
  - NFC (`NDEF v1.0` URI/Text pairing & tag write)
  - Consumer IR Blaster (NEC / Samsung32 / Sony SIRC / RC-5 / Pronto Hex)
  - Remote Desktop (`RFB 3.8 / VNC`, RFC 6143)
  - Open Sound Control (`OSC 1.0`)

### 2. Unified Multimedia Center (`Media` tab)
- **Hub**: Mixed live Cast strip, Continue Watching shelf, strictly separated BitTorrent & Private I2P cards, storage overview, and quick actions.
- **Files**: Full Android storage manager with Library badges, resume progress bars, multi-part/split ZIP combiner & extractor (PKZIP/Zip64 `.z01+.zip` and `.001`), checksums, and text editor.
- **Library**: Movies, Series, Songs, Albums, Videos, Photos, Streams, and Received items.
- **Player**: Built-in real `libmpv` (explicitly exempted from open-spec requirement) with Android Player and External Player options.
- **Casting**:
  - **FCast v4** (sender + receiver, media, screen mirroring, live playback controls)
  - **3 Additional Open Protocols**: DLNA/UPnP AV 1.0, DIAL v2.2.1, and HLS (`RFC 8216`)
- **Torrents (Strictly Separated)**:
  - **Clearnet BitTorrent** (BEP 3, 7, 9, 10, 15, 23, 52 — hard-blocked in Private-Only Mode)
  - **Private I2P Torrents** (`.b32.i2p` / `.i2p` trackers only via external `i2pd` or I2P Java router — zero embedded router, zero clearnet fallback)

### 3. Decoupled Reticulum Communication Suite (`com.example.reticulum`)
Accessible via the Hamburger menu drawer and controlled by a single master enable/disable toggle in **Settings** (disabling or removing `com.example.reticulum` leaves RC Core untouched):
- **External Shared Instance Only**: Connects via HDLC-framed TCP (`0x7E` / `0x7D`) to a user-managed Reticulum Shared Instance (no embedded daemon, no `rnstatus`/`rnodeconf`).
- **Real Wire Primitives**: Pure-Kotlin binary **MessagePack** codec preserving integer map keys, Android Keystore **AES-256-GCM** encrypted local multi-identity key storage, and atomic JSON backup/restore.
- **10 Drawer Modules**:
  1. `Chat (LXMF + LXST)` — Unified encrypted messaging, propagation nodes, contacts, dialer, call history, voice profiles (`Codec2`, `Opus`, `Raw`), active call controls, app-wide incoming call banner, and looping bundled custom cyberpunk ringtone (`res/raw/reticulum_ringtone.mp3`) respecting Silent/Vibrate phone modes with Test Ringtone and instant stop on Answer, Decline, Hang Up, Busy, App Lock, Kill Switch, or exit.
  2. `Nomadnet` — Pure native **Micron (`.mu`)** parser & Compose renderer (**zero HTML, zero JS, zero WebView**), regular & private tabs, bookmarks, trust key pins, offline saved pages, source view, find in page, and `.mu` import.
  3. `Rrc` — Hubs (host or remote), consistently normalized rooms, participants, message search/edit/delete/clear.
  4. `PartyLine` — Group voice rooms with mute, deafen, push-to-talk, profiles, announce, and search.
  5. `Radio` (`radio-lxst`) — Listen or broadcast (stream URL, local folder, live mic), bitrate/buffer/volume/output routing, upload estimate, and favorites.
  6. `RetiBBS` — Host or remote servers, boards, posts, pinned posts, single replies, search, and Micron (`.mu`) export.
  7. `Announcement` — Live announce feed with search, aspect filters, copy, self-announce, and one-tap Chat prefill.
  8. `Network map` — Client-observed mesh graph rendered on Canvas.
  9. `Profile` — Local multi-identity management (create, rename, switch, delete keeping >= 1), QR share, public backup, and optional **per-identity PIN + biometric lock**.
  10. `Settings` — Unified Settings including Reticulum master toggle & single Shared Instance + Propagation Node connection section.

## Security & Controls
- **Block Screenshots & Recording** (`FLAG_SECURE`) optional toggle in Settings.
- **App Lock & Per-Identity Lock**: Salted PBKDF2-HMAC-SHA256 PINs + native `BiometricPrompt` with **progressive lockout** on repeated failed attempts.
- **Emergency Kill Switch**: Cuts active links, pauses torrents, stops Reticulum ringtone/calls/radio/PartyLine audio, clears unlocked identities, and disconnects Shared Instance.
- **Separate UI Scale & Text Scale** sliders in Settings.
- **Tiered Power Mode** (`Fast`, `Balanced`, `Saver`) affecting polling caps, mirroring bitrate, and reconnect backoff.
- **Movable Tabs**: Reorderable bottom navigation / rail tabs and Media Center section chips persisted across restarts.
- **Edge-Swipe Back Friendly**: Consistent `BackHandler` stack across overlays, drawers, Reticulum suite, Media Center, and RC tabs.
- **APK Share / Save** & `rc.backup.v1` JSON/QR import & export built into Settings.

## License & Protocol Note
Every protocol in RC adheres strictly to its published open specification (see the **Implemented Specifications** catalog inside Settings). Only the embedded `libmpv` player is exempted.
