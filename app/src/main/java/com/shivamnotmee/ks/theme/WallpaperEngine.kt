package com.shivamnotmee.ks.theme

import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.media.ExifInterface
import android.net.Uri
import com.shivamnotmee.ks.core.KsTheme
import com.shivamnotmee.ks.core.KsThemeMode
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class WallpaperPreset(
    val title: String,
    val subtitle: String,
    val themeMode: KsThemeMode,
    val previewColors: IntArray
) {
    BLACK_AURORA(
        title = "Midnight Aurora",
        subtitle = "OLED blue & indigo glow",
        themeMode = KsThemeMode.BLACK,
        previewColors = intArrayOf(0xFF000000.toInt(), 0xFF0A84FF.toInt(), 0xFF5E5CE6.toInt())
    ),
    BLACK_ECLIPSE(
        title = "OLED Eclipse",
        subtitle = "Deep obsidian halo",
        themeMode = KsThemeMode.BLACK,
        previewColors = intArrayOf(0xFF000000.toInt(), 0xFF1A1E46.toInt(), 0xFFBF5AF2.toInt())
    ),
    WHITE_PEARL(
        title = "iOS Pearl",
        subtitle = "Luminous silver mist",
        themeMode = KsThemeMode.WHITE,
        previewColors = intArrayOf(0xFFFFFFFF.toInt(), 0xFFE6F0FC.toInt(), 0xFF64D2FF.toInt())
    ),
    WHITE_FROST(
        title = "Alpine Frost",
        subtitle = "Crisp glacier glass",
        themeMode = KsThemeMode.WHITE,
        previewColors = intArrayOf(0xFFF5F5F7.toInt(), 0xFFD9ECFB.toInt(), 0xFF007AFF.toInt())
    ),
    CREAMY_LATTE(
        title = "Creamy Latte",
        subtitle = "Warm caramel swirl",
        themeMode = KsThemeMode.CREAMY,
        previewColors = intArrayOf(0xFFFBF6EC.toInt(), 0xFFF0DCC0.toInt(), 0xFFC67D4B.toInt())
    ),
    CREAMY_SAND(
        title = "Warm Sand",
        subtitle = "Sunlit ivory dunes",
        themeMode = KsThemeMode.CREAMY,
        previewColors = intArrayOf(0xFFF6EFE2.toInt(), 0xFFE6D4B8.toInt(), 0xFFB86B3A.toInt())
    );

    companion object {
        fun fromName(name: String?): WallpaperPreset {
            if (name.isNullOrBlank()) return BLACK_AURORA
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: BLACK_AURORA
        }

        fun defaultFor(mode: KsThemeMode): WallpaperPreset = when (mode) {
            KsThemeMode.BLACK -> BLACK_AURORA
            KsThemeMode.WHITE -> WHITE_PEARL
            KsThemeMode.CREAMY -> CREAMY_LATTE
        }

        fun forTheme(mode: KsThemeMode): List<WallpaperPreset> =
            entries.filter { it.themeMode == mode }
    }
}

/**
 * Zero-bloat procedural iOS wallpaper renderer & safe low-RAM custom photo processor.
 * Bounded at 720x1520 max so 2 GB RAM devices (Vivo 1820) never OOM.
 */
object WallpaperEngine {

    const val MAX_WIDTH = 720
    const val MAX_HEIGHT = 1520
    private const val CUSTOM_FILE_NAME = "ks_wallpaper_custom.jpg"
    private const val CUSTOM_TMP_FILE_NAME = "ks_wallpaper_custom.tmp"

    fun customWallpaperFile(context: Context): File =
        File(context.filesDir, CUSTOM_FILE_NAME)

    fun hasCustomWallpaper(context: Context): Boolean {
        val f = customWallpaperFile(context)
        return f.exists() && f.length() > 0L
    }

