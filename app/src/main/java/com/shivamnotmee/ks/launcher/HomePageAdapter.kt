package com.shivamnotmee.ks.launcher

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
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
import kotlin.math.abs

class AppGridAdapter(
    private val context: Context,
    private val items: List<LauncherAppEntry>,
    private val iconSizePx: Int,
    private val palette: ThemePalette = KsTheme.paletteFor(KsThemeMode.BLACK),
    private val editMode: Boolean = false,
    private val selectedKey: String? = null,
    private val hideLabels: Boolean = false,
    private val onAppClick: (LauncherAppEntry) -> Unit,
    private val onAppLongClick: ((LauncherAppEntry) -> Unit)? = null,
    private val onDeleteClick: ((LauncherAppEntry) -> Unit)? = null
) : RecyclerView.Adapter<AppGridAdapter.VH>() {

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val tile: View = view.findViewById(R.id.appIconTile)
        val icon: ImageView = view.findViewById(R.id.ivAppIcon)
        val label: TextView = view.findViewById(R.id.tvAppLabel)
        val deleteBadge: TextView = view.findViewById(R.id.tvDeleteBadge)
        var jiggleAnim: ObjectAnimator? = null
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_app_icon, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val entry = items[position]
        val d = context.resources.displayMetrics.density
        LiquidGlassHelper.cancelSprings(holder.itemView)
        holder.jiggleAnim?.cancel()
        holder.jiggleAnim = null
        holder.tile.rotation = 0f
        holder.itemView.scaleX = 1f
        holder.itemView.scaleY = 1f
        holder.itemView.contentDescription = entry.label

        val lp = holder.icon.layoutParams
        lp.width = iconSizePx
        lp.height = iconSizePx
        holder.icon.layoutParams = lp

        if (hideLabels) {
            holder.label.visibility = View.GONE
        } else {
            holder.label.visibility = View.VISIBLE
            holder.label.text = entry.label
            holder.label.setTextColor(palette.textPrimary)
            if (palette.isLight) {
                holder.label.setShadowLayer(1.5f, 0f, 1f, 0x40FFFFFF)
            } else {
                holder.label.setShadowLayer(2f, 0f, 1f, 0x80000000.toInt())
            }
        }
        holder.icon.setImageBitmap(LauncherAppRepository.getSquircleIcon(context, entry, iconSizePx))

        val isSelected = editMode && selectedKey == HomeLayoutStore.appKey(entry)
        if (isSelected) {
            KsTheme.styleChip(holder.tile, 0x330A84FF, palette.accentColor, radiusDp = 14f, strokeWidthDp = 2f)
        } else {
            holder.tile.background = null
        }

        if (editMode && onDeleteClick != null) {
            holder.deleteBadge.visibility = View.VISIBLE
            holder.deleteBadge.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xE6FF3B30.toInt())
                setStroke((1f * d).toInt().coerceAtLeast(1), 0xFFFFFFFF.toInt())
            }
            holder.deleteBadge.setOnClickListener { onDeleteClick.invoke(entry) }

            val phase = if (position % 2 == 0) 1.5f else -1.5f
            holder.jiggleAnim = ObjectAnimator.ofFloat(holder.tile, "rotation", -phase, phase).apply {
                duration = 145L
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                start()
            }
        } else {
            holder.deleteBadge.visibility = View.GONE
            holder.deleteBadge.setOnClickListener(null)
        }

        holder.itemView.setOnClickListener { onAppClick(entry) }
        holder.itemView.setOnLongClickListener {
            if (onAppLongClick != null) {
                onAppLongClick.invoke(entry)
                true
            } else {
                false
            }
        }

        val touchSlop = ViewConfiguration.get(holder.itemView.context).scaledTouchSlop.toFloat()
        var downX = 0f
        var downY = 0f
        var movedOut = false
        holder.itemView.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    movedOut = false
                    LiquidGlassHelper.springScale(v, 0.90f)
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!movedOut && (abs(event.x - downX) > touchSlop || abs(event.y - downY) > touchSlop)) {
                        movedOut = true
                        LiquidGlassHelper.springScale(v, 1.0f)
                    }
                    false
                }
                MotionEvent.ACTION_CANCEL -> {
                    movedOut = true
                    LiquidGlassHelper.springScale(v, 1.0f)
                    false
                }
                MotionEvent.ACTION_UP -> {
                    LiquidGlassHelper.springScale(v, 1.0f)
                    false
                }
                else -> false
            }
        }
    }

    override fun onViewRecycled(holder: VH) {
        holder.jiggleAnim?.cancel()
        holder.jiggleAnim = null
        holder.tile.rotation = 0f
        LiquidGlassHelper.cancelSprings(holder.itemView)
        holder.itemView.scaleX = 1f
        holder.itemView.scaleY = 1f
        super.onViewRecycled(holder)
    }

    override fun getItemCount(): Int = items.size
}

