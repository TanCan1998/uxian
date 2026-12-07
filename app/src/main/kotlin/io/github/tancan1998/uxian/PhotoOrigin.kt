package io.github.tancan1998.uxian

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/**
 * 从商品详情响应里取「CDN 原图」，供「保存图片无水印」使用。
 *
 * 背景（2026-12-07 实测，闲鱼 7.29.40/534）：
 *  - 界面上的水印是 **Flutter/Dart 侧画进像素**的，保存时原生层拿到的已是带水印 JPEG；
 *    钩 `ImageMerger` / `SaveImageUtils` 这类本地绘制链命中数恒为 0，钩绘制无效。
 *  - 但详情接口 `mtop.taobao.idle.awesome.detail.unit` 的响应里有**明文原图地址**，
 *    形如 `images[].image` / `mainPic`，是 `img.alicdn.com` 上的 jpg，**不带水印**。
 *    实测同一张图：CDN 原图无水印，App 保存的版本右下角有「闲鱼」logo 与闲鱼号。
 *  - 所以「无水印保存」= 记下详情响应里的原图 URL，再去下载，不需要碰 libapp.so。
 *
 * 本类只做**解析与留存**，不改响应、不落库：
 *  - 解析放在 ResponseFilter 现有钩子里（该钩子在 7.29.40 上确认会执行），不新增挂载点；
 *  - 结果按商品 id 存在内存里，供设置页的「复制原图地址」使用。
 */
internal object PhotoOrigin {

    /** 一次详情响应解析出的原图集合 */
    class Found(val itemId: String, val urls: List<String>)

    /** 最近一次解析结果，按 itemId 保留最近 20 个 */
    private val recent = LinkedHashMap<String, Found>(8, 0.75f, true)
    private const val MAX_KEEP = 20
    private const val MAX_URLS = 20

    /** 最近一次命中的结果（给面板显示用，可能为 null） */
    @Volatile private var latest: Found? = null

    fun latest(): Found? = latest

    fun count(): Int {
        synchronized(recent) { return recent.size }
    }

    fun clear() {
        synchronized(recent) { recent.clear() }
        latest = null
    }

    /**
     * 从详情响应里抽原图地址。只读，不改 json。
     *
     * 结构（实测）：
     *   flowData.body.sections[].components[].data.images[] = {image, width, height}
     *   ...components[].data.mainPic / picUrl                    单张主图
     * 有些段落是**字符串化的 JSON**（双重转义），这里统一展开。
     */
    fun offer(json: JSONObject) {
        try {
            val urls = ArrayList<String>(MAX_URLS)
            val ids = ArrayList<String>(2)
            walk(json, urls, ids, 0)
            if (urls.isEmpty()) return
            val itemId = ids.firstOrNull() ?: return
            val found = Found(itemId, urls.take(MAX_URLS))
            synchronized(recent) {
                recent[itemId] = found
                while (recent.size > MAX_KEEP) {
                    val it = recent.keys.iterator()
                    if (it.hasNext()) { it.next(); it.remove() }
                }
            }
            latest = found
        } catch (ignored: Throwable) {
        }
    }

    /** 深度受限的递归，防止异常结构爆栈 */
    private fun walk(node: Any?, out: MutableList<String>, ids: MutableList<String>, depth: Int) {
        if (depth > 12) return
        when (node) {
            is JSONObject -> {
                val keys = node.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = node.opt(key)
                    when {
                        // 单张图字段
                        key == "image" || key == "mainPic" || key == "picUrl" || key == "imgUrl" -> {
                            val u = clean(value as? String)
                            if (u != null && !out.contains(u)) out.add(u)
                        }
                        key == "itemId" -> {
                            val id = value?.toString()
                            if (!id.isNullOrEmpty() && !ids.contains(id)) ids.add(id)
                        }
                        // 段落常被序列化成字符串，展开一次
                        value is String && value.trimStart().startsWith("{") -> {
                            runCatching { walk(JSONObject(value), out, ids, depth + 1) }
                        }
                        value is String && value.trimStart().startsWith("[") -> {
                            runCatching { walk(JSONArray(value), out, ids, depth + 1) }
                        }
                        else -> walk(value, out, ids, depth + 1)
                    }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) walk(node.opt(i), out, ids, depth + 1)
            }
        }
    }

    /**
     * 只保留阿里 CDN 上的原始商品图，并去掉水印/压缩参数。
     *
     * 实测详情响应里的地址本来就不带 `_sum` 与 `x-oss-process`，
     * 这里兜底清理，避免某些入口给的缩略图混进来。
     */
    private fun clean(raw: String?): String? {
        var s = raw?.trim() ?: return null
        if (s.length < 24) return null
        if (!s.startsWith("http://") && !s.startsWith("https://")) return null
        // 只要商品图 CDN，过滤头像、角标、活动图
        if (!s.contains("alicdn.com")) return null
        if (s.contains("imgextra") || s.contains("tps-")) return null
        s = s.replace("_sum.jpg", ".jpg").replace("_sum.jpeg", ".jpeg")
            .replace("_sum.png", ".png").replace("_sum.webp", ".webp")
        val wm = s.indexOf("x-oss-process=")
        if (wm >= 0) {
            val amp = s.indexOf('&', wm)
            s = if (amp >= 0) s.substring(0, wm) + s.substring(amp) else s.substring(0, wm)
            while (s.endsWith("?") || s.endsWith("&")) s = s.substring(0, s.length - 1)
        }
        val lower = s.lowercase()
        if (!lower.contains(".jpg") && !lower.contains(".jpeg") &&
            !lower.contains(".png") && !lower.contains(".webp")) return null
        // CDN 只认 http 更稳（部分节点 https 证书与 zip 不符时也能取）
        return if (s.startsWith("https://img.alicdn.com") || s.startsWith("http://img.alicdn.com")) s else null
    }

    /** 供面板展示：把地址压短，保留可辨识的头尾 */
    fun brief(url: String): String {
        if (url.length <= 64) return url
        return url.substring(0, 34) + "…" + url.substring(url.length - 22)
    }

    /** 可选：把一段地址编码成可复制的文本 */
    fun asText(found: Found): String {
        val sb = StringBuilder()
        sb.append("商品 ").append(found.itemId).append('\n')
        for ((i, u) in found.urls.withIndex()) sb.append(i + 1).append(". ").append(u).append('\n')
        return sb.toString()
    }

    /** base64 只为兼容旧面板的文本通道，正常用 asText */
    fun asBase64(found: Found): String =
        Base64.encodeToString(asText(found).toByteArray(), Base64.NO_WRAP)

    fun enabled(ctx: Context): Boolean =
        Prefs.get(ctx, Prefs.SAVE_WITHOUT_WATERMARK, false)
}
