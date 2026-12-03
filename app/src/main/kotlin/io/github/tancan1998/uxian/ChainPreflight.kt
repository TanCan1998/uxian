package io.github.tancan1998.uxian

import android.content.Context

/** 预检按业务作用域读取公开配置；不把缺参数误判为未登录，不发送写请求。 */
object ChainPreflight {
    class Check(
        @JvmField val name: String,
        @JvmField val ready: Boolean,
        @JvmField val hint: String,
        private val taskIds: Array<String> = emptyArray(),
    ) {
        fun isRelevant(ctx: Context): Boolean = if (taskIds.isEmpty()) {
            ChainPlan.entries.any { it.isEnabled(ctx) }
        } else {
            taskIds.any { ChainPlan.isEnabled(ctx, it) }
        }
    }

    @JvmStatic fun run(ctx: Context): List<Check> {
        val out = ArrayList<Check>()
        if (ChainPlan.entries.none { it.isEnabled(ctx) }) return out
        if (ApiInit.paused(ctx)) {
            out.add(Check("业务请求", false, ApiInit.actionHint(ctx)))
            return out
        }
        fun addScopes(name: String, ids: Array<String>, vararg scopes: BusinessParams.Scope) {
            if (ids.any { ChainPlan.isEnabled(ctx, it) }) out.add(checkScopes(ctx, name, ids, scopes))
        }
        addScopes("任务领奖", arrayOf("tasks"), BusinessParams.TASK_BENEFIT)
        addScopes("任务触发", arrayOf("countdown"), BusinessParams.TASK_TRIGGER, BusinessParams.TASK_BENEFIT)
        addScopes("现金任务", arrayOf("cash", "cashstay"), BusinessParams.CASH_MAIN)
        addScopes("拆现金红包", arrayOf("cash"), BusinessParams.CASH_OPEN)
        addScopes("多日挑战", arrayOf("challenge"), BusinessParams.CHALLENGE_AWARD)
        addScopes("道具使用", arrayOf("props"), BusinessParams.PROP_USE)
        if (ChainPlan.isEnabled(ctx, "treasure")) out.add(checkTreasure(ctx))
        return out
    }

    private fun checkScopes(
        ctx: Context, name: String, ids: Array<String>, scopes: Array<out BusinessParams.Scope>,
    ): Check {
        var ready = true
        var stale = false
        for (scope in scopes) {
            val value = try { BusinessParams.resolve(ctx, scope) } catch (ignored: Throwable) { "" }
            if (value.isEmpty()) ready = false
            val param = ParamStore.get(ctx, scope.key)
            if (param != null && param.expired(System.currentTimeMillis())) stale = true
        }
        if (ready) return Check(name, true, if (stale) "公开配置检查未更新，保留该业务缓存" else "", ids)
        return Check(name, false, "该业务尚无匹配的接口/场景参数，已安排后台检查；本轮跳过，无需打开 H5", ids)
    }

    private fun checkTreasure(ctx: Context): Check {
        val ids = arrayOf("treasure")
        return try {
            val dice = Chains.peekTreasure(ctx)
            if (dice > 0) Check("寻宝地图", true, "", ids) else Check(
                "寻宝地图", false, "当前骰子为 0。先完成任务中心的骰子奖励任务", ids,
            )
        } catch (t: Throwable) {
            Check("寻宝地图", false, "查询失败：" + t.javaClass.simpleName, ids)
        }
    }

    @JvmStatic fun summary(ctx: Context): String {
        val checks = try { run(ctx) } catch (ignored: Throwable) { return "" }
        val bad = ArrayList<String>()
        for (check in checks) if (!check.ready) bad.add(check.name)
        if (bad.isEmpty()) return ""
        val out = StringBuilder("前置条件未就绪：")
        for (i in bad.indices) {
            if (i > 0) out.append("、")
            out.append(bad[i])
        }
        return out.toString()
    }
}
