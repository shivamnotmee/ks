package com.shivamnotmee.ks.launcher

import android.content.Context
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.shivamnotmee.ks.R
import com.shivamnotmee.ks.core.KsTheme
import com.shivamnotmee.ks.core.KsThemeMode
import com.shivamnotmee.ks.core.ThemePalette
import com.shivamnotmee.ks.ui.LiquidGlassHelper

class AppGridAdapter(
    private val context: Context,
    private val items: List<LauncherAppEntry>,
    private val iconSizePx: Int,
    private val palette: ThemePalette = KsTheme.paletteFor(KsThemeMode.BLACK),
    private val onAppClick: (LauncherAppEntry) -> Unit
) : RecyclerView.Adapter<AppGridAdapter.VH>() {

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.ivAppIcon)
        val label: TextView = view.findViewById(R.id.tvAppLabel)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_app_icon, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val entry = items[position]
        holder.label.text = entry.label
        holder.label.setTextColor(palette.textPrimary)
        if (palette.isLight) {
            holder.label.setShadowLayer(1.5f, 0f, 1f, 0x40FFFFFF)
        } else {
            holder.label.setShadowLayer(2f, 0f, 1f, 0x80000000.toInt())
        }
        holder.icon.setImageBitmap(LauncherAppRepository.getSquircleIcon(context, entry, iconSizePx))
        holder.itemView.setOnClickListener { onAppClick(entry) }
        holder.itemView.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> LiquidGlassHelper.springScale(v, 0.90f)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> LiquidGlassHelper.springScale(v, 1.0f)
            }
            false
        }
    }

    override fun getItemCount(): Int = items.size
}

class HomePagerAdapter(
    private val context: Context,
    private val pages: List<List<LauncherAppEntry>>,
    private val allApps: List<LauncherAppEntry>,
    private val iconSizePx: Int,
    private var palette: ThemePalette = KsTheme.paletteFor(KsThemeMode.BLACK),
    private val onAppClick: (LauncherAppEntry) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    companion object {
        private const val TYPE_GRID = 0
        private const val TYPE_LIBRARY = 1
    }

    class GridVH(val recycler: RecyclerView) : RecyclerView.ViewHolder(recycler)
    class LibraryVH(val scroll: ScrollView, val container: LinearLayout) : RecyclerView.ViewHolder(scroll)

    fun updatePalette(newPalette: ThemePalette) {
        if (palette == newPalette) return
        palette = newPalette
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = pages.size + 1

    override fun getItemViewType(position: Int): Int =
        if (position == pages.size) TYPE_LIBRARY else TYPE_GRID

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        return if (viewType == TYPE_GRID) {
            val rv = RecyclerView(parent.context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                layoutManager = GridLayoutManager(parent.context, 4)
                setPadding(24, 8, 24, 8)
                overScrollMode = View.OVER_SCROLL_NEVER
            }
            GridVH(rv)
        } else {
            val container = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(32, 12, 32, 24)
            }
            val scroll = ScrollView(parent.context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                overScrollMode = View.OVER_SCROLL_NEVER
                addView(container)
            }
            LibraryVH(scroll, container)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        if (holder is GridVH) {
            holder.recycler.adapter = AppGridAdapter(context, pages[position], iconSizePx, palette, onAppClick)
        } else if (holder is LibraryVH) {
            holder.container.removeAllViews()
            val title = TextView(context).apply {
                text = "App Library"
                setTextColor(palette.textPrimary)
                textSize = 20f
                setPadding(8, 0, 8, 18)
                paint.isFakeBoldText = true
            }
            holder.container.addView(title)

            val grouped = allApps.groupBy { it.category }
            for ((cat, apps) in grouped) {
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    KsTheme.styleGlassCard(this, palette)
                    setPadding(20, 16, 20, 16)
                    val lp = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    lp.bottomMargin = 18
                    layoutParams = lp
                }
                val catTv = TextView(context).apply {
                    text = "$cat (${apps.size})"
                    setTextColor(palette.textSecondary)
                    textSize = 13f
                    paint.isFakeBoldText = true
                    setPadding(8, 0, 8, 10)
                }
                val grid = RecyclerView(context).apply {
                    layoutManager = GridLayoutManager(context, 4)
                    isNestedScrollingEnabled = false
                    adapter = AppGridAdapter(context, apps, iconSizePx, palette, onAppClick)
                }
                card.addView(catTv)
                card.addView(grid)
                holder.container.addView(card)
            }
        }
    }
}