    fun clearCustomWallpaper(context: Context) {
        val f = customWallpaperFile(context)
        if (f.exists()) {
            f.delete()
        }
        KsTheme.setCustomWallpaperEnabled(context, false)
        KsTheme.bumpWallpaperVersion(context)
    }

    /**
     * Loads the active wallpaper (custom photo or procedural preset) bounded to [MAX_WIDTH]x[MAX_HEIGHT].
     * Call from a background thread for full-size renders.
     */
    fun loadActiveWallpaper(
        context: Context,
        targetWidth: Int = MAX_WIDTH,
        targetHeight: Int = MAX_HEIGHT,
        overridePreset: WallpaperPreset? = null,
        overrideUseCustom: Boolean? = null,
        overrideBlur: Boolean? = null
    ): Bitmap {
        val w = targetWidth.coerceIn(64, MAX_WIDTH)
        val h = targetHeight.coerceIn(64, MAX_HEIGHT)
        val useCustom = overrideUseCustom ?: KsTheme.isCustomWallpaperEnabled(context)
        val blur = overrideBlur ?: KsTheme.isWallpaperBlurEnabled(context)
        val fallbackPreset = overridePreset
            ?: WallpaperPreset.fromName(KsTheme.getWallpaperPresetName(context))

        val baseBitmap = try {
            if (useCustom && hasCustomWallpaper(context)) {
                decodeCustomFile(context, w, h) ?: renderPresetBitmap(fallbackPreset, w, h)
            } else {
                renderPresetBitmap(fallbackPreset, w, h)
            }
        } catch (_: OutOfMemoryError) {
            renderPresetBitmap(
                fallbackPreset,
                (w / 2).coerceAtLeast(64),
                (h / 2).coerceAtLeast(64),
                Bitmap.Config.RGB_565
            )
        }

        if (!blur) return baseBitmap

        val blurred = fastSoftBlur(baseBitmap, radius = 18)
        if (blurred !== baseBitmap && !baseBitmap.isRecycled) {
            baseBitmap.recycle()
        }
        return blurred
    }

    /**
     * Renders an iOS-styled procedural wallpaper natively on Canvas with smooth gradients & soft bokeh.
     */
    @JvmOverloads
    fun renderPresetBitmap(
        preset: WallpaperPreset,
        targetWidth: Int = MAX_WIDTH,
        targetHeight: Int = MAX_HEIGHT,
        config: Bitmap.Config = Bitmap.Config.ARGB_8888
    ): Bitmap {
        val w = targetWidth.coerceIn(64, MAX_WIDTH)
        val h = targetHeight.coerceIn(64, MAX_HEIGHT)
        val out = try {
            Bitmap.createBitmap(w, h, config)
        } catch (_: OutOfMemoryError) {
            Bitmap.createBitmap((w / 2).coerceAtLeast(64), (h / 2).coerceAtLeast(64), Bitmap.Config.RGB_565)
        }
        val canvas = Canvas(out)
        val wf = out.width.toFloat()
        val hf = out.height.toFloat()

        when (preset) {
            WallpaperPreset.BLACK_AURORA -> drawBlackAurora(canvas, wf, hf)
            WallpaperPreset.BLACK_ECLIPSE -> drawBlackEclipse(canvas, wf, hf)
            WallpaperPreset.WHITE_PEARL -> drawWhitePearl(canvas, wf, hf)
            WallpaperPreset.WHITE_FROST -> drawWhiteFrost(canvas, wf, hf)
            WallpaperPreset.CREAMY_LATTE -> drawCreamyLatte(canvas, wf, hf)
            WallpaperPreset.CREAMY_SAND -> drawCreamySand(canvas, wf, hf)
        }
        return out
    }

