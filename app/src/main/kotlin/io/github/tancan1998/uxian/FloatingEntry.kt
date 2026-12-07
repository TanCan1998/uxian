package io.github.tancan1998.uxian

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 全局悬浮入口。
 *
 * 为什么不申请 `SYSTEM_ALERT_WINDOW`：本模块只活在闲鱼进程里，用户要的
 * 「随时能开面板」也只发生在闲鱼内部。挂到当前 Activity 的 decorView 上，
 * 属于应用自己的窗口，天然有权限，也不会留下系统级浮窗。
 *
 * 配色沿用原入口（与面板同一套 [Theme]）：正常态黄底黑字 + 黄色光晕，
 * 调试态蓝底白字 + 蓝色光晕，随调试开关实时切换。
 *
 * 位置按**屏幕比例**记忆：换页面、旋转、重启 App 都回到原处。
 * 闲鱼自己的设置页不显示 —— 那里已经有「U 闲」分组，不必重复。
 */
internal object FloatingEntry {

    private const val TAG_BALL = "xysidecar-ball"
    private const val KEY_X = "float_x"           // 比例 0..100
    private const val KEY_Y = "float_y"           // 比例 0..100
    private const val KEY_ALPHA = "float_alpha"   // 20..100
    private const val KEY_SIZE = "float_size"     // 百分比，100 = 基准 36dp

    /** 大小调节范围（百分比）。下限保证可点，上限不挡太多内容 */
    const val MIN_SIZE = 70
    const val MAX_SIZE = 160
    private const val BASE_DP = 36f

    /** 球直径：44dp —— 比原入口图标大一圈，好拖好点，又不挡内容 */
    fun sizePercent(ctx: Context): Int {
        val v = Prefs.getInt(ctx, KEY_SIZE, 100)
        if (v <= 0) return 100
        return max(MIN_SIZE, min(MAX_SIZE, v))
    }

    fun setSizePercent(ctx: Context, percent: Int) {
        Prefs.setInt(ctx, KEY_SIZE, max(MIN_SIZE, min(MAX_SIZE, percent)))
    }

    private fun sizePx(ctx: Context): Int =
        UiKit.dp(ctx, BASE_DP * sizePercent(ctx) / 100f)

    /**
     * 光晕向外扩散的距离。
     *
     * 原入口画在 25dp 的小图标上，9dp 占比够大；悬浮球是 44dp，
     * 同样 9dp 只剩一条边，看起来像纯色描边（实测踩到）。
     * 这里放大到 18dp，让球外有足够的渐变跨度。
     */
    private fun glowPx(ctx: Context): Int = 0

    /** 外层容器直径：球 + 两侧光晕。位置与拖动都按它算，才不会压边 */
    private fun boxPx(ctx: Context): Int = sizePx(ctx) + glowPx(ctx) * 2

    private fun edgePx(ctx: Context): Int = UiKit.dp(ctx, 6f)

    fun alpha(ctx: Context): Float {
        val v = Prefs.getInt(ctx, KEY_ALPHA, 100)
        // 0 视为「没设置过」：早期版本把缺省写成了 0，
        // 若按 20% 下限处理，球会一直半透明（实测踩到）。
        if (v <= 0) return 1f
        return max(20, min(100, v)).toFloat() / 100f
    }

    fun setAlpha(ctx: Context, percent: Int) {
        Prefs.setInt(ctx, KEY_ALPHA, max(20, min(100, percent)))
    }

    /** 设置变化后立刻让当前页面重挂/摘掉 */
    fun refreshAll() {
        try {
            val act = UiInjector.current() ?: return
            attach(act)
        } catch (ignored: Throwable) {
        }
    }

