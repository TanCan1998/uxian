package io.github.tancan1998.uxian

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 「隐藏会话」关键词编辑页。
 *
 * 交互刻意做成「一屏一个多行输入框」：每条规则一行、模糊匹配，用户能直接
 * 看懂、直接改；保存后立刻写进 [KeywordRules]，下次打开闲鱼消息页生效
 * （通道和库两层都读同一份规则）。
 */
object KeywordPanel {

    fun show(activity: Activity) {
        val ctx: Context = activity
        val th = Theme.of(ctx)
        val root = LinearLayout(ctx)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(UiKit.dp(ctx, 16f), UiKit.dp(ctx, 4f), UiKit.dp(ctx, 16f), 0)

        val tip = TextView(ctx)
        tip.text = "每行一个关键词，模糊匹配消息页的会话名、昵称和消息摘要。\n" +
            "保存后重启闲鱼生效。部分助手卡片仅隐藏昵称。"
        tip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        tip.setTextColor(th.hint())
        tip.setLineSpacing(0f, 1.15f)
        root.addView(tip, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ))

        val box = EditText(ctx)
        box.setText(KeywordRules.raw(ctx))
        box.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        box.setTextColor(th.text())
        box.setHintTextColor(th.hint())
        box.hint = "例如：\n鱼卖卖\n鱼买买\n通知消息"
        box.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        box.gravity = Gravity.TOP or Gravity.START
        box.typeface = Typeface.MONOSPACE
        box.setLineSpacing(0f, 1.1f)
        box.setBackgroundDrawable(UiKit.roundRect(th.card(), UiKit.dp(ctx, 10f).toFloat()))
        val ph = UiKit.dp(ctx, 12f)
        box.setPadding(ph, ph, ph, ph)
        box.minLines = 6
        box.isSingleLine = false
        box.isVerticalScrollBarEnabled = true

        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            UiKit.dp(ctx, 190f),
        )
        lp.topMargin = UiKit.dp(ctx, 10f)
        root.addView(box, lp)

        val actions = LinearLayout(ctx)
        actions.orientation = LinearLayout.HORIZONTAL
        actions.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        actions.setPadding(0, UiKit.dp(ctx, 10f), 0, UiKit.dp(ctx, 4f))

        val reset = UiKit.pillButton(ctx, "恢复默认")
        reset.setOnClickListener {
            box.setText(KeywordRules.DEFAULT)
            box.setSelection(box.text.length)
        }
        actions.addView(reset)

        val save = UiKit.pillButton(ctx, "保存")
        val saveLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        )
        saveLp.leftMargin = UiKit.dp(ctx, 8f)
        actions.addView(save, saveLp)

        root.addView(actions, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ))

        var dialog: android.app.Dialog? = null
        save.setOnClickListener {
            val text = box.text.toString()
            KeywordRules.save(ctx, text)
            dialog?.dismiss()
        }

        val scroll = PanelDialog.scrollWrap(ctx, root)
        dialog = PanelDialog.show(activity, "隐藏关键词", scroll, PanelDialog.AUTO)
        // 键盘弹出时把输入框整体顶上来，别遮住正在写的那一行
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        box.requestFocus()
        box.setSelection(box.text.length)
    }
}
