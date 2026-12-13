package io.github.tancan1998.uxian

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import java.lang.reflect.Proxy

// Use the production Prefs and executor with an in-memory Android preferences boundary.
private class TestContext : ContextWrapper(null) {
    private val store = HashMap<String, Any?>()
    private val prefs = Proxy.newProxyInstance(
        javaClass.classLoader, arrayOf(SharedPreferences::class.java),
    ) { _, method, args ->
        when (method.name) {
            "getBoolean", "getInt", "getLong", "getString" -> store[args!![0]] ?: args[1]
            "edit" -> Proxy.newProxyInstance(
                javaClass.classLoader, arrayOf(SharedPreferences.Editor::class.java),
            ) { editor, edit, values ->
                when (edit.name) {
                    "putBoolean", "putInt", "putLong", "putString" -> {
                        store[values!![0] as String] = values[1]
                        editor
                    }
                    "apply" -> null
                    else -> error("Unexpected editor call: ${edit.name}")
                }
            }
            else -> error("Unexpected preferences call: ${method.name}")
        }
    } as SharedPreferences

    override fun getApplicationContext(): Context = this
    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
}

private fun checkSkipped(results: List<Chains.Result>, expected: List<ChainPlan.Entry>) {
    check(results.map { it.title } == expected.map { it.title })
    check(results.all { it.skipped && it.state == "已关闭" && it.steps.single().skipped })
}

fun main() {
    val ctx = TestContext()
    val all = ChainPlan.select("all")
    val recurring = ChainPlan.select("pending")
    check(all.isNotEmpty() && all.all { it.isEnabled(ctx) })
    check(all.map { it.enabledKey }.distinct().size == all.size)
    check(recurring.isNotEmpty() && recurring.size < all.size)
    val signIn = ChainPlan.select("sign").single()
    Prefs.set(ctx, signIn.enabledKey, false)
    check(!signIn.isEnabled(ctx) && all.filter { it !== signIn }.all { it.isEnabled(ctx) })
    Prefs.set(ctx, signIn.enabledKey, true)
    check(signIn.isEnabled(ctx))

    for (entry in all) {
        Prefs.set(ctx, entry.enabledKey, false)
        checkSkipped(Chains.manual(ctx, entry.id), listOf(entry))
    }
    checkSkipped(Chains.manual(ctx, "sign"), listOf(signIn))
    checkSkipped(Chains.manual(ctx, "all"), all)
    checkSkipped(Chains.manual(ctx, "pending"), recurring)
    check(ChainPreflight.run(ctx).isEmpty())
    for ((force, expected) in listOf(2 to all, 1 to recurring)) {
        check(AutoTask.runRound(ctx, force).contains("所选功能均已关闭"))
        val run = checkNotNull(RunProgress.lastFinished)
        check(run.skipCount == expected.size && run.failCount == 0 && run.okCount == 0)
        check(run.snapshot().size == expected.size + 1) // one skip per chain + summary, no RPC steps
    }
    check(Chains.manual(ctx, "not-a-chain").single().steps.single().ok.not())
    for (group in ChainPlan.groups) {
        val members = all.filter { it.id in group.members }
        check(members.isNotEmpty() && !group.isEnabled(ctx))
        checkSkipped(Chains.manual(ctx, group.id), members)
        Prefs.set(ctx, members.first().enabledKey, true)
        check(group.isEnabled(ctx))
        Prefs.set(ctx, members.first().enabledKey, false)
    }
    check(ChainPlan.groups.flatMap { it.members.toList() }.sorted() == all.map { it.id }.sorted())
    val mixed = Chains.Result("圈数挑战池").apply {
        skip("第 10 圈", "已领")
        ok("第 19 圈", "已领取")
        fail("第 20 圈", "查询失败")
        state = "本轮领取 1 档"
    }
    val history = checkNotNull(ChainHistory.parse(ChainHistory.encode(0L, "cycle", mixed).toString()))
    check(history.stateText() == "本轮领取 1 档" && history.okCount == 1)
    check(history.failCount == 1 && history.skipCount == 1)
    check(history.failures.single().startsWith("第 20 圈") && history.skips.single().startsWith("第 10 圈"))
    val legacy = checkNotNull(ChainHistory.parse("""{"c":"多日挑战","skip":true,"note":"查询进度：当前没有开放的多日挑战","st":"暂无挑战"}"""))
    check(legacy.chain == "多日挑战领奖" && legacy.stateText() == "暂无挑战" && legacy.skipCount == -1)
    check(legacy.note.isNotEmpty())

    val widget = "https://h5.m.goofish.com/wow/moyu/moyu-project/widget-guide-pop/pages/home-xycoin?source=sign"
    check(TaskGuard.signPagePrerequisite("添加闲鱼币到桌面", widget, "EXCUTE", "", "", false)?.contains("请先") == true)
    check(TaskGuard.signPagePrerequisite("添加闲鱼币到桌面", widget, "EXCUTE", "", "", true)?.contains("等待闲鱼确认") == true)
    check(TaskGuard.signPagePrerequisite("兑换0.5元无门槛红包", "alipays://example", "EXCUTE", "", "", false)?.contains("确认兑换") == true)
    check(TaskGuard.signPagePrerequisite("去蚂蚁庄园逛一逛", "https://render.alipay.com/", "SYSTEM_SWITCH", "", "", false)?.contains("对应应用") == true)
    check(TaskGuard.signPagePrerequisite("去淘宝签到领红包", "https://market.m.taobao.com/", "VISIT", "taobaoqd", "", false)?.contains("对应应用") == true)
    check(TaskGuard.signPagePrerequisite("搜一搜推荐商品", "https://ku.m.taobao.com/xianyu/search.html", "VISIT", "", "", false) == null)
    check(TaskGuard.signPagePrerequisite("观看视频领取奖励", "fleamarket://showAds", "VISIT", "", "", false) == null)
    println("Task switch and history tests passed: ${all.size} chains, ${recurring.size} recurring, ${ChainPlan.groups.size} groups")
}