    /**
     * 闲鱼自己的设置页不显示悬浮球。
     *
     * 判据：页面上同时存在「个人」「交易」「卖家服务」这类分组标题。
     * 只看类名不可靠 —— 宿主把设置页换过实现，标题是纯 View。
     */
    fun attach(activity: Activity) {
        try {
            val decor = activity.window?.decorView as? ViewGroup ?: return
            val existing = decor.findViewWithTag<View>(TAG_BALL)
            if (existing != null) {
                // 已挂载：只刷新外观与尺寸，不重建（重建会丢拖动中的状态）
                applyLook(existing, activity)
                return
            }
            val ball = mount(activity, decor)
            val lp = ball.layoutParams as? FrameLayout.LayoutParams
                ?: FrameLayout.LayoutParams(boxPx(activity), boxPx(activity))
            lp.gravity = Gravity.TOP or Gravity.START
            val pos = position(activity, decor)
            lp.leftMargin = pos[0]
            lp.topMargin = pos[1]
            decor.addView(ball, lp)
            // 首次 addView 时 decor 可能还没测量（宽高为 0），
            // 位置会退化成 (edge, edge) 并被误存成 0,0。这里在真正布局后再定位一次。
            ball.post {
                val size = boxPx(activity)
                val edge = edgePx(activity)
                val w = decor.width
                val h = decor.height
                if (w > size + edge * 2 && h > size + edge * 2) {
                    val fresh = position(activity, decor)
                    val flp = ball.layoutParams as? FrameLayout.LayoutParams ?: return@post
                    flp.leftMargin = fresh[0]
                    flp.topMargin = fresh[1]
                    ball.layoutParams = flp
                }
            }
            ball.postDelayed(Runnable { relocate(activity, decor, ball) }, 240L)
        } catch (t: Throwable) {
            android.util.Log.w("xysidecar", "float attach failed: $t")
        }
    }

    private fun build(activity: Activity): View {
        val ctx: Context = activity
        val ball = TextView(ctx)
        ball.tag = TAG_BALL
        ball.gravity = Gravity.CENTER
        ball.text = "U"
        ball.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        ball.setTypeface(Typeface.DEFAULT_BOLD)
        paint(ball, ctx)
        ball.isClickable = true
        ball.isLongClickable = true
        ball.setOnClickListener { SettingsPanel.show(activity) }
        ball.setOnLongClickListener {
            UiInjector.toggleDebugPublic(it)
            paint(ball, ctx)
            true
        }
        ball.setOnTouchListener(DragListener(activity, ball))
        return ball
    }

