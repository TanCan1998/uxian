package io.github.tancan1998.uxian

import android.content.Context
import org.json.JSONObject

    /**
     * 闲鱼游戏频道任务（`mini.game.task.channel.query`，28 条）。
     *
     * 抓包（03:16，用户打开游戏频道）：
     * ```
     * mini.game.task.channel.query {fishAdCode,gps} → tasks[] 28 条
     *    字段：taskId/activityId/taskType/taskAction/taskStatus/currentValue/taskValue
     *    taskType：level(16) / channel_revisit(2) / channel_click / action(4) / commercial(4)
     * mini.game.task.channel.revisit.complete {reportId:"revisit-<ms>-<rand>", sourceId}
     * ```
     * 目前只接「进频道/桌面入口」这类（channel_revisit）—— 实测
     * `revisit.complete` 回 `{"result":true}`；`level` 类要等抓到游戏内的上报接口。
     */
    internal fun Chains.gameTasks(ctx: Context): Chains.Result {
        return rec(ctx, "game") {
            val r = Chains.Result("闲鱼游戏")
            try {
                // 游戏赚币是独立列表，先处理，避免频道无任务时提前返回把它跳过。
                val coin = coinGameTasks(ctx, r)
                // 顺手取一次游戏币余额（同一个体系，面板要用）
                try {
                    val pt = call(
                        ctx, "mtop.taobao.idle.mini.game.point.withdraw.query", "1.0", data(),
                    )
                    UserData.point(ctx, int(pt.opt("gamePointBalance")))
                } catch (ignored: Chains.ApiError) {
                }
                val q = call(
                    ctx, "mtop.taobao.idle.mini.game.task.channel.query", "1.0", data(),
                )
                val arr = q.optJSONArray("tasks")
                if (arr == null || arr.length() == 0) {
                    r.skip("查询", "频道没有任务")
                    r.state = "无任务"
                    return@rec r
                }
                var done = 0
                var claimed = 0
                var failed = 0
                var skipped = 0
                val gameAsac = try {
                    BusinessParams.resolve(ctx, BusinessParams.TASK_TRIGGER)
                } catch (e: Throwable) {
                    ""
                }
                for (i in 0 until arr.length()) {
                    val t = arr.optJSONObject(i) ?: continue
                    val type = t.optString("taskType", "")
                    val action = t.optString("taskAction", "")
                    val st = t.optString("taskStatus", "")
                    val title = t.optString("title", "")
                    val taskId = t.optString("taskId", "")
                    if (st == "COMPLETE" || taskId.isEmpty()) continue

                    // ① 已达成待领 → mini.game.task.award（抓包 03:22:45）
                    if (st == "AWARD") {
                        try {
                            call(
                                ctx, "mtop.taobao.idle.mini.game.task.award", "1.0",
                                data(
                                    "taskId" to taskId,
                                    "taskScene" to t.optString("taskScene", "GAME_CHANNEL"),
                                    "asac" to gameAsac,
                                ),
                            )
                            claimed++
                            r.ok(title, "已领")
                        } catch (e: Chains.ApiError) {
                            if (ApiInit.noteFailure(ctx, e.ret, e.message ?: "")) {
                                r.fail(title, "服务端限流，本轮中止")
                                return@rec r
                            }
                            if (e.ret.contains("TASK_NOT_FOUND")) {
                                try {
                                    val activityId = t.optString("activityId", "")
                                    val show = call(ctx, "mtop.taobao.idle.oliver.show", "2.0", data(
                                        "activityId" to activityId, "extend" to JSONObject(),
                                        "needBenefits" to true, "needDetails" to false,
                                        "needHadWin" to false, "showEmptyInventory" to false,
                                        "withInventoryDetail" to false,
                                    ))
                                    val activityAsac = show.optJSONObject("activityDO")?.optString("asac", "") ?: ""
                                    val instance = taskId.toLongOrNull() ?: 0L
                                    if (activityId.isEmpty() || activityAsac.isEmpty() || instance == 0L) {
                                        r.skip(title, "活动领奖参数缺失")
                                    } else {
                                        val award = call(ctx, "mtop.taobao.idle.joy.community.activity.task.award", "1.0", data(
                                            "activityId" to activityId, "taskId" to Chains.Num(instance),
                                            "awardIndexList" to "1", "asac" to activityAsac,
                                        ))
                                        val fails = award.optJSONArray("failIndexList")
                                        if (fails != null && fails.length() == 0) {
                                            claimed++; r.ok(title, "活动奖励已领取")
                                        } else r.skip(title, "活动奖励未确认")
                                    }
                                } catch (fallback: Chains.ApiError) {
                                    if (ApiInit.noteFailure(ctx, fallback.ret, fallback.message ?: "")) {
                                        r.fail(title, "服务端限流，本轮中止")
                                        return@rec r
                                    }
                                    r.skip(title, "活动领奖失败（${fallback.ret}）")
                                }
                            } else r.skip(title, "领奖失败（" + e.ret + "）")
                        }
                        continue
                    }

                    // ② 进频道类 → revisit.complete（带 sourceId）
                    // ③ 其余（关卡 / 动作 / 点击）→ channel.complete 自助上报
                    //    抓包 03:21:53：{reportId:"click-<ms>-<rand>", taskId}
                    //    → {"completed":true,"currentValue":1,"targetValue":1,"taskStatus":"AWARD"}
                    // 三类上报接口（抓包对应）：
                    //   channel_revisit → revisit.complete {reportId, sourceId}
                    //   channel_click / 无类型 → channel.complete {reportId, taskId}
                    //   action（游戏内动作）→ task.complete
                    //        {action:taskAction, appkey, payload:{value:taskValue},
                    //         reportId:<uuid>, taskId, taskScene}
                    //       抓包 03:37:08：action=baozi10_complete / value=20 → AWARD
                    //   level（过关）→ 还没抓到，跳过
                    val clickable = type.isEmpty() || type == "channel_click"
                    val actType = type == "action" && action.isNotEmpty()
                    // level 类：抓包 03:44:40 —— {appkey, progressValue:1, reportId, taskId, taskScene}
                    // 注意用的是 progressValue，不是 action+payload
                    val levelType = type == "level"
                    if (!clickable && !actType && !levelType && type != "channel_revisit" && type != "commercial") {
                        skipped++
                        r.skip(title, "未识别的任务类型：$type")
                        continue
                    }
                    val res = try {
                        if (type == "commercial") {
                            val response = call(ctx, "mtop.taobao.idle.task.uploadOliverTaskTrigger", "1.0", data(
                                "deliveryId" to taskId,
                                "sceneId" to t.optString("activityId", ""),
                                "implId" to Chains.Num(System.currentTimeMillis()),
                            ))
                            val status = response.optJSONObject("taskDTO")?.optString("idleTaskStatus", "") ?: ""
                            JSONObject().put("completed", status == "AWARD").put("taskStatus", status)
                        } else if (type == "channel_revisit") {
                            call(
                                ctx, "mtop.taobao.idle.mini.game.task.channel.revisit.complete", "1.0",
                                data(
                                    "reportId" to "revisit-" + System.currentTimeMillis() + "-" + (1000..9999).random(),
                                    "sourceId" to (if (action.isEmpty()) "zhurukou" else action),
                                ),
                            )
                        } else if (levelType) {
                            val target = if (int(t.opt("taskValue"), 0) > 0) int(t.opt("taskValue")) else 1
                            call(
                                ctx, "mtop.taobao.idle.mini.game.task.complete", "1.0",
                                data(
                                    "appkey" to (t.optJSONObject("game")?.optString("appkey", "") ?: ""),
                                    "progressValue" to Chains.Num(target.toLong()),
                                    "reportId" to java.util.UUID.randomUUID().toString(),
                                    "taskId" to taskId,
                                    "taskScene" to t.optString("taskScene", "GAME_CHANNEL"),
                                ),
                            )
                        } else if (actType) {
                            call(
                                ctx, "mtop.taobao.idle.mini.game.task.complete", "1.0",
                                data(
                                    "action" to action,
                                    "appkey" to (t.optJSONObject("game")?.optString("appkey", "") ?: ""),
                                    "payload" to org.json.JSONObject().put(
                                        "value", if (int(t.opt("taskValue"), 0) > 0) int(t.opt("taskValue")) else 1,
                                    ),
                                    "reportId" to java.util.UUID.randomUUID().toString(),
                                    "taskId" to taskId,
                                    "taskScene" to t.optString("taskScene", "GAME_CHANNEL"),
                                ),
                            )
                        } else {
                            call(
                                ctx, "mtop.taobao.idle.mini.game.task.channel.complete", "1.0",
                                data(
                                    "reportId" to "click-" + System.currentTimeMillis() + "-" + (1000..9999).random(),
                                    "taskId" to taskId,
                                ),
                            )
                        }
                    } catch (e: Chains.ApiError) {
                        if (ApiInit.noteFailure(ctx, e.ret, e.message ?: "")) {
                            r.fail(title, "服务端限流，本轮中止")
                            return@rec r
                        }
                        failed++
                        r.skip(title, e.ret)
                        continue
                    }
                    val okDone = flag(res.opt("completed")) || flag(res.opt("result"))
                    if (okDone) {
                        done++
                        if (res.optString("taskStatus", "") == "AWARD") {
                            try {
                                val award = call(ctx, "mtop.taobao.idle.mini.game.task.award", "1.0", data(
                                    "taskId" to taskId,
                                    "taskScene" to t.optString("taskScene", "GAME_CHANNEL"),
                                    "asac" to gameAsac,
                                ))
                                if (flag(award.opt("awarded"))) {
                                    claimed++
                                    r.ok(title, "已上报并领取")
                                } else r.skip(title, "已上报，领取结果待核实")
                            } catch (e: Chains.ApiError) {
                                if (ApiInit.noteFailure(ctx, e.ret, e.message ?: "")) {
                                    r.fail(title, "服务端限流，本轮中止")
                                    return@rec r
                                }
                                r.skip(title, "已上报，领奖失败（${e.ret}）")
                            }
                        } else r.ok(title, "已上报")
                    } else {
                        failed++
                        r.skip(title, "未完成")
                    }
                    try { Thread.sleep(300L) } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                    if (done + claimed >= W_GAME_CHANNEL) break
                }
                r.state = when {
                    claimed > 0 || done > 0 -> "上报 $done · 领 $claimed"
                    coin[0] > 0 || coin[1] > 0 -> "赚币 上报 " + coin[0] + " · 领 " + coin[1]
                    failed > 0 -> "本轮未成"
                    skipped > 0 -> "只剩广告任务"
                    else -> "无可做"
                }
                if (coin[0] + coin[1] > 0) {
                    r.ok("游戏赚币合计", "上报 " + coin[0] + " · 领取 " + coin[1])
                    r.state = (r.state + " · 赚币 领 " + coin[1]).trim(' ', '·')
                }
            } catch (e: Chains.ApiError) {
                // TASK_CENTER_DISABLED = 活动已下线/暂停，不是脚本或参数出错；记跳过
                if (e.ret == "TASK_CENTER_DISABLED") {
                    r.skip("查询", "游戏任务中心已关闭")
                    r.state = "任务中心关闭"
                } else {
                    r.fail("查询", e.message ?: e.ret)
                }
            }
            r
        }
    }

    /**
     * 游戏赚币列表：`mini.game.task.center.query`。
     *
     * 每个游戏带一个任务（level / action）。关卡用 progressValue，
     * 动作用 action + payload.value；上报后状态变 AWARD，再用
     * `mini.game.task.award`（只带 taskId）领取。每轮最多 24 个任务（48 次写），间隔 250ms。
     *
     * @return [上报数, 领取数]
     */
    internal fun Chains.coinGameTasks(ctx: Context, r: Chains.Result): IntArray {
        var done = 0
        var awarded = 0
        try {
            val center = call(ctx, "mtop.taobao.idle.mini.game.task.center.query", "1.0", data())
            val games = center.optJSONArray("games") ?: return intArrayOf(0, 0)
            for (i in 0 until games.length()) {
                if (done + awarded >= W_GAME_COIN || ApiInit.paused(ctx) || Thread.currentThread().isInterrupted) break
                val g = games.optJSONObject(i) ?: continue
                val t = g.optJSONObject("task") ?: continue
                val taskId = t.optString("taskId", "")
                if (taskId.isEmpty()) continue
                val st = t.optString("taskStatus", "")
                if (st == "COMPLETE") continue
                val title = t.optString("title", "游戏赚币")
                if (st == "ACCEPTED") {
                    val type = t.optString("taskType", "")
                    val value = int(t.opt("taskValue"), 1)
                    try {
                        val res = when (type) {
                            "action" -> call(ctx, "mtop.taobao.idle.mini.game.task.complete", "1.0", data(
                                "action" to t.optString("taskAction", ""),
                                "appkey" to g.optString("appkey", ""),
                                "payload" to JSONObject().put("value", value),
                                "reportId" to java.util.UUID.randomUUID().toString(),
                                "taskId" to taskId,
                            ))
                            "level", "duration" -> call(ctx, "mtop.taobao.idle.mini.game.task.complete", "1.0", data(
                                "appkey" to g.optString("appkey", ""),
                                "progressValue" to Chains.Num(value.toLong()),
                                "reportId" to java.util.UUID.randomUUID().toString(),
                                "taskId" to taskId,
                            ))
                            else -> {
                                r.skip("赚币·" + title, "未识别类型：" + type)
                                continue
                            }
                        }
                        if (flag(res.opt("completed")) || res.optString("taskStatus") == "AWARD") {
                            done++
                            r.ok("赚币·" + title, "已上报")
                        } else {
                            r.skip("赚币·" + title, "上报未完成")
                            continue
                        }
                    } catch (e: Chains.ApiError) {
                        if (ApiInit.noteFailure(ctx, e.ret, e.message ?: "")) break
                        r.skip("赚币·" + title, e.ret)
                        continue
                    }
                }
                try {
                    val award = call(ctx, "mtop.taobao.idle.mini.game.task.award", "1.0", data("taskId" to taskId))
                    if (flag(award.opt("awarded"))) {
                        awarded++
                        r.ok("赚币·" + title, "已领取")
                    } else r.skip("赚币·" + title, "领奖未确认")
                } catch (e: Chains.ApiError) {
                    if (ApiInit.noteFailure(ctx, e.ret, e.message ?: "")) break
                    r.skip("赚币·" + title, e.ret)
                }
                try { Thread.sleep(250L) } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
        } catch (e: Chains.ApiError) {
            if (e.ret == "TASK_CENTER_DISABLED") r.skip("游戏赚币", "游戏任务中心已关闭")
            else r.skip("游戏赚币", "查询失败（" + e.ret + "）")
        }
        return intArrayOf(done, awarded)
    }

