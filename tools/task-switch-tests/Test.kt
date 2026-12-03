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
    println("Task switch tests passed: ${all.size} chains, ${recurring.size} recurring")
}
