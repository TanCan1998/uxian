package io.github.tancan1998.uxian

import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy

/**
 * 消息页「按关键词隐藏会话」的渲染层过滤。
 *
 * 为什么不放在网络层：2026-12-06 实测冷启消息页时宿主**根本不发** `session.sync`，
 * 列表直接用本地 sqflite 数据渲染；网络响应过滤在这一轮里一次都没被调用到。
 * 所以过滤放在 Flutter 读取会话行的地方 —— sqflite 的 `onQueryCall` 结果上。
 *
 * 读结果里判断命中，命中的整行不交给 Flutter；只改返回值，不动库里的数据，
 * 关掉开关或改关键词立刻恢复原样。
 */
internal object MessageStoreHook {

    private val from = Regex("\\bFROM\\s+(SessionInfo|UserInfo)\\b", RegexOption.IGNORE_CASE)
    private val visible = ArrayList<String>(8).apply {
        add("title")
        add("summaryContent")
        add("sessionInfo")
        add("summary")
    }

    fun install(module: XposedModule, loader: ClassLoader) {
        val plugin = Class.forName("com.tekartik.sqflite.SqflitePlugin", false, loader)
        val call = Class.forName("io.flutter.plugin.common.MethodCall", false, loader)
        val result = Class.forName("io.flutter.plugin.common.MethodChannel\$Result", false, loader)
        val target = Reflect.methodExact(
            plugin, "onQueryCall", call, result, Boolean::class.javaPrimitiveType!!,
        )
        HookKit.install(module, "msgstore", "query", target, object : XposedInterface.Hooker {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val ctx = Protocol.State.app ?: return chain.proceed()
                val on = Prefs.get(ctx, Prefs.HIDE_NOTICE_SESSION, false)
                val rules = KeywordRules.parse(KeywordRules.raw(ctx))
                if (!on || rules.isEmpty()) return chain.proceed()
                val methodCall = chain.getArg(0) ?: return chain.proceed()
                val original = chain.getArg(1) ?: return chain.proceed()
                val args = Reflect.field(methodCall, "arguments") as? Map<*, *> ?: return chain.proceed()
                val sql = args["sql"] as? String ?: return chain.proceed()
                val table = from.find(sql)?.groupValues?.get(1) ?: return chain.proceed()

                val proxy = Proxy.newProxyInstance(result.classLoader, arrayOf(result)) { _, method, values ->
                    val forwarded = values ?: emptyArray()

                    if (method.name == "success" && forwarded.size == 1) {
                        val filtered = runCatching { filter(forwarded[0], rules, table) }.getOrNull()
                        if (filtered != null) {
                            forwarded[0] = filtered
                            HookState.hit("msgstore")
                        }
                    }
                    try {
                        method.invoke(original, *forwarded)
                    } catch (failure: InvocationTargetException) {
                        throw failure.targetException
                    }
                }
                return chain.proceed(arrayOf(methodCall, proxy, chain.getArg(2)))
            }
        })
    }

    /** sqflite 结果是 Map 行列表，或 {columns, rows} 的两种列式结构 */
    private fun filter(payload: Any?, rules: List<String>, tableName: String): Any? {
        val profile = tableName.equals("UserInfo", ignoreCase = true)
        if (payload is List<*>) {
            val kept = ArrayList<Any?>(payload.size)
            var dropped = false
            for (row in payload) {
                val fields = row as? Map<*, *>
                val skip = fields != null && (!profile || officialOnly(fields)) &&
                    hits(row, rules, profile)

                if (skip) dropped = true else kept.add(row)
            }
            return if (dropped) kept else null
        }
        val shape = payload as? Map<*, *> ?: return null
        val columns = shape["columns"] as? List<*> ?: return null

        val rows = shape["rows"] as? List<*> ?: return null
        val names = ArrayList<String>(columns.size)
        for (column in columns) names.add(column as? String ?: return null)
        val kept = ArrayList<Any?>(rows.size)
        var dropped = false
        for (value in rows) {
            val row = value as? List<*> ?: return null
            if (names.size != row.size) return null
            var hit = false
            if (!profile || officialRow(names, row)) {
                for (index in names.indices) {
                    if (matchesColumn(names[index], row[index], rules, profile)) {
                        hit = true
                        break
                    }
                }
            }
            if (hit) dropped = true else kept.add(row)
        }
        if (!dropped) return null
        return LinkedHashMap(shape).apply { put("rows", kept) }
    }

    private fun officialRow(names: List<String>, row: List<*>): Boolean {
        for (index in names.indices) {
            val key = names[index]
            val value = row[index]?.toString()
            if (key == "type" && value == "10") return true
            if (key == "userId" && value == "100") return true
        }
        return false
    }

    private fun hits(row: Any?, rules: List<String>, profile: Boolean): Boolean {
        val fields = row as? Map<*, *> ?: return false
        for (entry in fields.entries) {
            val key = entry.key as? String ?: continue
            if (matchesColumn(key, entry.value, rules, profile)) return true
        }
        return false
    }

    /**
     * 按列判命中：
     *   · SessionInfo 的 sessionInfo（整行 JSON）里再看 userInfo 昵称和摘要，
     *     title 可能是 base64，交给 matchesStored 判断；
     *   · UserInfo 只看昵称列 —— 它是会话的展示资料，命中就整行不返回。
     */
    private fun matchesColumn(key: String, value: Any?, rules: List<String>, profile: Boolean): Boolean {
        if (profile) {
            return (key == "nick" || key == "fishNick" || key == "userInfo") &&
                KeywordRules.matchesStored(if (key == "userInfo") "sessionInfo" else key, value, rules)
        }
        if (key !in visible) return false
        return KeywordRules.matchesStored(key, value, rules)
    }

    /**
     * 只对官方号（type=10 / userId=100）做 UserInfo 过滤。
     *
     * UserInfo 同时是真人会话的展示资料，整行丢掉会让聊天页没有名字；
     * 而「鱼卖卖」这类 AI 助理卡片是 type=0 的普通账号，按用户要求不动它。
     */
    private fun officialOnly(fields: Map<*, *>): Boolean {
        for (entry in fields.entries) {
            val key = entry.key as? String ?: continue
            if (key == "type" && entry.value?.toString() == "10") return true
            if (key == "userId" && entry.value?.toString() == "100") return true
        }
        return false
    }
}
