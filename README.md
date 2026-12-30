# KS — Ultra-Light Cache-Free iOS 26 Suite for Vivo 1820 (Android 8.1+)

**KS v2.0.0** is a single, **< 1 MB**, zero-bloat, cache-free native Android APK engineered for low-RAM devices like the **Vivo 1820 (Vivo Y91i / Y91C, Android 8.1 Oreo, 2 GB RAM, 32 GB storage)**.

## One-Click Download & Install (On Your Phone)
👉 **[Download KS-v2.0.0.apk (Direct 1-Click Install)](https://github.com/shivamnotmee/ks/releases/latest/download/KS-v2.0.0.apk)**

1. Tap the link above on your **Vivo 1820** to download `KS-v2.0.0.apk`.
2. Tap the downloaded file → allow **Install unknown apps** if asked → tap **Install**.
3. Open **KS Setup** to enable Default Home, Top Control Center, iOS Gestures, Dynamic Notch Pill, Lock Screen, KS Voice, and KS iOS Keyboard.

*(Or connect your phone via USB to Windows and double-click `scripts/OneClick_Install_KS.bat` to install KS, disable Vivo's bottom slider `com.vivo.upslide`, and trim all app caches in one click!)*

---

## What Is Built Into KS v2.0.0 (One Single APK)
1. **iOS 26 Liquid Glass Home Launcher & Edit Mode (`LauncherActivity`):**
   - **Home Screen Edit ("Jiggle") Mode:** Long-press any app to jiggle icons, **move/swap apps** left/right or across pages, **add/remove Home Pages**, pin apps to the frosted **Dock**, or **remove/uninstall apps** (`−` badge).
   - **iOS Icon Pack & Styles (`IosIconPack`):** Built-in Canvas-rendered iOS icon pack + **Classic**, **Dark**, **Clear Glass**, and **Tinted** styles, plus **Large Icons** (label-free) mode and a **Liquid Glass Opacity Slider** (`Clear ↔ Tinted`).
   - Spotlight Search & categorized **App Library**.
2. **Interactive Dynamic Island & Notch (`LauncherActivity` + `KsEdgeOverlayService`):**
   - Fitted for Vivo 1820's top waterdrop notch; tap to expand quick controls (**KS Voice**, **Speed Clean**, **Torch**, **KS Lock**, **Control Center**).
3. **iOS Liquid Glass Lock Screen (`KsLockScreenActivity`):**
   - Large glass clock + date, Battery/RAM/Voice widgets, bottom Flashlight & Camera quick buttons, optional 4–6 digit KS passcode, swipe-up unlock, and optional auto-show on screen wake.
4. **KS Voice Assistant & Speaker Recognition (`VoiceAssistantActivity`):**
   - Enroll a 3-second personal voiceprint (`VoiceProfileEngine`) so KS recognizes your voice, and control your phone hands-free (*open any app, clean cache, toggle Wi-Fi/Torch/Rotate, set brightness/volume, switch Black/White/Creamy theme, lock screen, call numbers, or read battery/RAM/storage*).
5. **Themes & Wallpaper Studio (`ThemeWallpaperActivity`):**
   - **Black**, **White**, and **Creamy** themes + 6 zero-bloat procedural iOS presets + safe custom photo wallpaper with optional Soft iOS Blur & `WallpaperManager` support.
6. **Top-Down Control Center & iOS Gestures (`KsEdgeOverlayService` + `KsGestureAccessibilityService`):**
   - Top-right swipe down → iOS Control Center; Top-left swipe down → Notifications; Bottom Home Indicator Pill & Side Edge Back swipes.
7. **Cache-Free Storage & Speed Cleaner (`CleanerActivity`):**
   - Keeps KS's `cacheDir` at `0 B`, safely cleans `.tmp`/`.log`/`.thumbnails`/empty folder trees, and lists per-app cache sizes via `StorageStatsManager`.
8. **Built-in iOS Custom Keyboard (`KsInputMethodService`) & Native PDF Reader/Viewer/Editor (`PdfStudioActivity`):**
   - Black/White/Creamy Canvas keyboard with multi-finger typing, double-space `. `, Emoji, and spacebar cursor slide.
   - Native `PdfRenderer` + `PdfDocument` reader/editor with zoom, Night/Sepia modes, Ink, Highlighter, Text Notes, `+Page`, 90° rotation with synchronized annotations, and Save/Export.

## Building & Testing
```bash
./gradlew testDebugUnitTest assembleRelease
```
