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

/** 按闲鱼页面归组，组内保留原任务开关与单独执行入口。 */
object FeaturePanel {

    fun show(activity: Activity) {
        val ctx: Context = activity

        val box = UiKit.column(ctx)
        val p = UiKit.dp(ctx, 12f)
        box.setPadding(p, UiKit.dp(ctx, 2f), p, p)

        val tip = UiKit.hintView(ctx, "点「执行本组」运行组内已开启的任务。点组名展开，可单独执行或调整开关。", 12f)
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

        for (group in ChainPlan.groups) box.addView(groupCard(activity, group, ::updateWarnings))

        PanelDialog.show(
            activity, "任务中心", PanelDialog.scrollWrap(ctx, box),
            ratio = PanelDialog.AUTO,
        )
    }

    private fun groupCard(activity: Activity, group: ChainPlan.Group, onChange: () -> Unit): View {
        val card = UiKit.card(activity)
        UiKit.marginBottom(activity, card, 8f)
        val header = UiKit.row(activity)
        val title = UiKit.textView(activity, group.title + "  ▸", 15f)
        title.setTypeface(title.typeface, Typeface.BOLD)
        val options = UiKit.column(activity)
        options.visibility = View.GONE
        title.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        header.addView(title)
        val button = UiKit.pillButton(activity, "执行本组")
        header.addView(button)
        fun updateButton() {
            val enabled = group.isEnabled(activity)
            button.isEnabled = enabled
            button.alpha = if (enabled) 1f else 0.4f
            button.text = if (enabled) "执行本组" else "已关闭"
        }
        header.setOnClickListener {
            val expand = options.visibility != View.VISIBLE
            options.visibility = if (expand) View.VISIBLE else View.GONE
            title.text = group.title + if (expand) "  ▾" else "  ▸"
        }
        button.setOnClickListener {
            RunProgressPanel.launch(activity, activity, group.id, group.title, button, ::updateButton)
        }
        for (entry in ChainPlan.select(group.id)) {
            options.addView(UiKit.divider(activity))
            options.addView(itemRow(activity, entry) {
                updateButton()
                onChange()
            })
        }
        card.addView(header)
        card.addView(options)
        updateButton()
        return card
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
