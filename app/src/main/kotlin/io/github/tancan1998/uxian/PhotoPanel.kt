package io.github.tancan1998.uxian

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 「商品原图」二级页：显示从详情响应里抓到的 CDN 原图地址。
 *
 * 为什么是「复制/打开」而不是「自动存相册」：
 *  - 原图地址来自 [PhotoOrigin]，而它只在详情接口真实发生后才会有值；
 *  - 保存到相册要在宿主进程里下载 + 写 MediaStore，涉及存储权限与线程，
 *    失败时用户看不到原因。先把地址交给系统浏览器/相册，路径最短也最可靠。
 *
 * 这条通道本身不改宿主任何数据，只在用户点开时才发起一次下载。
 */
object PhotoPanel {

    fun show(activity: Activity) {
        val ctx: Context = activity
        val th = Theme.of(ctx)
        val root = LinearLayout(ctx)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(UiKit.dp(ctx, 16f), UiKit.dp(ctx, 4f), UiKit.dp(ctx, 16f), 0)

        val found = PhotoOrigin.latest()
        val tip = TextView(ctx)
        tip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        tip.setTextColor(th.hint())
        tip.setLineSpacing(0f, 1.15f)
        tip.text = if (found == null) {
            "还没有抓到原图地址。\n\n先打开任意商品详情页（让详情接口发生一次），再回到这里。"
        } else {
            "商品 " + found.itemId + "，共 " + found.urls.size + " 张原图。\n" +
                "CDN 原图本身不含水印，水印是客户端渲染时叠加的。"
        }
        root.addView(tip, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ))

        if (found != null) {
            for ((i, url) in found.urls.withIndex()) {
                root.addView(divider(ctx, th))
                root.addView(row(ctx, th, "原图 " + (i + 1), PhotoOrigin.brief(url), {
                    copy(ctx, url)
                }, {
                    open(ctx, url)
                }))
            }
        } else {
            root.addView(divider(ctx, th))
            root.addView(row(ctx, th, "重新读取", "回到这里刷新", {
                PhotoPanel.show(activity)
            }, null))
        }

        PanelDialog.show(activity, "商品原图", root)
    }

    private fun divider(ctx: Context, th: Theme): LinearLayout {
        val box = LinearLayout(ctx)
        box.setPadding(0, UiKit.dp(ctx, 10f), 0, UiKit.dp(ctx, 10f))
        box.addView(UiKit.divider(ctx), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, UiKit.dp(ctx, 1f),
        ))
        return box
    }

    /** 一行：标题 + 地址摘要；点左侧复制，点右侧打开 */
    private fun row(
        ctx: Context, th: Theme, title: String, value: String,
        onCopy: Runnable, onOpen: Runnable?,
    ): LinearLayout {
        val box = LinearLayout(ctx)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(0, UiKit.dp(ctx, 6f), 0, UiKit.dp(ctx, 6f))

        val head = TextView(ctx)
        head.text = title
        head.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        head.setTextColor(th.text())
        head.setTypeface(Typeface.DEFAULT_BOLD)
        box.addView(head)

        val addr = TextView(ctx)
        addr.text = value
        addr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        addr.setTextColor(th.hint())
        addr.setLineSpacing(0f, 1.1f)
        box.addView(addr)

        val actions = LinearLayout(ctx)
        actions.orientation = LinearLayout.HORIZONTAL
        actions.gravity = Gravity.END
        actions.setPadding(0, UiKit.dp(ctx, 6f), 0, 0)
        actions.addView(button(ctx, th, "复制地址", onCopy))
        if (onOpen != null) {
            actions.addView(button(ctx, th, "用浏览器打开", onOpen))
        }
        box.addView(actions)
        return box
    }

    private fun button(ctx: Context, th: Theme, text: String, action: Runnable): TextView {
        val b = TextView(ctx)
        b.text = text
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        b.setTextColor(th.accent())
        b.setPadding(UiKit.dp(ctx, 12f), UiKit.dp(ctx, 6f), UiKit.dp(ctx, 12f), UiKit.dp(ctx, 6f))
        b.isClickable = true
        b.setOnClickListener { action.run() }
        return b
    }

    private fun copy(ctx: Context, text: String) {
        try {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("原图地址", text))
            android.util.Log.i("xysidecar", "原图地址已复制")
        } catch (ignored: Throwable) {
        }
    }

    private fun open(ctx: Context, url: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
        } catch (ignored: Throwable) {
        }
    }

    /** 供调试：把地址整段打印到 logcat（不含账号信息，只有图片 URL） */
    fun dumpToLog() {
        val found = PhotoOrigin.latest() ?: return
        android.util.Log.i("xysidecar", "photo: " + PhotoOrigin.asText(found).replace('\n', ' '))
    }
}
