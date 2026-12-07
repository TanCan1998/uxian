package io.github.tancan1998.uxian

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 业务链的**逐项执行**页面。
 *
 * 面板上的「手动」是一次跑完全部；这一页是每项单独跑（有时候只想补签个到，
 * 不想把掷骰子也带上）。
 *
 * ## 布局（用户明确要求）
 *
 * 每项一行：`标题  说明…………  [开关] [执行]`
 * 说明内联在标题后面，不再单独占一行 —— 见 [SettingsPanel.rowAction] 的注释。
 *
 * ## 交互约束（用户明确要求，都是被否定过的方向）
 *  - 触发一律按钮点击，**不用长按**
 *  - 文案全中文，不出现纯英文
 *  - 执行过程逐条显示（用户要看到停在哪一步），不能只有「成功/失败」
 *  - 二级页面复用 [PanelDialog] 的外壳，跟面板同一套观感
 *
 * 手动与自动共用开关；已关闭的功能不提供「执行」入口。
 */
object FeaturePanel {

    // 与启动轮、定时轮和无头接口共用目录，新增入口只登记一次。
    private val ITEMS = ChainPlan.entries

    fun show(activity: Activity) {
        val ctx: Context = activity

        val box = UiKit.column(ctx)
        val p = UiKit.dp(ctx, 12f)
        box.setPadding(p, UiKit.dp(ctx, 2f), p, p)

        val tip = UiKit.hintView(ctx, "关闭后，手动和自动执行都会跳过该功能；已开始的功能不会中断。", 12f)
        tip.setPadding(UiKit.dp(ctx, 4f), 0, UiKit.dp(ctx, 4f), UiKit.dp(ctx, 8f))
        box.addView(tip)

        // 前置条件预检：在用户点之前就把「asac 还没攒到」「骰子为 0」摆出来，
        // 而不是等执行到一半报「服务竟然出错」（那个文案完全没指向性）。
        //
        // ⚠️ 必须在后台线程跑：peekTreasure 会调 game.refresh（真网络请求），
        // 放主线程会把面板卡住几百毫秒到几秒。
        // 所以先占位、页面立即可见，结果回来再往里填。
        val slot = UiKit.column(ctx)
        box.addView(slot)
        val warnings = ArrayList<Pair<ChainPreflight.Check, View>>()
        fun updateWarnings() {
            for ((check, view) in warnings) {
                view.visibility = if (check.isRelevant(ctx)) View.VISIBLE else View.GONE
            }
        }
        Thread {
            val notReady = ArrayList<ChainPreflight.Check>()
            try {
                val checks = ChainPreflight.run(ctx)
                for (c in checks) {
                    if (!c.ready) notReady.add(c)
                }
            } catch (t: Throwable) {
                // 预检失败不能挡住功能页
            }
            if (notReady.isEmpty()) return@Thread
            Handler(Looper.getMainLooper()).post {
                for (c in notReady) {
                    val w = UiKit.warnBar(ctx, c.name + "：" + c.hint)
                    UiKit.marginBottom(ctx, w, 6f)
                    slot.addView(w)
                    warnings.add(Pair(c, w))
                }
                updateWarnings()
            }
        }.start()

        for (it in ITEMS) box.addView(itemRow(activity, it, ::updateWarnings))

        PanelDialog.show(
            activity, "逐项执行", PanelDialog.scrollWrap(ctx, box),
            ratio = PanelDialog.AUTO,
        )
    }

    /** 一行功能：复用设置面板的开关样式，关闭后禁用单项执行。 */
    private fun itemRow(activity: Activity, item: ChainPlan.Entry, onChange: () -> Unit): View {
        val btn = UiKit.pillButton(activity, "执行")
        fun updateButton() {
            val enabled = item.isEnabled(activity)
            btn.isEnabled = enabled
            btn.alpha = if (enabled) 1f else 0.4f
            btn.text = if (enabled) "执行" else "已关闭"
        }
        val row = SettingsPanel.rowSwitch(
            activity, item.title, item.desc, item.enabledKey, true, null, true,
            SettingsPanel.OnToggle { _, _ ->
                updateButton()
                onChange()
            },
        ) as LinearLayout
        row.background = UiKit.roundRect(Theme.of(activity).card(), UiKit.dp(activity, 10f).toFloat())
        UiKit.marginBottom(activity, row, 8f)
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
        )
        lp.leftMargin = UiKit.dp(activity, 8f)
        row.addView(btn, lp)
        btn.setOnClickListener {
            RunProgressPanel.launch(activity, activity, item.id, item.title, btn, ::updateButton)
        }
        updateButton()
        return row
    }

    /** 结果页：和功能页同一个外壳，逐步骤 ✓ / ✗。面板「手动」也用它。 */
    fun showResult(activity: Activity, title: String, results: List<Chains.Result>) {
        val ctx: Context = activity
        val th = Theme.of(ctx)

        val box = UiKit.column(ctx)
        val pad = UiKit.dp(ctx, 14f)
        box.setPadding(pad, UiKit.dp(ctx, 2f), pad, pad)

        for (r in results) {
            if (results.size > 1) {
                val h = TextView(ctx)
                h.text = r.title
                h.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                h.setTypeface(h.typeface, Typeface.BOLD)
                h.setTextColor(th.text())
                h.setPadding(0, UiKit.dp(ctx, 8f), 0, UiKit.dp(ctx, 4f))
                box.addView(h)
            }
            if (r.steps.isEmpty()) {
                box.addView(UiKit.hintView(ctx, "没有执行任何步骤", 12f))
            }
            for (s in r.steps) {
                val tv = TextView(ctx)
                // ✓/✗ 比纯文字更快看出结果；颜色再强调一次
                val mark = if (s.skipped) "—" else if (s.ok) "✓" else "✗"
                tv.text = "$mark ${s.name}：${s.detail}"
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                tv.setTextColor(if (s.ok) th.text() else th.warnText())
                tv.setPadding(0, UiKit.dp(ctx, 3f), 0, UiKit.dp(ctx, 3f))
                box.addView(tv)
            }
        }

        // AUTO：按实际步骤数决定高度。一条链只有两三行时不该占半屏 ——
        // 底部一大片空白会被误认为「还在加载」。超过统一上限 屏才滚动。
        PanelDialog.show(
            activity, title, PanelDialog.scrollWrap(ctx, box),
            ratio = PanelDialog.AUTO,
        )
    }
}
