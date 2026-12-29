package com.shivamnotmee.ks.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.view.View
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import java.util.WeakHashMap

/**
 * Lightweight iOS Liquid Glass & Spring physics helper tuned for 60 FPS on Helio P22 / 2 GB RAM.
 */
object LiquidGlassHelper {

    private val activeScaleX = WeakHashMap<View, SpringAnimation>()
    private val activeScaleY = WeakHashMap<View, SpringAnimation>()
    private val activeTranslateY = WeakHashMap<View, SpringAnimation>()

    fun springScale(view: View, targetScale: Float) {
        val sx = activeScaleX.getOrPut(view) {
            SpringAnimation(view, DynamicAnimation.SCALE_X, targetScale).apply {
                spring.dampingRatio = SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY
                spring.stiffness = SpringForce.STIFFNESS_MEDIUM
            }
        }
        val sy = activeScaleY.getOrPut(view) {
            SpringAnimation(view, DynamicAnimation.SCALE_Y, targetScale).apply {
                spring.dampingRatio = SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY
                spring.stiffness = SpringForce.STIFFNESS_MEDIUM
            }
        }
        sx.animateToFinalPosition(targetScale)
        sy.animateToFinalPosition(targetScale)
    }

    fun springTranslateY(view: View, targetY: Float, onEnd: (() -> Unit)? = null) {
        activeTranslateY.remove(view)?.cancel()
        val anim = SpringAnimation(view, DynamicAnimation.TRANSLATION_Y, targetY).apply {
            spring.dampingRatio = SpringForce.DAMPING_RATIO_NO_BOUNCY
            spring.stiffness = SpringForce.STIFFNESS_MEDIUM
            addEndListener { _, canceled, _, _ ->
                activeTranslateY.remove(view)
                if (!canceled) {
                    onEnd?.invoke()
                }
            }
        }
        activeTranslateY[view] = anim
        anim.start()
    }

    /**
     * Renders any Android app icon into a consistent iOS-style squircle bitmap (bounded size).
     */
    fun toSquircleBitmap(context: Context, drawable: Drawable, sizePx: Int): Bitmap {
        val s = sizePx.coerceIn(16, 256)
        val out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val sf = s.toFloat()
        val radius = sf * 0.24f
        val rect = RectF(0f, 0f, sf, sf)
        val path = Path().apply {
            addRoundRect(rect, radius, radius, Path.Direction.CW)
        }
        canvas.save()
        canvas.clipPath(path)

        if (drawable is BitmapDrawable && drawable.bitmap != null && !drawable.bitmap.isRecycled) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(drawable.bitmap, null, rect, paint)
        } else {
            val oldBounds = Rect(drawable.bounds)
            drawable.setBounds(0, 0, s, s)
            drawable.draw(canvas)
            drawable.bounds = oldBounds
        }
        canvas.restore()

        // Subtle iOS specular border
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = context.resources.displayMetrics.density * 0.8f
            color = 0x33FFFFFF
        }
        canvas.drawRoundRect(RectF(0.5f, 0.5f, sf - 0.5f, sf - 0.5f), radius, radius, borderPaint)
        return out
    }
}
