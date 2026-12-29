# KS — Ultra-Light Cache-Free iOS Suite for Vivo 1820 (Android 8.1+)

**KS v1.1.0** is a single, **~697 KB**, zero-bloat, cache-free native Android APK engineered for low-RAM devices like the **Vivo 1820 (Vivo Y91i / Y91C, Android 8.1 Oreo, 2 GB RAM, 32 GB storage)**.

## One-Click Download & Install (On Your Phone)
👉 **[Download KS-v1.1.0.apk (Direct 1-Click Install)](https://github.com/shivamnotmee/ks/releases/latest/download/KS-v1.1.0.apk)**

1. Tap the link above on your **Vivo 1820** to download `KS-v1.1.0.apk`.
2. Tap the downloaded file → allow **Install unknown apps** if asked → tap **Install**.
3. Open **KS Setup** to enable Default Home, Top Control Center, iOS Gestures, and KS iOS Keyboard.

*(Or connect your phone via USB to Windows and double-click `scripts/OneClick_Install_KS.bat` to install KS, disable Vivo's bottom slider `com.vivo.upslide`, and trim all app caches in one click!)*

---

## What Is Built Into KS (One Single APK)
1. **iOS-Style Home Launcher (`LauncherActivity`):**
   - Liquid Glass cards, rounded squircle app icons (bounded RAM cache), frosted Dock, Spotlight Search, categorized App Library, and a **Dynamic Notch Pill** fitted for Vivo 1820's top waterdrop notch.
2. **Themes & Wallpaper Studio (`ThemeWallpaperActivity`):**
   - **3 Signature Themes:** **Black** (OLED Midnight), **White** (Pure iOS Light), and **Creamy** (Warm Aesthetic Latte/Cream) applied across Launcher, Control Center, Custom Keyboard, Cleaner, PDF Studio, and Setup.
   - **Procedural HD Wallpapers + Custom Photo Wallpaper:** Zero-bloat Canvas presets + safe `inSampleSize` custom photo picker with optional soft iOS blur and 1-tap **Set as Phone Wallpaper** (`WallpaperManager`).
3. **Top-Down iOS Control Center & Gestures (`KsEdgeOverlayService` + `KsGestureAccessibilityService`):**
   - **Top-Right Swipe Down:** Slides down the iOS Control Center (Wi-Fi, Bluetooth, Torch, Auto-Rotate, Brightness & Media Volume sliders, Lock, Quick Clean, PDF Studio) with swipe-up-to-dismiss.
   - **Top-Left Swipe Down:** Opens Notification Shade.
   - **Bottom iOS Home Indicator Pill & Edge Back Swipes:** Swipe Up = Home, Swipe Up & Hold = Recents, Left/Right edge swipe = Back (smartly suppressed when typing).
4. **Cache-Free Storage & Speed Cleaner (`CleanerActivity`):**
   - Keeps KS's own `cacheDir` at `0 B` using background-thread purging and **Memory Relief**.
   - Scans shared storage safely off the main thread for `.tmp`, `.temp`, `.log`, `.bak`, `.thumbnails`, shared app temp folders, empty residual folder trees (cleaned bottom-up), and optional downloaded `.apk` files.
   - Uses `StorageStatsManager` (API 26+) to show real per-app cache sizes and supports 1-tap assisted cache clearing via KS Accessibility.
5. **Built-in iOS Custom Keyboard (`KsInputMethodService`):**
   - Pure Canvas-rendered keyboard (`<3 MB` RAM, zero `onDraw` allocations, zero internet permission, zero disk cache).
   - Adapts automatically to **Black**, **White**, and **Creamy** themes, with floating key preview, haptics, double-space `. ` auto-period, `123`/`#+=` symbols, Emoji grid, and **spacebar slide cursor movement**.
6. **Inbuilt PDF Reader, Viewer & Editor (`PdfStudioActivity`):**
   - Uses native Android `PdfRenderer` + `PdfDocument` (thread-safe synchronized rendering, 1 page at a time for 2 GB RAM).
   - Pinch-to-zoom, Original / Sepia / Night Invert modes, Ink Pen, Highlighter, Text Notes, `+Page`, Rotate 90°, Delete Page, Create Blank PDF, and Save/Export Edited PDF.

## Building & Testing
```bash
./gradlew testDebugUnitTest assembleRelease
```
