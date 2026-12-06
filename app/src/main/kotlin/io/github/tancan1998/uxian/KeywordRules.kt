package io.github.tancan1998.uxian

import android.content.Context
import android.util.Base64
import org.json.JSONObject

/**
 * 消息页「按关键词隐藏会话」的规则。
 *
 * 匹配是模糊包含，每条一行。只看界面上真正显示出来的文字，避免关键词
 * 命中隐藏字段（例如关键词恰好出现在某条消息正文里的无关内容）时误伤：
 *   · 会话名：userInfo / ownerInfo 的 nick、fishNick、reMark
 *   · 摘要：summary 里的 summary / summaryContent / textContent / prefix
 *
 * R8 雷区：不要用 lineSequence / asSequence / 链式集合扩展 —— 收缩后
 * 迭代器实现会缺失（2026-12-06 在真机触发 AbstractMethodError），
 * 这里一律用显式循环与下标访问。
 */
internal object KeywordRules {

    const val KEYWORDS = "hide_session_keywords"
    const val DEFAULT = "鱼卖卖\n鱼买买\n通知消息\n系统消息"

    private const val MASKED = "已隐藏会话"

    private val names = listOf("nick", "fishNick", "reMark", "userNick", "name")
    private val summaryKeys = listOf("summary", "summaryContent", "textContent", "prefix", "title")

    fun raw(ctx: Context): String = Prefs.getString(ctx, KEYWORDS, DEFAULT) ?: DEFAULT

    fun save(ctx: Context, text: String) = Prefs.setString(ctx, KEYWORDS, text)

    /** 每行一条：去空白、去空行、去重，保留输入顺序 */
    fun parse(text: String): List<String> {
        val out = ArrayList<String>()
        var start = 0
        while (start <= text.length) {
            var end = text.indexOf('\n', start)
            if (end < 0) end = text.length
            val line = text.substring(start, end).trim()
            if (line.isNotEmpty() && !out.contains(line)) out.add(line)
            if (end == text.length) break
            start = end + 1
        }
        return out
    }

    fun summary(ctx: Context): String {
        val count = parse(raw(ctx)).size
        return if (count == 0) "未设置" else count.toString() + " 条"
    }

    /** 会话条目转成可复用字段表（JSONObject 走同一套取值） */
    fun itemFields(item: Any?): Map<*, *>? = fieldsOf(item)

    /** 返回第一个命中的关键词；未命中返回 null */
    fun firstHit(item: Any?, rules: List<String>): String? {
        if (rules.isEmpty()) return null
        for (rule in rules) {
            val single = ArrayList<String>(1)
            single.add(rule)
            if (matchesItem(item, single)) return rule
        }
        return null
    }

    /** 会话条目（含消息摘要）是否命中任一关键词 */
    fun matchesItem(value: Any?, rules: List<String>): Boolean {
        val item = fieldsOf(value) ?: return false
        val session = fieldsOf(get(item, "session"))
        val message = fieldsOf(get(item, "message"))
        return matchesSession(session, rules) ||
            matchesAny(get(item, "sessionName"), rules) ||
            matchesSummary(get(message, "summary"), rules) ||
            matchesAny(get(message, "textContent"), rules)
    }

    /** 单个会话对象是否命中 */
    fun matchesSession(value: Any?, rules: List<String>): Boolean {
        val session = fieldsOf(value) ?: return false
        return matchesProfile(get(session, "userInfo"), rules) ||
            matchesProfile(get(session, "ownerInfo"), rules) ||
            matchesAny(get(session, "nick"), rules) ||
            matchesAny(get(session, "fishNick"), rules) ||
            matchesAny(get(session, "title"), rules) ||
            matchesSummary(get(session, "summary"), rules)
    }

    /** 本地库一行是否命中：按列名决定用什么判据 */
    fun matchesStored(key: Any?, value: Any?, rules: List<String>): Boolean {
        val text = value as? String ?: return false
        return when (key) {
            "sessionInfo" -> matchesSession(json(text), rules)
            "summary" -> matchesSummary(json(text), rules)
            "title" -> matchesAny(text, rules) || matchesAny(decodeBase64(text), rules)
            else -> matchesAny(text, rules)
        }
    }

    /**
     * 展示名遮盖：返回改写后的新 map，原记录保持不变（失败时可以安全丢回原数据）。
     * 只在命中时才复制，避免给每一行都建新对象。
     */
    fun maskProfile(fields: Map<*, *>, allowed: Set<String>, rules: List<String>): Map<*, *>? {
        val profile = fields["userInfo"] as? String
        val encoded = if (profile != null) json(profile) else null
        var hit = false
        for (name in names) {
            if (name in allowed && matchesAny(fields[name], rules)) hit = true
        }
        if (!hit && encoded != null && "userInfo" in allowed) hit = matchesProfile(encoded, rules)
        if (!hit) return null
        val updated = LinkedHashMap(fields)
        for (name in names) {
            val current = fields[name]
            if (name in allowed && current is String && current.isNotEmpty()) updated[name] = MASKED
        }
        if (encoded != null && "userInfo" in allowed) {
            for (name in names) {
                val current = encoded.opt(name)
                if (current is String && current.isNotEmpty()) encoded.put(name, MASKED)
            }
            updated["userInfo"] = encoded.toString()
        }
        return updated
    }

    // ---------------------------------------------------------------- 判据

    private fun matchesProfile(value: Any?, rules: List<String>): Boolean {
        val profile = fieldsOf(value) ?: return false
        for (name in names) if (matchesAny(get(profile, name), rules)) return true
        return false
    }

    private fun matchesSummary(value: Any?, rules: List<String>): Boolean {
        if (matchesAny(value, rules)) return true
        val summary = fieldsOf(value) ?: return false
        for (key in summaryKeys) if (matchesAny(get(summary, key), rules)) return true
        return false
    }

    fun matchesAny(value: Any?, rules: List<String>): Boolean {
        if (value !is String || value.isEmpty()) return false
        for (rule in rules) if (value.contains(rule, ignoreCase = true)) return true
        return false
    }

    // ---------------------------------------------------------------- 取值

    /** Map / JSONObject 统一成 Map；JSONObject 只取一层顶层键 */
    private fun fieldsOf(value: Any?): Map<*, *>? = when (value) {
        is Map<*, *> -> value
        is JSONObject -> {
            val map = LinkedHashMap<String, Any?>()
            val keys = value.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                map[key] = value.opt(key)
            }
            map
        }
        else -> null
    }

    private fun get(fields: Map<*, *>?, key: String): Any? {
        if (fields == null) return null
        for (entry in fields.entries) if (entry.key == key) return entry.value
        return null
    }

    private fun json(text: String): JSONObject? =
        try {
            JSONObject(text)
        } catch (t: Throwable) {
            null
        }

    private fun decodeBase64(text: String): String? =
        try {
            String(Base64.decode(text, Base64.DEFAULT), Charsets.UTF_8)
        } catch (t: Throwable) {
            null
        }
}