    /**
     * Safely decodes a user photo URI using BitmapFactory.Options.inSampleSize + RGB_565 + OOM retry,
     * applies EXIF orientation, center-crops to <= 720x1520, and atomically overwrites the single
     * internal wallpaper file (zero temp bloat).
     */
    fun saveCustomPhotoFromUri(context: Context, uri: Uri): Boolean {
        val appCtx = context.applicationContext
        val resolver = appCtx.contentResolver
        var decoded: Bitmap? = null
        var oriented: Bitmap? = null
        var cropped: Bitmap? = null
        val tmpDest = File(appCtx.filesDir, CUSTOM_TMP_FILE_NAME)
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            } ?: return false

            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false

            val exifOrientation = readExifOrientation(appCtx, uri)
            val swapsAxes = exifOrientation == ExifInterface.ORIENTATION_ROTATE_90 ||
                exifOrientation == ExifInterface.ORIENTATION_ROTATE_270 ||
                exifOrientation == ExifInterface.ORIENTATION_TRANSPOSE ||
                exifOrientation == ExifInterface.ORIENTATION_TRANSVERSE
            val effectiveW = if (swapsAxes) bounds.outHeight else bounds.outWidth
            val effectiveH = if (swapsAxes) bounds.outWidth else bounds.outHeight

            var sampleSize = calculateInSampleSize(effectiveW, effectiveH, MAX_WIDTH, MAX_HEIGHT)
            decoded = decodeUriWithRetry(resolver, uri, sampleSize) ?: return false

            val matrix = buildExifMatrix(exifOrientation)
            oriented = if (matrix != null) {
                try {
                    Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
                } catch (_: OutOfMemoryError) {
                    decoded.recycle()
                    decoded = null
                    sampleSize *= 2
                    decoded = decodeUriWithRetry(resolver, uri, sampleSize) ?: return false
                    Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
                }
            } else {
                decoded
            }

            if (oriented !== decoded) {
                decoded.recycle()
                decoded = null
            }

            cropped = centerCropToMax(oriented, MAX_WIDTH, MAX_HEIGHT)
            if (cropped !== oriented) {
                oriented.recycle()
                oriented = null
            }
            if (cropped !== decoded && decoded != null) {
                decoded.recycle()
                decoded = null
            }

            FileOutputStream(tmpDest, false).use { fos ->
                val ok = cropped.compress(Bitmap.CompressFormat.JPEG, 90, fos)
                fos.flush()
                if (!ok) return false
            }

            val dest = customWallpaperFile(appCtx)
            if (dest.exists()) dest.delete()
            if (!tmpDest.renameTo(dest)) {
                tmpDest.copyTo(dest, overwrite = true)
                tmpDest.delete()
            }

