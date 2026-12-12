package io.github.tancan1998.uxian

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt

/** 闲鱼窗口内的悬浮入口。位置按可拖动范围的比例保存。 */
internal object FloatingEntry {
    private const val TAG_BALL = "xysidecar-ball"
    private const val KEY_X = "float_x"
    private const val KEY_Y = "float_y"
    private const val KEY_ALPHA = "float_alpha"
    private const val KEY_SIZE = "float_size"
    private const val BASE_DP = 36f
    private const val LONG_PRESS_MS = 5000L
    const val MIN_SIZE = 70
    const val MAX_SIZE = 160

    fun sizePercent(ctx: Context): Int =
        Prefs.getInt(ctx, KEY_SIZE, 100).takeIf { it > 0 }?.coerceIn(MIN_SIZE, MAX_SIZE) ?: 100

    fun setSizePercent(ctx: Context, percent: Int) {
        Prefs.setInt(ctx, KEY_SIZE, percent.coerceIn(MIN_SIZE, MAX_SIZE))
    }

    fun alpha(ctx: Context): Float =
        (Prefs.getInt(ctx, KEY_ALPHA, 100).takeIf { it > 0 }?.coerceIn(20, 100) ?: 100) / 100f

    fun setAlpha(ctx: Context, percent: Int) {
        Prefs.setInt(ctx, KEY_ALPHA, percent.coerceIn(20, 100))
    }

    fun refreshAll() {
        val activity = UiInjector.current() ?: return
        sync(activity, Prefs.entryStyle(activity) == Prefs.EntryStyle.FLOATING, refreshStyle = true)
    }