class HomePagerAdapter(
    private val context: Context,
    private var pages: List<List<LauncherAppEntry>>,
    private var allApps: List<LauncherAppEntry>,
    private var iconSizePx: Int,
    private var palette: ThemePalette = KsTheme.paletteFor(KsThemeMode.BLACK),
    private var editMode: Boolean = false,
    private var selectedKey: String? = null,
    private var hideLabels: Boolean = false,
    private val onAppClick: (pageIndex: Int, indexInPage: Int, entry: LauncherAppEntry) -> Unit,
    private val onAppLongClick: (pageIndex: Int, indexInPage: Int, entry: LauncherAppEntry) -> Unit,
    private val onDeleteClick: (pageIndex: Int, indexInPage: Int, entry: LauncherAppEntry) -> Unit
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
        notifyItemRangeChanged(0, itemCount)
    }

    fun updateEditState(isEdit: Boolean, selectedAppKey: String?, hideAppLabels: Boolean, iconPx: Int) {
        editMode = isEdit
        selectedKey = selectedAppKey
        hideLabels = hideAppLabels
        iconSizePx = iconPx
        notifyItemRangeChanged(0, itemCount)
    }

    override fun getItemCount(): Int = pages.size + 1

    override fun getItemViewType(position: Int): Int =
        if (position == pages.size) TYPE_LIBRARY else TYPE_GRID

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val d = parent.resources.displayMetrics.density
        return if (viewType == TYPE_GRID) {
            val hPad = (12f * d).toInt()
            val vPad = (4f * d).toInt()
            val rv = RecyclerView(parent.context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                layoutManager = GridLayoutManager(parent.context, 4)
                setPadding(hPad, vPad, hPad, vPad)
                clipToPadding = false
                overScrollMode = View.OVER_SCROLL_NEVER
                itemAnimator = null
            }
            GridVH(rv)
        } else {
            val hPad = (16f * d).toInt()
            val topPad = (6f * d).toInt()
            val bottomPad = (16f * d).toInt()
            val container = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(hPad, topPad, hPad, bottomPad)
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
        val d = context.resources.displayMetrics.density
        if (holder is GridVH) {
            val pageList = pages[position]
            holder.recycler.adapter = AppGridAdapter(
                context = context,
                items = pageList,
                iconSizePx = iconSizePx,
                palette = palette,
                editMode = editMode,
                selectedKey = selectedKey,
                hideLabels = hideLabels,
                onAppClick = { entry ->
                    val idx = pageList.indexOf(entry)
                    onAppClick(position, idx, entry)
                },
                onAppLongClick = { entry ->
                    val idx = pageList.indexOf(entry)
                    onAppLongClick(position, idx, entry)
                },
                onDeleteClick = { entry ->
                    val idx = pageList.indexOf(entry)
                    onDeleteClick(position, idx, entry)
                }
            )
        } else if (holder is LibraryVH) {
            holder.container.removeAllViews()
            val title = TextView(context).apply {
                text = context.getString(R.string.app_library_title)
                setTextColor(palette.textPrimary)
                textSize = 20f
                setPadding((4f * d).toInt(), 0, (4f * d).toInt(), (10f * d).toInt())
                paint.isFakeBoldText = true
            }
            holder.container.addView(title)

            val grouped = allApps.groupBy { it.category }.toSortedMap()
            for ((cat, apps) in grouped) {
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    KsTheme.styleGlassCard(this, palette)
                    val cardPadH = (10f * d).toInt()
                    val cardPadV = (8f * d).toInt()
                    setPadding(cardPadH, cardPadV, cardPadH, cardPadV)
                    val lp = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    lp.bottomMargin = (10f * d).toInt()
                    layoutParams = lp
                }
                val catTv = TextView(context).apply {
                    text = "$cat (${apps.size})"
                    setTextColor(palette.textSecondary)
                    textSize = 13f
                    paint.isFakeBoldText = true
                    setPadding((4f * d).toInt(), 0, (4f * d).toInt(), (6f * d).toInt())
                }
                val grid = RecyclerView(context).apply {
                    layoutManager = GridLayoutManager(context, 4)
                    isNestedScrollingEnabled = false
                    overScrollMode = View.OVER_SCROLL_NEVER
                    itemAnimator = null
                    adapter = AppGridAdapter(
                        context = context,
                        items = apps,
                        iconSizePx = iconSizePx,
                        palette = palette,
                        hideLabels = hideLabels,
                        onAppClick = { entry -> onAppClick(-1, -1, entry) }
                    )
                }
                card.addView(catTv)
                card.addView(grid)
                holder.container.addView(card)
            }
        }
    }
}