            KsTheme.setCustomWallpaperEnabled(appCtx, true)
            KsTheme.bumpWallpaperVersion(appCtx)
            true
        } catch (_: Throwable) {
            false
        } finally {
            if (tmpDest.exists()) {
                tmpDest.delete()
            }
            if (cropped != null && cropped !== oriented && cropped !== decoded && !cropped.isRecycled) {
                cropped.recycle()
            }
            if (oriented != null && oriented !== decoded && !oriented.isRecycled) {
                oriented.recycle()
            }
            if (decoded != null && !decoded.isRecycled) {
                decoded.recycle()
            }
        }
    }

    private fun decodeUriWithRetry(
        resolver: android.content.ContentResolver,
        uri: Uri,
        initialSampleSize: Int
    ): Bitmap? {
        var sample = initialSampleSize.coerceAtLeast(1)
        repeat(3) {
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            try {
                val bmp = resolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, opts)
                }
                if (bmp != null) return bmp
            } catch (_: OutOfMemoryError) {
                sample *= 2
            }
        }
        return null
    }

    /**
     * Applies the given wallpaper bitmap to the Android device system & lock screen wallpaper.
     */
    fun applyToSystemWallpaper(context: Context, bitmap: Bitmap): Result<Unit> {
        return try {
            val wm = WallpaperManager.getInstance(context.applicationContext)
            wm.setBitmap(bitmap, null, true, WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK)
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun decodeCustomFile(context: Context, targetW: Int, targetH: Int): Bitmap? {
        val file = customWallpaperFile(context)
        if (!file.exists() || file.length() <= 0L) return null

        var raw: Bitmap? = null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sample = calculateInSampleSize(bounds.outWidth, bounds.outHeight, targetW, targetH)
            repeat(2) {
                try {
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.RGB_565
                    }
                    raw = BitmapFactory.decodeFile(file.absolutePath, opts)
                    if (raw != null) return@repeat
                } catch (_: OutOfMemoryError) {
                    raw?.recycle()
                    raw = null
                    sample *= 2
                }
            }
            val decoded = raw ?: return null
            val fitted = centerCropToMax(decoded, targetW, targetH)
            if (fitted !== decoded && !decoded.isRecycled) {
                decoded.recycle()
            }
            raw = null
            fitted
        } catch (_: Throwable) {
            raw?.let { if (!it.isRecycled) it.recycle() }
            null
        }
    }

    @SuppressLint("ExifInterface")
    private fun readExifOrientation(context: Context, uri: Uri): Int {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Throwable) {
            ExifInterface.ORIENTATION_NORMAL
        }
    }

    private fun buildExifMatrix(orientation: Int): Matrix? {
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                m.postRotate(90f)
                m.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                m.postRotate(270f)
                m.postScale(-1f, 1f)
            }
            else -> return null
        }
        return m
    }

    private fun calculateInSampleSize(srcW: Int, srcH: Int, reqW: Int, reqH: Int): Int {
        var inSampleSize = 1
        if (srcH > reqH || srcW > reqW) {
            val halfH = srcH / 2
            val halfW = srcW / 2
            while ((halfH / inSampleSize) >= reqH && (halfW / inSampleSize) >= reqW) {
                inSampleSize *= 2
            }
        }
        // Guard against ultra-wide panoramas or 48MP photos where one axis is smaller than reqH
        val maxDecodeDim = max(reqW, reqH) * 2
        while ((srcW / inSampleSize) > maxDecodeDim || (srcH / inSampleSize) > maxDecodeDim) {
            inSampleSize *= 2
        }
        return inSampleSize.coerceAtLeast(1)
    }

    private fun centerCropToMax(src: Bitmap, targetW: Int, targetH: Int): Bitmap {
        if (src.width == targetW && src.height == targetH) return src
        val cfg = if (src.config == Bitmap.Config.RGB_565) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        val out = Bitmap.createBitmap(targetW, targetH, cfg)
        val canvas = Canvas(out)
        val scale = max(targetW.toFloat() / src.width.toFloat(), targetH.toFloat() / src.height.toFloat())
        val scaledW = src.width * scale
        val scaledH = src.height * scale
        val dx = (targetW - scaledW) * 0.5f
        val dy = (targetH - scaledH) * 0.5f
        val dst = RectF(dx, dy, dx + scaledW, dy + scaledH)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        canvas.drawBitmap(src, null, dst, paint)
        return out
    }

    // ---- Procedural iOS Wallpapers ----

    private fun drawBlackAurora(canvas: Canvas, w: Float, h: Float) {
        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w * 0.35f, h,
                intArrayOf(0xFF000000.toInt(), 0xFF060B18.toInt(), 0xFF0B0B12.toInt(), 0xFF000000.toInt()),
                floatArrayOf(0f, 0.38f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, basePaint)

        drawGlowOrb(canvas, w * 0.22f, h * 0.28f, w * 0.78f, 0x7A0A84FF.toInt(), 0x1E0A84FF)
        drawGlowOrb(canvas, w * 0.82f, h * 0.48f, w * 0.72f, 0x665E5CE6.toInt(), 0x145E5CE6)
        drawGlowOrb(canvas, w * 0.42f, h * 0.76f, w * 0.68f, 0x5264D2FF.toInt(), 0x1064D2FF)

        drawRibbonArc(canvas, w, h, 0x2664D2FF, topFactor = 0.18f, sweepFactor = 0.54f)
        drawBokehSet(canvas, w, h, intArrayOf(0x3364D2FF, 0x2E0A84FF, 0x29BF5AF2))
    }

    private fun drawBlackEclipse(canvas: Canvas, w: Float, h: Float) {
        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(0xFF000000.toInt(), 0xFF0A0C1A.toInt(), 0xFF050508.toInt(), 0xFF000000.toInt()),
                floatArrayOf(0f, 0.45f, 0.75f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, basePaint)

        val cx = w * 0.50f
        val cy = h * 0.43f
        val outerR = w * 0.54f
        drawGlowOrb(canvas, cx, cy, outerR * 1.45f, 0x803F5EFB.toInt(), 0x18BF5AF2)
        drawGlowOrb(canvas, cx + w * 0.08f, cy - h * 0.04f, outerR, 0x55BF5AF2, 0x00000000)

        // Crisp dark inner eclipse disc with rim light
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = w * 0.014f
            shader = LinearGradient(
                cx - outerR * 0.5f, cy - outerR * 0.5f,
                cx + outerR * 0.5f, cy + outerR * 0.5f,
                intArrayOf(0xAA64D2FF.toInt(), 0x440A84FF, 0x99BF5AF2.toInt()),
                null,
                Shader.TileMode.CLAMP
            )
        }
        val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy, outerR * 0.62f,
                intArrayOf(0xFF000000.toInt(), 0xFF020206.toInt(), 0xEE080912.toInt()),
                floatArrayOf(0f, 0.82f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, outerR * 0.58f, discPaint)
        canvas.drawCircle(cx, cy, outerR * 0.585f, rimPaint)
        drawBokehSet(canvas, w, h, intArrayOf(0x280A84FF, 0x24BF5AF2, 0x2264D2FF))
    }

    private fun drawWhitePearl(canvas: Canvas, w: Float, h: Float) {
        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(0xFFFFFFFF.toInt(), 0xFFF5F6FA.toInt(), 0xFFECEFF6.toInt(), 0xFFF7F8FB.toInt()),
                floatArrayOf(0f, 0.35f, 0.7f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, basePaint)

        drawGlowOrb(canvas, w * 0.18f, h * 0.24f, w * 0.85f, 0x557CC8FF, 0x107CC8FF)
        drawGlowOrb(canvas, w * 0.86f, h * 0.50f, w * 0.78f, 0x45D6B4FF, 0x0DD6B4FF)
        drawGlowOrb(canvas, w * 0.34f, h * 0.80f, w * 0.72f, 0x50A5E8FF, 0x0AA5E8FF)

        drawRibbonArc(canvas, w, h, 0x55FFFFFF, topFactor = 0.22f, sweepFactor = 0.52f)
        drawBokehSet(canvas, w, h, intArrayOf(0x66FFFFFF, 0x337CC8FF, 0x2AD6B4FF))
    }

    private fun drawWhiteFrost(canvas: Canvas, w: Float, h: Float) {
        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w * 0.2f, h,
                intArrayOf(0xFFF9FBFF.toInt(), 0xFFEEF3FA.toInt(), 0xFFE3ECF8.toInt(), 0xFFF5F7FB.toInt()),
                floatArrayOf(0f, 0.38f, 0.74f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, basePaint)

        drawGlowOrb(canvas, w * 0.78f, h * 0.22f, w * 0.80f, 0x48007AFF, 0x0C007AFF)
        drawGlowOrb(canvas, w * 0.15f, h * 0.56f, w * 0.82f, 0x445AC8FA, 0x0A5AC8FA)
        drawGlowOrb(canvas, w * 0.70f, h * 0.82f, w * 0.74f, 0x3A34C759, 0x0834C759)

        drawRibbonArc(canvas, w, h, 0x66FFFFFF, topFactor = 0.14f, sweepFactor = 0.62f)
        drawBokehSet(canvas, w, h, intArrayOf(0x70FFFFFF, 0x2A007AFF, 0x2E5AC8FA))
    }

    private fun drawCreamyLatte(canvas: Canvas, w: Float, h: Float) {
        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w * 0.4f, h,
                intArrayOf(0xFFFDF8EE.toInt(), 0xFFF6EFE2.toInt(), 0xFFEDE0CA.toInt(), 0xFFF5EBDC.toInt()),
                floatArrayOf(0f, 0.35f, 0.74f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, basePaint)

        drawGlowOrb(canvas, w * 0.78f, h * 0.26f, w * 0.82f, 0x52DDA16B, 0x12DDA16B)
        drawGlowOrb(canvas, w * 0.18f, h * 0.54f, w * 0.84f, 0x5EC67D4B, 0x14C67D4B)
        drawGlowOrb(canvas, w * 0.56f, h * 0.82f, w * 0.72f, 0x80FFFDF8.toInt(), 0x18FFFDF8)

        drawRibbonArc(canvas, w, h, 0x66FFFDF8, topFactor = 0.20f, sweepFactor = 0.55f)
        drawBokehSet(canvas, w, h, intArrayOf(0x70FFFDF8, 0x33C67D4B, 0x2EDDA16B))
    }

    private fun drawCreamySand(canvas: Canvas, w: Float, h: Float) {
        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
            shader = LinearGradient(
                w, 0f, 0f, h,
                intArrayOf(0xFFFAF3E6.toInt(), 0xFFF2E6D1.toInt(), 0xFFE5D2B5.toInt(), 0xFFF4E9D6.toInt()),
                floatArrayOf(0f, 0.4f, 0.78f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, basePaint)

        drawGlowOrb(canvas, w * 0.24f, h * 0.25f, w * 0.80f, 0x4EC88A55, 0x10C88A55)
        drawGlowOrb(canvas, w * 0.84f, h * 0.58f, w * 0.78f, 0x48B86B3A, 0x0EB86B3A)
        drawGlowOrb(canvas, w * 0.42f, h * 0.84f, w * 0.68f, 0x44D6B882, 0x0CD6B882)

        // Warm dune wave silhouette
        val wavePath = Path().apply {
            moveTo(0f, h * 0.62f)
            cubicTo(w * 0.30f, h * 0.52f, w * 0.68f, h * 0.72f, w, h * 0.58f)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, h * 0.55f, 0f, h,
                intArrayOf(0x40FFFBF2, 0x20DFC8A4),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawPath(wavePath, wavePaint)
        drawBokehSet(canvas, w, h, intArrayOf(0x66FFFBF2, 0x2AB86B3A, 0x28D6B882))
    }

    private fun drawGlowOrb(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        centerColor: Int,
        midColor: Int
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
            shader = RadialGradient(
                cx, cy, radius,
                intArrayOf(centerColor, midColor, Color.TRANSPARENT),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, radius, paint)
    }

    private fun drawRibbonArc(
        canvas: Canvas,
        w: Float,
        h: Float,
        strokeColor: Int,
        topFactor: Float,
        sweepFactor: Float
    ) {
        val path = Path().apply {
            moveTo(-w * 0.1f, h * topFactor)
            cubicTo(
                w * 0.25f, h * (topFactor + sweepFactor * 0.45f),
                w * 0.70f, h * (topFactor + sweepFactor * 0.15f),
                w * 1.1f, h * (topFactor + sweepFactor)
            )
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = w * 0.14f
            strokeCap = Paint.Cap.ROUND
            color = strokeColor
        }
        canvas.drawPath(path, paint)
    }

    private fun drawBokehSet(canvas: Canvas, w: Float, h: Float, colors: IntArray) {
        val specs = arrayOf(
            floatArrayOf(0.14f, 0.16f, 0.085f),
            floatArrayOf(0.84f, 0.19f, 0.065f),
            floatArrayOf(0.68f, 0.36f, 0.105f),
            floatArrayOf(0.24f, 0.48f, 0.070f),
            floatArrayOf(0.80f, 0.67f, 0.095f),
            floatArrayOf(0.16f, 0.78f, 0.115f),
            floatArrayOf(0.55f, 0.89f, 0.060f)
        )
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in specs.indices) {
            val s = specs[i]
            p.color = colors[i % colors.size]
            canvas.drawCircle(w * s[0], h * s[1], w * s[2], p)
        }
    }

    /**
     * Fast low-RAM StackBlur: downscales to max 280px width, runs integer StackBlur, then scales smoothly back.
     */
    fun fastSoftBlur(src: Bitmap, radius: Int = 18): Bitmap {
        val w = src.width
        val h = src.height
        if (w < 4 || h < 4 || radius < 1 || src.isRecycled) return src

        val targetBlurW = min(w, 280)
        val scale = targetBlurW.toFloat() / w.toFloat()
        val targetBlurH = (h * scale).roundToInt().coerceAtLeast(4)

        var small: Bitmap? = null
        return try {
            val scaled = Bitmap.createScaledBitmap(src, targetBlurW, targetBlurH, true)
            val workBitmap: Bitmap = if (scaled === src || !scaled.isMutable) {
                val mutableCopy = scaled.copy(Bitmap.Config.ARGB_8888, true)
                if (scaled !== src && !scaled.isRecycled) scaled.recycle()
                mutableCopy
            } else {
                scaled
            }
            small = workBitmap
            stackBlurInPlace(workBitmap, radius.coerceIn(2, 32))
            val out = Bitmap.createScaledBitmap(workBitmap, w, h, true)
            if (out !== workBitmap && workBitmap !== src && !workBitmap.isRecycled) {
                workBitmap.recycle()
            }
            out
        } catch (_: OutOfMemoryError) {
            small?.let { if (it !== src && !it.isRecycled) it.recycle() }
            src
        }
    }

    private fun stackBlurInPlace(bitmap: Bitmap, radius: Int) {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 2 || h < 2 || radius < 1) return

        val pix = IntArray(w * h)
        bitmap.getPixels(pix, 0, w, 0, 0, w, h)

        val wm = w - 1
        val hm = h - 1
        val wh = w * h
        val div = radius + radius + 1

        val r = IntArray(wh)
        val g = IntArray(wh)
        val b = IntArray(wh)
        var rsum: Int
        var gsum: Int
        var bsum: Int
        var x: Int
        var y: Int
        var i: Int
        var p: Int
        var yp: Int
        var yi: Int
        var yw: Int
        val vmin = IntArray(max(w, h))

        var divsum = (div + 1) shr 1
        divsum *= divsum
        val dv = IntArray(256 * divsum)
        i = 0
        while (i < 256 * divsum) {
            dv[i] = i / divsum
            i++
        }

        yi = 0
        yw = 0

        val stack = Array(div) { IntArray(3) }
        var stackpointer: Int
        var stackstart: Int
        var sir: IntArray
        var rbs: Int
        val r1 = radius + 1
        var routsum: Int
        var goutsum: Int
        var boutsum: Int
        var rinsum: Int
        var ginsum: Int
        var binsum: Int

        y = 0
        while (y < h) {
            bsum = 0
            gsum = 0
            rsum = 0
            boutsum = 0
            goutsum = 0
            routsum = 0
            binsum = 0
            ginsum = 0
            rinsum = 0
            i = -radius
            while (i <= radius) {
                p = pix[yi + min(wm, max(i, 0))]
                sir = stack[i + radius]
                sir[0] = (p and 0xff0000) shr 16
                sir[1] = (p and 0x00ff00) shr 8
                sir[2] = p and 0x0000ff
                rbs = r1 - abs(i)
                rsum += sir[0] * rbs
                gsum += sir[1] * rbs
                bsum += sir[2] * rbs
                if (i > 0) {
                    rinsum += sir[0]
                    ginsum += sir[1]
                    binsum += sir[2]
                } else {
                    routsum += sir[0]
                    goutsum += sir[1]
                    boutsum += sir[2]
                }
                i++
            }
            stackpointer = radius

            x = 0
            while (x < w) {
                r[yi] = dv[rsum]
                g[yi] = dv[gsum]
                b[yi] = dv[bsum]

                rsum -= routsum
                gsum -= goutsum
                bsum -= boutsum

                stackstart = stackpointer - radius + div
                sir = stack[stackstart % div]

                routsum -= sir[0]
                goutsum -= sir[1]
                boutsum -= sir[2]

                if (y == 0) {
                    vmin[x] = min(x + radius + 1, wm)
                }
                p = pix[yw + vmin[x]]

                sir[0] = (p and 0xff0000) shr 16
                sir[1] = (p and 0x00ff00) shr 8
                sir[2] = p and 0x0000ff

                rinsum += sir[0]
                ginsum += sir[1]
                binsum += sir[2]

                rsum += rinsum
                gsum += ginsum
                bsum += binsum

                stackpointer = (stackpointer + 1) % div
                sir = stack[stackpointer % div]

                routsum += sir[0]
                goutsum += sir[1]
                boutsum += sir[2]

                rinsum -= sir[0]
                ginsum -= sir[1]
                binsum -= sir[2]

                yi++
                x++
            }
            yw += w
            y++
        }

        x = 0
        while (x < w) {
            bsum = 0
            gsum = 0
            rsum = 0
            boutsum = 0
            goutsum = 0
            routsum = 0
            binsum = 0
            ginsum = 0
            rinsum = 0
            yp = -radius * w
            i = -radius
            while (i <= radius) {
                yi = max(0, yp) + x
                sir = stack[i + radius]
                sir[0] = r[yi]
                sir[1] = g[yi]
                sir[2] = b[yi]
                rbs = r1 - abs(i)
                rsum += r[yi] * rbs
                gsum += g[yi] * rbs
                bsum += b[yi] * rbs
                if (i > 0) {
                    rinsum += sir[0]
                    ginsum += sir[1]
                    binsum += sir[2]
                } else {
                    routsum += sir[0]
                    goutsum += sir[1]
                    boutsum += sir[2]
                }
                if (i < hm) {
                    yp += w
                }
                i++
            }
            yi = x
            stackpointer = radius
            y = 0
            while (y < h) {
                pix[yi] = (0xff000000.toInt() or (dv[rsum] shl 16) or (dv[gsum] shl 8) or dv[bsum])

                rsum -= routsum
                gsum -= goutsum
                bsum -= boutsum

                stackstart = stackpointer - radius + div
                sir = stack[stackstart % div]

                routsum -= sir[0]
                goutsum -= sir[1]
                boutsum -= sir[2]

                if (x == 0) {
                    vmin[y] = min(y + r1, hm) * w
                }
                p = x + vmin[y]

                sir[0] = r[p]
                sir[1] = g[p]
                sir[2] = b[p]

                rinsum += sir[0]
                ginsum += sir[1]
                binsum += sir[2]

                rsum += rinsum
                gsum += ginsum
                bsum += binsum

                stackpointer = (stackpointer + 1) % div
                sir = stack[stackpointer]

                routsum += sir[0]
                goutsum += sir[1]
                boutsum += sir[2]

                rinsum -= sir[0]
                ginsum -= sir[1]
                binsum -= sir[2]

                yi += w
                y++
            }
            x++
        }

        bitmap.setPixels(pix, 0, w, 0, 0, w, h)
    }
}
