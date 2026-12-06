package io.github.tancan1998.uxian

import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Exact dispatcher entries verified against the host; never take the first same-named method. */
internal object SplashTargets {
    private const val ACTIVITY = "android.app.Activity"
    private const val PREVIEW = "com.taobao.fleamarket.splashad.preview.PreviewInfo"

    internal class Target(val label: String, val name: String, private val params: Array<String>) {
        fun matches(method: Method): Boolean {
            if (method.name != name || method.returnType != java.lang.Void.TYPE ||
                Modifier.isStatic(method.modifiers) || Modifier.isAbstract(method.modifiers) ||
                method.isBridge || method.isSynthetic) return false
            val actual = method.parameterTypes
            if (params.size != actual.size) return false
            for (i in params.indices) if (params[i] != actual[i].name) return false
            return true
        }
    }

    val controller = arrayOf(
        Target("loadSplashAd/1", "loadSplashAd", arrayOf(ACTIVITY)),
        Target("loadSplashAd/2", "loadSplashAd", arrayOf(ACTIVITY, "boolean")),
        Target("loadSplashAdHotStart", "loadSplashAdHotStart", emptyArray()),
        Target("requestAsyncSplashAd", "requestAsyncSplashAd", arrayOf("boolean")),
        Target("requestAndShow", "requestAndShow", arrayOf(ACTIVITY, "boolean", PREVIEW)),
    )
}
