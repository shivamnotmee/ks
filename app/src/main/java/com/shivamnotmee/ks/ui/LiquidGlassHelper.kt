package com.shivamnotmee.ks.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.view.View
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce

/**
 * Lightweight iOS Liquid Glass & Spring physics helper tuned for 60 FPS on Helio P22 / 2 GB RAM.
 */
object LiquidGlassHelper {

    fun springScale(view: View, targetScale: Float) {
        val sx = SpringAnimation(view, DynamicAnimation.SCALE_X, targetScale).apply {
            spring.dampingRatio = SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY
            spring.stiffness = SpringForce.STIFFNESS_MEDIUM
        }
        val sy = SpringAnimation(view, DynamicAnimation.SCALE_Y, targetScale).apply {
            spring.dampingRatio = SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY
            spring.stiffness = SpringForce.STIFFNESS_MEDIUM
        }
        sx.start()
        sy.start()
    }

    fun springTranslateY(view: View, targetY: Float, onEnd: (() -> Unit)? = null) {
        SpringAnimation(view, DynamicAnimation.TRANSLATION_Y, targetY).apply {
            spring.dampingRatio = SpringForce.DAMPING_RATIO_NO_BOUNCY
            spring.stiffness = SpringForce.STIFFNESS_LOW
            if (onEnd != null) {
                addEndListener { _, _, _, _ -> onEnd() }
            }
            start()
        }
    }

    /**
     * Renders any Android app icon into a consistent iOS-style squircle bitmap (bounded size).
     */
    fun toSquircleBitmap(context: Context, drawable: Drawable, sizePx: Int): Bitmap {
        val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val radius = sizePx * 0.24f
        val path = Path().apply {
            addRoundRect(RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat()), radius, radius, Path.Direction.CW)
        }
        canvas.clipPath(path)

        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(drawable.bitmap, null, RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat()), paint)
        } else {
            drawable.setBounds(0, 0, sizePx, sizePx)
            drawable.draw(canvas)
        }

        // Subtle iOS specular border
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = context.resources.displayMetrics.density * 0.8f
            color = 0x33FFFFFF
        }
        canvas.drawRoundRect(RectF(0.5f, 0.5f, sizePx - 0.5f, sizePx - 0.5f), radius, radius, borderPaint)
        return out
    }
}