    /** 黄底黑字 / 调试蓝底白字；透明度与文字一并跟随 */
    private fun paint(v: View, ctx: Context) {
        val debug = Prefs.get(ctx, Prefs.DEBUG, false)
        val tv = v as? TextView
        tv?.setTextColor(if (debug) ThemeColors.ON_DEBUG_ACCENT else ThemeColors.ON_ACCENT)
        // 字号随球体缩放，避免大球配小字
        tv?.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f * sizePercent(ctx) / 100f)
        val bg = GradientDrawable()
        bg.shape = GradientDrawable.OVAL
        bg.setColor(if (debug) ThemeColors.DEBUG_ACCENT else ThemeColors.ACCENT)
        bg.setStroke(UiKit.dp(ctx, 1f), if (debug) 0x33FFFFFF else 0x22000000)
        v.background = bg
        v.alpha = alpha(ctx)
        val wrap = v.parent as? GlowHost
        wrap?.setGlow(if (debug) ThemeColors.DEBUG_GLOW else 0xFFFFD84D.toInt())
    }

    /**
     * 尺寸 + 外观一起刷新：拖动滑条时立即生效，不用重启宿主。
     * 只改 layoutParams 与绘制属性，不重建 View，拖动中的状态不丢。
     */
    fun applyLook(host: View, activity: Activity) {
        try {
            val size = sizePx(activity)
            val inner = (host as? ViewGroup)?.getChildAt(0)
            if (inner != null) {
                val ilp = inner.layoutParams as? FrameLayout.LayoutParams
                if (ilp != null && (ilp.width != size || ilp.height != size)) {
                    ilp.width = size
                    ilp.height = size
                    inner.layoutParams = ilp
                }
            }
            val lp = host.layoutParams as? FrameLayout.LayoutParams
            val box = boxPx(activity)
            if (lp != null && (lp.width != box || lp.height != box)) {
                lp.width = box
                lp.height = box
                host.layoutParams = lp
            }
            if (inner != null) paint(inner, activity)
            host.requestLayout()
            host.invalidate()
        } catch (ignored: Throwable) {
        }
    }

    /** 读取记忆位置（比例 → 像素），并夹在可视区域内 */
    private fun position(activity: Activity, decor: ViewGroup): IntArray {
        val ctx: Context = activity
        val size = boxPx(ctx)
        val edge = edgePx(ctx)
        val w = decor.width.takeIf { it > 0 } ?: ctx.resources.displayMetrics.widthPixels
        val h = decor.height.takeIf { it > 0 } ?: ctx.resources.displayMetrics.heightPixels
        val fx = Prefs.getInt(ctx, KEY_X, 92).toFloat() / 100f
        val fy = Prefs.getInt(ctx, KEY_Y, 58).toFloat() / 100f
        val x = ((w - size - edge * 2) * fx).toInt() + edge
        val y = ((h - size - edge * 2) * fy).toInt() + edge
        return intArrayOf(clamp(x, edge, w - size - edge), clamp(y, edge, h - size - edge))
    }

    private fun relocate(activity: Activity, decor: ViewGroup, ball: View) {
        val ctx: Context = activity
        val size = boxPx(ctx)
        val edge = edgePx(ctx)
        val w = decor.width
        val h = decor.height
        if (w <= 0 || h <= 0) return
        val lp = ball.layoutParams as? FrameLayout.LayoutParams ?: return
        lp.leftMargin = clamp(lp.leftMargin, edge, max(edge, w - size - edge))
        lp.topMargin = clamp(lp.topMargin, edge, max(edge, h - size - edge))
        ball.layoutParams = lp
    }

    private fun clamp(v: Int, lo: Int, hi: Int): Int = if (hi < lo) lo else max(lo, min(hi, v))

    /**
     * 光晕容器：光晕画在球外侧，向外渐隐。
     * 与原入口 [UiInjector] 里的 GlowWrap 同一套渐变参数。
     */
    private class GlowHost(c: Context) : FrameLayout(c) {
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


    }

    /** 拖动 + 点击判定：位移超过阈值才算拖动，否则交给 click */
    private class DragListener(private val activity: Activity, private val ball: View) :
        View.OnTouchListener {
        private var downX = 0f
        private var downY = 0f
        private var startLeft = 0
        private var startTop = 0
        private var dragging = false

        override fun onTouch(v: View, event: MotionEvent): Boolean {
            val decor = activity.window?.decorView as? ViewGroup ?: return false
            val wrap = ball.parent as? View ?: return false
            val lp = wrap.layoutParams as? FrameLayout.LayoutParams ?: return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startLeft = lp.leftMargin
                    startTop = lp.topMargin
                    dragging = false
                    ball.alpha = 1f
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (!dragging && (abs(dx) > UiKit.dp(activity, 6f) ||
                            abs(dy) > UiKit.dp(activity, 6f))) dragging = true
                    if (dragging) {
                        val size = boxPx(activity)
                        val edge = edgePx(activity)
                        lp.leftMargin = clamp((startLeft + dx).toInt(), edge,
                            max(edge, decor.width - size - edge))
                        lp.topMargin = clamp((startTop + dy).toInt(), edge,
                            max(edge, decor.height - size - edge))
                        wrap.layoutParams = lp
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    ball.alpha = alpha(activity)
                    if (dragging) {
                        save(activity, decor, lp)
                        return true
                    }
                }
            }
            return false
        }

        /** 存比例而不是像素：换机型、旋转、重启都能回到相对位置 */
        private fun save(activity: Activity, decor: ViewGroup, lp: FrameLayout.LayoutParams) {
            try {
                val edge = edgePx(activity)
                val size = boxPx(activity)
                val spanX = decor.width - size - edge * 2
                val spanY = decor.height - size - edge * 2
                if (spanX > 0) Prefs.setInt(activity, KEY_X,
                    (((lp.leftMargin - edge).toFloat() / spanX) * 100).toInt().coerceIn(0, 100))
                if (spanY > 0) Prefs.setInt(activity, KEY_Y,
                    (((lp.topMargin - edge).toFloat() / spanY) * 100).toInt().coerceIn(0, 100))
            } catch (ignored: Throwable) {
            }
        }
    }

    /** 组装：光晕容器（外层）+ 球（内层），外层负责拖动，球负责点击 */
    fun mount(activity: Activity, decor: ViewGroup): View {
        val ctx: Context = activity
        val host = GlowHost(ctx)
        host.tag = TAG_BALL
        val size = sizePx(ctx)
        val pad = glowPx(ctx)
        // 先把光晕色设好，再建球 —— 之前顺序反了：build() 里 paint() 时
        // 球还没有父容器，setGlow 落空，curGlow 恒为 0（光晕画不出来）。
        val debug = Prefs.get(ctx, Prefs.DEBUG, false)
        host.setGlow(if (debug) ThemeColors.DEBUG_GLOW else 0xFFFFD84D.toInt())

        val inner = build(activity)
        // 外层只负责拖动与光晕；点击/长按挂在球自身
        host.isClickable = false
        host.setOnTouchListener(DragListener(activity, inner))
        host.addView(inner, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
        val lp = FrameLayout.LayoutParams(size + pad * 2, size + pad * 2)
        host.layoutParams = lp
        // 球本身要完全透明以外的区域留给光晕：背景只画在球内，容器不裁剪
        host.clipChildren = false
        host.clipToPadding = false
        return host
    }
}
