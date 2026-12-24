package com.zhuli.assistant.source

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/**
 * 已安装应用（LAUNCHER 可见）的轻量索引。
 * 只暴露 packageName/label；图标由 UI 用 PackageManager.getApplicationIcon 现取
 * （不把 Drawable 放进 StateFlow，避免 Compose 不稳定与内存膨胀）。
 */
data class InstalledAppInfo(
    val packageName: String,
    val label: String,
)

object InstalledAppsProvider {

    /**
     * 查询所有带桌面入口（ACTION_MAIN + CATEGORY_LAUNCHER）的应用，按 label/包名去重排序。
     * Android 11+ 依赖 app 清单的 &lt;queries&gt; 过滤；查不到时返回空列表（UI 展示空态提示，
     * 不崩溃、不臆造包名）。任何异常都吞掉并返回空列表。
     */
    fun load(context: Context): List<InstalledAppInfo> = runCatching {
        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveInfos = pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
            ?: emptyList()

        val seen = LinkedHashMap<String, InstalledAppInfo>()
        for (info in resolveInfos) {
            val pkg = info.activityInfo?.packageName?.takeIf { it.isNotBlank() } ?: continue
            if (seen.containsKey(pkg)) continue
            val label = runCatching {
                info.loadLabel(pm).toString().ifBlank { pkg }
            }.getOrDefault(pkg)
            seen[pkg] = InstalledAppInfo(packageName = pkg, label = label)
        }
        seen.values.sortedWith(compareBy({ it.label }, { it.packageName }))
    }.getOrDefault(emptyList())
}