    fun sync(activity: Activity, enabled: Boolean, refreshStyle: Boolean = false) {
        try {
            val decor = activity.window.decorView as? FrameLayout ?: return
            val existing = decor.findViewWithTag<View>(TAG_BALL)
            if (!enabled) {
                if (existing?.parent === decor) decor.removeView(existing)
                return
            }
            if (existing is TextView && existing.parent === decor) {
                if (refreshStyle) applyLook(existing, decor)
                return
            }
            // 热重载时，上一版的外层容器可能仍留在窗口里。
            if (existing?.parent === decor) decor.removeView(existing)

            val ball = TextView(activity)
            ball.tag = TAG_BALL
            ball.gravity = Gravity.CENTER
            ball.text = "U"
            ball.setTypeface(Typeface.DEFAULT_BOLD)
            ball.isFocusable = true
            ball.setOnClickListener { SettingsPanel.show(activity) }
            val touch = BallTouch(activity, decor, ball)
            ball.setOnTouchListener(touch)
            ball.addOnAttachStateChangeListener(touch)
            val size = sizePx(activity)
            val layout = FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.LEFT)
            val edge = edgePx(activity)
            placeFromPrefs(layout, decor, edge)
            decor.addView(ball, layout)
            applyLook(ball, decor)
            if (decor.width == 0 || decor.height == 0) {
                ball.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                    override fun onLayoutChange(
                        view: View, left: Int, top: Int, right: Int, bottom: Int,
                        oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int,
                    ) {
                        view.removeOnLayoutChangeListener(this)
                        placeFromPrefs(layout, decor, edge)
                        view.layoutParams = layout
                    }
                })
            }
        } catch (failure: Throwable) {
            Log.w("xysidecar", "float attach failed", failure)
        }
    }

    private fun sizePx(ctx: Context): Int = UiKit.dp(ctx, BASE_DP * sizePercent(ctx) / 100f)

    private fun edgePx(ctx: Context): Int = UiKit.dp(ctx, 6f)

    private fun placeFromPrefs(layout: FrameLayout.LayoutParams, decor: FrameLayout, edge: Int) {
        val ctx = decor.context
        val x = Prefs.getInt(ctx, KEY_X, 92).coerceIn(0, 100)
        val y = Prefs.getInt(ctx, KEY_Y, 58).coerceIn(0, 100)
        layout.leftMargin = edge + (span(decor.width, layout.width, edge) * x / 100f).roundToInt()
        layout.topMargin = edge + (span(decor.height, layout.height, edge) * y / 100f).roundToInt()
    }

    private fun span(extent: Int, size: Int, edge: Int): Int = (extent - size - 2 * edge).coerceAtLeast(0)

    private fun applyLook(ball: TextView, decor: FrameLayout) {
        val ctx = ball.context
        val debug = Prefs.get(ctx, Prefs.DEBUG, false)
        ball.setTextColor(if (debug) ThemeColors.ON_DEBUG_ACCENT else ThemeColors.ON_ACCENT)
        ball.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f * sizePercent(ctx) / 100f)
        ball.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (debug) ThemeColors.DEBUG_ACCENT else ThemeColors.ACCENT)
            setStroke(UiKit.dp(ctx, 1f), if (debug) 0x33FFFFFF else 0x22000000)
        }
        ball.alpha = alpha(ctx)

        val layout = ball.layoutParams as FrameLayout.LayoutParams
        val size = sizePx(ctx)
        if (layout.width == size && layout.height == size) return
        layout.width = size
        layout.height = size
        val edge = edgePx(ctx)
        layout.leftMargin = layout.leftMargin.coerceIn(edge, edge + span(decor.width, size, edge))
        layout.topMargin = layout.topMargin.coerceIn(edge, edge + span(decor.height, size, edge))
        ball.layoutParams = layout
    }

    private class BallTouch(
        private val activity: Activity,
        private val decor: FrameLayout,
        private val ball: TextView,
    ) : View.OnTouchListener, View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) = Unit

        override fun onViewDetachedFromWindow(view: View) {
            ball.removeCallbacks(longPress)
        }

        private val slop = UiKit.dp(activity, 6f)
        private val edge = edgePx(activity)
        private var downX = 0f
        private var downY = 0f
        private var startLeft = 0
        private var startTop = 0
        private var dragging = false
        private var suppressClick = false
        private val longPress = Runnable {
            if (ball.isAttachedToWindow && ball.hasWindowFocus() && ball.isShown) {
                suppressClick = true
                UiInjector.toggleDebugPublic(ball)
                applyLook(ball, decor)
            }
        }

        override fun onTouch(view: View, event: MotionEvent): Boolean {
            val layout = ball.layoutParams as FrameLayout.LayoutParams
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startLeft = layout.leftMargin
                    startTop = layout.topMargin
                    dragging = false
                    suppressClick = false
                    ball.alpha = 1f
                    ball.removeCallbacks(longPress)
                    ball.postDelayed(longPress, LONG_PRESS_MS)
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    ball.removeCallbacks(longPress)
                    suppressClick = true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (event.pointerCount != 1 || suppressClick) return true
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                        dragging = true
                        ball.removeCallbacks(longPress)
                    }
                    if (dragging) {
                        layout.leftMargin = (startLeft + dx).roundToInt()
                            .coerceIn(edge, edge + span(decor.width, layout.width, edge))
                        layout.topMargin = (startTop + dy).roundToInt()
                            .coerceIn(edge, edge + span(decor.height, layout.height, edge))
                        ball.layoutParams = layout
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    ball.removeCallbacks(longPress)
                    ball.alpha = alpha(activity)
                    if (dragging) {
                        val spanX = span(decor.width, layout.width, edge)
                        val spanY = span(decor.height, layout.height, edge)
                        if (spanX > 0) Prefs.setInt(activity, KEY_X,
                            ((layout.leftMargin - edge) * 100f / spanX).roundToInt())
                        if (spanY > 0) Prefs.setInt(activity, KEY_Y,
                            ((layout.topMargin - edge) * 100f / spanY).roundToInt())
                    } else if (!suppressClick && event.actionMasked == MotionEvent.ACTION_UP) {
                        ball.performClick()
                    }
                }
            }
            return true
        }
    }
}
