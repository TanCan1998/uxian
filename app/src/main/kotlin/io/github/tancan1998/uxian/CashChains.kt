package io.github.tancan1998.uxian

import android.content.Context
import org.json.JSONObject

    // ================================================================ 3 现金红包

    /** 缺少该 api/scene 的业务参数只跳过，不记未登录或任务失败。 */
    internal fun Chains.requireAsac(ctx: Context, r: Chains.Result, step: String, scope: BusinessParams.Scope): String? {
        val ar = ApiInit.ensureAsac(ctx, scope)
        if (ar.refreshed) r.ok("业务参数", "已按接口和场景更新")
        if (ar.paused) {
            r.skip(step, ApiInit.actionHint(ctx))
            r.state = "暂停中"
            return null
        }
        if (ar.value.isEmpty()) {
            r.skip(step, ApiInit.actionHint(ctx))
            r.state = "业务参数待获取"
            return null
        }
        return ar.value
    }

    /** 只读该业务作用域的持久化值，不扫描任意接口请求头。 */
    internal fun Chains.cachedAsac(ctx: Context, scope: BusinessParams.Scope): String = BusinessParams.cached(ctx, scope)

    /** 从公开 HTML 动态定位业务 JS；不会调用活动 API 来给任务填参数。 */
    internal fun Chains.refreshAsac(ctx: Context, scope: BusinessParams.Scope): String = BusinessParams.resolve(ctx, scope)

    /**
     * 供 [ChainPreflight] 用的只读入口：查寻宝地图可用的前进资源。
     * 返回 [骰子数, 剩余步数, 骰子类道具数]。
     * 只调 `game.refresh` 与 `play.prop.list`（只读），不掷骰、不消耗次数。
     */
    internal fun Chains.peekTreasure(ctx: Context): IntArray {
        val g = call(
            ctx, "mtop.taobao.idle.treasure.hunt.map.game.refresh", "1.0", data(),
        )
        val ui = g.optJSONObject("refreshGameData")?.optJSONObject("userInfo")
            ?: throw Chains.ApiError("NO_USERINFO", "响应里没有 userInfo")
        // 背包里的骰子类道具也能让寻宝地图前进，只查 diceNum 会把可玩的一天误判成未就绪
        var props = 0
        try {
            val res = call(
                ctx, "mtop.taobao.idle.play.prop.list", "1.0",
                data("bizCode" to "coinMap", "pageNumber" to 1, "pageSize" to 50),
            )
            val arr = res.optJSONArray("propInfos")
            if (arr != null) for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                if (int(p.opt("amount")) > 0 && p.optString("propType", "").endsWith("_DICE")) {
                    props += int(p.opt("amount"))
                }
            }
        } catch (ignored: Chains.ApiError) {
        }
        return intArrayOf(int(ui.opt("diceNum")), int(ui.opt("remainStep")), props)
    }

    /**
     * 现金签到拆红包：main 查有没有 → open 拆。
     *
     * 两个接口都必须带 `asac`（缺了报 FAIL_SYS_BIZPARAM_MISSED「服务竟然出错」），
     * 参数按两个接口分别取；公开配置没有对应包装器时明确跳过。
     */
    internal fun Chains.cash(ctx: Context): Chains.Result {
        return rec(ctx, "cash") {
            // 顺序很重要：**先做任务再拆红包** —— 任务完成会发红包（redEnvNum+1），
            // 拆红包读的是同一份状态；反过来做，这轮拿到的红包要等下一轮才拆。
            val r = cashTasksInner(ctx)
            try {
                val c = cashInner(ctx)
                for (st in c.steps) r.steps.add(st)
                if (c.skipped) r.skipped = true
                val tail = c.state
                if (tail.isNotEmpty()) r.state = (r.state + " · " + tail).trim(' ', '·')
            } catch (e: Throwable) {
                r.skip("拆红包", "执行异常 " + e.javaClass.simpleName)
            }
            r
        }
    }

    /** 现金停留奖励属于独立 Oliver 场景，不能混入 7066 的任务引擎。 */
    internal fun Chains.cashStay(ctx: Context): Chains.Result = rec(ctx, "cashstay") {
        val r = Chains.Result("现金停留任务")
        val existing = tasksInner(ctx, CASH_SCENE)
        for (step in existing.steps) r.steps.add(step)
        r.skipped = existing.skipped
        r.state = existing.state
        val asac = requireAsac(ctx, r, "停留信息", BusinessParams.CASH_MAIN)
        if (asac != null) {
            try {
                val main = call(ctx, "mtop.idle.play.signin.cash.main", "1.0", data("asac" to asac))
                val task = main.optJSONObject("timeTask")
                val wait = int(task?.opt("time"), -1)
                if (wait < 0 || wait > WAIT_LIMIT_SEC) {
                    r.skip("停留任务", if (wait < 0) "现金页未提供等待信息，本轮未上报" else "剩余 $wait 秒，留待后续执行")
                } else {
                    val progress = countdownInner(ctx, CASH_SCENE, wait)
                    for (step in progress.steps) r.steps.add(step)
                    if (progress.skipped) r.skipped = true
                    r.state = progress.state
                }
            } catch (e: Chains.ApiError) {
                r.fail("停留信息", e.message ?: e.ret)
            }
        }
        r
    }

    internal fun Chains.cashInner(ctx: Context): Chains.Result {
        val r = Chains.Result("现金红包")
        val asac = requireAsac(ctx, r, "拆红包", BusinessParams.CASH_MAIN) ?: return r
        val openAsac = requireAsac(ctx, r, "拆红包", BusinessParams.CASH_OPEN) ?: return r
        try {
            val m = call(
                ctx, "mtop.idle.play.signin.cash.main", "1.0",
                data("asac" to asac),
            )
            val num = int(m.opt("signCashNum"))
            val threshold = int(m.opt("signCashThreshold"))
            // 能不能拆看 `redEnvNum`（页面上「还有 N 个可拆」），
            // 不是 currentBonus —— 实测红包页显示「还有两个可拆」时 currentBonus 是 false
            val envNum = int(m.opt("redEnvNum"))
            if (!flag(m.opt("currentBonus")) && envNum <= 0) {
                UserData.cash(ctx, num, threshold, envNum)
                r.skip("拆红包", "当前没有可拆红包（已攒 $num/$threshold）")
                r.state = "已攒 $num/$threshold"
                return r
            }
            // 红包可能有好几个（页面上「剩余 N 个」）：按 redEnvNum 连着拆完，
            // 一次只拆一个的话，剩下的要等下一轮 —— 用户看到的就是「明明还有 11 个」。
            var opened = 0
            var totalAmount = 0
            // 以前固定最多 30 个：redEnvNum 更多时每轮留尾巴。现在按 redEnvNum 拆完（安全上限 120）
            var cap = if (envNum > 0) envNum else 1
            if (cap > W_CASH_OPEN) cap = W_CASH_OPEN
            while (opened < cap) {
                val o = call(
                    ctx, "mtop.idle.play.signin.cash.open", "1.0",
                    data("asac" to openAsac),
                )
                totalAmount += int(o.opt("amount"))
                opened++
            }
            val after = call(
                ctx, "mtop.idle.play.signin.cash.main", "1.0",
                data("asac" to asac),
            )
            val left = int(after.opt("redEnvNum"))
            UserData.cash(
                ctx, int(after.opt("signCashNum")), int(after.opt("signCashThreshold")), left,
            )
            r.ok(
                "拆红包",
                "拆 $opened 个共 $totalAmount 分，累计 ${int(after.opt("signCashNum"))}/$threshold" +
                    if (left > 0) "，还剩 $left 个" else "",
            )
            r.state = "拆 $opened 个 +$totalAmount 分"
        } catch (e: Chains.ApiError) {
            r.fail("拆红包", e.message ?: e.ret)
        }
        return r
    }

    /**
     * 现金红包页的任务（pentaprism 场景 7066）。
     *
     * 抓包实证（2026-11-01 02:40，用户手动领两个红包时）：
     * ```
     * pentaprism.scene.query   {sceneId:7066}            → model[] 15 条任务
     * pentaprism.scene.trigger {taskParams + fishAdCode/gps} → 完成 / 领红包
     * ```
     * `taskParams` 就是查询结果里每条任务自带的：
     * `{activityId:100104, awardIndex:1, deliveryId, fromToken, implId, samplingRate, sceneId:7066}`。
     *
     * 处理策略（每轮最多 16 次写，避免一次打太多写接口）：
     *   - `status=AWARDING`：已完成待领，直接 trigger 领红包
     *   - `status=ACCEPTED` 且 `taskType=system_task_customize`：站内行为类
     *     （「每天从我的进入」「看视频得红包」「逛商城 15s」），直接 trigger 上报
     *   - 其余（task_jump 外跳、小游戏、浏览商品）：跳过，等真实行为
     */
    internal fun Chains.cashTasksInner(ctx: Context): Chains.Result {
        val r = Chains.Result("现金任务")
        try {
            val q = call(
                ctx, "mtop.taobao.pentaprism.scene.query", "1.0",
                data("sceneId" to Chains.Num(CASH_SCENE_PENTA.toLong())),
            )
            val arr = q.optJSONArray("model")
            if (arr == null || arr.length() == 0) {
                r.skip("查询", "现金页没有任务")
                r.state = "无任务"
                return r
            }
            var done = 0
            var skipped = 0
            var tried = 0
            for (i in 0 until arr.length()) {
                if (tried >= W_CASH) break
                val m = arr.optJSONObject(i) ?: continue
                val status = m.optString("status", "")
                val type = m.optString("taskType", "")
                val title = m.optJSONObject("assets")?.optString("title", "") ?: ""
                if (status == "COMPLETE") continue
                val claim = status == "AWARDING"
                // 站内行为类 + 小游戏类都能自助上报（实测「消了还想消闯1关」
                // trigger 后 ACCEPTED → AWARDING）；只有外跳类要真实第三方行为
                val act = m.optJSONObject("assets")?.optString("action", "") ?: ""
                // 以下类型已逐项验证可走 Oliver 上报，现金页仍用场景接口领奖。
                val useOliver = type == "system_task_customize" ||
                    type == "system_task_browse" || type == "task_customize" ||
                    // 鱼塘/活动跳转同样接受 Oliver 上报（实测 0→1），不再一律跳过
                    type == "task_jump"
                val inline = useOliver || act.contains("minigame") || act.contains("fish-game")
                if (!claim && !inline) {
                    skipped++
                    continue
                }
                // 现金页的 system_task_customize 是站内广告/浏览任务，
                // action 虽是 fleamarket:// 或 H5 链接，但服务端接受 Oliver 上报；
                // 不能按「外跳 App」过滤，否则视频/商城/搜索会被整批跳过（实测）。
                val tp = m.optJSONObject("taskParams")
                if (tp == null) {
                    r.skip(title, "缺少 taskParams")
                    continue
                }
                // 已完成待领（AWARDING）走 **scene.award**，只有做任务才走 scene.trigger。
                // 抓包实证（02:21:24）：宿主点「领红包」调的是 pentaprism.scene.award，
                // 参数和 trigger 完全一样 —— 之前用 trigger 领，服务端不认，状态一直挂 AWARDING。
                val api = if (claim) "mtop.taobao.pentaprism.scene.award" else "mtop.taobao.pentaprism.scene.trigger"
                try {
                    if (useOliver) {
                        val did = tp.optLong("deliveryId")
                        val before = m.optJSONObject("progress")?.optInt("times", 0) ?: 0
                        var current = m
                        var awards = 0
                        while (tried < W_CASH) {
                            val state = current.optString("status", "")
                            val params = current.optJSONObject("taskParams") ?: break
                            val progress = current.optJSONObject("progress") ?: break
                            if (state == "AWARDING") {
                                tried++
                                val award = call(ctx, "mtop.taobao.pentaprism.scene.award", "1.0", data(
                                    "activityId" to Chains.Num(params.optLong("activityId")),
                                    "awardIndex" to Chains.Num(params.optLong("awardIndex")),
                                    "deliveryId" to Chains.Num(did),
                                    "fromToken" to params.optString("fromToken", ""),
                                    "implId" to params.optString("implId", ""),
                                    "samplingRate" to Chains.Num(params.optLong("samplingRate")),
                                    "sceneId" to Chains.Num(params.optLong("sceneId")),
                                ))
                                val rewards = award.optJSONObject("model")?.optJSONArray("rewards")
                                var sent = false
                                if (rewards != null) for (k in 0 until rewards.length()) {
                                    if (rewards.optJSONObject(k)?.optString("errorCode") == "SENT") sent = true
                                }
                                if (!sent) { r.skip(title, "领奖未确认发放"); break }
                                awards++
                            } else if (state == "ACCEPTED" && progress.optInt("needTimes", 0) > 0) {
                                tried++
                                val reported = call(ctx, "mtop.taobao.idle.task.uploadOliverTaskTrigger", "1.0", data(
                                    "deliveryId" to did.toString(),
                                    "sceneId" to params.optString("sceneId", ""),
                                    "implId" to Chains.Num(System.currentTimeMillis()),
                                ))
                                val after = reported.optJSONObject("taskDTO")?.optJSONObject("progressDTO")?.optInt("times", -1) ?: -1
                                if (after <= progress.optInt("times", 0)) { r.skip(title, "上报后进度未增加"); break }
                            } else break
                            try { Thread.sleep(1200L) } catch (e: InterruptedException) {
                                Thread.currentThread().interrupt()
                                r.skip(title, "任务已中断")
                                break
                            }
                            val refreshed = call(ctx, "mtop.taobao.pentaprism.scene.query", "1.0", data("sceneId" to Chains.Num(CASH_SCENE_PENTA.toLong())))
                            val models = refreshed.optJSONArray("model") ?: break
                            var found: JSONObject? = null
                            for (k in 0 until models.length()) {
                                val item = models.optJSONObject(k) ?: continue
                                if (item.optJSONObject("taskParams")?.optLong("deliveryId") == did) { found = item; break }
                            }
                            current = found ?: break
                        }
                        val after = current.optJSONObject("progress")?.optInt("times", before) ?: before
                        if (after > before || awards > 0) { done++; r.ok(title, "进度 $before → $after，领取 $awards 次") }
                        continue
                    }
                    call(
                        ctx, api, "1.0",
                        data(
                            "activityId" to Chains.Num(tp.optLong("activityId")),
                            "awardIndex" to Chains.Num(tp.optLong("awardIndex")),
                            "deliveryId" to Chains.Num(tp.optLong("deliveryId")),
                            "fromToken" to tp.optString("fromToken", ""),
                            "implId" to tp.optString("implId", ""),
                            "samplingRate" to Chains.Num(tp.optLong("samplingRate")),
                            "sceneId" to Chains.Num(tp.optLong("sceneId")),
                        ),
                    )
                    done++
                    tried++
                    r.ok(title, if (claim) "已领取" else "已上报")
                } catch (e: Chains.ApiError) {
                    tried++
                    if (ApiInit.noteFailure(ctx, e.ret, e.message ?: "")) {
                        r.skip("现金任务", "服务端限流，本轮中止")
                        r.state = "触发限流，已暂停"
                        return r
                    }
                    r.skip(title, e.ret)
                }
            }
            if (skipped > 0) r.skip("跳过", "$skipped 条任务不在当前支持的类型中")
            r.state = when {
                done > 0 -> "完成 $done 条"
                skipped > 0 -> "有任务未处理"
                else -> "无任务"
            }
        } catch (e: Chains.ApiError) {
            r.fail("查询", e.message ?: e.ret)
        }
        return r
    }

