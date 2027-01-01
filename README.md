<div align="center">

<img src="scripts/galaxdeck_cover.png" width="100%" alt="GalaxDeck — Connect your Samsung Galaxy or Android phone to your Mac wirelessly" />

<br />

<img src="scripts/galaxdeck_icon_master.png" width="84" height="84" alt="GalaxDeck App Icon" />

# GalaxDeck

**Use your Samsung Galaxy or Android phone and your Mac as one seamless workspace — no cables required.**

Run **Samsung DeX on Mac** in a smooth, resizable desktop window. Send photos and files back and forth like **AirDrop for Android**. Stream sound between your Mac and phone over Wi-Fi. Read phone notifications, reply to messages, auto-copy 2FA login codes, and turn your phone into a wireless Mac trackpad and webcam.

<p>
  <a href="https://github.com/AimenSayoud/galaxdeck/releases/latest/download/GalaxDeck-macOS.zip">
    <img src="https://img.shields.io/badge/Download_for_macOS-(ZIP)-0ea5e9?style=for-the-badge&logo=apple&logoColor=white" alt="Download GalaxDeck for macOS" />
  </a>
  <a href="https://github.com/AimenSayoud/galaxdeck/releases/latest/download/GalaxDeck-Android.apk">
    <img src="https://img.shields.io/badge/Download_for_Android-10%2B_(APK)-16a34a?style=for-the-badge&logo=android&logoColor=white" alt="Download GalaxDeck Android APK" />
  </a>
  <a href="https://galaxdeck.vercel.app">
    <img src="https://img.shields.io/badge/Website-galaxdeck.vercel.app-1e293b?style=for-the-badge" alt="GalaxDeck Website" />
  </a>
</p>

