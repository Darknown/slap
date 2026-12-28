# SLAP

Fast, completely offline, zero-ad native Android WhatsApp Sticker Maker built with **Kotlin**, **Jetpack Compose**, and **Material 3**.

Supports **Static Stickers**, **Animated Stickers**, and official **WhatsApp Sound Stickers** (`.opus` audio attached to static or animated stickers) with 1-tap **Add to WhatsApp** import.

## Features

- **Pack Vault:** 2-column visual mosaic of local packs (`Static` vs `Animated`), sticker count (`6/30`), and 1-tap **Add to WhatsApp** / **Update** / **Added ✓** status via WhatsApp's official whitelist check.
- **Pack Detail:** Editable `96×96` tray icon, pack name & author, 3-column sticker grid with inline animation & `.opus` sound playback, and long-press management (reorder, edit, duplicate, tray swap, delete).
- **Static Sticker Studio:** Android Photo Picker, 1-tap on-device **ML Kit Subject Segmentation** Smart Cutout, Erase/Restore brush with zoomable magnifying loupe & Undo/Redo, outer stroke outline slider (`8px #FFFFFF` default), draggable/pinch-scalable/rotatable meme & clean text overlays, 1-tap chat background preview toggle (WhatsApp Dark / Light / Alpha), and optional voice/audio sound strip.
- **Animated Sticker Studio:** Video/GIF Photo Picker, dual-handle haptic timeline trimmer (`<= 10.0s`, 5s default) with **First Frame** marker, Square Crop vs Fit with Transparency, corner rounding, pinned meme text overlay, 4-mode Sound Track Strip (**Original Audio**, **Record Voice**, **Import Sound**, **Mute**), and live synced preview.
- **Automatic WhatsApp Spec Enforcement:**
  - Static WebP: `512×512`, transparent, `<= 100 KB`
  - Animated WebP (`libwebp_anim`): `512×512`, `<= 500 KB` via automatic compression loop (`15fps/q75 → 12fps/q60 → 10fps/q45 → 8fps/q30`)
  - Tray Icon: `96×96`, `<= 50 KB`
  - Sound Stickers: Mono Ogg Opus (`.opus`), `<= 256 KB`, `<= 10s`, encoded with `loudnorm,aresample=48000:async=1:first_pts=0` to prevent Ogg granule timestamp gaps.

## Build & Install

```bash
./gradlew assembleDebug testDebugUnitTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
