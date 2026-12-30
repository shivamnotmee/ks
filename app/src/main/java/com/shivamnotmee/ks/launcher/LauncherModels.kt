package com.shivamnotmee.ks.launcher

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.widget.Toast
import androidx.appcompat.content.res.AppCompatResources
import com.shivamnotmee.ks.cleaner.CleanerActivity
import com.shivamnotmee.ks.core.FormatUtils
import com.shivamnotmee.ks.core.KsApplication
import com.shivamnotmee.ks.pdf.PdfStudioActivity
import com.shivamnotmee.ks.setup.SetupWizardActivity
import com.shivamnotmee.ks.theme.ThemeWallpaperActivity
import com.shivamnotmee.ks.ui.LiquidGlassHelper
import kotlin.math.cos
import kotlin.math.sin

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
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
        val list = ArrayList<LauncherAppEntry>(resolved.size + 5)

        // Built-in KS iOS Apps always pinned cleanly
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
            val ai = ri.activityInfo ?: continue
            val pkg = ai.packageName ?: continue
            if (pkg == context.packageName) continue
            val label = ri.loadLabel(pm)?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: pkg
            list.add(
                LauncherAppEntry(
                    label = label,
                    packageName = pkg,
                    activityName = ai.name,
                    category = FormatUtils.categorizePackage(pkg, label)
                )
            )
        }
        return list.sortedBy { it.label.lowercase() }
    }

    fun getSquircleIcon(context: Context, entry: LauncherAppEntry, sizePx: Int): Bitmap {
        val s = sizePx.coerceIn(16, 256)
        val app = context.applicationContext as? KsApplication
        val key = "${entry.packageName}/${entry.activityName ?: "main"}/$s"
        app?.iconCache?.get(key)?.takeIf { !it.isRecycled }?.let { return it }

        val bmp = if (entry.customTarget != null) {
            renderCustomKsIcon(entry, s)
        } else {
            val pm = context.packageManager
            val d: Drawable = try {
                if (entry.activityName != null) {
                    pm.getActivityIcon(ComponentName(entry.packageName, entry.activityName))
                } else {
                    pm.getApplicationIcon(entry.packageName)
                }
            } catch (_: Exception) {
                AppCompatResources.getDrawable(context, android.R.drawable.sym_def_app_icon)
                    ?: ColorDrawable(0xFF2A2A32.toInt())
            }
            LiquidGlassHelper.toSquircleBitmap(context, d, s)
        }
        app?.iconCache?.put(key, bmp)
        return bmp
    }

    private fun renderCustomKsIcon(entry: LauncherAppEntry, sizePx: Int): Bitmap {
        val s = sizePx.coerceIn(16, 256)
        val out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val sf = s.toFloat()
        val r = sf * 0.24f

        if (entry.customTarget == ThemeWallpaperActivity::class.java) {
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1C1C26.toInt() }
            c.drawRoundRect(RectF(0f, 0f, sf, sf), r, r, bgPaint)

            val cx = sf * 0.5f
            val cy = sf * 0.5f
            val offset = sf * 0.16f
            val dotR = sf * 0.18f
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
        c.drawRoundRect(RectF(0f, 0f, sf, sf), r, r, bgPaint)

        val fgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
        }

        when (entry.customTarget) {
            CleanerActivity::class.java -> {
                // Crisp vector lightning bolt (avoids OEM emoji rendering differences)
                val bolt = Path().apply {
                    moveTo(sf * 0.55f, sf * 0.18f)
                    lineTo(sf * 0.28f, sf * 0.54f)
                    lineTo(sf * 0.49f, sf * 0.54f)
                    lineTo(sf * 0.43f, sf * 0.82f)
                    lineTo(sf * 0.72f, sf * 0.45f)
                    lineTo(sf * 0.51f, sf * 0.45f)
                    close()
                }
                c.drawPath(bolt, fgPaint)
            }
            PdfStudioActivity::class.java -> {
                val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0xFFFFFFFF.toInt()
                    textAlign = Paint.Align.CENTER
                    textSize = sf * 0.28f
                    isFakeBoldText = true
                }
                val y = sf / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
                c.drawText("PDF", sf / 2f, y, textPaint)
            }
            else -> {
                // Crisp vector gear icon for KS Setup
                val cx = sf * 0.5f
                val cy = sf * 0.5f
                val gearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0xFFFFFFFF.toInt()
                    style = Paint.Style.STROKE
                    strokeWidth = sf * 0.085f
                }
                c.drawCircle(cx, cy, sf * 0.18f, gearPaint)
                val toothPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0xFFFFFFFF.toInt()
                    strokeCap = Paint.Cap.ROUND
                    strokeWidth = sf * 0.09f
                }
                for (i in 0 until 8) {
                    val angle = i * (Math.PI / 4.0)
                    val x1 = cx + (sf * 0.22f * cos(angle)).toFloat()
                    val y1 = cy + (sf * 0.22f * sin(angle)).toFloat()
                    val x2 = cx + (sf * 0.30f * cos(angle)).toFloat()
                    val y2 = cy + (sf * 0.30f * sin(angle)).toFloat()
                    c.drawLine(x1, y1, x2, y2, toothPaint)
                }
            }
        }
        return out
    }

    fun launch(context: Context, entry: LauncherAppEntry) {
        if (entry.customTarget != null) {
            try {
                val intent = Intent(context, entry.customTarget)
                if (context !is Activity) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            } catch (_: Exception) {
                Toast.makeText(context, "Unable to open ${entry.label}", Toast.LENGTH_SHORT).show()
            }
            return
        }

        val componentIntent = entry.activityName?.let { act ->
            Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                component = ComponentName(entry.packageName, act)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            }
        }
        if (componentIntent != null) {
            try {
                context.startActivity(componentIntent)
                return
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            } catch (_: Exception) {
            }
        }

        val fallback = try {
            context.packageManager.getLaunchIntentForPackage(entry.packageName)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            }
        } catch (_: Exception) {
            null
        }
        if (fallback != null) {
            try {
                context.startActivity(fallback)
                return
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            } catch (_: Exception) {
            }
        }
        Toast.makeText(context, "${entry.label} is unavailable", Toast.LENGTH_SHORT).show()
    }
}
