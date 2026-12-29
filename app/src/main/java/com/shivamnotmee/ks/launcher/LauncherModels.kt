package com.shivamnotmee.ks.launcher

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import com.shivamnotmee.ks.cleaner.CleanerActivity
import com.shivamnotmee.ks.core.FormatUtils
import com.shivamnotmee.ks.core.KsApplication
import com.shivamnotmee.ks.pdf.PdfStudioActivity
import com.shivamnotmee.ks.setup.SetupWizardActivity
import com.shivamnotmee.ks.theme.ThemeWallpaperActivity
import com.shivamnotmee.ks.ui.LiquidGlassHelper

data class LauncherAppEntry(
    val label: String,
    val packageName: String,
    val activityName: String?,
    val category: String,
    val customTarget: Class<*>? = null,
    val badgeColor: Int = 0
)

object LauncherAppRepository {

    fun loadAllApps(context: Context): List<LauncherAppEntry> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolved = pm.queryIntentActivities(intent, 0)
        val list = ArrayList<LauncherAppEntry>(resolved.size + 5)

        // Built-in KS iOS Apps always pinned cleanly at the top
        list.add(
            LauncherAppEntry(
                label = "KS Cleaner",
                packageName = context.packageName,
                activityName = CleanerActivity::class.java.name,
                category = "Productivity",
                customTarget = CleanerActivity::class.java,
                badgeColor = 0xFF30D158.toInt()
            )
        )
        list.add(
            LauncherAppEntry(
                label = "KS PDF",
                packageName = context.packageName,
                activityName = PdfStudioActivity::class.java.name,
                category = "Productivity",
                customTarget = PdfStudioActivity::class.java,
                badgeColor = 0xFFFF453A.toInt()
            )
        )
        list.add(
            LauncherAppEntry(
                label = "KS Themes",
                packageName = context.packageName,
                activityName = ThemeWallpaperActivity::class.java.name,
                category = "Personalization",
                customTarget = ThemeWallpaperActivity::class.java,
                badgeColor = 0xFFBF5AF2.toInt()
            )
        )
        list.add(
            LauncherAppEntry(
                label = "KS Setup",
                packageName = context.packageName,
                activityName = SetupWizardActivity::class.java.name,
                category = "Utilities",
                customTarget = SetupWizardActivity::class.java,
                badgeColor = 0xFF0A84FF.toInt()
            )
        )

        for (ri in resolved) {
            val pkg = ri.activityInfo.packageName
            if (pkg == context.packageName) continue
            val label = ri.loadLabel(pm)?.toString() ?: pkg
            list.add(
                LauncherAppEntry(
                    label = label,
                    packageName = pkg,
                    activityName = ri.activityInfo.name,
                    category = FormatUtils.categorizePackage(pkg, label)
                )
            )
        }
        return list.sortedBy { it.label.lowercase() }
    }

    fun getSquircleIcon(context: Context, entry: LauncherAppEntry, sizePx: Int): Bitmap {
        val app = context.applicationContext as KsApplication
        val key = "${entry.packageName}/${entry.activityName ?: "main"}/$sizePx"
        app.iconCache.get(key)?.let { return it }

        val bmp = if (entry.customTarget != null) {
            renderCustomKsIcon(entry, sizePx)
        } else {
            val pm = context.packageManager
            val d: Drawable = try {
                if (entry.activityName != null) {
                    pm.getActivityIcon(android.content.ComponentName(entry.packageName, entry.activityName))
                } else {
                    pm.getApplicationIcon(entry.packageName)
                }
            } catch (_: Exception) {
                context.getDrawable(android.R.drawable.sym_def_app_icon)!!
            }
            LiquidGlassHelper.toSquircleBitmap(context, d, sizePx)
        }
        app.iconCache.put(key, bmp)
        return bmp
    }

    private fun renderCustomKsIcon(entry: LauncherAppEntry, sizePx: Int): Bitmap {
        val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val r = sizePx * 0.24f

        if (entry.customTarget == ThemeWallpaperActivity::class.java) {
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1C1C26.toInt() }
            c.drawRoundRect(RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat()), r, r, bgPaint)

            val cx = sizePx * 0.5f
            val cy = sizePx * 0.5f
            val offset = sizePx * 0.16f
            val dotR = sizePx * 0.18f
            val petalPaint = Paint(Paint.ANTI_ALIAS_FLAG)

            petalPaint.color = 0xCC0A84FF.toInt()
            c.drawCircle(cx, cy - offset, dotR, petalPaint)
            petalPaint.color = 0xCCBF5AF2.toInt()
            c.drawCircle(cx + offset, cy, dotR, petalPaint)
            petalPaint.color = 0xCCC67D4B.toInt()
            c.drawCircle(cx, cy + offset, dotR, petalPaint)
            petalPaint.color = 0xCCF6EFE2.toInt()
            c.drawCircle(cx - offset, cy, dotR, petalPaint)
            return out
        }

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = entry.badgeColor }
        c.drawRoundRect(RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat()), r, r, bgPaint)

        val tag = when (entry.customTarget) {
            CleanerActivity::class.java -> "⚡"
            PdfStudioActivity::class.java -> "PDF"
            else -> "⚙"
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textAlign = Paint.Align.CENTER
            textSize = if (tag.length > 1) sizePx * 0.28f else sizePx * 0.42f
            isFakeBoldText = true
        }
        val y = sizePx / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
        c.drawText(tag, sizePx / 2f, y, textPaint)
        return out
    }

    fun launch(context: Context, entry: LauncherAppEntry) {
        if (entry.customTarget != null) {
            context.startActivity(Intent(context, entry.customTarget).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        val launchIntent = context.packageManager.getLaunchIntentForPackage(entry.packageName)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
        }
    }
}
