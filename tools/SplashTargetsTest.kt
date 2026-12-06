package io.github.tancan1998.uxian

import android.app.Activity

private class ControllerFixture {
    fun loadSplashAd(activity: Activity) {}
    fun loadSplashAd(activity: Activity, cached: Boolean) {}
    fun loadSplashAd(value: String) {}
    fun loadSplashAd(activity: Activity, count: Int) {}
    fun loadSplashAdHotStart(): Boolean = false
    private fun requestAsyncSplashAd(enabled: Boolean) {}

    companion object {
        @JvmStatic fun loadSplashAdHotStart(enabled: Boolean) {}
    }
}

fun main() {
    val seen = HashMap<String, Int>()
    for (m in ControllerFixture::class.java.declaredMethods) {
        for (target in SplashTargets.controller) if (target.matches(m)) {
            seen[target.label] = (seen[target.label] ?: 0) + 1
        }
    }
    check(seen == mapOf("loadSplashAd/1" to 1, "loadSplashAd/2" to 1, "requestAsyncSplashAd" to 1)) { seen }
    println("PASS: both verified loadSplashAd overloads selected; other parameter types and non-void methods ignored")
}
