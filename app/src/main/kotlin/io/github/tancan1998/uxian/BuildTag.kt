package io.github.tancan1998.uxian

import android.content.Context

/**
 * 构建标识：用来验证"热更到底生效了没有"。
 *
 * STAMP 由 tools/build.sh 在编译前重写成当前时间戳字面量。
 * 运行时通过 xysidecar:build 读回来 —— 覆盖 base.apk 后重启宿主，
 * 一眼就能看出加载的是新代码还是旧代码，不用靠 UI 现象反推。
 */
object BuildTag {

    /** @BUILD_STAMP@ 由构建脚本替换 */
    @JvmField
    var STAMP: String = "0101-072745"

    // 与 APK 清单从同一份 release.json 生成，宿主隐藏模块包时仍可显示。
    private const val VERSION_NAME = "1.7"

    fun versionName(ctx: Context): String = VERSION_NAME.ifEmpty {
        try {
            ctx.packageManager.getPackageInfo("io.github.tancan1998.uxian", 0).versionName.orEmpty()
        } catch (ignored: Exception) {
            ""
        }
    }

    /** 当前模块 APK 的实际路径（从宿主视角看） */
    @JvmStatic
    fun apkPath(): String = runCatching {
        Protocol.State.app?.packageManager
            ?.getApplicationInfo("io.github.tancan1998.uxian", 0)?.sourceDir
    }.getOrNull() ?: "?"
}
