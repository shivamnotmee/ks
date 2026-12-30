package com.shivamnotmee.ks

import com.shivamnotmee.ks.core.FormatUtils
import com.shivamnotmee.ks.core.JunkCategory
import com.shivamnotmee.ks.core.KsIconStyle
import com.shivamnotmee.ks.core.KsTheme
import com.shivamnotmee.ks.core.KsThemeMode
import com.shivamnotmee.ks.gestures.GestureMath
import com.shivamnotmee.ks.gestures.SwipeGesture
import com.shivamnotmee.ks.keyboard.KeyAction
import com.shivamnotmee.ks.keyboard.KeyboardLayer
import com.shivamnotmee.ks.keyboard.KeyboardLayoutEngine
import com.shivamnotmee.ks.launcher.HomeLayoutStore
import com.shivamnotmee.ks.launcher.LauncherAppEntry
import com.shivamnotmee.ks.pdf.InkStroke
import com.shivamnotmee.ks.pdf.NormalizedPoint
import com.shivamnotmee.ks.pdf.PageEditState
import com.shivamnotmee.ks.pdf.PdfTextNote
import com.shivamnotmee.ks.theme.IosIconGlyph
import com.shivamnotmee.ks.theme.IosIconPack
import com.shivamnotmee.ks.theme.WallpaperPreset
import com.shivamnotmee.ks.voice.VoiceCommandRouter
import com.shivamnotmee.ks.voice.VoiceCommandType
import com.shivamnotmee.ks.voice.VoiceProfileEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KsCoreTests {

    @Test
    fun formatBytes_scalesUnitsCleanly() {
        assertEquals("0 B", FormatUtils.formatBytes(0))
        assertEquals("512 B", FormatUtils.formatBytes(512))
        assertEquals("2 KB", FormatUtils.formatBytes(2048))
        assertEquals("1.5 MB", FormatUtils.formatBytes(1572864))
    }

    @Test
    fun classifyJunkFile_protectsUserCameraAndClassifiesTempFiles() {
        assertNull(FormatUtils.classifyJunkFile("IMG_001.jpg", "/sdcard/dcim/camera/img_001.jpg", 2048))
        assertEquals(
            JunkCategory.TEMP_LOGS,
            FormatUtils.classifyJunkFile("crash.log", "/sdcard/download/crash.log", 1200)
        )
        assertEquals(
            JunkCategory.THUMBNAILS,
            FormatUtils.classifyJunkFile("123.jpg", "/sdcard/dcim/.thumbnails/123.jpg", 4000)
        )
        assertEquals(
            JunkCategory.OLD_APKS,
            FormatUtils.classifyJunkFile("old.apk", "/sdcard/download/old.apk", 50000)
        )
    }

    @Test
    fun gestureMath_distinguishesQuickHomeVsRecentsHold() {
        assertEquals(
            SwipeGesture.UP,
            GestureMath.classifySwipe(dx = 8f, dy = -120f, durationMs = 120L, minDistancePx = 50f)
        )
        assertEquals(
            SwipeGesture.UP_HOLD,
            GestureMath.classifySwipe(dx = 5f, dy = -140f, durationMs = 320L, minDistancePx = 50f)
        )
        assertEquals(
            SwipeGesture.DOWN,
            GestureMath.classifySwipe(dx = 10f, dy = 110f, durationMs = 140L, minDistancePx = 50f)
        )
        assertEquals(
            SwipeGesture.NONE,
            GestureMath.classifySwipe(dx = 5f, dy = -10f, durationMs = 50L, minDistancePx = 50f)
        )
    }

    @Test
    fun keyboardLayoutEngine_hitsExpectedKeysAndSwitchesCase() {
        val keys = KeyboardLayoutEngine.layoutKeys(
            layer = KeyboardLayer.ALPHA,
            uppercase = true,
            widthPx = 720f,
            heightPx = 440f,
            gapPx = 8f,
            sidePadPx = 6f
        )
        val first = keys.first()
        assertEquals("Q", first.spec.label)
        val hit = KeyboardLayoutEngine.hitTest(keys, (first.left + first.right) / 2f, (first.top + first.bottom) / 2f)
        assertNotNull(hit)
        assertEquals(KeyAction.CHAR, hit?.spec?.action)
        assertEquals("Q", hit?.spec?.code)
    }

    @Test
    fun pdfEditState_supportsUndoAndIsolatedDeepCopy() {
        val state = PageEditState()
        state.strokes.add(
            InkStroke(
                points = mutableListOf(NormalizedPoint(0.1f, 0.2f)),
                color = 0xFF0A84FF.toInt(),
                strokeWidthRatio = 0.005f,
                isHighlighter = false
            )
        )
        state.undoOrder.add(true)
        state.notes.add(PdfTextNote(0.2f, 0.3f, "Approved", 0xFF0A84FF.toInt()))
        state.undoOrder.add(false)

        val snapshot = state.deepCopy()
        assertTrue(state.undoLast())
        assertEquals(0, state.notes.size)
        assertEquals(1, snapshot.notes.size)
        assertEquals(1, snapshot.strokes.size)
    }

    @Test
    fun ksTheme_providesBlackWhiteAndCreamyPalettesWithMatchingPresets() {
        val black = KsTheme.paletteFor(KsThemeMode.BLACK)
        val white = KsTheme.paletteFor(KsThemeMode.WHITE)
        val creamy = KsTheme.paletteFor(KsThemeMode.CREAMY)

        assertFalse(black.isLight)
        assertTrue(white.isLight)
        assertTrue(creamy.isLight)
        assertEquals(KsThemeMode.CREAMY, KsThemeMode.fromName("creamy"))
        assertEquals(KsIconStyle.CLEAR, KsIconStyle.fromName("clear"))
        assertEquals("CREAMY_LATTE", KsTheme.defaultPresetNameFor(KsThemeMode.CREAMY))
        assertEquals(2, WallpaperPreset.entries.count { it.themeMode == KsThemeMode.BLACK })
        assertEquals(2, WallpaperPreset.entries.count { it.themeMode == KsThemeMode.WHITE })
        assertEquals(2, WallpaperPreset.entries.count { it.themeMode == KsThemeMode.CREAMY })
    }

    @Test
    fun pdfEditState_rotatesAnnotationsClockwise90() {
        val state = PageEditState()
        state.strokes.add(
            InkStroke(
                points = mutableListOf(NormalizedPoint(0.2f, 0.1f)),
                color = 0xFF0A84FF.toInt(),
                strokeWidthRatio = 0.005f,
                isHighlighter = false
            )
        )
        state.notes.add(PdfTextNote(0.2f, 0.1f, "Note", 0xFF0A84FF.toInt()))
        state.rotateClockwise90()

        assertEquals(90, state.rotationDegrees)
        val rotatedPt = state.strokes.first().points.first()
        assertEquals(0.9f, rotatedPt.x, 0.001f)
        assertEquals(0.2f, rotatedPt.y, 0.001f)
        assertEquals(0.9f, state.notes.first().xRatio, 0.001f)
        assertEquals(0.2f, state.notes.first().yRatio, 0.001f)
    }

    @Test
    fun homeLayoutStore_buildsPagesAndMovesOrSwapsApps() {
        val a = LauncherAppEntry("A", "pkg.a", "Main", "Utilities")
        val b = LauncherAppEntry("B", "pkg.b", "Main", "Utilities")
        val c = LauncherAppEntry("C", "pkg.c", "Main", "Utilities")
        val pages = HomeLayoutStore.buildPages(
            allApps = listOf(a, b, c),
            savedPages = listOf(listOf("pkg.b/Main"), listOf("pkg.a/Main")),
            hiddenKeys = setOf("pkg.c/Main")
        )
        assertEquals(2, pages.size)
        assertEquals("B", pages[0][0].label)
        assertEquals("A", pages[1][0].label)

        assertTrue(HomeLayoutStore.moveAppInPages(pages, 1, 0, 0, 0))
        assertEquals(2, pages[0].size)
        assertEquals("A", pages[0][0].label)
        assertTrue(HomeLayoutStore.swapApps(pages, 0, 0, 0, 1))
        assertEquals("B", pages[0][0].label)
    }

    @Test
    fun iosIconPack_matchesCommonApps() {
        assertEquals(IosIconGlyph.PHONE, IosIconPack.matchGlyph("com.android.dialer", "Phone"))
        assertEquals(IosIconGlyph.SAFARI, IosIconPack.matchGlyph("com.android.chrome", "Chrome"))
        assertEquals(IosIconGlyph.SETTINGS, IosIconPack.matchGlyph("com.android.settings", "Settings"))
        assertNull(IosIconPack.matchGlyph("com.custom.unknown", "MyApp"))
    }

    @Test
    fun voiceCommandRouter_andVoiceProfileEngine_workAccurately() {
        assertEquals(VoiceCommandType.CLEAN_CACHE, VoiceCommandRouter.parseCommand("clean my cache now").type)
        val torchOn = VoiceCommandRouter.parseCommand("turn on flashlight")
        assertEquals(VoiceCommandType.TOGGLE_TORCH, torchOn.type)
        assertEquals(true, torchOn.flag)

        val bright = VoiceCommandRouter.parseCommand("set brightness to 45%")
        assertEquals(VoiceCommandType.SET_BRIGHTNESS, bright.type)
        assertEquals(45, bright.value)

        val theme = VoiceCommandRouter.parseCommand("switch theme to creamy")
        assertEquals(VoiceCommandType.SET_THEME, theme.type)
        assertEquals("CREAMY", theme.target)

        val open = VoiceCommandRouter.parseCommand("open whatsapp")
        assertEquals(VoiceCommandType.OPEN_APP, open.type)
        assertEquals("whatsapp", open.target)

        val v1 = VoiceProfileEngine.normalize(floatArrayOf(0.4f, 0.2f, 0.6f, 0.3f, 0.1f, 0.05f, 0.02f, 0.01f))
        val v2 = VoiceProfileEngine.normalize(floatArrayOf(0.41f, 0.2f, 0.59f, 0.31f, 0.1f, 0.05f, 0.02f, 0.01f))
        assertTrue(VoiceProfileEngine.cosineSimilarity(v1, v2) > 0.99f)
    }
}
