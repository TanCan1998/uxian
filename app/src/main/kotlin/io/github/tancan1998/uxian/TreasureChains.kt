package io.github.tancan1998.uxian

import android.content.Context
import org.json.JSONObject

    // ================================================================ 4 寻宝地图    // ================================================================ 4 寻宝地图

    /**
     * 寻宝地图掷骰子。
     *
     * 关键（callbook 4.5）：
     *   - locationBefore 必须等于 game.refresh 的 userInfo.location，防重放
     *   - mapVersion 取 init 的 11
     *   - diceNum=0 时先做任务攒骰子，不能硬掷
     *   - 每掷一次位置就变，必须重新 refresh 再掷下一次
     */
    internal fun Chains.treasure(ctx: Context, maxRolls: Int = W_TREASURE): Chains.Result {
        return rec(ctx, "treasure") {
            treasureInner(ctx, maxRolls)
        }
    }

    /**
     * 寻宝地图的兜底版本号。
     *
     * 版本号会随活动改版变化（2026-10 抓包是 "11"，2027-01-01 实测已是 "38"）。
     * 写死旧值会让 roll 稳定报 FAIL_BIZ_MAP_VERSION_NOT_MATCH，所以每轮都从
     * `map.init` 的 `mapResource[].mapVersion` 现读；只有读不到时才回退到这里。
     */
    internal const val MAP_VERSION = "11"

    /** 当前地图版本：`mtop.taobao.idle.treasure.hunt.map.init` 的 mapResource[].mapVersion */
    internal fun Chains.currentMapVersion(ctx: Context): String {
        try {
            val o = call(ctx, "mtop.taobao.idle.treasure.hunt.map.init", "1.0", data())
            val arr = o.optJSONArray("mapResource")
            if (arr != null) for (i in 0 until arr.length()) {
                val v = arr.optJSONObject(i)?.optString("mapVersion", "") ?: ""
                if (v.isNotEmpty()) return v
            }
        } catch (e: Chains.ApiError) {
        }
        return MAP_VERSION
    }

    /** 背包里的可前进道具（`ROCKET_DICE` / `DOUBLE_DICE` 这类） */
    internal class DiceProp(
        @JvmField val id: Int,
        @JvmField val configId: Int,
        @JvmField val type: String,
        @JvmField val name: String,
        @JvmField var amount: Int,
    )

    /**
     * 读背包里的骰子类道具。
     *
     * 接口：`play.prop.list`，`{"bizCode":"coinMap","pageNumber":1,"pageSize":50}`
     * （参数照抄抓包里宿主自己发的，bizCode 就是地图的 mapGroupCode）。
     *
     * 道具**不是**用 `play.prop.use` 消耗的 —— 骰子类直接在 roll 里带
     * `diceId=configId` + `diceType=propType`（实测宿主 `diceId:2 / ROCKET_DICE`）。
     */
    internal fun Chains.diceProps(ctx: Context, r: Chains.Result?): ArrayList<DiceProp> {
        val out = ArrayList<DiceProp>()
        try {
            val res = call(
                ctx, "mtop.taobao.idle.play.prop.list", "1.0",
                data("bizCode" to "coinMap", "pageNumber" to 1, "pageSize" to 50),
            )
            val arr = res.optJSONArray("propInfos") ?: return out
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                val amount = int(p.opt("amount"))
                val type = p.optString("propType", "")
                if (amount <= 0 || !type.endsWith("_DICE")) continue
                out.add(
                    DiceProp(
                        int(p.opt("id")), int(p.opt("configId")), type,
                        p.optString("name", type), amount,
                    ),
                )
            }
        } catch (e: Chains.ApiError) {
            // 背包读不到不影响走步数，别把它记成失败
            if (r != null) r.ok("背包", "读取失败（${e.ret}），本轮只用步数")
        }
        return out
    }

    /** 发一次 roll。`diceId` 只在用道具时带 —— 步数模式带上会被当成「用道具」 */
    internal fun Chains.rollMap(
        ctx: Context, location: Int, diceType: String, diceId: Int, mapVersion: String,
    ): JSONObject {
        val body = if (diceId > 0) {
            data(
                "diceId" to Chains.Num(diceId.toLong()),
                "diceType" to diceType,
                "locationBefore" to Chains.Num(location.toLong()),
                "mapVersion" to mapVersion,
                "outId" to Chains.Num(System.currentTimeMillis()),
                "version" to 3,
            )
        } else {
            data(
                "diceType" to diceType,
                "locationBefore" to Chains.Num(location.toLong()),
                "mapVersion" to mapVersion,
                "outId" to Chains.Num(System.currentTimeMillis()),
                "version" to 3,
            )
        }
        return call(ctx, "mtop.taobao.idle.treasure.hunt.map.roll", "1.0", body)
    }

    /**
     * 触发一条 oliver 任务。
     *
     * 前端有两套写法（`pages/home/index.js`）：
     * ```
     *   N7(e,t): {deliveryId:e, implId:t, sceneId:496, asac}
     *   N9(e,t): {deliveryId:t, sceneId:e, asac}            ← 不带 implId
     * ```
     * 先用带 `implId` 的（更贴近宿主），只在 `COMMON_PARAM_ILLEGAL` 时退回不带的那种
     * —— 这条错误正是「少传/传错字段」的表现，值得换一种形状再试一次。
     */
    internal fun Chains.triggerTask(
        ctx: Context,
        scene: Int,
        deliveryId: Long,
        implId: String,
    ): JSONObject {
        if (implId.startsWith("other_36_")) {
            return call(ctx, "mtop.taobao.pentaprism.scene.trigger", "1.0", data(
                "deliveryId" to Chains.Num(deliveryId), "implId" to implId,
                "sceneId" to Chains.Num(scene.toLong()),
            ))
        }
        return call(ctx, "mtop.taobao.idle.task.uploadOliverTaskTrigger", "1.0", data(
            "deliveryId" to deliveryId.toString(), "sceneId" to scene.toString(),
            "implId" to Chains.Num(System.currentTimeMillis()),
        ))
    }

    /** 读取实际绑定的闲鱼币组件实例。系统注册了接收器不代表桌面已添加。 */
    internal fun Chains.widgetInstalled(ctx: Context): Boolean = try {
        val manager = android.appwidget.AppWidgetManager.getInstance(ctx)
        val provider = android.content.ComponentName(ctx.packageName,
            "com.taobao.fleamarket.widget.biz.fishcoin.FishCoinWidgetProvider")
        manager.getAppWidgetIds(provider).isNotEmpty()
    } catch (ignored: Exception) {
        false
    }

    internal fun Chains.refreshMap(ctx: Context): JSONObject? = try {
        call(ctx, "mtop.taobao.idle.treasure.hunt.map.game.refresh", "1.0", data())
            .optJSONObject("refreshGameData")?.optJSONObject("userInfo")
    } catch (e: Chains.ApiError) {
        null
    }

    internal fun Chains.treasureInner(ctx: Context, maxRolls: Int): Chains.Result {
        val r = Chains.Result("寻宝地图")
        try {
            // 每日步数奖励：有可领时直接加 remainStep；没有时服务端回 NO_REWARD，忽略即可
            try {
                call(ctx, "mtop.taobao.idle.treasure.hunt.map.daily.reward", "1.0", data())
            } catch (ignored: Chains.ApiError) {
            }
            val ui = refreshMap(ctx) ?: throw Chains.ApiError("NO_USERINFO", "刷新地图失败")
            // 地图版本每轮现读：活动改版后版本号会变，写死会报 MAP_VERSION_NOT_MATCH
            val mapVersion = currentMapVersion(ctx)
            // 三种前进资源：步数（点宝贝攒的 remainStep）、骰子（任务给的 diceNum）、
            // 背包道具（ROCKET_DICE / DOUBLE_DICE，roll 时带 diceId）。
            var dice = int(ui.opt("diceNum"))
            var steps = int(ui.opt("remainStep"))
            var location = int(ui.opt("location"))
            val coinBefore = int(ui.opt("coinNum"))
            // 背包道具：骰子用完可能又掉新道具，所以下面每用掉一个就重读一次
            var props = diceProps(ctx, r)
            r.ok(
                "状态",
                "地图 v" + mapVersion + "｜道具 " + props.size + " 种｜骰子 " + dice + "｜步数 " + steps +
                    "｜位置 " + location + "｜闲鱼币 " + coinBefore,
            )

            var rolled = 0
            var gained = 0
            var byProp = 0
            val startedAt = System.currentTimeMillis()
            var diceBlocked = false
            var locSync = 0
            var timeoutRetry = 0
            while (rolled < maxRolls) {
                if (System.currentTimeMillis() - startedAt > TREASURE_BUDGET_MS) break
                var type = ""
                var id = 0
                var from = ""
                // 顺序：**先投骰子**（换步数）→ 再走步数 → 最后用道具。
                // 前进本身会随机掉道具（多面骰/好运骰…），那些道具又能继续前进，
                // 所以道具放在最后一环，走一轮就能把「骰子→步数→道具→再前进」串起来。
                var p: DiceProp? = null
                if (dice > 0 && !diceBlocked) {
                    type = "FORWARD_STEP"
                    from = "骰子"
                } else if (steps > 0) {
                    type = "FORWARD_STEP"
                    from = "步数"
                } else {
                    for (x in props) {
                        if (x.amount > 0) {
                            p = x
                            break
                        }
                    }
                    if (p != null) {
                        type = p.type
                        id = p.configId
                        from = p.name
                        p.amount = p.amount - 1
                    } else {
                        break
                    }
                }
                val res = try {
                    rollMap(ctx, location, type, id, mapVersion)
                } catch (e: Chains.ApiError) {
                    // 资源“字段说还有、服务端说没有”的情况：不是失败，换下一类资源继续
                    if (e.ret.contains("DICE_NOT_ENOUGH")) {
                        diceBlocked = true
                        r.skip("骰子", "服务端返回 " + e.ret + "，本轮改用步数或道具")
                        continue
                    }
                    if (e.ret.contains("STEP_NOT_ENOUGH")) {
                        steps = 0
                        r.skip("步数", "服务端返回 " + e.ret + "，本轮改用道具")
                        continue
                    }
                    if (e.ret.contains("LOCATION") && locSync < 3) {
                        // 位置被宿主/服务端刷新过时，按最新位置重试
                        val fresh = refreshMap(ctx)
                        val nl = int(fresh?.opt("location"))
                        if (fresh != null && nl != location) {
                            locSync++
                            location = nl
                            r.skip("位置同步", "位置已变化（" + e.ret + "），按新位置重试")
                            continue
                        }
                    }
                    if (e.ret.contains("TIMEOUT") && timeoutRetry < 2) {
                        timeoutRetry++
                        // 超时结果未知：refresh 看位置是否已变（那次 roll 可能已经生效）
                        val fresh = refreshMap(ctx)
                        val nl = int(fresh?.opt("location"))
                        if (fresh != null && nl != location) {
                            gained += nl - location
                            rolled++
                            if (p != null) byProp++
                            r.ok("前进", "请求超时但已生效：位置 " + location + " → " + nl)
                            location = nl
                            dice = int(fresh.opt("diceNum"))
                            steps = int(fresh.opt("remainStep"))
                            continue
                        }
                        r.skip("前进", "请求超时且状态未变，重试")
                        continue
                    }
                    throw e
                }
                gained += int(res.opt("stepCount"))
                rolled++
                if (p != null) byProp++
                // 位置变了，locationBefore 必须是新值 —— 不刷新下一次必然参数错
                // 前进可能随机掉道具（多面骰/好运骰），用掉一个就重读背包，
                // 否则新掉的道具这一轮永远用不上
                if (p != null || byProp == 0) props = diceProps(ctx, null)
                val ui2 = refreshMap(ctx) ?: break
                val newLoc = int(ui2.opt("location"))
                r.ok("前进", from + "：位置 " + location + " → " + newLoc + "（" + type + "）")
                location = newLoc
                dice = int(ui2.opt("diceNum"))
                steps = int(ui2.opt("remainStep"))
            }
            if ((dice > 0 && !diceBlocked) || steps > 0) {
                r.skip(
                    "上限",
                    "本轮提前停止（已 " + rolled + " 次），仍剩骰子 " + (if (diceBlocked) 0 else dice) +
                        "、步数 " + steps,
                )
            }
            if (rolled == 0) {
                r.skip("前进", "没有道具、骰子、步数，先在任务中心攒")
                r.state = "无可用资源"
                return r
            }
            val uiAfter = refreshMap(ctx)
            val coinAfter = int(uiAfter?.opt("coinNum"))
            if (coinAfter > 0) UserData.coin(ctx, coinAfter)
            r.ok(
                "合计",
                rolled.toString() + " 次（道具 " + byProp + " 次），前进 " + gained + " 步，剩余 " + steps + " 步" +
                    if (coinAfter != coinBefore) "，闲鱼币 " + coinBefore + "→" + coinAfter else "",
            )
            r.state = "前进 " + rolled + " 次"
        } catch (e: Chains.ApiError) {
            r.fail("前进", e.message ?: e.ret)
        }
        return r
    }

    /**
     * 圈数挑战池：`interact.cycle.challenge.info` → `...reward`。
     *
     * 档位表 `tierList[]` 带 `cycle` / `status`（`AWARD` 已领、`CHALLENGING` 当前、
     * `LOCKED` 未解锁）。判据：**当前圈数 ≥ 档位圈数且不是 AWARD** 才领 ——
     * 提前领只会拿到一个业务错误，白挨一次请求。
     */
    internal fun Chains.cycle(ctx: Context): Chains.Result {
        return rec(ctx, "cycle") {
            val r = Chains.Result("圈数挑战池")
            try {
                val info = call(ctx, "mtop.idle.interact.cycle.challenge.info", "1.0", data())
                val recordId = info.optString("recordId", "")
                val cur = int(info.opt("currentCycle"))
                val arr = info.optJSONArray("tierList")
                if (arr == null || arr.length() == 0) {
                    r.skip("查询", "没有档位信息")
                    r.state = "无档位"
                    return@rec r
                }
                var claimed = 0
                for (i in 0 until arr.length()) {
                    val t = arr.optJSONObject(i) ?: continue
                    val cyc = int(t.opt("cycle"))
                    val st = t.optString("status", "")
                    if (st == "AWARD") {
                        r.skip("第 " + cyc + " 圈", "已领")
                        continue
                    }
                    if (cur < cyc) {
                        r.skip("第 " + cyc + " 圈", "还差 " + (cyc - cur) + " 圈")
                        continue
                    }
                    if (recordId.isEmpty()) {
                        r.skip("第 " + cyc + " 圈", "缺 recordId")
                        continue
                    }
                    try {
                        call(
                            ctx, "mtop.idle.interact.cycle.challenge.reward", "1.0",
                            data(
                                "cycle" to Chains.Num(cyc.toLong()),
                                "recordId" to recordId,
                            ),
                        )
                        claimed++
                        r.ok("第 " + cyc + " 圈", t.optString("rewardTitle", "已领取"))
                    } catch (e: Chains.ApiError) {
                        if (e.ret.contains("AWARD") || e.ret.contains("ALREADY")) {
                            r.skip("第 " + cyc + " 圈", "已领过")
                        } else {
                            r.skip("第 " + cyc + " 圈", e.ret)
                        }
                    }
                }
                r.state = if (claimed > 0) "领到 " + claimed + " 档" else "第 " + cur + " 圈，无可领"
            } catch (e: Chains.ApiError) {
                r.fail("查询", e.message ?: e.ret)
            }
            return@rec r
        }
    }

    /**
     * 背包：列出道具，**非骰子类直接使用**（`play.prop.use` 只发权益）。
     *
     * 骰子类不在这一条里用 —— 它们要在寻宝地图的 roll 里带 `diceId`，
     * 由 [treasureInner] 自动消耗，这里只报数量。
     */
    internal fun Chains.props(ctx: Context): Chains.Result {
        return rec(ctx, "props") {
            val r = Chains.Result("背包")
            try {
                val res = call(
                    ctx, "mtop.taobao.idle.play.prop.list", "1.0",
                    data("bizCode" to "coinMap", "pageNumber" to 1, "pageSize" to 50),
                )
                val arr = res.optJSONArray("propInfos")
                if (arr == null || arr.length() == 0) {
                    r.skip("查询", "背包是空的")
                    r.state = "空"
                    return@rec r
                }
                var used = 0
                var diceN = 0
                val diceNames = StringBuilder()
                // 道具类（大转盘等）在风控收紧后需要带 asac；公开配置/宿主令牌取不到就不带
                val propAsac = requireAsacQuiet(ctx, BusinessParams.PROP_USE)
                for (i in 0 until arr.length()) {
                    val p = arr.optJSONObject(i) ?: continue
                    val amount = int(p.opt("amount"))
                    if (amount <= 0) continue
                    val type = p.optString("propType", "")
                    val name = p.optString("name", type)
                    if (type.isEmpty()) {
                        r.skip(name, "道具类型缺失，未使用")
                        continue
                    }
                    if (type.endsWith("_DICE")) {
                        diceN += amount
                        diceNames.append(name).append("×").append(amount).append(' ')
                        continue
                    }
                    try {
                        // 同一种道具有 amount 个就逐个用完，别只点一次留一堆
                        var n = 0
                        val maxN = if (amount > W_PROP_USE) W_PROP_USE else amount
                        while (n < maxN) {
                            val body = env()
                            body.put("bizCode", p.optString("bizCode", "coinMap"))
                            body.put("configId", int(p.opt("configId")))
                            body.put("id", int(p.opt("id")))
                            body.put("outId", System.currentTimeMillis() + n)
                            if (propAsac.isNotEmpty()) body.put("asac", propAsac)
                            call(ctx, "mtop.taobao.idle.play.prop.use", "1.0", body.toString())
                            n++
                        }
                        used += n
                        r.ok(name + "×" + amount, "已使用" + (if (amount > n) " $n/$amount" else ""))
                    } catch (e: Chains.ApiError) {
                        r.skip(name + "×" + amount, "用不了（" + e.ret + "）")
                    }
                }
                if (diceN > 0) r.ok("骰子类", diceNames.toString().trim() + "，由寻宝地图使用")
                r.state = when {
                    used > 0 -> "用了 " + used + " 个"
                    diceN > 0 -> "骰子 " + diceN + " 个待用"
                    else -> "无可使用道具"
                }
            } catch (e: Chains.ApiError) {
                r.fail("查询", e.message ?: e.ret)
            }
            return@rec r
        }
    }

