package com.shivamnotmee.ks

import com.shivamnotmee.ks.core.FormatUtils
import com.shivamnotmee.ks.core.JunkCategory
import com.shivamnotmee.ks.gestures.GestureMath
import com.shivamnotmee.ks.gestures.SwipeGesture
import com.shivamnotmee.ks.keyboard.KeyAction
import com.shivamnotmee.ks.keyboard.KeyboardLayer
import com.shivamnotmee.ks.keyboard.KeyboardLayoutEngine
import com.shivamnotmee.ks.pdf.PageEditState
import com.shivamnotmee.ks.pdf.PdfTextNote
import org.junit.Assert.assertEquals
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
    fun pdfEditState_supportsUndoInOrder() {
        val state = PageEditState()
        state.notes.add(PdfTextNote(0.2f, 0.3f, "Approved", 0xFF0A84FF.toInt()))
        state.undoOrder.add(false)
        assertEquals(1, state.notes.size)
        assertTrue(state.undoLast())
        assertEquals(0, state.notes.size)
    }
}
