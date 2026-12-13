package io.github.tancan1998.uxian

import android.content.Context

/** 自动、手动与无头入口共用的顺序；任务先产出奖励，再消耗资源、领取衍生奖励。 */
object ChainPlan {
    class Entry(val id: String, val title: String, val desc: String, val recurring: Boolean = true) {
        val enabledKey = "chain_enabled_$id"

        // 旧版没有逐项开关；未设置时保持原有执行行为。
        fun isEnabled(ctx: Context): Boolean = Prefs.get(ctx, enabledKey, true)
    }

    fun isEnabled(ctx: Context, id: String): Boolean =
        entries.firstOrNull { it.id == id }?.isEnabled(ctx) == true

    class Group(val id: String, val title: String, vararg val members: String) {
        fun isEnabled(ctx: Context): Boolean = members.any { ChainPlan.isEnabled(ctx, it) }
    }

    // 顺序供全链和定时轮使用。分组执行也从这里筛选，保留前后依赖。
    val entries = ArrayList<Entry>().apply {
        add(Entry("signin", "每日签到", "闲鱼币及小游戏签到活动", false))
        add(Entry("tasks", "领取待领奖励", "领取任务中心已完成的奖励"))
        add(Entry("countdown", "做任务并领奖", "完成支持的闲鱼币任务并领取奖励"))
        add(Entry("cashstay", "停留领红包", "按现金页倒计时完成停留任务"))
        add(Entry("cash", "做任务并拆红包", "完成现金任务、领奖并拆红包"))
        add(Entry("member", "会员任务", "完成支持的会员任务并领奖"))
        add(Entry("game", "玩游戏赚闲鱼币", "游戏频道及游戏内赚币任务"))
        add(Entry("circle", "圈子签到与进度", "签到并查看圈子任务完成情况", false))
        add(Entry("forest", "森林日常", "收能量、喂养及答题", false))
        add(Entry("challenge", "多日挑战领奖", "活动开放时检查并领取已达成档位"))
        add(Entry("treasure", "寻宝前进", "使用骰子和步数，最多前进 8 次"))
        add(Entry("cycle", "7 天圈数挑战", "领取已达成的圈数档位奖励"))
        add(Entry("props", "使用背包道具", "使用非骰子道具"))
        add(Entry("experience", "领取活跃经验", "领取等级页的活跃经验"))
    }

    val groups = arrayOf(
        Group("coin-center", "闲鱼币 · 赚更多", "signin", "tasks", "countdown"),
        Group("cash-center", "天天红包", "cashstay", "cash"),
        Group("member-center", "会员中心", "member"),
        Group("game-center", "闲鱼游戏", "game"),
        Group("circle-center", "圈子", "circle"),
        Group("forest-center", "森林", "forest"),
        Group("coin-challenge", "限时活动 · 多日挑战", "challenge"),
        Group("treasure-map", "闲鱼币 · 寻宝地图", "treasure", "cycle", "props"),
        Group("level-center", "闲鱼等级", "experience"),
    )

    fun recordedTitle(key: String): String = titleOf(when (key) {
        "任务领奖" -> "tasks"
        "任务触发" -> "countdown"
        "现金停留任务" -> "cashstay"
        "现金任务", "现金红包" -> "cash"
        "会员中心" -> "member"
        "闲鱼游戏" -> "game"
        "圈子签到", "圈子任务" -> "circle"
        "森林" -> "forest"
        "多日挑战" -> "challenge"
        "寻宝地图" -> "treasure"
        "圈数挑战", "圈数挑战池" -> "cycle"
        "背包" -> "props"
        "活跃经验" -> "experience"
        "all" -> "全部执行"
        else -> key
    })

    /** 链 id -> 面板中文名，进度窗口用。 */
    fun titleOf(id: String): String {
        val normalized = when (id) {
            "signIn", "signin" -> "signin"
            "game" -> "game"
            else -> id
        }
        for (e in entries) if (e.id == normalized) return e.title
        return id
    }

    fun select(name: String): ArrayList<Entry> {
        val out = ArrayList<Entry>()
        val id = if (name == "sign") "signin" else name
        val group = groups.firstOrNull { it.id == id }
        for (entry in entries) {
            if (id == "all" || (id == "pending" && entry.recurring) || id == entry.id ||
                group?.members?.contains(entry.id) == true) out.add(entry)
        }
        return out
    }
}
