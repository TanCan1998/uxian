package io.github.tancan1998.uxian

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/** 按用户选择在闲鱼窗口挂载入口，固定入口跟随「我的」页标题栏。 */
internal object UiInjector {
    private val TAG: String = MtopBridge.tag()
    private val observedWindows = WeakHashMap<Activity, Unit>()
    private val fixedEntries = WeakHashMap<Activity, WeakReference<View>>()
    private val entryLabels = ArrayList<WeakReference<TextView>>()
    private val ICON_ENTRY = Any()
    private val GLOW_WRAP = Any()

    @Volatile
    private var currentRef: WeakReference<Activity>? = null

    @JvmStatic
    fun current(): Activity? = currentRef?.get()

    @JvmStatic
    fun attach(activity: Activity) {
        currentRef = WeakReference(activity)
        try {
            DarkForce.apply(activity)
        } catch (failure: Throwable) {
            Log.w(TAG, "dark mode attach failed", failure)
        }
        val decor = activity.window.decorView
        sync(activity, decor)
        if (observedWindows.put(activity, Unit) != null) return

        val update = object : Runnable {
            override fun run() {
                if (!decor.isAttachedToWindow || activity.isDestroyed) return
                sync(activity, decor)
                DarkForce.sync(decor)
                decor.postDelayed(this, 1200L)
            }
        }
        val layoutListener = ViewTreeObserver.OnGlobalLayoutListener { sync(activity, decor) }
        fun start() {
            decor.viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
            decor.post(update)
        }
        decor.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = start()

            override fun onViewDetachedFromWindow(view: View) {
                decor.viewTreeObserver.removeOnGlobalLayoutListener(layoutListener)
                decor.removeCallbacks(update)
            }
        })
        if (decor.isAttachedToWindow) start()
    }

    fun refreshEntries(activity: Activity) {
        sync(activity, activity.window.decorView)
        for (other in ArrayList(observedWindows.keys)) {
            if (other !== activity && !other.isDestroyed) sync(other, other.window.decorView)
        }
    }

    private fun sync(activity: Activity, decor: View) {
        if (activity.isDestroyed || decor !is ViewGroup) return
        try {
            val floating = Prefs.entryStyle(activity) == Prefs.EntryStyle.FLOATING
            FloatingEntry.sync(activity, floating)
            if (floating) removeFixed(activity) else syncFixed(activity, decor)
        } catch (failure: Throwable) {
            Log.w(TAG, "entry sync failed", failure)
        }
    }

    private fun syncFixed(activity: Activity, decor: ViewGroup) {
        val resources = activity.resources
        val pkg = activity.packageName
        val settingsId = resources.getIdentifier("personal_user_info_setting_layout", "id", pkg)
        val setting = decor.findViewById<View>(settingsId)
            ?: ViewFinder.findAnchor(decor, arrayOf("设置"))
        val row = setting?.let { findProfileHeader(it) }
        val existing = fixedEntries[activity]?.get()
        if (row != null && existing != null && existing.parent === row) return
        removeFixed(activity)
        if (row == null || !row.isShown || row.width == 0) return

        val proto = ViewFinder.findColumnWithText(row, "设置") as? ViewGroup ?: return
        if (proto.width == 0 || proto.height == 0) return
        val label = ViewFinder.findExactText(proto, "设置") as? TextView ?: return
        val icon = if (proto.childCount >= 2) proto.getChildAt(0) else null
        val entry = buildColumn(activity, label, icon)
        val size = (proto.layoutParams as? LinearLayout.LayoutParams)?.let {
            LinearLayout.LayoutParams(maxOf(proto.width, dpf(activity, 44f)), proto.height).apply {
                gravity = if (it.gravity < 0) Gravity.CENTER_VERTICAL else it.gravity
                topMargin = it.topMargin
                bottomMargin = it.bottomMargin
            }
        } ?: LinearLayout.LayoutParams(dpf(activity, 44f), proto.height)
        row.addView(entry, row.indexOfChild(proto), size)
        fixedEntries[activity] = WeakReference(entry)
    }

    private fun findProfileHeader(setting: View): ViewGroup? {
        var candidate = setting.parent as? ViewGroup
        repeat(4) {
            val row = candidate ?: return null
            val hasSettings = ViewFinder.findColumnWithText(row, "设置") != null
            val hasService = ViewFinder.findColumnWithText(row, "官方客服") != null ||
                ViewFinder.findColumnWithText(row, "帮助与客服") != null ||
                ViewFinder.findColumnWithText(row, "帮助") != null
            if (hasSettings && hasService) return row
            candidate = row.parent as? ViewGroup
        }
        return null
    }

    private fun removeFixed(activity: Activity) {
        val entry = fixedEntries.remove(activity)?.get() ?: return
        (entry.parent as? ViewGroup)?.removeView(entry)
    }

    /** 光晕容器：光晕在图标外侧向外扩散，图标保持原尺寸、居中绘制在光晕之上 */
    private class GlowWrap(c: Context) : FrameLayout(c) {
        private val gp = Paint(Paint.ANTI_ALIAS_FLAG)
        private var curGlow = 0

        init {
            setWillNotDraw(false)
            clipChildren = false
            clipToPadding = false
        }

        fun setGlow(color: Int) {
            curGlow = color
            invalidate()
        }

        override fun dispatchDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w > 0 && h > 0) {
                val cx = w / 2f
                val cy = h / 2f
                val outer = minOf(w, h) / 2f + dpf(context, 9f)
                val cc = curGlow and 0x00FFFFFF
                gp.shader = RadialGradient(
                    cx, cy, outer,
                    intArrayOf(
                        cc or 0xC8000000.toInt(),
                        cc or 0x8C000000.toInt(),
                        cc or 0x4A000000,
                        cc or 0x1A000000,
                        cc or 0x00000000,
                    ),
                    floatArrayOf(0.34f, 0.52f, 0.70f, 0.86f, 1f),
                    Shader.TileMode.CLAMP,
                )
                gp.style = Paint.Style.FILL
                canvas.drawCircle(cx, cy, outer, gp)
                gp.shader = null
            }
            super.dispatchDraw(canvas)
        }
    }

    /** 图标本体：保持原尺寸，只画圆角底色与文字；光晕由外层 GlowWrap 负责 */
    private fun applyEntryIcon(icon: TextView) {
        val c = icon.context
        val debug = Prefs.get(c, Prefs.DEBUG, false)
        // 配色统一走 Theme：调试态蓝、正常态黄，面板里的开关也用同一套
        icon.setTextColor(if (debug) ThemeColors.ON_DEBUG_ACCENT else ThemeColors.ON_ACCENT)
        val bg = GradientDrawable()
        bg.shape = GradientDrawable.RECTANGLE
        bg.setColor(if (debug) ThemeColors.DEBUG_ACCENT else ThemeColors.ACCENT)
        bg.cornerRadius = dpf(c, 6f).toFloat()
        icon.background = bg
        (icon.parent as? GlowWrap)?.setGlow(if (debug) ThemeColors.DEBUG_GLOW else 0xFFFFD84D.toInt())
    }

    /** 把图标包进光晕容器：容器 = 图标 + 四周 glowMargin */
    private fun wrapGlow(ctx: Context, icon: TextView, debug: Boolean, iconSizePx: Int): GlowWrap {
        val wrap = GlowWrap(ctx)
        wrap.setGlow(if (debug) ThemeColors.DEBUG_GLOW else 0xFFFFD84D.toInt())
        val ilp = FrameLayout.LayoutParams(iconSizePx, iconSizePx)
        ilp.gravity = Gravity.CENTER
        wrap.addView(icon, ilp)
        return wrap
    }

    /** 入口文案 */
    private fun entryText(c: Context): String =
        if (Prefs.get(c, Prefs.DEBUG, false)) "调试" else "U 闲"

    private fun registerLabel(tv: TextView) {
        try {
            val it = entryLabels.iterator()
            while (it.hasNext()) {
                if (it.next().get() == null) it.remove()
            }
            entryLabels.add(WeakReference(tv))
        } catch (ignored: Throwable) {
        }
    }

    private fun refreshLabels() {
        try {
            for (ref in entryLabels) {
                val t = ref.get() ?: continue
                t.text = entryText(t.context)
                val pv = t.parent as? View
                val wrap = pv?.let { ViewFinder.findTagged(it, GLOW_WRAP) }
                if (wrap is GlowWrap) {
                    wrap.setGlow(
                        if (Prefs.get(t.context, Prefs.DEBUG, false)) {
                            ThemeColors.DEBUG_GLOW
                        } else {
                            0xFFFFD84D.toInt()
                        },
                    )
                }
                val ic = pv?.let { ViewFinder.findTagged(it, ICON_ENTRY) }
                if (ic is TextView) applyEntryIcon(ic)
            }
        } catch (ignored: Throwable) {
        }
    }

    /** 长按切调试模式：入口文案和配色一起换 */
    @JvmStatic
    fun toggleDebugPublic(v: View): Boolean = toggleDebug(v)

    private fun toggleDebug(v: View): Boolean {
        // 用 liveBool 读，而不是 Prefs.get（后者是进程内单例缓存，
        // 和 SP 文件可能不同步）
        val on = !Protocol.State.liveBool(v.context, Prefs.DEBUG, false)
        Prefs.set(v.context, Prefs.DEBUG, on)
        // **必须清掉 liveBool 的缓存**：Prefs.set 是异步 apply，
        // 紧接着 SettingsPanel.show 里 Theme.of 会去读 debug，
        // 命中 700ms 内的旧缓存 → 强调色不更新。
        Protocol.State.invalidateSwCache()
        refreshLabels()
        Toast.makeText(
            v.context,
            if (on) "调试模式已开启" else "调试模式已关闭",
            Toast.LENGTH_SHORT,
        ).show()
        // **不自动打开面板**。
        // 踩过的坑：这里直接 show() 时，面板用的是切换前算好的 Theme，
        // 强调色还是旧的（用户实测「第一次自动打开面板强调色没更新」）。
        // 让用户自己再点一次入口 —— 那时 Theme.of 会在新状态下重算，
        // 配色一定是对的。
        return true
    }

    private fun buildColumn(
        activity: Activity,
        protoLabel: TextView,
        protoIcon: View?,
    ): View {
        val ctx: Context = activity
        val box = LinearLayout(ctx)
        box.orientation = LinearLayout.VERTICAL
        box.clipChildren = false
        box.clipToPadding = false
        box.gravity = Gravity.CENTER
        box.isClickable = true
        box.isFocusable = true
        box.setOnClickListener { SettingsPanel.show(activity) }
        box.isLongClickable = true
        box.setOnLongClickListener { v -> toggleDebug(v) }

        val textSize = protoLabel.textSize
        val icon = TextView(ctx)
        icon.text = "U"
        icon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
        icon.setTypeface(icon.typeface, Typeface.BOLD)
        icon.gravity = Gravity.CENTER
        val iconW = ViewFinder.lpWidth(protoIcon, dpf(ctx, 24.7f))
        val iconH = ViewFinder.lpHeight(protoIcon, dpf(ctx, 24.7f))
        icon.tag = ICON_ENTRY
        applyEntryIcon(icon)
        val glow = wrapGlow(ctx, icon, Prefs.get(ctx, Prefs.DEBUG, false), minOf(iconW, iconH))
        glow.tag = GLOW_WRAP
        box.addView(glow, LinearLayout.LayoutParams(iconW, iconH))

        val label = TextView(ctx)
        label.text = entryText(ctx)
        registerLabel(label)
        label.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize)
        label.isSingleLine = true
        label.setAutoSizeTextTypeUniformWithConfiguration(
            8,
            maxOf(8, (textSize / ctx.resources.displayMetrics.scaledDensity).toInt()),
            1,
            TypedValue.COMPLEX_UNIT_SP,
        )
        label.setTextColor(protoLabel.currentTextColor)
        label.typeface = protoLabel.typeface
        label.gravity = Gravity.CENTER
        val labelLayout = LinearLayout.LayoutParams(
            ViewFinder.lpWidth(protoLabel, dpf(ctx, 24.7f)),
            ViewFinder.lpHeight(protoLabel, dpf(ctx, 15.7f)),
        )
        labelLayout.topMargin = ViewFinder.lpTopMargin(protoLabel, dpf(ctx, 4.7f))
        box.addView(label, labelLayout)
        return box
    }

    @JvmStatic
    fun dpf(c: Context, v: Float): Int =
        (v * c.resources.displayMetrics.density).toInt()

    @JvmStatic
    fun resetEntry(activity: Activity) {
        try {
            removeFixed(activity)
            refreshEntries(activity)
            Toast.makeText(
                activity, "已重置，正在重新绘制入口", Toast.LENGTH_SHORT,
            ).show()
            Protocol.State.logLine("已重置入口")
        } catch (t: Throwable) {
            Protocol.State.logLine("重置失败：$t")
        }
    }

    /**
     * 面板打开时模糊宿主背景。
     *
     * 2026-10-29 修：原来直接 decor.setRenderEffect(模糊)，会把「反色」滤镜
     * **整个覆盖掉**，关面板时又置 null —— 表现就是「一打开面板反色就失效，
     * 关了也回不来」。现在装饰层的 RenderEffect 由 DarkForce 独占并合成。
     */
    @JvmStatic
    fun setBlur(decor: View?, on: Boolean) {
        try {
            DarkForce.setBlur(decor, on)
        } catch (ignored: Throwable) {
        }
    }
}
