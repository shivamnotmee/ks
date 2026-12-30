package com.shivamnotmee.ks.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.Shader
import com.shivamnotmee.ks.core.KsIconStyle
import com.shivamnotmee.ks.core.ThemePalette
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

enum class IosIconGlyph {
    PHONE,
    MESSAGES,
    SAFARI,
    CAMERA,
    PHOTOS,
    SETTINGS,
    CLOCK,
    CALCULATOR,
    MUSIC,
    FILES,
    MAIL,
    MAPS,
    CALENDAR,
    STORE
}

/**
 * Zero-bloat built-in iOS Icon Pack & iOS 18/26 Icon Style Processor (Classic, Dark, Clear Glass, Tinted).
 * Renders crisp Canvas icons on the fly with zero extra PNG assets in the APK.
 */
object IosIconPack {

    fun matchGlyph(packageName: String, label: String): IosIconGlyph? {
        val p = packageName.lowercase(Locale.US)
        val l = label.lowercase(Locale.US)
        return when {
            p.contains("dialer") || p.contains("telecom") || l == "phone" -> IosIconGlyph.PHONE
            p.contains("messaging") || p.contains("mms") || p.contains("sms") || l == "messages" -> IosIconGlyph.MESSAGES
            p.contains("chrome") || p.contains("browser") || p.contains("firefox") || l.contains("browser") -> IosIconGlyph.SAFARI
            p.contains("camera") || l == "camera" -> IosIconGlyph.CAMERA
            p.contains("gallery") || p.contains("photos") || l == "photos" || l == "album" -> IosIconGlyph.PHOTOS
            p == "com.android.settings" || l == "settings" -> IosIconGlyph.SETTINGS
            p.contains("deskclock") || p.contains("clock") || l == "clock" -> IosIconGlyph.CLOCK
            p.contains("calculator") || l == "calculator" -> IosIconGlyph.CALCULATOR
            p.contains("music") || p.contains("spotify") || l == "music" -> IosIconGlyph.MUSIC
            p.contains("documentsui") || p.contains("filemanager") || l == "files" -> IosIconGlyph.FILES
            p.contains("gm") || p.contains("mail") || l == "gmail" || l == "mail" -> IosIconGlyph.MAIL
            p.contains("maps") || l == "maps" -> IosIconGlyph.MAPS
            p.contains("calendar") || l == "calendar" -> IosIconGlyph.CALENDAR
            p.contains("vending") || p.contains("appstore") || l.contains("play store") -> IosIconGlyph.STORE
            else -> null
        }
    }

