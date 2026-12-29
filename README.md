<div align="center">
  <img src="docs/logo.png" alt="SLAP logo" width="100" />
  <h1>SLAP</h1>
  <p>
    A free, completely adless WhatsApp sticker maker for Android. Create static, animated, and sound stickers 100% offline with zero ads, zero paywalls, and zero tracking.
  </p>
  <p>
    <a href="https://github.com/Darknown/slap/releases/latest/download/SLAP.apk">
      <img src="https://img.shields.io/badge/Download_SLAP.apk-Free_%26_Adless-CCFF00?style=for-the-badge&logo=android&logoColor=0A0A0C&labelColor=141418" alt="Download SLAP.apk (Free & Adless)" />
    </a>
    <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/Darknown/slap">
      <img src="https://img.shields.io/badge/Get_it_on-Obtainium-24242C?style=for-the-badge&logo=github&logoColor=CCFF00&labelColor=141418" alt="Get it on Obtainium" />
    </a>
  </p>
  <p>
    <sub><a href="https://github.com/Darknown/slap/releases/latest">All Releases</a></sub>
  </p>
</div>

<br />

<div align="center">
  <img src="docs/screenshots/vault.png" alt="SLAP Pack Vault" width="240" />
  <img src="docs/screenshots/pack.png" alt="SLAP Pack Detail" width="240" />
  <img src="docs/screenshots/studio.png" alt="SLAP Sticker Studio" width="240" />
</div>

<br />

## Why SLAP

Most sticker apps bury basic tools under full-screen ads, watermarks, and weekly subscriptions. SLAP is built as a fast, dark pocket studio that stays out of your way and works completely offline.

- **Zero ads, zero subscriptions, 100% offline.** No accounts, no analytics, no network calls required to create or export packs.
- **Share straight from Gallery, Files, or other apps.** Use Android's share sheet to send photos, GIFs, or videos directly into SLAP, then choose **Open in Studio** or **Quick Add** into an existing or new pack.
- **Static and animated sticker packs.** Automatically fits WhatsApp's exact `512x512` WebP limits (`<= 100 KB` static, `<= 500 KB` animated, `96x96` tray icon) with automatic quality and frame-rate stepping.
- **Bulk multi-photo import for static packs.** Pick up to 30 photos at once, choose **Smart Cutout** with an 8px white stroke or **Keep Square**, and edit any imported sticker later.
- **Official WhatsApp `.opus` sound stickers with synced voiceover.** Record voice with a haptic 3-2-1 countdown that loops the animated preview from Frame 1 with automatic mic latency trim, import any local audio file, scrub to pick the exact `<= 10s` window, and apply 1-tap `Chipmunk`, `Deep`, or `Bass Boost` FX.
- **On-device ML Kit smart cutout and shape crops.** One-tap subject isolation, `Circle` and `Rounded Square` presets, manual Erase and Restore brushes with Undo/Redo, adjustable outlines, and draggable meme text.
- **Filmstrip timeline trimmer and motion controls.** Visual video frame thumbnails behind the trim handles, live playhead, First Frame marker, `0.5x / 1x / 1.5x / 2x` speed options, plus `Reverse` and `Boomerang` loops.
- **Emoji tagging and live chat previews.** Tag 1 to 3 emojis per sticker for WhatsApp search, and toggle between WhatsApp Dark, WhatsApp Light, and Alpha backgrounds while editing.
- **Import `.wastickers`, `.stickify`, and `.zip` packs.** Migrate existing sticker packs from `.wastickers` or `.stickify` archives, back up or restore SLAP packs as `.zip` files, edit saved stickers in place, and send packs to WhatsApp in 1 tap.

## How to Install (Android 8.0+, arm64-v8a)

1. Tap the **Download SLAP.apk** button above on your Android phone.
2. Open the downloaded `SLAP.apk` file and allow installing unknown apps for your browser or file manager if Android asks.
3. If Google Play Protect shows a warning for an independent APK, tap **More details** and choose **Install anyway**.

- **Automatic updates:** You can also tap **Get it on Obtainium** above (or paste `https://github.com/Darknown/slap` into Obtainium) to get automatic updates directly from GitHub Releases.

> **Note:** Official WhatsApp sound stickers require Android WhatsApp `2.26.48.10` or newer. Older versions of WhatsApp still import the pack normally without sound.

## Build from Source

Requires JDK 21 and Android SDK (API 36).

```bash
git clone https://github.com/Darknown/slap.git
cd slap
./gradlew assembleDebug
```

The compiled APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## License

Released under the [MIT License](LICENSE).
