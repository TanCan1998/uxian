package io.github.tancan1998.uxian

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout

/** 结果和步骤数在首屏，失败与跳过分别展开。 */
object HistoryPanel {

    private fun dpf(ctx: Context, v: Float): Int = UiKit.dp(ctx, v)

    fun show(activity: Activity) {
        val ctx: Context = activity
        val box = LinearLayout(ctx)
        box.orientation = LinearLayout.VERTICAL
        val p = dpf(ctx, 12f)
        box.setPadding(p, dpf(ctx, 2f), p, p)

        val list = try {
            ChainHistory.recent(ctx, 60)
        } catch (t: Throwable) {
            ArrayList<ChainHistory.Entry>()
        }

        if (list.isEmpty()) {
            box.addView(UiKit.hintView(ctx, "还没有执行记录。", 12f))
        } else {
            val card = UiKit.card(ctx)
            for (i in list.indices) {
                if (i > 0) card.addView(UiKit.divider(ctx))
                card.addView(row(ctx, list[i]))
            }
            box.addView(card)
        }

        PanelDialog.show(
            activity, "执行记录", PanelDialog.scrollWrap(ctx, box),
            ratio = PanelDialog.AUTO,
        )
    }

    private fun row(ctx: Context, e: ChainHistory.Entry): View {
        val th = Theme.of(ctx)
        val wrap = UiKit.column(ctx)
        val pad = dpf(ctx, 14f)
        wrap.setPadding(pad, dpf(ctx, 9f), pad, dpf(ctx, 9f))
        val header = LinearLayout(ctx)
        header.gravity = Gravity.CENTER_VERTICAL
        val title = UiKit.textView(ctx, e.chain, 14f)
        title.setTypeface(title.typeface, Typeface.BOLD)
        header.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val time = UiKit.textView(ctx, e.day() + " " + e.timeText(), 11f)
        time.setTextColor(th.hint())
        header.addView(time)
        wrap.addView(header)

        val result = UiKit.textView(ctx, e.stateText(), 13f)
        result.setTextColor(if (e.failCount > 0 && e.state.isEmpty()) th.badText() else th.text())
        wrap.addView(result)
        val counts = UiKit.textView(ctx, e.counts(), 11f)
        counts.setTextColor(if (e.failCount > 0) th.badText() else th.hint())
        wrap.addView(counts)

        val details = UiKit.column(ctx)
        for (reason in e.failures) addReason(ctx, details, "失败 · " + reason, th.badText())
        for (reason in e.skips) addReason(ctx, details, "跳过 · " + reason, th.hint())
        if (e.note.isNotEmpty() && e.failures.isEmpty() && e.skips.isEmpty()) {
            val label = if (e.failCount > 0 && e.skipped) "旧记录原因" else if (e.failCount > 0) "失败" else "跳过"
            addReason(ctx, details, "$label · ${e.note}", th.hint())
        }
        if (details.childCount > 0) {
            val toggle = UiKit.textView(ctx, "查看原因  ▸", 12f)
            toggle.setTextColor(th.text())
            toggle.setPadding(0, dpf(ctx, 4f), 0, dpf(ctx, 4f))
            details.visibility = View.GONE
            wrap.addView(toggle)
            wrap.addView(details)
            toggle.setOnClickListener {
                val expand = details.visibility != View.VISIBLE
                details.visibility = if (expand) View.VISIBLE else View.GONE
                toggle.text = if (expand) "收起原因  ▾" else "查看原因  ▸"
            }
        }
        return wrap
    }

    private fun addReason(ctx: Context, parent: LinearLayout, text: String, color: Int) {
        val view = UiKit.textView(ctx, RunProgress.chinese(text), 11f)
        view.setTextColor(color)
        view.setPadding(0, dpf(ctx, 3f), 0, 0)
        parent.addView(view)
    }
}
