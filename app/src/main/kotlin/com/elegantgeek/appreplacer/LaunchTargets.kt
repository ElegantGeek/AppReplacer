package com.elegantgeek.appreplacer

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager

/**
 * 找“能把这个应用带到前台”的入口。
 *
 * 普通应用直接给 LAUNCHER intent；桌面/系统桌面通常没有 LAUNCHER，
 * 只有 HOME，所以 getLaunchIntentForPackage 会返回 null。这里补 HOME、
 * Leanback 和显式 MAIN Activity 三层兜底，避免“这个应用没有启动入口”。
 */
object LaunchTargets {

    private fun queryHomeActivities(pm: PackageManager, pkg: String): List<android.content.pm.ResolveInfo> =
        runCatching {
            pm.queryIntentActivities(
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_HOME)
                    .setPackage(pkg),
                PackageManager.MATCH_DISABLED_COMPONENTS
            )
        }.getOrNull().orEmpty().filter { it.activityInfo?.packageName == pkg }

    fun forPackage(pm: PackageManager, pkg: String): Intent? {
        if (pkg.isBlank()) return null

        pm.getLaunchIntentForPackage(pkg)?.let { return it.withNewTask() }

        @Suppress("DEPRECATION")
        pm.getLeanbackLaunchIntentForPackage(pkg)?.let { return it.withNewTask() }

        // 桌面 / 系统桌面：CATEGORY_HOME 才是它真正的入口
        val home = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_HOME)
            .setPackage(pkg)
        queryFirst(pm, home)?.let { return explicit(pm, pkg, it, Intent.CATEGORY_HOME) }

        // 有些 ROM 的桌面同时声明了 LAUNCHER，只是 getLaunchIntent 被定制掉了
        val launcher = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setPackage(pkg)
        queryFirst(pm, launcher)?.let { return explicit(pm, pkg, it, Intent.CATEGORY_LAUNCHER) }

        // 最后一层：应用里第一个 exported 的 MAIN Activity
        val info = runCatching {
            pm.getPackageInfo(pkg, PackageManager.GET_ACTIVITIES)
        }.getOrNull()
        val main = info?.activities.orEmpty()
            .asSequence()
            .filter { it.exported }
            .firstOrNull { act ->
                runCatching {
                    pm.getActivityInfo(ComponentName(pkg, act.name), 0).exported
                }.getOrDefault(false)
            }
        return main?.let { explicit(pm, pkg, it, null) }
    }

    private fun queryFirst(pm: PackageManager, intent: Intent): ActivityInfo? =
        runCatching {
            pm.queryIntentActivities(intent, PackageManager.MATCH_DISABLED_COMPONENTS)
                .asSequence()
                .map { it.activityInfo }
                .filter { it.packageName == intent.`package` }
                .sortedBy { it.name }
                .firstOrNull()
        }.getOrNull()

    private fun explicit(
        pm: PackageManager,
        pkg: String,
        act: ActivityInfo,
        category: String?
    ): Intent {
        val component = ComponentName(pkg, act.name)
        val i = Intent(Intent.ACTION_MAIN).setComponent(component)
        if (category != null) i.addCategory(category)
        // 防止从无障碍悬浮窗/服务里启动时报 “Calling startActivity() from outside”
        return i.withNewTask()
    }

    private fun Intent.withNewTask(): Intent =
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