[Download Releases](https://github.com/AimenSayoud/galaxdeck/releases/latest) · [Why GalaxDeck?](#what-problems-does-galaxdeck-solve) · [Screenshots](#app-screenshots) · [Easy Setup](#getting-started-in-3-minutes) · [FAQ](#frequently-asked-questions) · [For Developers](#for-developers--power-users)

![macOS 14+](https://img.shields.io/badge/macOS-14%2B-0f172a?style=flat-square)
![Android 10+](https://img.shields.io/badge/Android-10%2B-166534?style=flat-square)
![One UI 8 DeX](https://img.shields.io/badge/Samsung%20DeX-One%20UI%208%2B-1d4ed8?style=flat-square)
![Swift 6](https://img.shields.io/badge/Swift-6%20%2F%20SwiftUI-c2410c?style=flat-square)
![Kotlin Multiplatform](https://img.shields.io/badge/Kotlin%20Multiplatform-Compose-6d28d9?style=flat-square)

</div>

---

## What Problems Does GalaxDeck Solve?

If you use a **Samsung Galaxy** or **Android phone** with a **Mac**, you probably miss the seamless features Apple gives iPhone users — and Samsung discontinued the official *DeX for PC* app. **GalaxDeck** bridges that gap in one lightweight Mac menu bar app and a matching Android app.

| Everyday Problem | How GalaxDeck Solves It | Needs a Cable? |
|---|---|---|
| **"I want Samsung DeX on my Mac screen"** | Opens Samsung DeX (One UI 8+) in a crisp, resizable 60 FPS desktop window on macOS — with a floating sidebar, window snapping, and an app switcher | USB once, then **Wi-Fi** |
| **"There is no AirDrop between Android and Mac"** | Drag files or folders onto the Mac menu bar to send them to your phone, or share directly from **Samsung My Files** and **Gallery** straight to `~/Downloads` — with live progress, speed, ETA, cancel, and retry | **No** (works over Wi-Fi) |
| **"I want to hear my Mac on my phone headphones"** | Streams Mac system sound straight to your phone over Wi-Fi (works with BlackHole 2ch or built-in Mac audio capture), and lets you use your phone as a Mac microphone or voice memo recorder | **No** for Mac → Phone |
| **"I keep grabbing my phone for texts and 2FA codes"** | Shows Android notifications right on your Mac so you can reply inline, and automatically copies incoming 2FA verification codes to your Mac clipboard | **No** (works over Wi-Fi) |
| **"Copy-pasting between phone and Mac is tedious"** | Two-way **text and image clipboard sync** plus clipboard history, plus one-click **Send Browser Tab** from Safari, Chrome, Arc, or Brave to your phone | **No** (works over Wi-Fi) |
| **"I want to control my Mac from across the room"** | Turns your phone into a **multi-touch wireless trackpad, keyboard, and quick-action remote** (lock Mac, launch apps, snap windows, run fingerprint-protected shortcuts) | **No** (works over Wi-Fi) |
| **"I'm away from home Wi-Fi on 5G"** | Optional **Remote Link** uses an encrypted Cloudflare tunnel (`wss://`) so your phone stays connected to your Mac for clipboard, notifications, commands, and status anywhere | **No** (works over 5G / Wi-Fi) |
| **"I'm screen-sharing and don't want private alerts popping up"** | One tap or **`⌘⇧P`** enables **Privacy Shield** to pause mirrored phone notifications and clipboard popups during meetings or demos | **No** |

> **Works on more than Samsung:** Every wireless continuity feature (file drops, audio streaming, notifications, 2FA autofill, clipboard sync, trackpad, macros, and remote link) works on **any Android 10+ phone**. Samsung DeX desktop mode requires a Samsung Galaxy device with DeX support.

---

## App Screenshots

## App Screenshots

> All screenshots below use clean demo data — no real IP addresses, device serials, or pairing QR codes are shown.

<table>
  <tr>
    <td align="center" width="50%">
      <img src="docs/assets/screenshots/macos-cockpit.png" alt="GalaxDeck macOS Cockpit tab showing connection status, live file transfer progress, Quick Actions, and Audio routing" width="100%" />
      <br /><strong>Cockpit</strong> — Live transfers, Quick Actions, &amp; Audio routing
    </td>
    <td align="center" width="50%">
      <img src="docs/assets/screenshots/macos-display.png" alt="GalaxDeck macOS Display tab with One UI 8 Optimal preset, Flex Display, H.265 60 FPS stream settings, and Android 16 Desktop window snapping" width="100%" />
      <br /><strong>Display &amp; DeX</strong> — Flex Display, H.265 60 FPS, &amp; window snapping
    </td>
  </tr>
  <tr>
    <td align="center" width="50%">
      <img src="docs/assets/screenshots/macos-audio.png" alt="GalaxDeck macOS Duplex Audio Console with Mac-to-Phone streaming, Phone Mic input, BlackHole 2ch, System Mix, and monitor output controls" width="100%" />
      <br /><strong>Duplex Audio Console</strong> — Mac ↔ Phone Wi-Fi &amp; USB audio
    </td>
    <td align="center" width="50%">
      <img src="docs/assets/screenshots/macos-settings.png" alt="GalaxDeck macOS Settings tab with privacy-redacted QR pairing preview, automation toggles, global hotkeys, and network configuration" width="100%" />
      <br /><strong>System &amp; Automation</strong> — Toggles, hotkeys, &amp; Cloudflare Remote Link
    </td>
  </tr>
  <tr>
    <td align="center" colspan="2">
      <img src="docs/assets/screenshots/macos-dex-sidebar.png" alt="GalaxDeck floating DeX sidebar showing the Fullscreen Pill, Collapsed Rail, and Expanded Control Center drawer" width="72%" />
      <br /><strong>Floating DeX Sidebar</strong> — Fullscreen Pill, Collapsed Rail, &amp; Expanded Control Center
    </td>
  </tr>
</table>

---

## How Everything Fits Together

### 1. Everyday Wireless Mode (No Cable, No USB Debugging)
Install both apps, scan the **QR code** once, and you are connected. Your phone remembers your Mac and automatically reconnects over Wi-Fi (or optional encrypted **Remote Link** when you switch to 5G/mobile data).

- **Send & Receive Files**: Drag files or folders onto the GalaxDeck menu bar icon, drop files into the optional **Drop Folder**, or share from **Samsung My Files / Gallery** straight to your Mac's `Downloads` folder. Large folders are zipped automatically, and both apps show live progress bars, transfer speed, ETA, cancel buttons, and *"Waiting for Wi-Fi"* status.
- **Notifications & 2FA Codes**: Mirrors phone notifications to native macOS banners with inline replies. Incoming one-time login codes (OTP) are copied automatically so you can just press **`⌘V`**. On Android, the built-in **Notification Center** lets you quiet specific apps, pause alerts in Quiet Mode, or toggle connection/transfer/audio notifications.
- **Live Clipboard & Tab Handoff**: Copy a link, text, or image on one device and paste it on the other. Push the active tab from Safari, Chrome, Arc, or Brave directly to your phone.
- **Wireless Trackpad & Quick Remote**: Move the Mac cursor, scroll, right-click, drag, type text, use Mac shortcuts (`⌘C`, `⌘V`, `⌘Z`, Spotlight, Mission Control, switch Spaces), snap Mac windows, launch apps, or lock your Mac — with **fingerprint / biometric lock** available for custom macro scripts.
- **Audio Console**: Stream Mac system audio to your phone over Wi-Fi, send your **Phone Mic** or **Phone Playback Audio** back to your Mac, play a built-in **440 Hz test tone** for instant setup checks, and rely on automatic **Feedback Loop Guard** protection so audio never echoes.
- **Smart Route Finder**: Click **Routes** or **Find Best** to see every available connection (USB, Phone Wi-Fi, Hotspot, Manual IP, Wireless Debugging, or Tailscale) tested with live latency and automatically choose the fastest path.
- **Quick Settings Tile**: Add the **GalaxDeck tile** to your Android pull-down shade for one-tap control.

### 2. Full Samsung DeX Mode on macOS (USB or Wireless Wi-Fi)
When connected over **USB**, **mobile hotspot**, **home Wi-Fi**, or **Tailscale** with Wireless Debugging enabled, GalaxDeck unlocks the complete desktop experience:

- **Smooth, Resizable 60 FPS Window**: Streams One UI 8+ / Android DeX using `H.265` with **Flex Display** — resize the Mac window freely and DeX adapts live without restarting.
- **Floating Sidebar & Fullscreen Pill**: A sleek frosted-glass control rail lets you **Snap Left ½**, **Snap Right ½**, **Maximize**, **Pull Phone App** into DeX, **Zoom In / Zoom Out**, capture screenshots, or collapse down to a tiny draggable **battery pill** while fullscreen.
- **Live Running DeX Apps Switcher**: See which Android apps are open in DeX right now and jump between them or close them from the macOS sidebar.
- **Standalone App Windows & Mini Sidecar**: Pop any phone app out into its own Mac window, or pin a compact floating portrait sidecar in the corner of your screen.
- **Phone Camera / Studio Webcam & Voice Memo**: Use your phone's rear or front camera as a crisp 1080p60 borderless window on your Mac, or record quick voice memos straight from your phone mic.
- **Mount Phone Storage in Finder**: One click mounts your phone's `/sdcard` right inside **macOS Finder** (via secure localhost WebDAV), and the optional **Finder Quick Action** adds right-click **Send to Samsung Galaxy** for any file or APK.
- **Battery, Thermal & Bitrate Guards**: Watches phone temperature and latency, automatically steps down bitrate if things get warm or congested, and keeps your open DeX apps alive across window closes if you enable **Keep Apps**.
- **Guided USB Recovery**: If your phone restarts overnight and disables wireless debugging or changes its Wi-Fi IP, GalaxDeck spots the problem, asks you to plug in USB once, re-enables wireless mode, remembers the new address, and resumes automatically.

### 3. Stay Connected Away From Home (Optional Remote Link)
Enable **Remote Link** (requires `cloudflared` via Homebrew) to reach your Mac from cellular/5G networks without opening router ports:
- **Zero-setup Quick Tunnel**: Starts an encrypted `wss://` Cloudflare tunnel automatically, reconnects on drops, and pushes the live address straight to your paired phone.
- **Permanent Named Tunnel (Optional)**: Enter your own Cloudflare tunnel hostname and token in **Settings** for a permanent URL that never changes. The token is passed securely via environment variable (`TUNNEL_TOKEN`), never as a visible command-line flag.
- **Smart Wi-Fi Priority**: When you return home, GalaxDeck automatically prefers your faster direct Wi-Fi or USB connection over the remote tunnel.

---

## Keyboard Shortcuts (macOS)

| Shortcut | Action |
|---|---|
| **`⌘⇧D`** | Launch or focus Samsung DeX |
| **`⌘⇧S`** | Capture an instant DeX screenshot to `~/Downloads` and clipboard |
| **`⌘⇧P`** | Toggle **Privacy Shield** (pause mirrored notifications & clipboard popups) |
| **`⌘⇧L`** | Lock / sleep Mac display |

---

## Getting Started in 3 Minutes

### What You Need
- **Mac**: macOS 14 (Sonoma) or newer (Apple Silicon or Intel).
- **Phone**: Android 10 or newer (Samsung Galaxy needed only for DeX desktop mode).
- **Free Mac helper tools**: `android-platform-tools` and `scrcpy` (installed in one Homebrew command below). Optional: `cloudflared` for Remote Link over 5G, and **BlackHole 2ch** if you prefer virtual-cable audio capture.

### Step 1: Install the Apps (Recommended)

1. Download both apps:
   - [Download GalaxDeck for macOS (.zip)](https://github.com/AimenSayoud/galaxdeck/releases/latest/download/GalaxDeck-macOS.zip)
   - [Download GalaxDeck for Android (.apk)](https://github.com/AimenSayoud/galaxdeck/releases/latest/download/GalaxDeck-Android.apk)
   - Or browse all releases and checksums on the [Releases page](https://github.com/AimenSayoud/galaxdeck/releases/latest).
2. Open **Terminal** on your Mac and install the helper tools:
   ```bash
   brew install android-platform-tools scrcpy
   ```
   *(Optional, for Remote Link over 5G: `brew install cloudflared`)*
3. Unzip `GalaxDeck-macOS.zip`, drag **`GalaxDeck.app`** into **Applications**, and open it. You will see the GalaxDeck icon in the top-right macOS menu bar.
4. Install `GalaxDeck-Android.apk` on your phone (or run `adb install -r GalaxDeck-Android.apk`).

### Step 2: Pair Once with the QR Code

1. Click the GalaxDeck icon in your Mac menu bar → **System** tab (or click **Big QR**).
2. Open **GalaxDeck** on your phone → **Connect** tab → scan the QR code on your Mac screen.
3. Done! Your phone and Mac remember the pairing and reconnect automatically from then on.

> **Tip:** Only click **New Token** inside the QR pairing window if you want to disconnect previously paired phones. Keeping the same token lets your phone reconnect seamlessly after sleep or switching between Wi-Fi and 5G.

### Step 3: Optional — Turn On Samsung DeX Mode (First-Time USB Setup)

1. Open **Settings → About phone → Software information** on your Samsung Galaxy or Android phone, and tap **Build number** seven times until you see *"Developer mode has been enabled"*.
2. Go back to **Settings → Developer options** and turn on **USB debugging** (and **Wireless debugging** if available).
3. Plug your phone into your Mac with a **USB data cable** (not a charge-only cable), unlock your phone, and tap **Allow** on *"Allow USB debugging?"* (check **Always allow from this computer** so you only do this once).
   - *Tip:* If your Mac doesn't spot the phone right away, unplug/replug the cable and run `adb devices` in Terminal — you should see your device listed as `device`.
4. Click **Launch DeX** in the GalaxDeck **Cockpit**. GalaxDeck can also enable Wireless ADB (`adb tcpip 5555`) so you can unplug the cable and keep using DeX over Wi-Fi.
5. Resize the window freely, use the floating sidebar on the edge, and enjoy DeX on your Mac.

> Remember: QR-paired continuity features (file drops, Mac-to-phone audio, notifications, 2FA autofill, clipboard sync, trackpad, and Remote Link) work independently without USB debugging or ADB.

### macOS & Android Permissions Explained

GalaxDeck only asks for permissions that directly power features you choose to use:

| Permission | Why It's Needed |
|---|---|
| **Local Network (macOS)** | Finds your phone on your Wi-Fi or hotspot without typing IP addresses |
| **Accessibility (macOS)** | Lets the phone trackpad/keyboard control your Mac and positions the DeX sidebar |
| **Screen & System Audio Recording (macOS)** | Streams Mac system sound to your phone via ScreenCaptureKit and takes DeX snapshots |
| **Microphone (macOS & Android)** | Captures audio from BlackHole 2ch or sends your phone mic to your Mac |
| **Notifications (macOS & Android)** | Mirrors Android notifications (with optional inline replies & 2FA code copy) |
| **Biometric / Fingerprint (Android, optional)** | Protects custom Mac macro scripts from accidental taps |

---

## Frequently Asked Questions

**Does GalaxDeck replace the discontinued Samsung DeX for PC app on Mac?**
Yes. It brings Samsung DeX (One UI 8+) to macOS with 60 FPS `H.265` streaming, live window resizing, a floating control sidebar, and automatic Wi-Fi reconnection.

**Do I need to plug in a USB cable every time?**
No. File transfers, Mac-to-phone audio, notifications, 2FA code copy, clipboard sync, remote trackpad, and Remote Link work completely wirelessly. For DeX mode, you only need USB once after a phone reboot (if wireless debugging turns itself off).

**Does it work with non-Samsung Android phones?**
Yes. All continuity features work on Android 10+ devices. Only the Samsung DeX desktop window requires a Samsung Galaxy device with DeX.

**Do I need BlackHole installed to stream Mac audio to my phone?**
No. BlackHole 2ch is supported (and great for zero-overhead routing), but GalaxDeck can also capture Mac system audio directly using macOS ScreenCaptureKit or play a test tone with no extra driver.

**Is my data sent to the cloud or any third-party server?**
No. By default, everything stays directly on your local Wi-Fi network or USB cable. The optional **Remote Link** only activates when you turn it on, creating a direct encrypted tunnel through Cloudflare to your own Mac.

**What about Android backups?**
The Android app sets `android:allowBackup="false"` so your saved pairing token and settings are never uploaded to cloud backups.

---

## Security & Privacy

GalaxDeck is designed to keep your devices and local network locked down:

- **Pairing Tokens & Constant-Time Checks**: Every control connection (`:47892`), file drop (`:47893`), and audio stream (`:47896`) requires a randomly generated 192-bit pairing token checked in constant time. Unauthenticated sockets time out within 5–10 seconds.
- **Localhost-Only Finder WebDAV & Automation API**: Both Finder WebDAV (`:47895`) and the local MCP automation bridge (`:47894`) bind strictly to `127.0.0.1`, reject browser `Origin` headers (blocking CSRF / DNS rebinding), enforce `Host` validation, and require per-session authentication (Basic auth / Bearer token).
- **Safe File Paths & XML Escaping**: WebDAV blocks path traversal (`..`, `\`, `\0`) outside `/sdcard`, refuses to delete top-level system folders (`DCIM`, `Download`, `Documents`, etc.), caps request headers/uploads, and XML-escapes filenames. Binary Drop strips directory paths, null bytes, and newlines from incoming filenames and enforces size bounds.
- **Safe Links & Shell Handling**: Incoming URLs from phone shares, remote commands, and ADB handoffs are restricted strictly to `http://` and `https://` schemes. App-launch commands block option flags (`-`), ADB package/shell calls are strictly validated and single-quote escaped, and AppleScript mounts escape credentials.
- **Zero Secret Leakage in Process Lists**: Named Cloudflare tunnel tokens are passed via the `TUNNEL_TOKEN` environment variable rather than `--token` command-line arguments so they do not appear in local process listings (`ps`).
- **Network Note**: Local LAN Wi-Fi channels use plain TCP/`ws://` for maximum speed and zero-certificate setup; only use them on trusted networks. When connecting outside your home network, enable **Remote Link** for end-to-end TLS (`wss://`) via Cloudflare.
- **No Tracking or Telemetry**: No analytics, no ads, no accounts, and no hardcoded IP addresses or credentials anywhere in the repository.

---

## For Developers & Power Users

### Build from Source

```bash
# 1. Install macOS dependencies
brew install android-platform-tools scrcpy
# Optional: brew install cloudflared

# 2. (Optional) Create a stable local signing identity so macOS keeps permissions across rebuilds
./scripts/make_signing_identity.sh

# 3. Build, install, and launch GalaxDeck.app
./scripts/build_app.sh
cp -R build/GalaxDeck.app /Applications/GalaxDeck.app
open -a /Applications/GalaxDeck.app

# 4. Build and install the Android Companion APK
cd companion-kmp
./gradlew :androidApp:assembleDebug
adb install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

### Android Release Signing
Provide signing secrets via environment variables or `~/.gradle/gradle.properties` (never commit keystores or passwords):
- `DEXBRIDGE_STORE_FILE`
- `DEXBRIDGE_STORE_PASSWORD`
- `DEXBRIDGE_KEY_ALIAS`
- `DEXBRIDGE_KEY_PASSWORD`

### Architecture & Network Channels

```text
galaxdeck/
├── Sources/GalaxDeck/          # Native macOS app (Swift 6, SwiftUI, ScreenCaptureKit, Network.framework)
│   ├── App/                    # Menu bar app entry point
│   ├── Audio/                  # Duplex AudioBridgeServer (:47896), ScreenCaptureKit, DeviceCapture, TestTone
│   ├── Design/                 # DexTheme design system and reusable components
│   ├── Models/                 # SessionConfig, scrcpy presets, ADBDevice, logs
│   ├── Services/               # ADB, scrcpy, Companion WS (:47892), BinaryDrop (:47893), MCP (:47894),
│   │                           # WebDAV (:47895), RemoteTunnel, RoutePlanner, FileTransferTracker, HotKeys,
│   │                           # BrowserHandoff, DropFolderWatcher, FinderQuickAction, TrackpadInjector
│   ├── ViewModels/             # BridgeViewModel (connection lifecycle, hybrid routing, recovery)
│   └── Views/                  # Cockpit, Display, Audio Console, System/Settings, QR Window,
│                               # Floating DeX Sidebar & Pill, Phone Files, Log Drawer
├── companion-kmp/              # Kotlin Multiplatform + Jetpack Compose Android companion
│   ├── shared/                 # Shared protocol models and WebSocket BridgeClient
│   └── androidApp/             # Connect / Deck / Pad / Share / System tabs, Foreground service,
│                               # Notification Center, AudioTrack jitter sink, Quick Settings tile
├── web/                        # Next.js product showcase website
├── docs/                       # Static GitHub Pages showcase
└── scripts/                    # App icons, cover banner, local signing helper, and macOS build script
```

| Channel / Service | Port / Protocol | Exposure | Purpose |
|---|---|---|---|
| **Wireless ADB** | `5555` (TCP) | USB / Wi-Fi | `scrcpy` DeX stream, window snapping, live running app inspection, WebDAV backend |
| **Companion Control** | `47892` (WebSocket) | Wi-Fi / LAN / `wss://` | QR-paired control, Bonjour `_galaxdeck._tcp`, notifications, clipboard, trackpad, telemetry |
| **Binary File Drop** | `47893` (TCP) | Wi-Fi / LAN | Token-authenticated bidirectional file & folder transfers (no ADB needed) |
| **Local Agent / MCP** | `47894` (HTTP JSON-RPC) | `127.0.0.1` only | Bearer-authenticated local automation (`get_phone_status`, `snap_dex_screenshot`, `send_file_to_phone`, `open_url_on_phone`, `toggle_privacy_shield`) |
| **Finder WebDAV** | `47895` (HTTP/WebDAV) | `127.0.0.1` only | Basic-auth macOS Finder mount scoped to `/sdcard` (backed by ADB) |
| **AudioBridge** | `47896` (TCP PCM) | USB / Wi-Fi / LAN | Duplex 48 kHz 16-bit PCM audio engine with drift correction & loopback guard |
| **Remote Link (Optional)** | `wss://` (HTTP/2 TLS) | Cloudflare Tunnel | Encrypted outbound tunnel via `cloudflared` for 5G/remote access |

---

## Search Keywords

Samsung DeX for Mac, Samsung DeX macOS, One UI 8 DeX Mac, DeX for PC alternative macOS, AirDrop for Android and Mac, wireless file transfer Mac to Android, transfer photos from Samsung Galaxy to Mac without cable, Android continuity for macOS, Mac audio to Android Wi-Fi, use Android phone as Mac trackpad, Android phone as Mac microphone, mirror Android notifications on Mac, auto copy 2FA OTP from Android to Mac, Finder WebDAV Android, scrcpy flex-display macOS, SwiftUI Kotlin Multiplatform.