    fun renderPackIcon(
        glyph: IosIconGlyph,
        sizePx: Int,
        style: KsIconStyle,
        palette: ThemePalette
    ): Bitmap {
        val s = sizePx.coerceIn(16, 256)
        val out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val sf = s.toFloat()
        val r = sf * 0.24f

        val (cTop, cBot) = when (glyph) {
            IosIconGlyph.PHONE, IosIconGlyph.MESSAGES -> 0xFF65E875.toInt() to 0xFF28CD41.toInt()
            IosIconGlyph.SAFARI, IosIconGlyph.MAIL, IosIconGlyph.STORE -> 0xFF42B8FF.toInt() to 0xFF007AFF.toInt()
            IosIconGlyph.CAMERA -> 0xFF545458.toInt() to 0xFF2C2C2E.toInt()
            IosIconGlyph.PHOTOS, IosIconGlyph.CALENDAR, IosIconGlyph.FILES -> 0xFFFFFFFF.toInt() to 0xFFEFEFF4.toInt()
            IosIconGlyph.SETTINGS -> 0xFF8E8E93.toInt() to 0xFF636366.toInt()
            IosIconGlyph.CLOCK, IosIconGlyph.CALCULATOR -> 0xFF2C2C2E.toInt() to 0xFF1C1C1E.toInt()
            IosIconGlyph.MUSIC -> 0xFFFF5E7E.toInt() to 0xFFFA243C.toInt()
            IosIconGlyph.MAPS -> 0xFF5EE29B.toInt() to 0xFF2AA86B.toInt()
        }

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val fgColor: Int
        when (style) {
            KsIconStyle.CLASSIC -> {
                bgPaint.shader = LinearGradient(0f, 0f, 0f, sf, cTop, cBot, Shader.TileMode.CLAMP)
                fgColor = if (glyph == IosIconGlyph.PHOTOS || glyph == IosIconGlyph.CALENDAR || glyph == IosIconGlyph.FILES) {
                    cBot.let { if (glyph == IosIconGlyph.FILES) 0xFF007AFF.toInt() else 0xFFFF3B30.toInt() }
                } else {
                    0xFFFFFFFF.toInt()
                }
            }
            KsIconStyle.DARK -> {
                bgPaint.color = 0xFF1C1C20.toInt()
                fgColor = cTop
            }
            KsIconStyle.CLEAR -> {
                bgPaint.color = if (palette.isLight) 0x99FFFFFF.toInt() else 0x662A2A34
                fgColor = if (palette.isLight) 0xE6111114.toInt() else 0xF2FFFFFF.toInt()
            }
            KsIconStyle.TINTED -> {
                bgPaint.color = if (palette.isLight) 0xE6FFFFFF.toInt() else 0xE6191920.toInt()
                fgColor = palette.accentColor
            }
        }

        c.drawRoundRect(RectF(0f, 0f, sf, sf), r, r, bgPaint)
        drawGlyph(c, glyph, sf, fgColor)

        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.style = Paint.Style.STROKE
            strokeWidth = sf * 0.025f
            color = if (style == KsIconStyle.CLEAR) 0x66FFFFFF else 0x30FFFFFF
        }
        c.drawRoundRect(RectF(0.5f, 0.5f, sf - 0.5f, sf - 0.5f), r, r, border)
        return out
    }

    fun applyStyleToBitmap(
        context: Context,
        src: Bitmap,
        style: KsIconStyle,
        palette: ThemePalette
    ): Bitmap {
        if (style == KsIconStyle.CLASSIC) return src
        val w = src.width
        val h = src.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val wf = w.toFloat()
        val hf = h.toFloat()
        val r = wf * 0.24f
        val path = Path().apply { addRoundRect(RectF(0f, 0f, wf, hf), r, r, Path.Direction.CW) }
        c.clipPath(path)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        when (style) {
            KsIconStyle.DARK -> {
                c.drawColor(0xFF1A1A20.toInt())
                val cm = ColorMatrix().apply { setScale(0.84f, 0.84f, 0.84f, 1f) }
                paint.colorFilter = ColorMatrixColorFilter(cm)
                c.drawBitmap(src, null, RectF(wf * 0.06f, hf * 0.06f, wf * 0.94f, hf * 0.94f), paint)
            }
            KsIconStyle.CLEAR -> {
                c.drawColor(if (palette.isLight) 0x80FFFFFF.toInt() else 0x5522222A)
                val cm = ColorMatrix().apply { setSaturation(0.35f) }
                paint.colorFilter = ColorMatrixColorFilter(cm)
                paint.alpha = 215
                c.drawBitmap(src, null, RectF(0f, 0f, wf, hf), paint)
            }
            KsIconStyle.TINTED -> {
                c.drawColor(if (palette.isLight) 0xE6FFFFFF.toInt() else 0xE618181E.toInt())
                paint.colorFilter = PorterDuffColorFilter(palette.accentColor, PorterDuff.Mode.SRC_ATOP)
                paint.alpha = 230
                c.drawBitmap(src, null, RectF(wf * 0.05f, hf * 0.05f, wf * 0.95f, hf * 0.95f), paint)
            }
            KsIconStyle.CLASSIC -> c.drawBitmap(src, 0f, 0f, paint)
        }

        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.style = Paint.Style.STROKE
            strokeWidth = context.resources.displayMetrics.density * 1f
            color = if (style == KsIconStyle.CLEAR) 0x66FFFFFF else 0x33FFFFFF
        }
        c.drawRoundRect(RectF(0.5f, 0.5f, wf - 0.5f, hf - 0.5f), r, r, border)
        return out
    }

    private fun drawGlyph(c: Canvas, glyph: IosIconGlyph, sf: Float, color: Int) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = sf * 0.07f
        }
        val cx = sf * 0.5f
        val cy = sf * 0.5f

        when (glyph) {
            IosIconGlyph.PHONE -> {
                val p = Path().apply {
                    moveTo(sf * 0.30f, sf * 0.25f)
                    lineTo(sf * 0.41f, sf * 0.25f)
                    lineTo(sf * 0.45f, sf * 0.39f)
                    lineTo(sf * 0.37f, sf * 0.46f)
                    quadTo(sf * 0.44f, sf * 0.58f, sf * 0.54f, sf * 0.63f)
                    lineTo(sf * 0.61f, sf * 0.55f)
                    lineTo(sf * 0.75f, sf * 0.59f)
                    lineTo(sf * 0.75f, sf * 0.70f)
                    quadTo(sf * 0.72f, sf * 0.77f, sf * 0.60f, sf * 0.75f)
                    quadTo(sf * 0.27f, sf * 0.66f, sf * 0.25f, sf * 0.35f)
                    quadTo(sf * 0.24f, sf * 0.26f, sf * 0.30f, sf * 0.25f)
                    close()
                }
                c.drawPath(p, fill)
            }
            IosIconGlyph.MESSAGES -> {
                c.drawOval(RectF(sf * 0.20f, sf * 0.24f, sf * 0.80f, sf * 0.70f), fill)
                val tail = Path().apply {
                    moveTo(sf * 0.34f, sf * 0.64f)
                    lineTo(sf * 0.24f, sf * 0.77f)
                    lineTo(sf * 0.45f, sf * 0.67f)
                    close()
                }
                c.drawPath(tail, fill)
            }
            IosIconGlyph.SAFARI -> {
                c.drawCircle(cx, cy, sf * 0.30f, stroke)
                val needle = Path().apply {
                    moveTo(sf * 0.66f, sf * 0.34f)
                    lineTo(sf * 0.54f, sf * 0.54f)
                    lineTo(sf * 0.34f, sf * 0.66f)
                    lineTo(sf * 0.46f, sf * 0.46f)
                    close()
                }
                c.drawPath(needle, fill)
            }
            IosIconGlyph.CAMERA -> {
                c.drawRoundRect(RectF(sf * 0.20f, sf * 0.32f, sf * 0.80f, sf * 0.72f), sf * 0.09f, sf * 0.09f, stroke)
                c.drawRoundRect(RectF(sf * 0.38f, sf * 0.24f, sf * 0.62f, sf * 0.33f), sf * 0.04f, sf * 0.04f, fill)
                c.drawCircle(cx, sf * 0.52f, sf * 0.11f, stroke)
            }
            IosIconGlyph.PHOTOS -> {
                for (i in 0 until 6) {
                    val a = i * Math.PI / 3.0
                    val px = cx + (sf * 0.16f * cos(a)).toFloat()
                    val py = cy + (sf * 0.16f * sin(a)).toFloat()
                    fill.alpha = 185
                    c.drawCircle(px, py, sf * 0.11f, fill)
                }
                fill.alpha = 255
            }
            IosIconGlyph.SETTINGS -> {
                c.drawCircle(cx, cy, sf * 0.17f, stroke)
                for (i in 0 until 8) {
                    val a = i * (Math.PI / 4.0)
                    c.drawLine(
                        cx + (sf * 0.21f * cos(a)).toFloat(),
                        cy + (sf * 0.21f * sin(a)).toFloat(),
                        cx + (sf * 0.29f * cos(a)).toFloat(),
                        cy + (sf * 0.29f * sin(a)).toFloat(),
                        stroke
                    )
                }
            }
            IosIconGlyph.CLOCK -> {
                c.drawCircle(cx, cy, sf * 0.30f, stroke)
                c.drawLine(cx, cy, cx, sf * 0.31f, stroke)
                c.drawLine(cx, cy, sf * 0.66f, sf * 0.55f, stroke)
            }
            IosIconGlyph.CALCULATOR -> {
                c.drawRoundRect(RectF(sf * 0.26f, sf * 0.20f, sf * 0.74f, sf * 0.80f), sf * 0.08f, sf * 0.08f, stroke)
                c.drawRect(RectF(sf * 0.33f, sf * 0.27f, sf * 0.67f, sf * 0.40f), fill)
                for (rIdx in 0..1) {
                    for (cIdx in 0..2) {
                        c.drawCircle(sf * (0.37f + cIdx * 0.13f), sf * (0.52f + rIdx * 0.14f), sf * 0.042f, fill)
                    }
                }
            }
            IosIconGlyph.MUSIC -> {
                val note = Path().apply {
                    moveTo(sf * 0.42f, sf * 0.64f)
                    lineTo(sf * 0.42f, sf * 0.29f)
                    lineTo(sf * 0.68f, sf * 0.24f)
                    lineTo(sf * 0.68f, sf * 0.59f)
                }
                c.drawPath(note, stroke)
                c.drawCircle(sf * 0.36f, sf * 0.66f, sf * 0.08f, fill)
                c.drawCircle(sf * 0.62f, sf * 0.61f, sf * 0.08f, fill)
            }
            IosIconGlyph.FILES -> {
                val folder = Path().apply {
                    moveTo(sf * 0.20f, sf * 0.32f)
                    lineTo(sf * 0.44f, sf * 0.32f)
                    lineTo(sf * 0.50f, sf * 0.38f)
                    lineTo(sf * 0.80f, sf * 0.38f)
                    lineTo(sf * 0.80f, sf * 0.72f)
                    lineTo(sf * 0.20f, sf * 0.72f)
                    close()
                }
                c.drawPath(folder, fill)
            }
            IosIconGlyph.MAIL -> {
                c.drawRoundRect(RectF(sf * 0.20f, sf * 0.30f, sf * 0.80f, sf * 0.70f), sf * 0.07f, sf * 0.07f, stroke)
                c.drawLine(sf * 0.22f, sf * 0.34f, cx, sf * 0.54f, stroke)
                c.drawLine(sf * 0.78f, sf * 0.34f, cx, sf * 0.54f, stroke)
            }
            IosIconGlyph.MAPS -> {
                c.drawCircle(cx, sf * 0.42f, sf * 0.16f, stroke)
                c.drawLine(cx, sf * 0.58f, cx, sf * 0.76f, stroke)
                c.drawCircle(cx, sf * 0.42f, sf * 0.055f, fill)
            }
            IosIconGlyph.CALENDAR -> {
                c.drawRoundRect(RectF(sf * 0.22f, sf * 0.24f, sf * 0.78f, sf * 0.76f), sf * 0.09f, sf * 0.09f, stroke)
                c.drawRect(RectF(sf * 0.22f, sf * 0.24f, sf * 0.78f, sf * 0.40f), fill)
                val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color
                    textAlign = Paint.Align.CENTER
                    textSize = sf * 0.26f
                    isFakeBoldText = true
                }
                c.drawText("30", cx, sf * 0.67f, tp)
            }
            IosIconGlyph.STORE -> {
                c.drawLine(sf * 0.32f, sf * 0.70f, cx, sf * 0.27f, stroke)
                c.drawLine(sf * 0.68f, sf * 0.70f, cx, sf * 0.27f, stroke)
                c.drawLine(sf * 0.28f, sf * 0.56f, sf * 0.72f, sf * 0.56f, stroke)
            }
        }
    }
}
